#pragma once
// When a resolve destination is a screen effect and stops being written back.
//
// PES 2017 builds textures on the GPU and reads the bytes back on the CPU: each
// player's kit is drawn into a 512x512 or 1024x1024 target and resolved, the
// crowd's colour atlas is resolved 256x2048 and packed into DXT1 on the CPU, and
// the textures the match fetches are made from those bytes. A resolve that never
// lands in guest memory is read as zeros -- black kits, black players, a black
// crowd.
//
// But the title also resolves a handful of full-screen destinations every frame
// (exposure, blur, post), and copying those out is a stall and a read the frame
// does not need. So the runtime stops writing back the ones that repeat like an
// effect. Both halves of that are a decision about *guest memory*: a resolve the
// title's CPU will read has to be there, and one it will not is a copy nobody
// uses.
//
// The rule was: stop after twelve resolves over the whole run. That is fewer
// than a load's own kit count -- docs/PORTING.md counts 25 compositions, and they
// reuse a handful of scratch destinations -- so every player composed after the
// twelfth fetched zeroed memory. On the phones in the reports this reads as
// intermittent black players: the first load's squads are right, later ones are
// black.
//
// The next rule counted a burst of frames per use, but *dropped* the resolves it
// had already decided were an effect's. That lost the one case the resolve
// stream cannot separate: a composition whose first resolve is the frame after an
// effect -- on the same destination, at the same surface size -- looks exactly
// like the effect's next frame. It was documented as a limitation, which is the
// same thing as a black kit nobody can explain.
//
// This rule never throws pixels away on the strength of a guess:
//
//   * A destination is an effect only after `kEffectAfterConsecutive` frames in a
//     row (thirty: a full second at the title's 30 Hz, which no read-back
//     composition does -- a kit is three to eight resolves and then the load
//     moves on), or `kEffectResolves` inside `kEffectWindow` frames for the
//     per-frame effect the title sometimes skips a frame.
//   * While it is an effect, its resolves are **held, not dropped**. The pixels
//     are still in the resolve image; the caller keeps the little it needs to
//     copy them out and this class keeps the frames.
//   * The run ends -- the destination is not resolved on the next frame -- and
//     every held resolve whose image is still intact is copied out then
//     (`DueFlushes`). So a composition that interrupts an effect is written
//     back, one or two frames later than the effect frames around it, which is
//     the only cost of the ambiguity and is paid once.
//   * The hold is `kMostHeld` deep because the renderer keeps three resolve
//     copies per destination (renderer_state.h, kFrameSlots): a fourth frame's
//     pixels would have overwritten the first's. Everything the title can
//     actually read back survives.
//
// A new use starts its own count, and every one of these only ever *permits* a
// write-back, never suppresses one:
//
//   * more than `kNewUseAfterIdleFrames` frames without a resolve of it (a
//     scene change, a load, a menu);
//   * a different surface size (a kit is not the size of the screen it
//     followed);
//   * a frame number that goes backwards (a new run);
//   * `Reset()`, which the renderer calls when the match flow changes.
//
// Header-only arithmetic, so tests/writeback_policy_test.cpp pins it without a
// GPU: kits over a load, a kit's three-resolve burst, a full-screen effect, an
// every-other-frame effect, two resolves in one frame, a composition immediately
// after an effect at the same size (the case this rule exists for), a
// composition that pauses first, a destination reused at another size, a scene
// transition, a frame number running backwards, and the debug switch that turns
// the cap off.
#include <cstdint>

namespace vk::resolve
{
    class WriteBackPolicy
    {
    public:
        enum class Verdict : std::uint8_t
        {
            // Copy it out now.
            Write = 0,
            // An effect's frame: the caller keeps the pixels where they are and
            // the frame number, and copies it out if the run ends here.
            Hold = 1,
        };

        // Back-to-back frames that make a destination a per-frame effect. A
        // composition's burst is far shorter than this on purpose (see above).
        static constexpr uint32_t kEffectAfterConsecutive = 30;
        // Resolves within kEffectWindow frames that make it one as well: the
        // per-frame effect the title sometimes skips a frame.
        static constexpr uint32_t kEffectResolves = 40;
        static constexpr uint32_t kEffectWindow = 60;
        // Frames of disuse after which the next resolve is a new use, not a
        // continuation of the one being counted.
        static constexpr uint32_t kNewUseAfterIdleFrames = 2;
        // Frames of an effect run whose resolves are kept for a flush. The
        // renderer keeps this many resolve copies per destination; older ones
        // have had their pixels overwritten.
        static constexpr uint32_t kMostHeld = 3;
        // Frames to wait before deciding a held resolve was the last of its
        // run: at least one frame in which the destination could have been
        // resolved again.
        static constexpr uint32_t kFlushAfterFrames = 2;

        // One resolve of this destination in frame `frame`, of a `width` x
        // `height` surface. `cap` is the debug switch (files/no_writeback_cap):
        // false writes back every time.
        Verdict Note(uint64_t frame, uint32_t width, uint32_t height, bool cap)
        {
            justBecameEffect_ = false;
            // The debug switch is for A/B runs on a phone: it turns the cap off
            // for the whole run, and no verdict from before it can suppress the
            // first resolve after it.
            if (!cap) { Reset(); return Verdict::Write; }
            // A new use starts its own count: a scratch destination that was an
            // effect in one scene composes a kit in the next, and that kit has to
            // be written back whatever the earlier scene did. A frame number
            // running backwards is a new run (or a counter that wrapped).
            if (frame_ == UINT64_MAX || frame < frame_ ||
                frame > frame_ + kNewUseAfterIdleFrames + 1 ||
                width != width_ || height != height_)
                Reset();

            const bool wasEffect = Effect();
            // A second resolve in the same frame is still that frame: it counts
            // toward the window and not toward the run of frames.
            if (frame_ != UINT64_MAX && frame == frame_ + 1) consecutive_++;
            else consecutive_ = 1;
            frame_ = frame;
            width_ = width;
            height_ = height;
            lastResolvedFrame_ = frame;
            occurrences_++;

            Slot& slot = ring_[frame % kEffectWindow];
            if (slot.frame != frame) { slot.frame = frame; slot.count = 0; }
            slot.count++;

            if (!Effect()) return Verdict::Write;
            justBecameEffect_ = !wasEffect;
            HoldFrame(frame);
            return Verdict::Hold;
        }

        // Frames of held resolves that must be copied out now, into `out` (room
        // for kMostHeld). They are written when the run they belong to has
        // stopped: kFlushAfterFrames frames after the destination was last
        // resolved. The title resolves an effect every frame, so a gap that long
        // means the last resolves of the run were something else -- the
        // composition that interrupted it, and whatever of the effect's own tail
        // is still intact. Nothing is dropped here: the caller skips a held frame
        // whose pixels the next resolve overwrote, which is how an effect's
        // interior is told from a composition without guessing.
        uint32_t DueFlushes(uint64_t nowFrame, uint64_t out[kMostHeld])
        {
            if (heldCount_ == 0 || lastResolvedFrame_ == UINT64_MAX) return 0;
            if (nowFrame < lastResolvedFrame_ + kFlushAfterFrames) return 0;
            const uint32_t due = heldCount_;
            for (uint32_t i = 0; i < due; i++) out[i] = held_[i];
            heldCount_ = 0;
            return due;
        }

        // Derived, never remembered: the destination is an effect right now if
        // the frame just noted is in a long enough run, or if the window holds
        // enough resolves through it.
        bool Effect() const
        {
            if (frame_ == UINT64_MAX) return false;
            if (consecutive_ >= kEffectAfterConsecutive) return true;
            return RecentFrames() >= kEffectResolves;
        }
        bool JustBecameEffect() const { return justBecameEffect_; }
        uint32_t Occurrences() const { return occurrences_; }
        uint32_t Held() const { return heldCount_; }
        uint64_t LastResolvedFrame() const { return lastResolvedFrame_; }

        // Resolves in the window ending at the frame just noted.
        uint32_t RecentFrames() const
        {
            if (frame_ == UINT64_MAX) return 0;
            const uint64_t oldest = frame_ >= kEffectWindow - 1 ? frame_ - (kEffectWindow - 1) : 0;
            uint32_t total = 0;
            for (const Slot& slot : ring_)
                if (slot.frame != UINT64_MAX && slot.frame >= oldest && slot.frame <= frame_)
                    total += slot.count;
            return total;
        }

        // A new use, a scene change or a new run: nothing counted before it can
        // decide a resolve after it. Held frames are the caller's to flush; it
        // flushes them before calling this (renderer_resolve.cpp).
        void Reset()
        {
            for (Slot& slot : ring_) slot = Slot{};
            frame_ = UINT64_MAX;
            width_ = height_ = 0;
            consecutive_ = 0;
            heldCount_ = 0;
            lastResolvedFrame_ = UINT64_MAX;
        }

    private:
        // The newest kMostHeld frames of an effect run: a fourth would have had
        // its resolve copy overwritten by the next one.
        void HoldFrame(uint64_t frame)
        {
            if (heldCount_ < kMostHeld) { held_[heldCount_++] = frame; return; }
            for (uint32_t i = 1; i < kMostHeld; i++) held_[i - 1] = held_[i];
            held_[kMostHeld - 1] = frame;
        }

        struct Slot { uint64_t frame = UINT64_MAX; uint32_t count = 0; };

        Slot ring_[kEffectWindow];
        uint64_t frame_ = UINT64_MAX;
        // The last frame this destination was resolved in, whether or not it was
        // held: what says a held resolve was the end of its run.
        uint64_t lastResolvedFrame_ = UINT64_MAX;
        uint64_t held_[kMostHeld]{};
        uint32_t heldCount_ = 0;
        uint32_t width_ = 0, height_ = 0;
        uint32_t consecutive_ = 0;
        uint32_t occurrences_ = 0;
        bool justBecameEffect_ = false;
    };
}
