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
// does not need. So the runtime writes back the first resolves of a destination
// and then stops for the ones that repeat like an effect.
//
// The rule was: stop after twelve resolves over the whole run. That is fewer
// than a load's own kit count -- docs/PORTING.md counts 25 compositions, and they
// reuse a handful of scratch destinations -- so every player composed after the
// twelfth fetched zeroed memory. On the phones in the reports this reads as
// intermittent black players: the first load's squads are right, later ones (a
// second match, a team change, a restart into the menus and back) are black.
//
// This counts what actually tells an effect from a composition:
//
//   * resolved on three frames in a row      -> an effect (the title does it every frame);
//   * resolved twelve times in thirty frames -> an effect (a per-frame effect the
//                                               title sometimes skips a frame);
//   * anything else is written back however many times it is resolved over the
//     run, because a composition that happens a few dozen times in a load is
//     still a composition.
//
// Header-only arithmetic, so tests/writeback_policy_test.cpp pins it without a
// GPU: kits over a load, a full-screen effect, an every-other-frame effect, two
// resolves in one frame, and the debug switch that turns the cap off entirely.
#include <cstdint>

namespace vk::resolve
{
    class WriteBackPolicy
    {
    public:
        // Back-to-back frames that make a destination a per-frame effect.
        static constexpr uint32_t kEffectAfterConsecutive = 3;
        // Resolves within kEffectWindow frames that make it one as well.
        static constexpr uint32_t kEffectResolves = 12;
        static constexpr uint32_t kEffectWindow = 30;

        // One resolve of this destination in frame `frame`. `cap` is the debug
        // switch (files/no_writeback_cap): false writes back every time.
        // Returns true when this resolve should be written back.
        bool Note(uint64_t frame, bool cap)
        {
            justBecameEffect_ = false;
            if (!cap)
            {
                // The debug switch (files/no_writeback_cap) is for A/B runs: it
                // turns the cap off for the whole run, never back on.
                occurrences_++;
                return true;
            }
            // A second resolve in the same frame is still that frame: it counts
            // toward the window and not toward the run of frames.
            if (frame_ != frame)
            {
                if (frame_ != UINT64_MAX && frame == frame_ + 1) consecutive_++;
                else consecutive_ = 1;
                frame_ = frame;
            }
            occurrences_++;

            Slot& slot = ring_[frame % kEffectWindow];
            if (slot.frame != frame) { slot.frame = frame; slot.count = 0; }
            slot.count++;

            const uint32_t recent = RecentFrames();
            if (!effect_ &&
                (consecutive_ >= kEffectAfterConsecutive || recent >= kEffectResolves))
            {
                effect_ = true;
                justBecameEffect_ = true;
            }
            return !effect_;
        }

        bool Effect() const { return effect_; }
        bool JustBecameEffect() const { return justBecameEffect_; }
        uint32_t Occurrences() const { return occurrences_; }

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

    private:
        struct Slot { uint64_t frame = UINT64_MAX; uint32_t count = 0; };

        Slot ring_[kEffectWindow];
        uint64_t frame_ = UINT64_MAX;
        uint32_t consecutive_ = 0;
        uint32_t occurrences_ = 0;
        bool effect_ = false;
        bool justBecameEffect_ = false;
    };
}
