#pragma once
// The output rate a 120 Hz display gets, and the reason the log carries (E7).
//
// 120 is a 2x output: the title's 60 real frames and a made frame between each
// two. It is allowed only when the panel reports 118-121 Hz, the frame limit is
// the console's 60, and frame generation is on. Anything else is a 60 Hz output
// and says why, so the log never reads as a failure without a cause.
//
// Pure: no environment, no Vulkan, so tests/frame_pacing_test.cpp drives it.
#include <cstdint>

namespace frame_rate
{
    constexpr uint32_t kConsole = 60;

    // E7: the output rate for a display the app reports, and the reason the log
    // carries. 120 is a 2x output -- 60 real frames and 60 made ones between
    // them -- and is allowed only under all three conditions: a 118-121 Hz
    // panel, the console's own 60 as the frame limit, and frame generation on.
    // Anything else is 60, named so the log does not read as a failure.
    struct OutputRate
    {
        uint32_t out = kConsole;
        const char* reason = "the display is not 120 Hz";
    };

    inline OutputRate OutputFor(double hz, uint32_t limit, bool madeFrames)
    {
        OutputRate rate;
        if (!(hz >= 118.0 && hz <= 121.0))
        {
            rate.reason = "the display is not 120 Hz";
            return rate;
        }
        if (limit != kConsole)
        {
            rate.reason = "the frame limit is not 60";
            return rate;
        }
        if (!madeFrames)
        {
            rate.reason = "frame generation is off (PES17_FRAMEGEN)";
            return rate;
        }
        rate.out = 120;
        rate.reason = "out=120 real=60 limit=60 made=on";
        return rate;
    }
}
