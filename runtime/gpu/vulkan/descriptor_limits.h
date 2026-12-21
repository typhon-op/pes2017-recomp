#pragma once
// Stage 1 pure descriptor-limit calculation and layout requirement checks.
//
// Zero Vulkan/Android dependencies so it is host-testable independently of a
// GPU driver. Keeps active texture slots at kTextureSlots (32) whenever every
// queried device limit permits >= 32, preserving the working Adreno/Snapdragon
// baseline identically while clamping safely on drivers that expose fewer
// combined-image-sampler slots (Vulkan guarantees only 16 per stage).
#include <algorithm>
#include <cstdint>

#include "bindings.h"

namespace vk::caps
{
    /** Number of non-texture per-stage resources reserved by Set 0 and Set 2. */
    constexpr uint32_t kReservedPerStageResources =
        vk::bindings::kConstantBlocks + 1u; // 5 dynamic UBOs + 1 dynamic SSBO

    /** Minimum descriptor/layout limits required by the fixed renderer layout. */
    constexpr uint32_t kRequiredBoundSets = 3u;
    constexpr uint32_t kRequiredDynamicUBOs = vk::bindings::kConstantBlocks;
    constexpr uint32_t kRequiredDynamicSSBOs = 1u;
    constexpr uint32_t kRequiredPushConstantBytes =
        vk::bindings::kScaledPushOffset + vk::bindings::kScaledPushBytes; // 52 bytes

    struct DescriptorLimits
    {
        uint32_t maxPerStageDescriptorSamplers = 0;
        uint32_t maxPerStageDescriptorSampledImages = 0;
        uint32_t maxDescriptorSetSamplers = 0;
        uint32_t maxDescriptorSetSampledImages = 0;
        uint32_t maxPerStageResources = 0;
        uint32_t maxBoundDescriptorSets = 0;
        uint32_t maxDescriptorSetUniformBuffersDynamic = 0;
        uint32_t maxDescriptorSetStorageBuffersDynamic = 0;
        uint32_t maxPushConstantsSize = 0;
    };

    struct TextureSlotDecision
    {
        uint32_t activeSlots = vk::bindings::kTextureSlots;
        bool clamped = false;
        bool sufficient = true;
        const char* reason = "ok";
    };

    /**
     * Computes the safe Set 1 texture descriptor binding count from queried
     * Vulkan physical-device limits.
     *
     * Rules:
     * - If `force32` is true (PES17_FORCE_32_SLOTS=1), returns 32 verbatim.
     * - Otherwise takes the minimum of:
     *     kTextureSlots (32),
     *     maxPerStageDescriptorSamplers,
     *     maxPerStageDescriptorSampledImages,
     *     maxDescriptorSetSamplers,
     *     maxDescriptorSetSampledImages,
     *     maxPerStageResources - kReservedPerStageResources (clamped at 0).
     * - Whenever all queried limits allow >= 32, returns {32, false, true, "ok"}.
     * - If any queried limit produces 0 usable slots, marks sufficient = false.
     */
    inline TextureSlotDecision ComputeTextureSlots(const DescriptorLimits& limits,
                                                   bool force32 = false)
    {
        constexpr uint32_t kDesired = vk::bindings::kTextureSlots;
        if (force32)
            return { kDesired, false, true, "forced-32-slots" };

        const uint32_t byResources =
            limits.maxPerStageResources > kReservedPerStageResources
                ? (limits.maxPerStageResources - kReservedPerStageResources)
                : 0u;

        uint32_t active = kDesired;
        const char* reason = "ok";

        auto tighten = [&](uint32_t candidate, const char* why) {
            if (candidate < active)
            {
                active = candidate;
                reason = why;
            }
        };

        tighten(limits.maxPerStageDescriptorSamplers, "clamped-by-per-stage-samplers");
        tighten(limits.maxPerStageDescriptorSampledImages, "clamped-by-per-stage-sampled-images");
        tighten(limits.maxDescriptorSetSamplers, "clamped-by-set-samplers");
        tighten(limits.maxDescriptorSetSampledImages, "clamped-by-set-sampled-images");
        tighten(byResources, "clamped-by-per-stage-resources");

        if (active == 0)
            return { 0u, true, false, "insufficient-limits" };

        return { active, active < kDesired, true, reason };
    }

    struct LayoutCompatibility
    {
        bool ok = true;
        bool hasBoundSets = true;
        bool hasDynamicUBOs = true;
        bool hasDynamicSSBOs = true;
        bool hasPushConstants = true;
    };

    /** Verifies non-texture fixed pipeline layout requirements (Sets 0, 2, push constants). */
    inline LayoutCompatibility CheckFixedLayoutLimits(const DescriptorLimits& limits)
    {
        LayoutCompatibility out{};
        out.hasBoundSets = limits.maxBoundDescriptorSets >= kRequiredBoundSets;
        out.hasDynamicUBOs = limits.maxDescriptorSetUniformBuffersDynamic >= kRequiredDynamicUBOs;
        out.hasDynamicSSBOs = limits.maxDescriptorSetStorageBuffersDynamic >= kRequiredDynamicSSBOs;
        out.hasPushConstants = limits.maxPushConstantsSize >= kRequiredPushConstantBytes;
        out.ok = out.hasBoundSets && out.hasDynamicUBOs && out.hasDynamicSSBOs && out.hasPushConstants;
        return out;
    }

    /** Returns true if a shader texture bitmask references any binding >= activeSlots. */
    inline bool MaskExceedsActiveSlots(uint32_t textureMask, uint32_t activeSlots)
    {
        if (activeSlots >= 32u) return false;
        if (activeSlots == 0u) return textureMask != 0u;
        const uint32_t allowedMask = (uint32_t(1) << activeSlots) - 1u;
        return (textureMask & ~allowedMask) != 0u;
    }
}
