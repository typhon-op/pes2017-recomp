#pragma once
// Where a finished frame lands on the screen.
//
// The renderer always produces the title's own picture -- 1280x720, or that
// many times wider with PES17_SCALE -- and the presenter blits it into the
// swapchain image. This is the arithmetic of that blit's destination: the
// whole of the window, or the largest rectangle of the frame's shape that fits
// in it, centred.
//
// Three policies, from Settings > Display > Screen scaling (PES17_SCALING):
//
//  - Preserve (the default, and what the presenter has always done): the frame
//    keeps its proportions. It is as large as fits in the window, centred, and
//    the rest is black -- bars at the sides of a phone's tall picture, above
//    and below the 16:9 picture of a 4:3 tablet. A screen *wider* than 16:9 is
//    filled instead by widening the title's cameras (PES17_ASPECT, main.cpp's
//    Widen), so the frame that arrives is already the screen's shape and there
//    is nothing left to bar; that is why the wider frame is computed here too.
//  - Fit: the same letterbox with no camera widening at all -- the console's own
//    16:9 picture, bars at the sides of a tall screen. That is the picture an
//    install had when the old "Widescreen (fill the screen)" switch was off,
//    and it is a policy of its own so the choice survives in the app.
//  - Stretch: the whole window, whatever its shape. A tablet's 4:3 or 16:10
//    panel has no black bars and the picture is stretched to it.
//
// Nothing here changes the renderer's resolution or its frame: only the four
// numbers of the blit. The touch pad does not move with it either -- it is laid
// out in window space (android/.../TouchOverlayView.kt), never in the frame's,
// so every control stays under the same thumb under both policies.
//
// Header-only and free of Vulkan, so the rule can be checked on the host
// (tests/frame_geometry_test.cpp) without a device or a driver.
#include <algorithm>
#include <cstdint>
#include <cstring>

namespace vk::geometry
{
    enum class Scaling
    {
        Preserve,
        Fit,
        Stretch,
    };

    struct Rect
    {
        int32_t x = 0, y = 0;
        uint32_t width = 0, height = 0;
    };

    // The width a 16:9 frame was widened to for a screen of `cameraAspect`,
    // when the title's cameras were (PES17_ASPECT, main.cpp's Widen). Outside
    // the range Widen acts on -- 16:9 itself, a 4:3 tablet, or nonsense -- the
    // frame is what the renderer made and this is its own width.
    inline uint32_t WidenedWidth(uint32_t frameWidth, uint32_t frameHeight, double cameraAspect)
    {
        if (!(cameraAspect > 16.0 / 9.0 + 0.01) || cameraAspect > 3.0 || !frameHeight)
            return frameWidth;
        return std::max(uint32_t(frameHeight * cameraAspect + 0.5), 1u);
    }

    // The rectangle of a `surfaceWidth` x `surfaceHeight` window that a
    // `frameWidth` x `frameHeight` frame is drawn in.
    inline Rect Destination(uint32_t surfaceWidth, uint32_t surfaceHeight,
                            uint32_t frameWidth, uint32_t frameHeight,
                            Scaling scaling, double cameraAspect = 0.0)
    {
        Rect rect;
        rect.width = std::max(surfaceWidth, 1u);
        rect.height = std::max(surfaceHeight, 1u);
        // Stretch: the window, and that is the whole of it. The frame's own
        // width is not even looked at -- a stretched picture is the window's
        // shape by definition.
        if (scaling == Scaling::Stretch) return rect;

        // Only Preserve widens: Fit asks for the 16:9 picture however wide the
        // screen is, and a caller that hands it an aspect must not be able to
        // stretch it twice.
        if (scaling == Scaling::Preserve)
            frameWidth = WidenedWidth(frameWidth, frameHeight, cameraAspect);
        // A frame with no area (nothing has been drawn yet) has no proportions
        // to keep: the window is as good an answer as any, and it cannot divide
        // by zero.
        if (!frameWidth || !frameHeight) return rect;

        // As large as fits at the frame's proportions, the smaller of the two
        // scales, in integers so the comparison is exact.
        const uint64_t byWidth = uint64_t(rect.width) * frameHeight;
        const uint64_t byHeight = uint64_t(rect.height) * frameWidth;
        if (byWidth > byHeight) rect.width = uint32_t(byHeight / frameHeight);   // window wider than the frame
        else rect.height = uint32_t(byWidth / frameWidth);                       // window taller than the frame
        rect.width = std::max(rect.width, 1u);
        rect.height = std::max(rect.height, 1u);
        rect.x = int32_t((int64_t(surfaceWidth) - int64_t(rect.width)) / 2);
        rect.y = int32_t((int64_t(surfaceHeight) - int64_t(rect.height)) / 2);
        return rect;
    }

    // Whether a rectangle covers the window it is drawn in -- no bars to clear.
    inline bool Covers(const Rect& rect, uint32_t surfaceWidth, uint32_t surfaceHeight)
    {
        return rect.x <= 0 && rect.y <= 0 &&
               uint64_t(rect.x) + rect.width >= uint64_t(surfaceWidth) &&
               uint64_t(rect.y) + rect.height >= uint64_t(surfaceHeight);
    }

    // PES17_SCALING: "stretch" fills the screen, "fit" keeps the console's
    // 16:9 picture; unset, empty, "preserve" or anything this build does not
    // know is Preserve, which widens the cameras instead of barring a wide
    // screen.
    inline Scaling FromSwitch(const char* value)
    {
        if (!value) return Scaling::Preserve;
        if (std::strcmp(value, "stretch") == 0) return Scaling::Stretch;
        if (std::strcmp(value, "fit") == 0) return Scaling::Fit;
        return Scaling::Preserve;
    }
}
