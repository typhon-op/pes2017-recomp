#pragma once
// How many texture slots the device can really bind (P1, descriptor limits).
//
// The texture set declares one combined image sampler per slot, up to the
// 32 the shader translator can name. Vulkan only guarantees 16 per-stage
// samplers, so an older driver can reject a 32-binding layout at creation and
// leave the app with no renderer at all. The renderer therefore asks the
// device's own limits for the highest count it can carry, and keeps 32
// wherever the driver allows it. No GPU name is involved: two phones with the
// same GPU can report different limits, and the limits are what the driver
// checks.
//
// The rules live here, pure and header-only, so tests/descriptor_limits_test.cpp
// checks them without a GPU or a driver. pipeline.cpp fills [DeviceLimits] from
// VkPhysicalDeviceLimits and uses [Selection::slots] for the set layout;
// texture_cache.cpp sizes its pools from the same number.
#include <cstdint>

#include "gpu/vulkan/bindings.h"

namespace vk::limits
{
    // The most slots the translator can name. Reducing the layout below this
    // does not change the shaders: each declares only the slots it samples,
    // and the layout declares every slot so one layout serves every pipeline.
    constexpr uint32_t kTextureSlotsWanted = bindings::kTextureSlots;

    // What every pipeline already binds outside the texture set, per stage:
    // five dynamic uniform blocks and one dynamic storage buffer. They count
    // toward maxPerStageResources, so the texture slots get what is left.
    constexpr uint32_t kOtherPerStageResources = bindings::kConstantBlocks + 1;

    // The device answers that govern the texture set. All are per-stage or
    // per-set counts of descriptors, not bytes.
    struct DeviceLimits
    {
        uint32_t maxPerStageDescriptorSamplers = 0;
        uint32_t maxPerStageDescriptorSampledImages = 0;
        uint32_t maxDescriptorSetSamplers = 0;
        uint32_t maxDescriptorSetSampledImages = 0;
        uint32_t maxPerStageResources = 0;
    };

    struct Selection
    {
        // How many texture bindings the layout declares. 0 means the device
        // cannot carry the set at all and start-up must fail with the reason.
        uint32_t slots = 0;
        // The limit that produced [slots], for the log and the diagnostic.
        const char* limitedBy = "";
        // What the device reported for that limit (the raw answer).
        uint32_t limit = 0;
    };

    // The smallest of the five answers, capped at the 32 the shaders use.
    inline Selection ChooseTextureSlots(const DeviceLimits& limits)
    {
        Selection best{ kTextureSlotsWanted, "the 32-slot design", kTextureSlotsWanted };
        const auto consider = [&best](uint32_t value, const char* name)
        {
            if (value < best.slots) best = { value, name, value };
        };
        consider(limits.maxPerStageDescriptorSamplers, "maxPerStageDescriptorSamplers");
        consider(limits.maxPerStageDescriptorSampledImages, "maxPerStageDescriptorSampledImages");
        consider(limits.maxDescriptorSetSamplers, "maxDescriptorSetSamplers");
        consider(limits.maxDescriptorSetSampledImages, "maxDescriptorSetSampledImages");
        if (limits.maxPerStageResources <= kOtherPerStageResources)
            best = { 0, "maxPerStageResources", limits.maxPerStageResources };
        else
            consider(limits.maxPerStageResources - kOtherPerStageResources, "maxPerStageResources");
        return best;
    }

    // One past the highest slot a translation samples; 0 for no textures.
    inline uint32_t TextureSlotCount(uint32_t mask)
    {
        uint32_t count = 0;
        for (uint32_t slot = 0; slot < 32; slot++)
            if (mask & (1u << slot)) count = slot + 1;
        return count;
    }

    // Whether every slot the shader binds exists in a layout of `slots`
    // bindings. A shader that fails this cannot be built with that layout.
    inline bool TextureMaskFits(uint32_t mask, uint32_t slots)
    {
        return TextureSlotCount(mask) <= slots;
    }
}
