#pragma once
// E3: which crowd draws may be dropped, and on which frame.
//
// The seated crowd is four pixel shaders (docs/PORTING.md "Crowd, second
// pass"): the person shader that draws the sprite atlas (AB28D67A), the two
// G-buffer billboard passes that sample it (B4BBEA, 70F64A), and the
// full-screen composite that lights them (4934EC). The atlas and the composite
// are never dropped: dropping the atlas empties the stand, and dropping the
// composite removes the whole crowd at once. Only spectator billboard draws are
// candidates, and the choice is a pure function of the draw's own ordinal, so
// the same spectators are dropped on every frame and the stand does not flicker.
#include <cstdint>

namespace vk::renderer::crowd
{
    enum class Kind
    {
        None,       // not a crowd draw
        Atlas,      // draws or copies the sprite atlas
        Composite,  // lights the crowd into the scene
        Spectator,  // a billboard pass that samples the atlas
    };

    // Matched on the high bits, as the runtime has always matched them.
    inline Kind Classify(uint64_t hash)
    {
        if ((hash >> 32) == 0xAB28D67Aull) return Kind::Atlas;
        if ((hash >> 40) == 0x4934ECull) return Kind::Composite;
        if ((hash >> 40) == 0xB4BBEAull || (hash >> 40) == 0x70F64Aull) return Kind::Spectator;
        return Kind::None;
    }

    // A crowd draw that must never be dropped, whatever the level: the atlas
    // build/copy and the composite.
    inline bool AlwaysDrawn(Kind kind)
    {
        return kind == Kind::Atlas || kind == Kind::Composite;
    }

    // Level 1 keeps the even spectator ordinals and drops the odd ones. The
    // ordinal belongs to the spectator stream, not to the frame, so it does not
    // move when other draws in the frame come and go. Level 2 keeps every draw
    // (the old behaviour); level 0 is handled before this call.
    inline bool KeepSpectator(uint32_t ordinal, int level)
    {
        if (level >= 2) return true;
        if (level <= 0) return false;
        return (ordinal & 1u) == 0;
    }

    // Per-frame counts for the log. `atlas` is what proves the atlas still ran
    // when the level drops spectators.
    struct Counts
    {
        uint64_t seen = 0;
        uint64_t drawn = 0;
        uint64_t skipped = 0;
        uint64_t atlas = 0;
        uint64_t composite = 0;
    };

    // PES17_CROWD_FRAMES: a separate diagnostic cadence. 0 (the default) draws
    // the crowd every frame. N > 0 draws its spectator and composite passes
    // only on frames whose number is a multiple of N; the atlas is always
    // drawn. It is not the level and does not change it.
    inline bool FrameAllowed(uint64_t frame, uint64_t every)
    {
        if (every == 0) return true;
        return frame % every == 0;
    }
}
