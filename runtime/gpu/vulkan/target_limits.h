#pragma once

#include <cstdint>

// Whether a render target of this host size can be made at all.
//
// T-F1: renderer_targets.cpp used to create the image and return a bare
// "render target allocation" when the driver refused it. The refusal is the
// same either way, but the reason was not named, and maxFramebufferWidth/Height
// were never read. This is the check, as a pure predicate a host test can cover:
// an extent larger than maxImageDimension2D, or than either framebuffer limit,
// is refused before vkCreateImage with the limit that stopped it.
namespace vk::targets
{
    struct Limit
    {
        uint32_t image = 0;              // maxImageDimension2D
        uint32_t framebufferWidth = 0;   // maxFramebufferWidth
        uint32_t framebufferHeight = 0;  // maxFramebufferHeight
        // A zero means "not known", and is not treated as a limit: a start-up
        // that never read the property must not refuse every target.
    };

    inline bool Fits(uint32_t width, uint32_t height, const Limit& limit)
    {
        if (limit.image && (width > limit.image || height > limit.image)) return false;
        if (limit.framebufferWidth && width > limit.framebufferWidth) return false;
        if (limit.framebufferHeight && height > limit.framebufferHeight) return false;
        return true;
    }

    // The property that refused it, for the one log line.
    inline const char* Reason(uint32_t width, uint32_t height, const Limit& limit)
    {
        if (limit.image && (width > limit.image || height > limit.image))
            return "maxImageDimension2D";
        if (limit.framebufferWidth && width > limit.framebufferWidth)
            return "maxFramebufferWidth";
        if (limit.framebufferHeight && height > limit.framebufferHeight)
            return "maxFramebufferHeight";
        return "none";
    }
}
