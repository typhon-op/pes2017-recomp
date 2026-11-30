// The resolve write-back policy (runtime/gpu/vulkan/writeback_policy.h): which
// destinations are written back into guest memory and when one stops being.
//
// The defect this pins: the first rule stopped after twelve resolves over the
// whole run, while a load composes 25 kits through a handful of scratch
// destinations (docs/PORTING.md), so players composed after the twelfth were
// reading zeroed memory -- black kits, black players.
#include "gpu/vulkan/writeback_policy.h"

#include <cstdio>

using vk::resolve::WriteBackPolicy;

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

// A load's kits: 25 compositions through one scratch destination, one every ten
// frames (a composition is drawn, resolved, read back and the next begun). Every
// one of them has to land in guest memory.
static void KitsOverALoad()
{
    WriteBackPolicy p;
    uint64_t frame = 100;
    int written = 0;
    for (int i = 0; i < 25; i++, frame += 10)
        if (p.Note(frame, true)) written++;
    Check(written == 25, "kits: all 25 compositions are written back");
    Check(!p.Effect(), "kits: never classified as an effect");
    Check(p.Occurrences() == 25, "kits: 25 resolves counted");

    // The same destination used again by the next match is still a composition.
    frame += 600;
    Check(p.Note(frame, true), "kits: and again in the next match");
}

// A full-screen effect resolved every frame: the title does it every frame, and
// only the first few are worth copying out.
static void FrameEffect()
{
    WriteBackPolicy p;
    int written = 0;
    for (uint64_t frame = 1; frame <= 60; frame++)
        if (p.Note(frame, true)) written++;
    // The third frame in a row is the one that makes it an effect, so two are
    // written and everything after them is not.
    Check(written == int(WriteBackPolicy::kEffectAfterConsecutive) - 1,
          "effect: a run of three frames writes two resolves, then stops");
    Check(p.Effect(), "effect: classified as one");
    for (uint64_t frame = 61; frame <= 300; frame++)
        if (p.Note(frame, true)) { Check(false, "effect: stays off"); break; }
}

// An effect the title resolves every other frame: consecutive frames never
// reach three, so the window is what catches it.
static void EveryOtherFrame()
{
    WriteBackPolicy p;
    int written = 0;
    for (uint64_t frame = 1; frame <= 100; frame += 2)
        if (p.Note(frame, true)) written++;
    // The twelfth resolve inside the window is the one that makes it an effect.
    Check(written == int(WriteBackPolicy::kEffectResolves) - 1,
          "alternating effect: eleven resolves, the twelfth within thirty frames stops it");
    Check(p.Effect(), "alternating effect: classified as one");
}

// Two resolves in one frame are one frame as far as \"consecutive\" goes, and
// two resolves in the window.
static void TwiceInAFrame()
{
    WriteBackPolicy p;
    Check(p.Note(1, true), "twice: first frame, first resolve");
    Check(p.Note(1, true), "twice: first frame, second resolve");
    Check(p.Note(2, true), "twice: second frame");
    Check(p.Note(2, true), "twice: second frame, second resolve");
    Check(!p.Note(3, true), "twice: a third frame in a row is an effect");
    Check(!p.Note(3, true), "twice: and the second resolve in it is not written either");
}

// A pause in use breaks the run of frames: a slow device whose load takes a
// second between compositions must not look like an effect.
static void GapsReset()
{
    WriteBackPolicy p;
    for (uint64_t frame = 1; frame <= 9; frame += 4)
        Check(p.Note(frame, true), "gaps: still written back");
    Check(!p.Effect(), "gaps: three resolves spread over nine frames are not an effect");
    // The window is thirty frames: the same three in ten frames are still fine.
    for (uint64_t frame = 40; frame <= 46; frame += 3)
        Check(p.Note(frame, true), "gaps: a second burst is written back too");
}

// The debug switch (files/no_writeback_cap) turns the cap off for A/B runs.
static void CapOff()
{
    WriteBackPolicy p;
    for (uint64_t frame = 1; frame <= 50; frame++)
        Check(p.Note(frame, false), "cap off: every resolve is written back");
    Check(!p.Effect(), "cap off: nothing is classified as an effect");
}

int main()
{
    KitsOverALoad();
    FrameEffect();
    EveryOtherFrame();
    TwiceInAFrame();
    GapsReset();
    CapOff();
    std::printf("writeback_policy: %d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
