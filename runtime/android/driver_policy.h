#pragma once
// Whether a loaded custom driver may be used, and when it must be dropped for
// the phone's own.
//
// A custom driver (Turnip on Adreno, PanVK on Mali) is chosen by the player.
// After it loads, the runtime checks only what it can actually require:
//
//   * the GPU is the vendor the selected package is for;
//   * if the package declares device ids, the GPU's device id is one of them;
//   * the implementation enumerates hardware, not a software rasteriser;
//   * it can present to the activity's window (a swapchain surface), which is
//     how every frame reaches the screen;
//   * its images are at least the title's 1280-pixel frame width.
//
// Everything else is left to the renderer's own initialisation. In particular
// this file must NOT require dynamic rendering, extended dynamic state, a
// particular Vulkan version, or a compressed-texture format: the renderer has a
// classic VkRenderPass path for Vulkan 1.1 drivers, and BC textures decode in
// software (texture_cache.cpp) on a GPU that cannot sample them. Rejecting a
// driver for one of those would refuse a driver PES can render with.
//
// If the driver fails here, or any later initialisation step fails
// (vkCreateDevice, swapchain, command pool, pipeline layouts), the caller
// destroys everything it made, rebinds the system libvulkan.so and tries again.
// The player's stored selection is not changed: the failure is reported, and
// the next start tries their package again.
//
// Pure, so the rules are checked without a GPU (tests/driver_policy_test.cpp).
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <cstring>

namespace android::driver::policy
{
    /**
     * The GPU families the runtime knows. Activation is a separate decision from
     * recognition: only Adreno has a loader path this project has verified, so
     * the runtime refuses a custom driver for every other family even if a
     * preference (or an older build) selected one.
     */
    enum class Family
    {
        kUnknown,
        kAdreno,
        kMali,
        kPowerVR,
        kXclipse,
    };

    /** The family named by PES17_DRIVER_ACTIVATION, or kUnknown. */
    inline Family FamilyOf(const char* name)
    {
        if (!name) return Family::kUnknown;
        if (std::strcmp(name, "adreno") == 0) return Family::kAdreno;
        if (std::strcmp(name, "mali") == 0) return Family::kMali;
        if (std::strcmp(name, "powervr") == 0) return Family::kPowerVR;
        if (std::strcmp(name, "xclipse") == 0) return Family::kXclipse;
        return Family::kUnknown;
    }

    /** Whether this family may activate an imported driver (P4-T01/T02). */
    inline bool AllowsCustomActivation(Family family) { return family == Family::kAdreno; }

    enum class Check
    {
        kNone,              // it came up and the renderer can use it
        kInstance,          // vkCreateInstance
        kSurface,           // the Android surface could not be made
        kDevice,            // no physical device could be enumerated
        kIdentification,    // the wrong GPU, a software device, or one the package excludes
        kRequiredFunction,  // the renderer's required functionality is missing
    };

    /** What the driver answered, plus what the selected package declared. */
    struct Capabilities
    {
        /** The vendor the app selected the package for (0: no expectation). */
        uint32_t expectedVendor = 0;
        uint32_t vendorID = 0;
        /** Device ids the package declares (nullptr/0: it declares none). */
        const uint32_t* expectedDevices = nullptr;
        size_t expectedDeviceCount = 0;
        uint32_t deviceID = 0;
        const char* deviceName = nullptr;
        /** VK_KHR_swapchain: the presenter cannot show a frame without it. */
        bool hasSwapchain = false;
        /** VkPhysicalDeviceLimits::maxImageDimension2D. */
        uint32_t maxImageDimension2D = 0;
        /** The title's frame width; 1280 for PES 2017. */
        uint32_t requiredImageDimension = 1280;
    };

    inline bool IsSoftwareName(const char* name)
    {
        if (!name) return true;
        return std::strstr(name, "SwiftShader") != nullptr ||
               std::strstr(name, "llvmpipe") != nullptr ||
               std::strstr(name, "softpipe") != nullptr;
    }

    inline Check Verify(const Capabilities& caps)
    {
        if (caps.expectedVendor && caps.vendorID != caps.expectedVendor) return Check::kIdentification;
        if (caps.expectedDeviceCount)
        {
            bool listed = false;
            for (size_t i = 0; i < caps.expectedDeviceCount; i++)
                if (caps.expectedDevices[i] == caps.deviceID) { listed = true; break; }
            if (!listed) return Check::kIdentification;
        }
        if (!caps.deviceName || !caps.deviceName[0] || IsSoftwareName(caps.deviceName))
            return Check::kIdentification;
        // The one extension no frame can be shown without.
        if (!caps.hasSwapchain) return Check::kRequiredFunction;
        // The title renders a 1280-wide frame; a device that cannot hold one is
        // not something the renderer can use, whatever else it offers.
        if (caps.maxImageDimension2D < caps.requiredImageDimension) return Check::kRequiredFunction;
        return Check::kNone;
    }

    inline bool Failed(Check check) { return check != Check::kNone; }

    /** Whether this failure means the system driver should be opened instead. */
    inline bool ShouldFallBack(bool usingCustom, Check check)
    {
        return usingCustom && Failed(check);
    }

    /**
     * A comma/space/semicolon-separated list of hex device ids, as the app
     * passes the selected package's declaration (PES17_DRIVER_EXPECT_DEVICE).
     * Returns how many fit; malformed entries are skipped rather than read as
     * zero, which would accidentally match an unset device id.
     */
    inline size_t ParseDeviceIds(const char* text, uint32_t* out, size_t capacity)
    {
        if (!text || !text[0] || !out || !capacity) return 0;
        size_t count = 0;
        const char* cursor = text;
        while (*cursor && count < capacity)
        {
            while (*cursor == ',' || *cursor == ';' || *cursor == ' ') ++cursor;
            if (!*cursor) break;
            char* end = nullptr;
            const unsigned long value = std::strtoul(cursor, &end, 16);
            if (end == cursor)
            {
                ++cursor;
                continue;
            }
            out[count++] = uint32_t(value);
            cursor = end;
        }
        return count;
    }

    /** The sentence the log and the app's status line carry. */
    inline const char* Describe(Check check)
    {
        switch (check)
        {
        case Check::kInstance:         return "the Vulkan instance could not be created";
        case Check::kSurface:          return "no surface could be made for the window";
        case Check::kDevice:           return "no GPU could be enumerated";
        case Check::kIdentification:   return "the GPU it enumerated is not the one the package is for";
        case Check::kRequiredFunction: return "the renderer's required Vulkan functionality is missing";
        case Check::kNone:
        default:                       return "the driver came up";
        }
    }
}
