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

    // Why the applied scale is not the request (E2). The app shows the applied
    // scale and this reason beside it, so a step-down always has a cause named.
    enum class Reason
    {
        kNone,        // the request was applied
        kHalfStep,    // the two half steps are moved one quarter toward 1x
        kImageLimit,  // the device's maxImageDimension2D could not hold it
    };

    inline const char* Describe(Reason reason)
    {
        switch (reason)
        {
        case Reason::kHalfStep:   return "half_step";
        case Reason::kImageLimit: return "image_limit";
        case Reason::kNone:
        default:                  return "none";
        }
    }

    // What was asked and what the device allows, which are the same unless the
    // image limit stepped the request down. The app shows `applied`; `requested`
    // stays the player's preference and is never rewritten by a step-down.
    struct Selection
    {
        float requested = 1.0f;   // PES17_SCALE, clamped and rounded to a quarter
        float applied = 1.0f;     // after the image limit, a quarter step at a time
        uint32_t width = kTitleWidth, height = kTitleHeight;  // the applied frame
        bool supported = true;    // applied == requested
        // The applied scale was moved off one of the two half steps the app
        // offers: unsupported for a reason of its own (below), not by the
        // device's image limit.
        bool halfStep = false;
        Reason reason = Reason::kNone;
    };

    // The request as the engine reads it: nothing outside 0.5..3, rounded to a
    // quarter so the title's even frame lands on whole pixels at every step
    // (960x540, 1600x900 and 1920x1080 included).
    inline float Requested(double asked)
    {
        const double clamped = std::clamp(asked, kLowest, kHighest);
        return float(std::round(clamped / kStep) * kStep);
    }

    // `halfStepFix` is PES17_SCALE_NO_HALFSTEP, read once by the renderer and
    // passed in: on (the default) the two half steps are drawn one quarter step
    // toward 1x, as they have been; off, the request is drawn exactly as asked,
    // for measuring the black match view at 0.5x and 1.5x (E1). It is a switch,
    // not a second policy: nothing else about the selection changes.
    inline Selection Select(double asked, uint32_t maxImageDimension2D, bool halfStepFix = true)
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
        // 0.5x and 1.5x -- the two half steps the app offers -- are the only
        // internal scales whose match view comes out black on device: from
        // kick-off the pitch and every player are black while the interface
        // draws normally, and the renderer's own log says nothing is wrong (no
        // failed image, no skipped resolve, every write-back landing, at both
        // scales). The arithmetic that sizes a frame, a resolve and a write-back
        // treats a half step like any other quarter (scale_math.h), and the host
        // tests drive all eight steps through it, so the rounding is not the
        // cause and the two values are left out rather than left broken.
        //
        // A half step is drawn at the quarter step next to it toward 1x, which a
        // device run has drawn correctly: 0.5x at 0.75x, 1.5x at 1.25x. That is
        // the only change -- every other scale, the step-down above and
        // `requested` (what the player chose, which the app shows beside the
        // drawn scale) stay exactly as they were. 0.5x costs more pixels this
        // way; it is the lowest scale the engine can draw correctly at all.
        if (halfStepFix && (selection.applied == 0.5f || selection.applied == 1.5f))
        {
            selection.applied += selection.applied < 1.0f ? float(kStep) : -float(kStep);
            selection.halfStep = true;
        }
        selection.width = uint32_t(std::lround(double(kTitleWidth) * double(selection.applied)));
        selection.height = uint32_t(std::lround(double(kTitleHeight) * double(selection.applied)));
        selection.supported = selection.applied == selection.requested;
        selection.reason = selection.halfStep            ? Reason::kHalfStep
                           : !selection.supported        ? Reason::kImageLimit
                                                         : Reason::kNone;
        return selection;
    }
}
