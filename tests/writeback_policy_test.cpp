// The resolve write-back policy (runtime/gpu/vulkan/writeback_policy.h): which
// destinations are written back into guest memory and when one stops being.
//
// Two defects are pinned here, because both showed up as black players:
//
//   * the first rule stopped after twelve resolves over the whole run, while a
//     load composes 25 kits through a handful of scratch destinations
//     (docs/PORTING.md), so players composed after the twelfth read zeroed
//     memory;
//   * the second rule dropped the resolves it had decided were an effect's, so
//     a composition whose first resolve came the frame after an effect on the
//     same destination at the same size was never written back -- the case
//     "no gap" below, which is now flushed rather than lost.
#include "gpu/vulkan/writeback_policy.h"

#include <cstdio>
#include <vector>

using vk::resolve::WriteBackPolicy;
using Verdict = WriteBackPolicy::Verdict;

// The surface every resolve in these tests lands on, except where a test
// deliberately changes it (a destination reused at another size).
static constexpr uint32_t kSurface = 1024;

static int g_checks = 0;
static int g_failures = 0;

static void Check(bool ok, const char* what)
{
    g_checks++;
    if (!ok)
    {
        g_failures++;
        std::printf("FAIL: %s\n", what);
    }
}

// One destination, used the way renderer_resolve.cpp uses it: a resolve is
// either written straight away or held, and the frames of a stopped run are
// flushed -- checking, as the renderer does, that the resolve copy still holds
// what it did (here: that the destination has not been resolved since).
class Use
{
public:
    // The frame boundary: flush what a stopped run left held.
    void Advance(uint64_t frame)
    {
        uint64_t due[WriteBackPolicy::kMostHeld]{};
        const uint32_t count = policy.DueFlushes(frame, due);
        for (uint32_t i = 0; i < count; i++)
            if (CopyOf(due[i])) landed.push_back(due[i]);
    }

    void Resolve(uint64_t frame, uint32_t width = kSurface, uint32_t height = kSurface,
                 bool cap = true)
    {
        Advance(frame);
        // renderer_resolve.cpp's ResolveCopyFor: the first resolve of a frame
        // moves on to the next copy, and that is the frame whose pixels it holds
        // from then on. Older copies keep theirs until they are used again.
        if (frame != frameOfNewest) { frameOfNewest = frame; newest = (newest + 1) % 3; }
        copyFrame[newest] = frame;
        const Verdict verdict = policy.Note(frame, width, height, cap);
        if (verdict == Verdict::Write) { landed.push_back(frame); return; }
        held.push_back(frame);
    }

    // Every frame up to and including `frame`, flushing as it goes.
    void Settle(uint64_t frame)
    {
        for (uint64_t f = NextFrame(); f <= frame; f++) Advance(f);
    }

    bool Landed(uint64_t frame) const
    {
        for (uint64_t f : landed) if (f == frame) return true;
        return false;
    }
    uint32_t LandedCount() const { return uint32_t(landed.size()); }

    WriteBackPolicy policy;
    std::vector<uint64_t> landed;
    std::vector<uint64_t> held;

private:
    uint64_t NextFrame() const
    {
        const uint64_t last = policy.LastResolvedFrame();
        return last == UINT64_MAX ? 0 : last + 1;
    }
    // The renderer's own check before a held frame is copied out: one of the
    // destination's resolve copies still holds that frame's pixels. A copy the
    // next resolve overwrote is not the frame it was captured from.
    bool CopyOf(uint64_t frame) const
    {
        for (uint64_t f : copyFrame) if (f == frame) return true;
        return false;
    }
    uint64_t copyFrame[3] = { UINT64_MAX, UINT64_MAX, UINT64_MAX };
    uint32_t newest = 0;
    uint64_t frameOfNewest = UINT64_MAX;
};

// A load's kits: 25 compositions through one scratch destination, one every ten
// frames (a composition is drawn, resolved, read back and the next begun). Every
// one of them has to land in guest memory.
static void KitsOverALoad()
{
    Use use;
    uint64_t frame = 100;
    for (int i = 0; i < 25; i++, frame += 10) use.Resolve(frame);
    Check(use.LandedCount() == 25, "kits: all 25 compositions are written back");
    Check(!use.policy.Effect(), "kits: never classified as an effect");
    Check(use.policy.Occurrences() == 25, "kits: 25 resolves counted");

    // The same destination used again by the next match is still a composition.
    frame += 600;
    use.Resolve(frame);
    Check(use.LandedCount() == 26, "kits: and again in the next match");
}

// A kit is a handful of resolves through one scratch destination -- the shirt,
// its numbers, its name -- and three of them can land on three frames in a row.
// That burst is a composition, not a screen effect: every one of them has to
// land in guest memory, or the next player wears a black shirt.
static void KitBurst()
{
    Use use;
    for (uint64_t frame = 1; frame <= 3; frame++) use.Resolve(frame);
    Check(use.LandedCount() == 3, "burst: each resolve of a kit's three is written back");
    Check(!use.policy.Effect(), "burst: three frames in a row are not an effect");
    // The next player's kit reuses the same destination four frames later.
    for (uint64_t frame = 8; frame <= 10; frame++) use.Resolve(frame);
    Check(use.LandedCount() == 6, "burst: the next kit through the same destination is written back");
    Check(!use.policy.Effect(), "burst: still not an effect");
}

// A full-screen effect resolved every frame: the title does it every frame for as
// long as the scene lasts, and only the first half minute is worth copying out.
static void FrameEffect()
{
    Use use;
    for (uint64_t frame = 1; frame <= 60; frame++) use.Resolve(frame);
    // The thirtieth frame in a row is the one that makes it an effect, so the
    // twenty-nine before it are written and the rest are held.
    Check(use.LandedCount() == int(WriteBackPolicy::kEffectAfterConsecutive) - 1,
          "effect: a sustained run writes a few resolves, then stops");
    Check(use.policy.Effect(), "effect: classified as one");
    Check(use.policy.Held() > 0, "effect: its later frames are held, not dropped");
    Check(use.policy.Held() <= WriteBackPolicy::kMostHeld, "effect: no more held than the copies keep");

    // The scene changes and the effect stops: what was held is not written, and
    // the hold is empty again for the next use.
    use.Settle(62);
    Check(use.policy.Held() == 0, "effect: the hold empties when the run stops");
}

// The case this rule exists for: a composition whose first resolve is the very
// next frame after an effect, on the same destination, at the same size. The
// resolve stream cannot tell it from the effect's next frame, so it is held --
// and then written out when the run stops, which is what makes the kit land.
static void EffectThenCompositionNoGap()
{
    Use use;
    for (uint64_t frame = 1; frame <= 60; frame++) use.Resolve(frame);
    Check(use.policy.Effect(), "no gap: the every-frame effect is an effect");

    // One kit resolve, immediately after sixty frames of effect.
    use.Resolve(61);
    Check(!use.Landed(61), "no gap: it cannot be told from the effect at the moment it is made");
    use.Settle(63);
    Check(use.Landed(61), "no gap: it is written back once the run has stopped");
}

// The same thing as a kit's whole burst: three resolves on three consecutive
// frames right after the effect, which is the sequence that would have left a
// black shirt under any rule that dropped them.
static void EffectThenCompositionBurstNoGap()
{
    Use use;
    for (uint64_t frame = 1; frame <= 60; frame++) use.Resolve(frame);
    for (uint64_t frame = 61; frame <= 63; frame++) use.Resolve(frame);
    use.Settle(65);
    Check(use.Landed(61) && use.Landed(62) && use.Landed(63),
          "no gap burst: every resolve of the kit after the effect is written back");
}

// The composition does not wait for a menu either: a load begins a few frames
// after the effect that was running on that destination stops, and every resolve
// of that kit has to land.
static void EffectThenCompositionSoon()
{
    Use use;
    for (uint64_t frame = 1; frame <= 60; frame++) use.Resolve(frame);
    Check(use.policy.Effect(), "soon: the every-frame effect is an effect");

    // Four idle frames -- a scene change -- then the kit's three resolves.
    for (uint64_t frame = 65; frame <= 67; frame++)
    {
        use.Resolve(frame);
        Check(use.Landed(frame), "soon: each resolve of the kit after the effect is written back");
    }
    use.Settle(70);
    Check(!use.policy.Effect(), "soon: the effect's verdict did not follow it into the kit");
}

// The same reuse one frame later, at another size: a kit is never the size of
// the screen it followed, and the size alone starts a new use.
static void EffectThenCompositionAtAnotherSize()
{
    Use use;
    for (uint64_t frame = 1; frame <= 60; frame++) use.Resolve(frame);
    Check(use.policy.Effect(), "size: the every-frame effect is an effect");
    use.Resolve(61, 512, 512);
    Check(use.Landed(61), "size: the kit composed at 512x512 is written back at once");
    Check(!use.policy.Effect(), "size: and it is not an effect");
}

// A load that takes a while between compositions: a pause in use breaks the run
// of frames, so a slow device never mistakes a kit for an effect.
static void GapsReset()
{
    Use use;
    for (uint64_t frame = 1; frame <= 9; frame += 4) use.Resolve(frame);
    Check(use.LandedCount() == 3, "gaps: still written back");
    Check(!use.policy.Effect(), "gaps: three resolves spread over nine frames are not an effect");
    // Even inside the window's sixty frames, the same three are still fine.
    for (uint64_t frame = 40; frame <= 46; frame += 3) use.Resolve(frame);
    Check(use.LandedCount() == 6, "gaps: a second burst is written back too");
}

// Two resolves in one frame are one frame as far as "consecutive" goes, and two
// resolves in the window: forty resolves over twenty frames is what the window's
// rule stops, not twenty frames of the consecutive one.
static void TwiceInAFrame()
{
    Use use;
    for (uint64_t frame = 1; frame <= 30 && !use.policy.Effect(); frame++)
    {
        use.Resolve(frame);
        use.Resolve(frame);
    }
    Check(use.policy.Effect(), "twice: forty resolves over twenty frames is an effect");
    Check(use.LandedCount() == int(WriteBackPolicy::kEffectResolves) - 1,
          "twice: thirty-nine are written, the fortieth within the window stops it");
}

// A destination that is a screen effect in one scene is used for a composition
// in the next. Every one of them is written back: the verdict does not survive
// the use it was made for.
static void DestinationReuse()
{
    Use use;
    for (uint64_t frame = 1; frame <= 60; frame++) use.Resolve(frame);
    Check(use.policy.Effect(), "reuse: the every-frame effect is classified");

    // A menu, then the next scene composes a kit through the same destination.
    const uint64_t frame = 60 + 2 * WriteBackPolicy::kEffectWindow + 1;
    use.Resolve(frame);
    Check(use.Landed(frame), "reuse: a composition after a long gap is written back");
    Check(!use.policy.Effect(), "reuse: no verdict survived the gap");
}

// A scene change the resolve stream cannot see: the renderer resets the use when
// the title's match flow changes, and the first resolve after it is written.
static void SceneTransition()
{
    Use use;
    for (uint64_t frame = 1; frame <= 60; frame++) use.Resolve(frame);
    Check(use.policy.Effect(), "scene: the effect is classified");
    // The renderer flushes what the run held and resets on the flow change.
    use.Advance(61);
    use.policy.Reset();
    use.Resolve(61);
    Check(use.Landed(61), "scene: the first resolve of the new scene is written back");
    Check(!use.policy.Effect(), "scene: and the new scene starts its own count");
}

// A frame number that goes backwards is a new run (or a counter that wrapped):
// nothing counted before it can suppress the first resolve after it.
static void FrameGoingBackwards()
{
    Use use;
    for (uint64_t frame = 1; frame <= 60; frame++) use.Resolve(frame);
    Check(use.policy.Effect(), "backwards: the effect is classified");
    use.Resolve(2);
    Check(use.Landed(2), "backwards: the first resolve of the new run is written back");
    Check(!use.policy.Effect(), "backwards: the count started again");
}

// The debug switch (files/no_writeback_cap) turns the cap off for A/B runs.
static void CapOff()
{
    Use use;
    for (uint64_t frame = 1; frame <= 50; frame++)
    {
        use.Resolve(frame, kSurface, kSurface, false);
        Check(use.Landed(frame), "cap off: every resolve is written back");
    }
    Check(use.LandedCount() == 50, "cap off: fifty resolves, fifty write-backs");
    Check(!use.policy.Effect(), "cap off: nothing is classified as an effect");
}

int main()
{
    KitsOverALoad();
    KitBurst();
    FrameEffect();
    EffectThenCompositionNoGap();
    EffectThenCompositionBurstNoGap();
    EffectThenCompositionSoon();
    EffectThenCompositionAtAnotherSize();
    GapsReset();
    TwiceInAFrame();
    DestinationReuse();
    SceneTransition();
    FrameGoingBackwards();
    CapOff();
    std::printf("writeback_policy: %d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
