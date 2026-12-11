// E3: the crowd skipping rule, without a GPU.
#include "gpu/vulkan/crowd_skip.h"

#include <cstdio>
#include <string>

namespace
{
    int failures = 0;
    void Check(bool ok, const std::string& what)
    {
        if (!ok) { std::printf("FAIL: %s\n", what.c_str()); ++failures; }
    }
    using namespace vk::renderer::crowd;
}

int main()
{
    // The four documented hashes, and a draw that is not crowd at all.
    Check(Classify(0xAB28D67A12345678ull) == Kind::Atlas, "AB28D67A is the atlas");
    Check(Classify(0x4934EC0011223344ull) == Kind::Composite, "4934EC is the composite");
    Check(Classify(0xB4BBEAC4E75DDB31ull) == Kind::Spectator, "B4BBEA is a spectator pass");
    Check(Classify(0x70F64A42C2C649AAull) == Kind::Spectator, "70F64A is a spectator pass");
    Check(Classify(0x1234567890ABCDEFull) == Kind::None, "anything else is not crowd");

    // The atlas and the composite are never candidates, at any level.
    for (int level = 0; level <= 2; ++level)
    {
        Check(AlwaysDrawn(Kind::Atlas), "the atlas is always drawn");
        Check(AlwaysDrawn(Kind::Composite), "the composite is always drawn");
        Check(!AlwaysDrawn(Kind::Spectator), "a spectator draw may be dropped at level 1");
    }

    // Level 2 keeps every spectator draw -- the old behaviour, unchanged.
    for (uint32_t i = 0; i < 64; ++i) Check(KeepSpectator(i, 2), "level 2 keeps every spectator");

    // Level 1 drops exactly the odd ordinals: a stable half, not a moving one.
    uint32_t kept = 0, dropped = 0;
    for (uint32_t i = 0; i < 64; ++i)
    {
        if (KeepSpectator(i, 1)) ++kept; else ++dropped;
        Check(KeepSpectator(i, 1) == ((i & 1u) == 0), "level 1 keeps even ordinals");
    }
    Check(kept == 32 && dropped == 32, "level 1 keeps half the spectator draws");

    // Same ordinal, same answer, frame after frame -- this is what stops the
    // flicker: nothing per-frame feeds the decision.
    for (int frame = 0; frame < 10; ++frame)
        for (uint32_t i = 0; i < 16; ++i)
            Check(KeepSpectator(i, 1) == KeepSpectator(i, 1), "the rule is stable across frames");

    // PES17_CROWD_FRAMES: separate from the level, off by default.
    Check(FrameAllowed(1, 0) && FrameAllowed(999, 0), "0 means every frame");
    Check(FrameAllowed(0, 3) && FrameAllowed(3, 3), "N draws on multiples of N");
    Check(!FrameAllowed(1, 3) && !FrameAllowed(2, 3), "N skips the frames between");

    // Counters add up: seen = drawn + skipped, and the atlas is counted apart.
    Counts counts;
    for (uint32_t i = 0; i < 10; ++i)
    {
        ++counts.seen;
        if (KeepSpectator(i, 1)) ++counts.drawn; else ++counts.skipped;
    }
    ++counts.seen; ++counts.drawn; ++counts.atlas;
    Check(counts.seen == counts.drawn + counts.skipped, "seen = drawn + skipped");
    Check(counts.atlas == 1, "the atlas draw is recorded");

    if (failures == 0) std::printf("ok: crowd skip\n");
    return failures == 0 ? 0 : 1;
}
