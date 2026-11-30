// Where the finished frame lands on the screen (runtime/gpu/vulkan/frame_geometry.h):
// the letterbox of a panel that is not 16:9, the wider frame a phone's cameras
// drew for, and Settings > Display > Screen scaling's Stretch to fill, which is
// the whole window at whatever shape it has.
//
// This is the arithmetic of the presenter's blit, so it needs no device, no
// driver and no game image: a window size, a frame size and a policy in, a
// rectangle out. Issue #8 is the case that was wrong -- a tablet's 4:3 panel,
// where "Widescreen (fill the screen)" could do nothing because both the camera
// widening and the letterbox only handled screens *wider* than 16:9, so the
// bars stayed.
#include "gpu/vulkan/frame_geometry.h"

#include <cstdio>

using namespace vk::geometry;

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

static void Expect(const Rect& rect, int32_t x, int32_t y, uint32_t width, uint32_t height, const char* what)
{
    const bool ok = rect.x == x && rect.y == y && rect.width == width && rect.height == height;
    g_checks++;
    if (!ok)
    {
        g_failures++;
        std::printf("FAIL: %s (got %d,%d %ux%u, wanted %d,%d %ux%u)\n",
                    what, rect.x, rect.y, rect.width, rect.height, x, y, width, height);
    }
}

// ---- preserve: the frame keeps its shape -----------------------------------
static void Preserve()
{
    // 16:9 in, 16:9 out: the whole window, no bars.
    Expect(Destination(1920, 1080, 1280, 720, Scaling::Preserve), 0, 0, 1920, 1080,
           "preserve: a 16:9 window is filled exactly");

    // A 4:3 tablet: the picture is as wide as the panel, with bars above and
    // below. This is the case issue #8 reported, and the bars are correct here
    // -- they are what Preserve aspect ratio means.
    Expect(Destination(1024, 768, 1280, 720, Scaling::Preserve), 0, 96, 1024, 576,
           "preserve: a 4:3 tablet is letterboxed above and below");
    Expect(Destination(2048, 1536, 1280, 720, Scaling::Preserve), 0, 192, 2048, 1152,
           "preserve: a large 4:3 tablet is letterboxed above and below");

    // A 16:10 tablet: 80 pixels of bar at each end of a 2560x1600 panel.
    Expect(Destination(2560, 1600, 1280, 720, Scaling::Preserve), 0, 80, 2560, 1440,
           "preserve: a 16:10 tablet is letterboxed above and below");

    // A 20:9 phone with no camera widening: bars at the sides. This is what
    // the setting did before PES17_ASPECT existed, and still does if a run is
    // given an aspect the title refused.
    Expect(Destination(2400, 1080, 1280, 720, Scaling::Preserve), 240, 0, 1920, 1080,
           "preserve: a 20:9 window without widening is pillarboxed");

    // A 20:9 phone as the app really runs it: the cameras were widened to
    // 2.2222, so the frame arriving is 1600x720 at the screen's shape and the
    // picture fills it. The pitch keeps its shape because the widening and the
    // stretch cancel.
    Expect(Destination(2400, 1080, 1280, 720, Scaling::Preserve, 2400.0 / 1080.0), 0, 0, 2400, 1080,
           "preserve: a widened 20:9 phone is filled exactly");
    Expect(Destination(2340, 1080, 1280, 720, Scaling::Preserve, 2340.0 / 1080.0), 0, 0, 2340, 1080,
           "preserve: a widened 19.5:9 phone is filled");

    // Portrait: the title's landscape frame in a tall window keeps its shape
    // and leaves bars above and below, rather than a rotated or cropped image.
    Expect(Destination(1080, 2400, 1280, 720, Scaling::Preserve), 0, 896, 1080, 607,
           "preserve: a portrait window letterboxes the landscape frame");

    // An odd panel size: every side inside the window, and centred to the pixel.
    const Rect odd = Destination(1001, 1000, 1280, 720, Scaling::Preserve);
    Check(odd.x == 0 && odd.y == 218 && odd.width == 1001 && odd.height == 563,
          "preserve: an odd panel size is centred inside the window");
}

// ---- stretch: the whole window, whatever its shape -------------------------
static void Stretch()
{
    // The tablet issue #8 is about: no bars at all, the 16:9 picture stretched
    // to the 4:3 panel.
    Expect(Destination(1024, 768, 1280, 720, Scaling::Stretch), 0, 0, 1024, 768,
           "stretch: a 4:3 tablet is filled");
    Expect(Destination(2560, 1600, 1280, 720, Scaling::Stretch), 0, 0, 2560, 1600,
           "stretch: a 16:10 tablet is filled");
    Expect(Destination(2400, 1080, 1280, 720, Scaling::Stretch), 0, 0, 2400, 1080,
           "stretch: a 20:9 phone is filled");
    Expect(Destination(1080, 1920, 1280, 720, Scaling::Stretch), 0, 0, 1080, 1920,
           "stretch: a portrait window is filled");

    // Stretching does not consult the frame at all: a square frame, a 1x1
    // frame or no frame yet all fill the window.
    Expect(Destination(800, 600, 100, 100, Scaling::Stretch), 0, 0, 800, 600,
           "stretch: a square frame still fills the window");
    Expect(Destination(800, 600, 1, 1, Scaling::Stretch), 0, 0, 800, 600,
           "stretch: a 1x1 frame fills the window");
    Expect(Destination(800, 600, 0, 0, Scaling::Stretch), 0, 0, 800, 600,
           "stretch: nothing drawn yet still fills the window");

    // Widening is Preserve's business: a stretched frame is not also widened,
    // or the picture would be stretched twice and still leave bars on a screen
    // the widening did not reach.
    Expect(Destination(1024, 768, 1280, 720, Scaling::Stretch, 2400.0 / 1080.0), 0, 0, 1024, 768,
           "stretch: the camera aspect does not change the destination");
}

// ---- fit: the console's 16:9 picture, letterboxed --------------------------
static void Fit()
{
    // Keep 16:9 is the picture an install had with the old Widescreen switch
    // off: the frame keeps its own proportions and nothing widens the cameras.
    // A phone therefore gets bars at the sides rather than a wider view.
    Expect(Destination(1920, 1080, 1280, 720, Scaling::Fit), 0, 0, 1920, 1080,
           "fit: a 16:9 window is filled exactly");
    Expect(Destination(2400, 1080, 1280, 720, Scaling::Fit), 240, 0, 1920, 1080,
           "fit: a 20:9 phone is pillarboxed");
    Expect(Destination(1024, 768, 1280, 720, Scaling::Fit), 0, 96, 1024, 576,
           "fit: a 4:3 tablet is letterboxed above and below");
    // A caller that hands it an aspect (the app sends none for Fit) must not be
    // able to widen the picture and leave it stretched as well as barred.
    Expect(Destination(2400, 1080, 1280, 720, Scaling::Fit, 2400.0 / 1080.0), 240, 0, 1920, 1080,
           "fit: an aspect handed in does not widen the picture");
}

// ---- the widened frame -----------------------------------------------------
static void Widening()
{
    Check(WidenedWidth(1280, 720, 0.0) == 1280, "widen: no aspect leaves the frame alone");
    Check(WidenedWidth(1280, 720, 16.0 / 9.0) == 1280, "widen: 16:9 leaves the frame alone");
    Check(WidenedWidth(1280, 720, 16.0 / 9.0 + 0.005) == 1280,
          "widen: an aspect within the epsilon of 16:9 leaves the frame alone");
    Check(WidenedWidth(1280, 720, 4.0 / 3.0) == 1280, "widen: a 4:3 screen does not widen the frame");
    Check(WidenedWidth(1280, 720, 1.6) == 1280, "widen: a 16:10 tablet does not widen the frame");
    Check(WidenedWidth(1280, 720, 2.0) == 1440, "widen: a 2:1 screen widens the frame");
    Check(WidenedWidth(1280, 720, 3.0) == 2160, "widen: the widest screen the title takes is widened");
    Check(WidenedWidth(1280, 720, 3.5) == 1280, "widen: an aspect past 3 is refused, not clamped");
    Check(WidenedWidth(1280, 0, 2.0) == 1280, "widen: a frame with no height is not widened");
}

// ---- what the presenter asks -----------------------------------------------
static void Cases()
{
    // The rectangle has area and sits inside the window for every shape a
    // phone, tablet or odd panel can have -- no negative offsets, no overflow
    // at 4K, no divide by zero on a frame that has not been drawn yet.
    const uint32_t surfaces[][2] = {
        { 1, 1 }, { 16, 9 }, { 320, 240 }, { 1024, 768 }, { 1920, 1080 },
        { 2400, 1080 }, { 2560, 1600 }, { 3840, 2160 }, { 1080, 2400 },
    };
    const uint32_t frames[][2] = { { 0, 0 }, { 1, 1 }, { 1280, 720 }, { 2560, 1440 }, { 3840, 2160 } };
    for (const auto& surface : surfaces)
    {
        for (const auto& frame : frames)
        {
            for (Scaling scaling : { Scaling::Preserve, Scaling::Fit, Scaling::Stretch })
            {
                for (double aspect : { 0.0, 4.0 / 3.0, 16.0 / 9.0, 2.2222, 3.0 })
                {
                    const Rect r = Destination(surface[0], surface[1], frame[0], frame[1], scaling, aspect);
                    const bool inside = r.x >= 0 && r.y >= 0 && r.width > 0 && r.height > 0 &&
                                        uint64_t(r.x) + r.width <= std::max(surface[0], 1u) &&
                                        uint64_t(r.y) + r.height <= std::max(surface[1], 1u);
                    if (!inside)
                    {
                        std::printf("FAIL: %ux%u surface, %ux%u frame, scaling %d aspect %.4f -> %d,%d %ux%u\n",
                                    surface[0], surface[1], frame[0], frame[1], int(scaling), aspect,
                                    r.x, r.y, r.width, r.height);
                        g_failures++;
                        g_checks++;
                    }
                    // Stretch is the whole window, always; Preserve never
                    // leaves a bar on a side it did not have to.
                    if (scaling == Scaling::Stretch)
                        Check(Covers(r, surface[0], surface[1]),
                              "cases: stretch covers the window");
                    // Fit is Preserve's letterbox exactly, whatever aspect the
                    // caller passed: the picture it asks for is the console's.
                    if (scaling == Scaling::Fit)
                    {
                        const Rect p = Destination(surface[0], surface[1], frame[0], frame[1],
                                                   Scaling::Preserve);
                        Check(r.x == p.x && r.y == p.y && r.width == p.width && r.height == p.height,
                              "cases: fit letterboxes as preserve does without an aspect");
                    }
                }
            }
        }
    }
    Check(true, "cases: every shape stays inside its window");

    // Covers: the whole window yes, a letterboxed one no.
    Check(Covers(Destination(1920, 1080, 1280, 720, Scaling::Preserve), 1920, 1080),
          "covers: a filled window needs no bars cleared");
    Check(!Covers(Destination(1024, 768, 1280, 720, Scaling::Preserve), 1024, 768),
          "covers: a letterboxed window clears its bars");
    Check(!Covers(Destination(2400, 1080, 1280, 720, Scaling::Preserve), 2400, 1080),
          "covers: a pillarboxed window clears its bars");
    Check(Covers(Destination(1024, 768, 1280, 720, Scaling::Stretch), 1024, 768),
          "covers: a stretched window needs no bars cleared");

    // The switch, as the app writes it (PES17_SCALING).
    Check(FromSwitch("stretch") == Scaling::Stretch, "switch: stretch is stretch");
    Check(FromSwitch("fit") == Scaling::Fit, "switch: fit is fit");
    Check(FromSwitch("preserve") == Scaling::Preserve, "switch: preserve is preserve");
    Check(FromSwitch(nullptr) == Scaling::Preserve, "switch: unset is preserve, the default");
    Check(FromSwitch("") == Scaling::Preserve, "switch: empty is preserve");
    Check(FromSwitch("STRETCH") == Scaling::Preserve, "switch: an unknown value is preserve");
    Check(FromSwitch("1") == Scaling::Preserve, "switch: a bare flag is not stretch");
}

int main()
{
    Preserve();
    Fit();
    Stretch();
    Widening();
    Cases();
    std::printf("frame-geometry: %d checks, %d failed\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
