#pragma once
// Stage 1 pure capability-first GPU classification and compatibility profile helper.
//
// Zero Vulkan/Android dependencies so it can be host-tested independently of a
// GPU driver. Preserves the working Qualcomm Adreno (0x5143) defaults verbatim
// and delegates ARM Mali (0x13B5) BC-to-ASTC decisions to vk::mali::Decide()
// (single source of truth; no duplicate fallback logic). Samsung Xclipse (0x144D)
// and Imagination PowerVR (0x1010) use conservative, capability-driven defaults
// without inventing unverified vendor-specific workarounds.
#include <cctype>
#include <cstdint>
#include <cstdio>
#include <cstring>

#include "descriptor_limits.h"
#include "mali_compat.h"
#include "stage0_diagnostics.h"

namespace vk::caps
{
    enum class GpuVendor : uint8_t
    {
        kUnknown,
        kQualcommAdreno,
        kArmMali,
        kSamsungXclipse,
        kPowerVR,
    };

    constexpr uint32_t kVendorQualcomm = 0x5143u;
    constexpr uint32_t kVendorArmMali  = vk::mali::kArmMaliVendorID; // 0x13B5
    constexpr uint32_t kVendorSamsung  = 0x144Du;
    constexpr uint32_t kVendorPowerVR  = 0x1010u;

    inline const char* VendorName(GpuVendor vendor)
    {
        switch (vendor)
        {
        case GpuVendor::kQualcommAdreno: return "qualcomm-adreno";
        case GpuVendor::kArmMali:        return "arm-mali";
        case GpuVendor::kSamsungXclipse: return "samsung-xclipse";
        case GpuVendor::kPowerVR:        return "powervr";
        default:                         return "unknown";
        }
    }

    inline bool ContainsCaseInsensitive(const char* haystack, const char* needle)
    {
        if (!haystack || !needle || !needle[0]) return false;
        const size_t nlen = std::strlen(needle);
        for (const char* p = haystack; *p; ++p)
        {
            size_t i = 0;
            while (i < nlen && p[i] &&
                   std::tolower(static_cast<unsigned char>(p[i])) ==
                       std::tolower(static_cast<unsigned char>(needle[i])))
            {
                ++i;
            }
            if (i == nlen) return true;
        }
        return false;
    }

    /**
     * Identifies GPU family by PCI/Vulkan vendorID first. Uses device-name
     * matching only as a fallback when vendorID == 0 (never overrides a known
     * vendorID).
     */
    inline GpuVendor IdentifyVendor(uint32_t vendorID, const char* deviceName = nullptr)
    {
        switch (vendorID)
        {
        case kVendorQualcomm: return GpuVendor::kQualcommAdreno;
        case kVendorArmMali:  return GpuVendor::kArmMali;
        case kVendorSamsung:  return GpuVendor::kSamsungXclipse;
        case kVendorPowerVR:  return GpuVendor::kPowerVR;
        default: break;
        }
        if (vendorID == 0 && deviceName)
        {
            if (ContainsCaseInsensitive(deviceName, "adreno")) return GpuVendor::kQualcommAdreno;
            if (ContainsCaseInsensitive(deviceName, "mali") ||
                ContainsCaseInsensitive(deviceName, "immortalis")) return GpuVendor::kArmMali;
            if (ContainsCaseInsensitive(deviceName, "xclipse")) return GpuVendor::kSamsungXclipse;
            if (ContainsCaseInsensitive(deviceName, "powervr") ||
                ContainsCaseInsensitive(deviceName, "img ") ||
                ContainsCaseInsensitive(deviceName, "rogue")) return GpuVendor::kPowerVR;
        }
        return GpuVendor::kUnknown;
    }

    /**
     * Returns whether vkGetPhysicalDevice*2 is legal to invoke for the active
     * instance API version / extension configuration.
     */
    inline bool CanQueryPhysicalDevice2(
        uint32_t instanceApiMajor, uint32_t instanceApiMinor,
        bool hasCoreFn, bool hasGetProps2ExtEnabled, bool hasKhrFn,
        bool instanceInfoKnown = true)
    {
        if (!instanceInfoKnown) return hasCoreFn;
        const bool instance11Plus =
            (instanceApiMajor > 1u) || (instanceApiMajor == 1u && instanceApiMinor >= 1u);
        if (instance11Plus) return hasCoreFn;
        return hasGetProps2ExtEnabled && hasKhrFn;
    }

    struct DeviceCapabilityInput
    {
        uint32_t vendorID = 0;
        const char* deviceName = nullptr;
        uint32_t deviceApiMajor = 1;
        uint32_t deviceApiMinor = 0;
        bool supportsBC = false;
        bool bcAllSampled = false;
        bool supportsASTC4x4 = false;
        bool hasDynamicRendering = false;
        bool hasExtendedDynamicState = false;
        bool hasPipelineLibraries = false;
        DescriptorLimits limits{};
        // Runtime env overrides (matching existing tfix31 flags).
        bool forceLegacyRendering = false;
        bool forceStaticDepthState = false;
        // Non-Adreno only: no per-draw depth/cull state and no pipeline libraries. The PES 2018
        // port, which runs well across GPUs, carries neither extension. PES17_GPU_COMPAT=0 is off.
        bool simplePipelines = false;
        bool allowAdrenoDynamicDepthState = false;
        bool forceBcHardware = false;
        bool adrenoBcModeIsAll = true; // true == default Adreno workaround mode
        bool force32TextureSlots = false;
        vk::mali::Mode maliMode = vk::mali::Mode::kAuto;
    };

    struct GpuProfile
    {
        GpuVendor vendor = GpuVendor::kUnknown;
        bool disableHardwareBC = false;       // Adreno BC1 flicker workaround
        bool hasDynamicRendering = false;
        bool hasExtendedDynamicState = false;
        bool legacyMode = false;
        bool staticStates = false;            // Adreno 740 tile-corruption workaround or legacy
        bool allowPipelineLibraries = false;  // Disabled whenever staticStates is true
        vk::mali::Decision maliCompat{};      // Delegated to vk::mali::Decide (no duplication)
        TextureSlotDecision textureSlots{};
        LayoutCompatibility layoutLimits{};
    };

    /**
     * Pure capability-driven profile builder.
     *
     * Guaranteed invariants:
     * - Qualcomm Adreno (0x5143) with default env flags keeps:
     *     disableHardwareBC = supportsBC (software BC decode),
     *     staticStates = true,
     *     allowPipelineLibraries = false,
     *     maliCompat.active = false (Auto is inactive on non-Mali).
     * - ARM Mali (0x13B5) delegates BC->ASTC selection strictly to vk::mali::Decide().
     * - Samsung Xclipse (0x144D), PowerVR (0x1010), and Unknown GPUs follow
     *   queried capabilities only (no speculative vendor hacks).
     * - Texture slots clamp only when device limits are below kTextureSlots (32).
     */
    inline GpuProfile BuildProfile(const DeviceCapabilityInput& in)
    {
        GpuProfile out{};
        out.vendor = IdentifyVendor(in.vendorID, in.deviceName);
        const bool isAdreno = (out.vendor == GpuVendor::kQualcommAdreno);

        // Preserve Adreno software-BC workaround unless explicitly overridden.
        out.disableHardwareBC =
            isAdreno && in.supportsBC && !in.forceBcHardware && in.adrenoBcModeIsAll;

        out.hasDynamicRendering = in.hasDynamicRendering && !in.forceLegacyRendering;
        out.hasExtendedDynamicState = in.hasExtendedDynamicState && !in.forceLegacyRendering;
        out.legacyMode = !in.hasDynamicRendering || !in.hasExtendedDynamicState ||
                         in.forceLegacyRendering;

        // Preserve Adreno static depth/stencil state default unless explicitly overridden.
        out.staticStates = out.legacyMode || in.forceStaticDepthState ||
                           (!isAdreno && in.simplePipelines) ||
                           (isAdreno && !in.allowAdrenoDynamicDepthState);

        // Graphics Pipeline Libraries require dynamic state (matching pipeline.cpp:504).
        out.allowPipelineLibraries = !out.staticStates && in.hasPipelineLibraries;

        // Single source of truth for BC-to-ASTC fallback: delegate to vk::mali::Decide().
        out.maliCompat = vk::mali::Decide(
            in.maliMode, in.vendorID, in.supportsBC, in.bcAllSampled, in.supportsASTC4x4);

        out.textureSlots = ComputeTextureSlots(in.limits, in.force32TextureSlots);
        out.layoutLimits = CheckFixedLayoutLimits(in.limits);
        return out;
    }

    inline int FormatProfileSummary(char* out, size_t size, const GpuProfile& p)
    {
        const int n = std::snprintf(
            out, size,
            "profile=%s slots=%u(clamped=%s,%s) legacy=%d staticStates=%d gpl=%d "
            "hwBC=%s maliAstc=%s layoutOk=%d",
            VendorName(p.vendor),
            p.textureSlots.activeSlots,
            p.textureSlots.clamped ? "yes" : "no",
            p.textureSlots.reason,
            int(p.legacyMode),
            int(p.staticStates),
            int(p.allowPipelineLibraries),
            p.disableHardwareBC ? "disabled" : "cap-based",
            p.maliCompat.active ? "all" : (p.maliCompat.perFormat ? "per-format" : "off"),
            int(p.layoutLimits.ok));
        return (n > 0 && size_t(n) < size) ? n : 0;
    }
}
