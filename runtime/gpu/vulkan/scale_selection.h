#pragma once
// The internal resolution's selection: the scale the player asked for, rounded
// to a quarter, and the scale the device's image limit allows.
//
// renderer.cpp applies what Select returns and nothing else, so the host test
// (tests/scale_selection_test.cpp) drives the arithmetic the engine runs rather
// than a copy of it. Nothing here includes Vulkan: the only device fact the
// choice needs is maxImageDimension2D.
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace vk::scale
{
    // The console's frame, and the largest EDRAM surface the title asks for on
    // either axis. A scale is lowered in quarter steps until 4096 of the title's
    // pixels fit one of the device's images.
    inline constexpr uint32_t kTitleWidth = 1280;
    inline constexpr uint32_t kTitleHeight = 720;
    inline constexpr uint32_t kTitleSurface = 4096;
    inline constexpr double kLowest = 0.5;
    inline constexpr double kHighest = 3.0;
    inline constexpr double kStep = 0.25;

    // What was asked and what the device allows, which are the same unless the
    // image limit stepped the request down. The app shows `applied`; `requested`
    // stays the player's preference and is never rewritten by a step-down.
    struct Selection
    {
        float requested = 1.0f;   // PES17_SCALE, clamped and rounded to a quarter
        float applied = 1.0f;     // after the image limit, a quarter step at a time
        uint32_t width = kTitleWidth, height = kTitleHeight;  // the applied frame
        bool supported = true;    // applied == requested
    };

    // The request as the engine reads it: nothing outside 0.5..3, rounded to a
    // quarter so the title's even frame lands on whole pixels at every step
    // (960x540, 1600x900 and 1920x1080 included).
    inline float Requested(double asked)
    {
        const double clamped = std::clamp(asked, kLowest, kHighest);
        return float(std::round(clamped / kStep) * kStep);
    }

    inline Selection Select(double asked, uint32_t maxImageDimension2D)
    {
        Selection selection;
        selection.requested = Requested(asked);
        float scale = selection.requested;
        // Only above 1 does the multiplier ask for more than the title's own
        // surfaces; below it the request itself is the floor, so a device whose
        // images hold less than 4096 pixels still draws 0.5x..1x as asked and
        // reports whatever the allocator says about the title's own surfaces.
        while (scale > 1.0f && double(kTitleSurface) * double(scale) > double(maxImageDimension2D))
            scale -= float(kStep);
        selection.applied = std::max(scale, float(kLowest));
        selection.width = uint32_t(std::lround(double(kTitleWidth) * double(selection.applied)));
        selection.height = uint32_t(std::lround(double(kTitleHeight) * double(selection.applied)));
        selection.supported = selection.applied == selection.requested;
        return selection;
    }
}
