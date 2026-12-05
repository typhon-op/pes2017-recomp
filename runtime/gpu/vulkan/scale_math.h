#pragma once
// The title's pixels as the images', in one place.
//
// Every rectangle, size and offset the renderer hands Vulkan comes from a guest
// value in the title's pixels times two factors: State::scale (PES17_SCALE, a
// quarter step from 0.5 to 3) and the surface's own scale (the scene scale for
// full-frame surfaces, 1 for everything else). That product is rounded to the
// nearest pixel because either factor can be a fraction of one, and it is done
// here rather than at each call site so a size and an offset that name the same
// guest coordinate cannot round differently, and so tests/scale_math_test.cpp
// drives the production arithmetic at every offered scale instead of a copy of
// it.
//
// Nothing here includes Vulkan, and nothing here reads State: the scale and the
// surface's scale are arguments. renderer_state.h's HostCoord/HostOf call these,
// which is what keeps this the engine's arithmetic rather than a second opinion
// about it.
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace vk::scale
{
    // A rectangle in the title's pixels: the unit a resolve, a blit and a
    // scissor are described in before either factor is applied.
    struct Span
    {
        int32_t x = 0;
        int32_t y = 0;
        int32_t width = 0;
        int32_t height = 0;
    };

    // The same rectangle in an image's pixels, as a pair of corners. Vulkan's
    // blits and copies are given corners, not an origin and an extent, and its
    // rule is that the far corner is strictly past the near one inside the
    // image. Rounding each corner on its own is what keeps a rectangle's edges
    // where the guest put them; clamping the far corner to the near one is what
    // keeps a rectangle that overhangs a surface (a resolve of the title's
    // rectangle into a smaller pitch, which happens) from turning into an
    // inverted or out-of-bounds region -- a blit Vulkan calls invalid, whose
    // result a driver is free to leave black.
    struct Span2D
    {
        int32_t x0 = 0;
        int32_t y0 = 0;
        int32_t x1 = 0;
        int32_t y1 = 0;
    };

    // A guest coordinate in an image's pixels, rounded. Negative guest
    // coordinates stay negative: the title's scissors and clears are described
    // from registers that can sit outside a surface, and the code that hands
    // them to Vulkan is what decides where the edge is.
    inline int32_t HostCoord(int32_t guest, float surfaceScale, float scale)
    {
        return int32_t(std::lround(double(guest) * double(surfaceScale) * double(scale)));
    }

    // A guest size in an image's pixels. One pixel at least: an image of no
    // width is not an image, and a surface the title draws at 16 pixels wide is
    // still one the scene scale can round below a pixel.
    inline uint32_t HostSize(uint32_t guest, float surfaceScale, float scale)
    {
        return std::max(1u, uint32_t(HostCoord(int32_t(guest), surfaceScale, scale)));
    }

    // The corners of a guest rectangle, clamped inside an image of `limitW` x
    // `limitH` pixels. Both corners are rounded from the guest edges, so a
    // rectangle is exactly as wide as its two edges say; a rectangle that ends
    // up with no width because the scale rounded both edges onto the same pixel
    // keeps one pixel, and one that starts past the image's end collapses to an
    // empty region at the edge rather than an inverted one.
    inline Span2D HostSpan(const Span& span, float surfaceScale, float scale,
                           uint32_t limitW = 0, uint32_t limitH = 0)
    {
        Span2D host;
        host.x0 = std::max(HostCoord(span.x, surfaceScale, scale), 0);
        host.y0 = std::max(HostCoord(span.y, surfaceScale, scale), 0);
        host.x1 = std::max(HostCoord(span.x + std::max(span.width, 0), surfaceScale, scale), 0);
        host.y1 = std::max(HostCoord(span.y + std::max(span.height, 0), surfaceScale, scale), 0);
        if (span.width > 0) host.x1 = std::max(host.x1, host.x0 + 1);
        if (span.height > 0) host.y1 = std::max(host.y1, host.y0 + 1);
        if (limitW)
        {
            host.x0 = std::min(host.x0, int32_t(limitW));
            host.x1 = std::min(host.x1, int32_t(limitW));
            if (host.x1 < host.x0) host.x1 = host.x0;
        }
        if (limitH)
        {
            host.y0 = std::min(host.y0, int32_t(limitH));
            host.y1 = std::min(host.y1, int32_t(limitH));
            if (host.y1 < host.y0) host.y1 = host.y0;
        }
        return host;
    }

    // The factor a shader multiplies the bound image's size by to get back the
    // size the title gave the texture (shader_translator.cpp's GuestSize). The
    // image is the surface's size times both factors, so the factor that undoes
    // them is one over their product -- pushed as a float, because that is what
    // the translated shader multiplies by.
    inline float FactorToGuest(float scale, float surfaceScale = 1.0f)
    {
        const float product = scale * surfaceScale;
        return product != 0.0f ? 1.0f / product : 1.0f;
    }

    // A texture's level-0 size in the title's pixels, from the image's size in
    // texels and that factor: exactly what the translated shader computes.
    inline float GuestSize(uint32_t hostTexels, float factor) { return float(hostTexels) * factor; }
}
