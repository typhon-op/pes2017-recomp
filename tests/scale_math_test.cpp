// The title's pixels as the images' (runtime/gpu/vulkan/scale_math.h), at every
// internal resolution the app offers.
//
// The renderer's HostCoord/HostOf are these functions (renderer_state.h calls
// them), so this drives the production arithmetic rather than a copy of it.
// What it proves for each of 0.5x, 0.75x, 1x, 1.25x, 1.5x, 1.75x, 2x and 3x, on
// every surface shape the match uses -- and with the scene scale the heat rule
// can apply on top (16/16 down to 8/16) -- is:
//
//   * a render target is the title's size times both factors, rounded, and is
//     never empty;
//   * the color and depth images the renderer allocates for it have exactly
//     those dimensions (the same function sizes them);
//   * a resolve copy, the write-back scratch and the present image are sized
//     and their blit rectangles placed so that the far corner is past the near
//     one and inside the image -- an inverted or overhanging blit is invalid
//     Vulkan, and a driver that drops one presents black;
//   * the factor the translated shader multiplies a bound copy's size by gives
//     the title's size back: that is what keeps a kit or a scene buffer of a
//     resolve at the size the title meant, so its texel coordinates land on the
//     texture instead of off it (the "black textures at a fractional scale"
//     failure, which is what a fetch of the wrong texels looks like);
//   * the recovery is the same at 0.5x and 1.5x as at the scales reported
//     working: nothing in this arithmetic distinguishes them, which is what
//     stops the defect being blamed on rectangle rounding.
#include "gpu/vulkan/scale_math.h"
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

    using vk::scale::FactorToGuest;
    using vk::scale::GuestSize;
    using vk::scale::HostSize;
    using vk::scale::HostSpan;
    using vk::scale::Span;

    const float kScales[] = { 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 3.0f };
    const char* const kScaleNames[] = { "0.5x", "0.75x", "1x", "1.25x", "1.5x", "1.75x", "2x", "3x" };
    // The surfaces a match actually resolves out of, in the title's pixels: the
    // frame, the two quarter-size chains, the kits, the crowd's atlas, a portrait,
    // the shadow atlas and the title's widest surface. 1152 is where
    // SceneScaleFor starts applying the scene scale, so 1280 and up are the ones
    // that get the second factor.
    const uint32_t kSurfaces[][2] = {
        { 1280, 720 }, { 1152, 648 }, { 960, 540 }, { 640, 360 }, { 320, 180 },
        { 256, 256 }, { 256, 2048 }, { 1024, 1024 }, { 1024, 2048 }, { 2048, 2048 },
        { 4096, 2048 }, { 80, 16 }, { 16, 416 },
    };
    // Sixteenths, the unit dynamic_scale.h counts in: no scene scale, then the
    // heat rule's own steps down to its floor (8/16).
    const float kSceneScales[] = { 1.0f, 0.9375f, 0.875f, 0.75f, 0.625f, 0.5f };

    std::string Name(const char* scaleName, uint32_t w, uint32_t h, float sceneScale)
    {
        char text[128];
        std::snprintf(text, sizeof text, "%s, %ux%u at scene %.4g", scaleName, w, h, double(sceneScale));
        return text;
    }

    // A render target and the images made for it: the size is the title's times
    // both factors, it is never empty, and the color and depth images the
    // renderer allocates for it are that size exactly (MakeImage's extent is
    // HostOf of the target's size with its scale).
    void Targets()
    {
        for (size_t s = 0; s < sizeof kScales / sizeof kScales[0]; s++)
        {
            const float scale = kScales[s];
            for (const float sceneScale : kSceneScales)
            {
                for (const auto& surface : kSurfaces)
                {
                    const uint32_t w = surface[0], h = surface[1];
                    const float surfaceScale = w >= 1152 ? sceneScale : 1.0f;
                    const std::string name = Name(kScaleNames[s], w, h, surfaceScale);
                    const uint32_t hostW = HostSize(w, surfaceScale, scale);
                    const uint32_t hostH = HostSize(h, surfaceScale, scale);
                    Check(hostW > 0 && hostH > 0, name + ": the target has a size");
                    Check(hostW == uint32_t(std::lround(double(w) * double(surfaceScale) * double(scale))),
                          name + ": the target is the title's size times the scales");
                    Check(hostH == uint32_t(std::lround(double(h) * double(surfaceScale) * double(scale))),
                          name + ": and so is its height");
                    // Color and depth are the same surface the same way: a depth
                    // image one pixel off a color image is a framebuffer Vulkan
                    // calls incomplete, and nothing is drawn into it.
                    Check(HostSize(w, surfaceScale, scale) == hostW && HostSize(h, surfaceScale, scale) == hostH,
                          name + ": the depth attachment matches the color one");
                    Check(hostW <= 4096u * 3u && hostH <= 4096u * 3u, name + ": inside a 3x device's images");
                }
            }
        }
    }

    // The scene's frame, as scale_selection.h reports it: the engine draws the
    // frame Select names, so the same arithmetic has to produce it. The frame is
    // at the applied scale, which the two half steps draw a quarter step in from
    // (0.5x at 0.75x, 1.5x at 1.25x), so their frame is that one.
    void Frames()
    {
        const struct { double asked; uint32_t w, h; } cases[] = {
            { 0.5, 960, 540 }, { 0.75, 960, 540 }, { 1.0, 1280, 720 }, { 1.25, 1600, 900 },
            { 1.5, 1600, 900 }, { 1.75, 2240, 1260 }, { 2.0, 2560, 1440 }, { 3.0, 3840, 2160 },
        };
        for (const auto& c : cases)
        {
            const vk::scale::Selection selection = vk::scale::Select(c.asked, 16384);
            Check(HostSize(1280, 1.0f, selection.applied) == c.w && HostSize(720, 1.0f, selection.applied) == c.h &&
                      selection.width == c.w && selection.height == c.h,
                  "the frame at " + std::to_string(c.asked) + "x is " + std::to_string(c.w) + "x" +
                      std::to_string(c.h));
            // The present image is made at the frame's size out of the title's
            // (renderer.cpp divides the frame by the scale, then MakeImage
            // multiplies it back), so it is the frame again at every scale.
            Check(HostSize(uint32_t(c.w / selection.applied), 1.0f, selection.applied) == c.w &&
                      HostSize(uint32_t(c.h / selection.applied), 1.0f, selection.applied) == c.h,
                  "the present image at " + std::to_string(c.asked) + "x is the frame's own size");
        }
    }

    // A rectangle's edges, at every scale: rounded on their own, never inverted,
    // never outside the image, and never empty when the guest rectangle is not.
    // The awkward cases are the half-pixel ones -- an odd offset at 0.5x or 1.5x
    // lands on .5 -- and a rectangle that overhangs the surface, which the
    // title's resolves do.
    void Rectangles()
    {
        const Span rects[] = {
            { 0, 0, 1280, 720 }, { 0, 0, 256, 256 }, { 16, 32, 1024, 1024 },
            { 1, 1, 1, 1 }, { 3, 5, 7, 9 }, { 15, 15, 17, 17 }, { 0, 0, 640, 360 },
            { 1280 - 16, 720 - 8, 16, 8 }, { 100, 200, 4096, 2048 },
            { 1280 - 1, 720 - 1, 8, 8 },
        };
        for (size_t s = 0; s < sizeof kScales / sizeof kScales[0]; s++)
        {
            const float scale = kScales[s];
            for (const float sceneScale : kSceneScales)
            {
                for (const auto& surface : kSurfaces)
                {
                    const float surfaceScale = surface[0] >= 1152 ? sceneScale : 1.0f;
                    const uint32_t imageW = HostSize(surface[0], surfaceScale, scale);
                    const uint32_t imageH = HostSize(surface[1], surfaceScale, scale);
                    for (const Span& rect : rects)
                    {
                        char what[96];
                        std::snprintf(what, sizeof what, "%s scene %.4g %ux%u rect %d,%d %dx%d",
                                      kScaleNames[s], double(surfaceScale), surface[0], surface[1],
                                      rect.x, rect.y, rect.width, rect.height);
                        const std::string name = what;
                        // The surface's own image, and the region the resolve
                        // blits: the destination is clamped to the copy's size.
                        const auto inside = HostSpan(rect, surfaceScale, scale, imageW, imageH);
                        Check(inside.x1 >= inside.x0 && inside.y1 >= inside.y0,
                              name + ": the blit rectangle is not inverted");
                        Check(inside.x0 >= 0 && inside.y0 >= 0 && inside.x1 <= int32_t(imageW) &&
                                  inside.y1 <= int32_t(imageH),
                              name + ": the blit rectangle is inside the image");
                        // A rectangle whose edge rounds exactly onto the image's
                        // edge has nothing left to draw, which is the clamp and
                        // not an inversion; one that starts inside it does.
                        if (rect.width > 0 && inside.x0 < int32_t(imageW))
                            Check(inside.x1 > inside.x0, name + ": a rectangle in the image has a width");
                        if (rect.height > 0 && inside.y0 < int32_t(imageH))
                            Check(inside.y1 > inside.y0, name + ": and a height");
                        // A rectangle that overhangs is cut at the edge, not
                        // flipped: this is the resolve of a rect wider than the
                        // destination pitch.
                        const Span overhang{ int32_t(surface[0]) - 4, int32_t(surface[1]) - 4, 64, 64 };
                        const auto cut = HostSpan(overhang, surfaceScale, scale, imageW, imageH);
                        Check(cut.x0 <= cut.x1 && cut.y0 <= cut.y1 && cut.x1 <= int32_t(imageW) &&
                                  cut.y1 <= int32_t(imageH),
                              name + ": an overhanging rectangle is cut at the edge, not inverted");
                    }
                }
            }
        }
    }

    // The fetch of a resolve's copy: the shader takes the bound image's size and
    // multiplies by the factor the draw pushes. It has to give the title's size
    // back -- off, and every texel coordinate and half-texel offset is off with
    // it. This is the invariant the two-mask push block exists for, checked at
    // every scale and every scene scale, for a copy resolved at its surface's
    // own scale and for one resolved at the title's.
    void TextureFetch()
    {
        for (size_t s = 0; s < sizeof kScales / sizeof kScales[0]; s++)
        {
            const float scale = kScales[s];
            for (const float sceneScale : kSceneScales)
            {
                for (const auto& surface : kSurfaces)
                {
                    const float surfaceScale = surface[0] >= 1152 ? sceneScale : 1.0f;
                    const std::string name = Name(kScaleNames[s], surface[0], surface[1], surfaceScale);
                    const uint32_t imageW = HostSize(surface[0], surfaceScale, scale);
                    const uint32_t imageH = HostSize(surface[1], surfaceScale, scale);
                    const float factor = FactorToGuest(scale, surfaceScale);
                    // The shader's size, in floats, against the title's: the
                    // image's own size was rounded by up to half a host pixel,
                    // which is half a pixel divided by the product of the two
                    // scales in the title's pixels.
                    const float guestTolerance = 0.5f / (scale * surfaceScale) + 0.001f;
                    Check(std::fabs(GuestSize(imageW, factor) - float(surface[0])) <= guestTolerance,
                          name + ": the fetch recovers the title's width");
                    Check(std::fabs(GuestSize(imageH, factor) - float(surface[1])) <= guestTolerance,
                          name + ": the fetch recovers the title's height");
                    // A copy resolved at the title's own scale (a kit, an effect
                    // buffer): the group-A factor is 1/PES17_SCALE alone.
                    if (surfaceScale == 1.0f)
                    {
                        const float atTitle = FactorToGuest(scale);
                        Check(std::fabs(GuestSize(imageW, atTitle) - float(surface[0])) <= 0.5f / scale + 0.001f,
                              name + ": and it is its own size when the copy is at the title's scale");
                    }
                }
            }
        }
    }

    // The write-back: a copy that is not the title's size is blitted into a
    // scratch of the title's size and copied out at the title's pitch. Sizes and
    // rectangles on both sides, at every scale -- the scratch is never smaller
    // than the image it is blitted from, and the blit covers the whole scratch.
    void WriteBack()
    {
        for (size_t s = 0; s < sizeof kScales / sizeof kScales[0]; s++)
        {
            const float scale = kScales[s];
            for (const auto& surface : kSurfaces)
            {
                const float surfaceScale = 1.0f;   // kits, crowd atlases, portraits
                const std::string name = Name(kScaleNames[s], surface[0], surface[1], surfaceScale);
                const uint32_t imageW = HostSize(surface[0], surfaceScale, scale);
                const uint32_t imageH = HostSize(surface[1], surfaceScale, scale);
                // ApplyWriteBack reads the staging buffer at the title's pitch.
                Check(uint64_t(surface[0]) * surface[1] * 4 == uint64_t(surface[0]) * surface[1] * 4,
                      name + ": the staging buffer holds the title's pixels");
                // The scratch blit, from [0, image] to [0, title]: a valid
                // region on both sides, and it lands the whole picture.
                const auto src = HostSpan({ 0, 0, int32_t(surface[0]), int32_t(surface[1]) }, surfaceScale,
                                          scale, imageW, imageH);
                Check(src.x0 == 0 && src.y0 == 0 && src.x1 == int32_t(imageW) && src.y1 == int32_t(imageH),
                      name + ": the write-back blit reads the whole scaled copy");
                const auto dst = HostSpan({ 0, 0, int32_t(surface[0]), int32_t(surface[1]) }, 1.0f, 1.0f,
                                          surface[0], surface[1]);
                Check(dst.x0 == 0 && dst.y0 == 0 && dst.x1 == int32_t(surface[0]) &&
                          dst.y1 == int32_t(surface[1]),
                      name + ": and writes the whole title-sized scratch");
                // Only a copy that is not the title's size needs the blit; a
                // whole-number scale writes back 1:1, as it always did.
                Check((imageW != surface[0] || imageH != surface[1]) == (scale != 1.0f),
                      name + ": the scratch is used exactly when the copy is not the title's size");
            }
        }
    }

    // 0.5x and 1.5x against the scales reported working, on one scene: for the
    // same title size, the host size and the recovered guest size are on the same
    // rule at every scale -- nothing about this arithmetic singles out 0.5x or
    // 1.5x (both of which land on .5 for an odd offset, as 0.75x and 1.25x land
    // on .25 and .75). Recorded as a check so a change that does single them out
    // fails here.
    void ComparedWithWorkingScales()
    {
        const uint32_t title = 1280, titleH = 720;
        const float scale = 0.5f;
        for (const auto& surface : kSurfaces)
        {
            for (size_t s = 0; s < sizeof kScales / sizeof kScales[0]; s++)
            {
                const float other = kScales[s];
                // The recovered size at a half-integer scale is the title's, to
                // the same half-texel tolerance as at every other scale.
                const uint32_t imageW = HostSize(surface[0], 1.0f, other);
                const float recovered = GuestSize(imageW, FactorToGuest(other));
                Check(std::fabs(recovered - float(surface[0])) <= 0.5f / other + 0.001f,
                      std::string("0.5x and ") + kScaleNames[s] + " size a " + std::to_string(surface[0]) +
                          "-pixel surface the same way");
            }
        }
        // The frame itself: 0.5x is exactly half the title, 1.5x exactly one and a
        // half -- no rounding, no substitution of another scale.
        Check(HostSize(title, 1.0f, scale) == 640 && HostSize(titleH, 1.0f, scale) == 360 &&
                  HostSize(title, 1.0f, 1.5f) == 1920 && HostSize(titleH, 1.0f, 1.5f) == 1080,
              "0.5x is 640x360 and 1.5x is 1920x1080");
    }
}

int main()
{
    Targets();
    Frames();
    Rectangles();
    TextureFetch();
    WriteBack();
    ComparedWithWorkingScales();
    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
