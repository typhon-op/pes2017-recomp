// The internal resolution the engine actually draws (runtime/gpu/vulkan/
// scale_selection.h). renderer.cpp applies exactly what Select returns, so this
// drives the production arithmetic rather than a copy of it: every offered
// request (0.5x, 0.75x, 1x, 1.25x, 1.5x, 1.75x, 2x, 3x), the quarter-step
// fallback a device's maxImageDimension2D forces, and the distinction between
// the scale asked for and the scale applied -- which is what the app is told.
//
// The one thing this proves about the 1.75x-versus-2x report is that the
// selection cannot reject 1.75x while accepting 2x: 8192 of the title's pixels
// (2x) is strictly more than 7168 (1.75x), so any device whose images hold 2x
// holds 1.75x as well. A 1.75x-only failure therefore has another cause.
#include "gpu/vulkan/scale_selection.h"

#include <cmath>
#include <cstdio>
#include <string>

namespace
{
    int g_checks = 0;
    int g_failures = 0;

    void Check(bool ok, const std::string& what)
    {
        g_checks++;
        if (!ok)
        {
            g_failures++;
            std::printf("FAIL: %s\n", what.c_str());
        }
    }

    using vk::scale::Selection;

    // What the app is handed: the engine reports the applied scale as a
    // percentage, the same units the player chose it in.
    int Percent(float scale) { return int(scale * 100.0f + 0.5f); }

    std::string Frame(const Selection& s)
    {
        char text[64];
        std::snprintf(text, sizeof text, "%ux%u", s.width, s.height);
        return text;
    }

    // A device whose images hold every offered scale. The two half steps (0.5x
    // and 1.5x) are drawn a quarter step in from them -- the two scales whose
    // match view came out black on device -- so those two are the only ones whose
    // applied scale is not their request. 1.75x is 2240x1260 here.
    void Offered()
    {
        struct Case { double asked; float applied; uint32_t width, height; };
        const Case cases[] = {
            { 0.5, 0.75f, 960, 540 },
            { 0.75, 0.75f, 960, 540 },
            { 1.0, 1.00f, 1280, 720 },
            { 1.25, 1.25f, 1600, 900 },
            { 1.5, 1.25f, 1600, 900 },
            { 1.75, 1.75f, 2240, 1260 },
            { 2.0, 2.00f, 2560, 1440 },
            { 3.0, 3.00f, 3840, 2160 },
        };
        for (const Case& c : cases)
        {
            const Selection s = vk::scale::Select(c.asked, 16384);
            const std::string name = std::to_string(c.width) + "x" + std::to_string(c.height) +
                                     " for " + std::to_string(c.asked) + "x";
            Check(s.requested == float(c.asked), name + ": the request is the player's");
            Check(s.applied == c.applied, name + ": the applied scale is " + std::to_string(c.applied) +
                                               ", got " + std::to_string(s.applied));
            Check(s.width == c.width && s.height == c.height, name + ": the frame is " + name);
            Check(s.supported == (s.applied == s.requested), name + ": supported means drawn as asked");
            Check(Percent(s.applied) == int(c.applied * 100.0f), name + ": the app is handed the applied percent");
        }

        // The half steps say which correction they are, and keep the player's
        // request beside the scale actually drawn.
        for (double asked : { 0.5, 1.5 })
        {
            const Selection s = vk::scale::Select(asked, 16384);
            const std::string name = std::to_string(asked) + "x";
            Check(!s.supported, name + ": reported as not drawn as asked");
            Check(s.halfStep, name + ": reported as a half-step correction");
            Check(s.requested == float(asked), name + ": the request is kept");
            Check(Percent(s.requested) != Percent(s.applied), name + ": request and drawn scale are distinct");
            Check(s.width % 4 == 0 && s.height % 4 == 0, name + ": the frame is whole 4-texel blocks");
        }
        Check(vk::scale::Select(0.5, 16384).applied == 0.75f, "0.5x is drawn at 0.75x");
        Check(vk::scale::Select(1.5, 16384).applied == 1.25f, "1.5x is drawn at 1.25x");
        // No other offered scale moves, and none of them reports a correction.
        for (double asked : { 0.75, 1.0, 1.25, 1.75, 2.0, 3.0 })
        {
            const Selection s = vk::scale::Select(asked, 16384);
            Check(!s.halfStep && s.supported && s.applied == float(asked),
                  std::to_string(asked) + "x: unchanged");
        }

        // The acceptance case stated on its own.
        const Selection oneSeventyFive = vk::scale::Select(1.75, 16384);
        Check(oneSeventyFive.requested == 1.75f, "1.75x: requested is 1.75x");
        Check(oneSeventyFive.applied == 1.75f, "1.75x: applied is 1.75x when supported");
        Check(oneSeventyFive.width == 2240 && oneSeventyFive.height == 1260, "1.75x: 2240x1260");
        Check(Percent(oneSeventyFive.applied) == 175, "1.75x: the app is told 175%");
    }

    // The device limits on either side of the boundaries that matter. 4096 is
    // the title's widest surface, so n times it is what the request needs; the
    // limit is inclusive, as the engine's `> maxImageDimension2D` compares.
    void Limits()
    {
        struct Case { double asked; uint32_t limit; float applied; uint32_t width, height; };
        const Case cases[] = {
            // 1.75x needs 7168: exactly that holds, one pixel less does not --
            // and the 1.5x it falls to is drawn a quarter step in at 1.25x.
            { 1.75, 7168, 1.75f, 2240, 1260 },
            { 1.75, 7167, 1.25f, 1600, 900 },
            // 2x needs 8192, which is strictly more than 1.75x needs.
            { 2.0, 8192, 2.00f, 2560, 1440 },
            { 2.0, 8191, 1.75f, 2240, 1260 },
            { 1.75, 8192, 1.75f, 2240, 1260 },
            // 1.5x needs 6144, which holds -- and is still drawn at 1.25x.
            { 1.5, 6144, 1.25f, 1600, 900 },
            { 1.5, 6143, 1.25f, 1600, 900 },
            { 1.75, 6144, 1.25f, 1600, 900 },
            // 1.25x needs 5120.
            { 1.25, 5120, 1.25f, 1600, 900 },
            { 1.25, 5119, 1.00f, 1280, 720 },
            // 1x needs 4096, the title's own widest surface; nothing above it holds.
            { 1.0, 4096, 1.00f, 1280, 720 },
            { 1.75, 4096, 1.00f, 1280, 720 },
            { 2.0, 4096, 1.00f, 1280, 720 },
            { 3.0, 4096, 1.00f, 1280, 720 },
            // The 3328-pixel surface: below 4096 the multiplier cannot help, so
            // 1x is the floor and the app is told so rather than shown the ask.
            { 1.75, 3328, 1.00f, 1280, 720 },
            { 1.25, 3328, 1.00f, 1280, 720 },
            { 1.0, 3328, 1.00f, 1280, 720 },
            // Below 1 no step-down happens: the request is already under the
            // title's own surfaces, so a small device still gets what it asked.
            { 0.5, 3328, 0.75f, 960, 540 },
            { 0.75, 1024, 0.75f, 960, 540 },
        };
        for (const Case& c : cases)
        {
            const Selection s = vk::scale::Select(c.asked, c.limit);
            const std::string name = "limit " + std::to_string(c.limit) + " for " +
                                     std::to_string(c.asked) + "x";
            Check(s.applied == c.applied, name + ": applied " + std::to_string(c.applied) + ", got " +
                                              std::to_string(s.applied));
            Check(s.width == c.width && s.height == c.height, name + ": frame " + Frame(s));
            Check(s.supported == (s.applied == s.requested), name + ": supported means applied == requested");
        }

        // Every step of the 1.75x walk down, one limit below each boundary: the
        // applied scale is the highest quarter step whose 4096-pixel surface fits.
        const struct { uint32_t limit; float applied; } walk[] = {
            { 7167, 1.25f }, { 6143, 1.25f }, { 5119, 1.00f }, { 4095, 1.00f },
        };
        for (const auto& step : walk)
        {
            const Selection s = vk::scale::Select(1.75, step.limit);
            Check(s.applied == step.applied,
                  "1.75x at " + std::to_string(step.limit) + ": " + std::to_string(step.applied) +
                      ", got " + std::to_string(s.applied));
            Check(!s.supported, "1.75x at " + std::to_string(step.limit) + ": reported as stepped down");
            Check(s.requested == 1.75f, "1.75x at " + std::to_string(step.limit) + ": the request is kept");
        }
    }

    // A device where 2x works must never have 1.75x rejected: the requirement is
    // 4096 pixels a step, so 2x's 8192 is strictly more than 1.75x's 7168. This
    // is the evidence behind "a 1.75x-only failure is not this check".
    void Monotonic()
    {
        uint32_t twoXDevices = 0;
        for (uint32_t limit = 1024; limit <= 16384; limit++)
        {
            const Selection oneSeventyFive = vk::scale::Select(1.75, limit);
            const Selection two = vk::scale::Select(2.0, limit);
            if (two.supported)
            {
                twoXDevices++;
                Check(oneSeventyFive.supported, "a device holding 2x at " + std::to_string(limit) + " holds 1.75x");
            }
            Check(oneSeventyFive.applied <= two.applied, "a lower request is never stepped down further");
        }
        Check(twoXDevices > 0, "the loop covered devices where 2x works");

        // Raising the device's limit never lowers the applied scale.
        float previous = 0.5f;
        for (uint32_t limit = 1024; limit <= 16384; limit++)
        {
            const float applied = vk::scale::Select(3.0, limit).applied;
            Check(applied >= previous, "the applied scale does not fall as the limit rises");
            previous = applied;
        }
    }

    // The request as the engine reads it: clamped to 0.5..3 and rounded to a
    // quarter, so a value that is not on the app's list still lands on a step.
    void Rounding()
    {
        const struct { double asked; float requested; } cases[] = {
            { 0.10, 0.50f }, { 0.49, 0.50f }, { 0.60, 0.50f },
            { 0.74, 0.75f }, { 0.87, 0.75f }, { 0.88, 1.00f },
            { 1.60, 1.50f }, { 1.62, 1.50f }, { 1.63, 1.75f }, { 1.70, 1.75f },
            { 1.74, 1.75f }, { 1.76, 1.75f }, { 1.90, 2.00f },
            { 2.99, 3.00f }, { 3.40, 3.00f }, { 9.00, 3.00f },
        };
        for (const auto& c : cases)
        {
            const float got = vk::scale::Requested(c.asked);
            Check(got == c.requested, "asked " + std::to_string(c.asked) + " reads " +
                                          std::to_string(c.requested) + ", got " + std::to_string(got));
        }
    }

    // Whatever the device, the choice is a valid allocation: a quarter step in
    // range, a whole frame, and above 1 the title's 4096-pixel surface fits.
    void Invariants()
    {
        const double asks[] = { 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 3.0 };
        const uint32_t limits[] = { 1, 512, 1024, 2048, 3328, 4096, 4097, 5119, 5120,
                                    6143, 6144, 7167, 7168, 8191, 8192, 12287, 12288,
                                    16384, 32768, 0xFFFFFFFFu };
        for (double asked : asks)
        {
            for (uint32_t limit : limits)
            {
                const Selection s = vk::scale::Select(asked, limit);
                const std::string name = std::to_string(asked) + "x at limit " + std::to_string(limit);
                Check(s.applied >= 0.5f && s.applied <= 3.0f, name + ": the applied scale is in range");
                Check(std::abs(s.applied * 4.0f - float(std::lround(s.applied * 4.0f))) < 0.0001f,
                      name + ": the applied scale is a quarter step");
                Check(s.applied <= s.requested || std::abs(s.applied - s.requested - 0.25f) < 0.0001f,
                      name + ": only a half step's correction draws above the request");
                Check(s.width > 0 && s.height > 0, name + ": the frame has a size");
                Check(s.width % 4 == 0 && s.height % 4 == 0, name + ": the frame is a whole number of 4-texel blocks");
                Check(s.width <= 3840 && s.height <= 2160, name + ": no frame larger than 3x asks for");
                Check(s.width <= limit || s.applied <= 1.0f,
                      name + ": a raised scale fits the device's images");
                Check(s.applied <= 1.0f || 4096.0 * double(s.applied) <= double(limit),
                      name + ": above 1 the title's surface fits");
                // The frame is the title's, times the applied scale, rounded.
                Check(s.width == uint32_t(std::lround(1280.0 * double(s.applied))) &&
                          s.height == uint32_t(std::lround(720.0 * double(s.applied))),
                      name + ": the frame is the title's times the applied scale");
                Check(s.supported == (s.applied == s.requested), name + ": support is applied == requested");
            }
        }

        // A device that reports no image limit at all still yields a drawable
        // frame rather than a zero, a loop or an allocation the engine cannot make.
        const Selection none = vk::scale::Select(1.75, 0);
        Check(none.applied == 1.0f, "a zero image limit still draws 1x");
        Check(none.width == 1280 && none.height == 720, "and its frame is the title's");
        Check(!none.supported && none.requested == 1.75f, "and the player's request is kept, reported as unsupported");
    }

    // E1 and E2: the switch that draws the half steps as asked, and the reason
    // every step-down carries. With the switch off, 0.5x and 1.5x are drawn
    // exactly as requested (the measurement the black match view needs), and a
    // scale the device's images cannot hold still steps down with its cause.
    void HalfStepSwitch()
    {
        for (double asked : { 0.5, 1.5 })
        {
            const Selection asAsked = vk::scale::Select(asked, 16384, false);
            Check(asAsked.applied == float(asked), "with the switch off the request is drawn");
            Check(asAsked.halfStep == false, "and it is not reported as a half-step correction");
            Check(asAsked.supported, "so the app is told it was applied");
            Check(asAsked.reason == vk::scale::Reason::kNone, "and no reason is reported");
            Check(asAsked.width == uint32_t(std::lround(1280.0 * asked)), "with the frame the request asks for");
        }
        // Every other offered scale is unchanged by the switch.
        for (double asked : { 0.75, 1.0, 1.25, 1.75, 2.0, 3.0 })
        {
            const Selection on = vk::scale::Select(asked, 16384, true);
            const Selection off = vk::scale::Select(asked, 16384, false);
            Check(on.applied == off.applied, "a non-half scale does not depend on the switch");
            Check(on.reason == vk::scale::Reason::kNone, "and has no reason");
        }
        // The reason is the cause, not a summary: a half step says half_step,
        // the device's image limit says image_limit, and nothing else says any.
        Check(vk::scale::Select(0.5, 16384).reason == vk::scale::Reason::kHalfStep,
              "0.5x reports half_step");
        Check(vk::scale::Select(2.0, 3328).reason == vk::scale::Reason::kImageLimit,
              "a device-stepped request reports image_limit");
        Check(std::string(vk::scale::Describe(vk::scale::Reason::kHalfStep)) == "half_step",
              "the half_step name is the one the app reads");
        Check(std::string(vk::scale::Describe(vk::scale::Reason::kImageLimit)) == "image_limit",
              "the image_limit name is the one the app reads");
    }

    // The requested and the applied scale stay different things: the request is
    // what the app hands over and keeps, the applied is what it must show.
    void Distinct()
    {
        const Selection s = vk::scale::Select(1.75, 3328);
        Check(s.requested == 1.75f, "a stepped-down request keeps 1.75x as the preference");
        Check(s.applied == 1.0f, "and reports 1x as what is drawn");
        Check(Percent(s.requested) != Percent(s.applied), "the two are distinct to the app");
        Check(Percent(s.applied) == 100, "the app is handed 100%, not 175%");
    }
}

int main()
{
    Offered();
    Limits();
    Monotonic();
    Rounding();
    Invariants();
    Distinct();
    HalfStepSwitch();
    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
