// The texture-set capacity decision, without a GPU or a driver.
//
// runtime/gpu/vulkan/descriptor_limits.h turns the five VkPhysicalDeviceLimits
// answers that govern the texture set into one slot count. This checks the
// matrix that matters:
//
//  * a device that reports 32 or more keeps the existing 32-slot layout, which
//    is what every Adreno and current Mali driver must still get;
//  * a device that reports 16 gets 16, from whichever of the five limits is
//    the smallest -- including maxPerStageResources minus the six descriptors
//    the constant and arena sets already use;
//  * a device that cannot carry even one texture slot selects 0, so start-up
//    fails with a limit name instead of a Vulkan error;
//  * a shader whose highest slot is beyond the selected count is refused
//    before vkCreateGraphicsPipelines, not after a driver error.
#include "gpu/vulkan/descriptor_limits.h"

#include <cstdio>
#include <cstring>

namespace
{
    int g_failures = 0;

    void Check(const char* what, uint32_t got, uint32_t want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %u, want %u\n", what, got, want);
        ++g_failures;
    }

    void CheckText(const char* what, const char* got, const char* want)
    {
        if (got && want && std::strcmp(got, want) == 0) return;
        std::printf("FAIL %s: got %s, want %s\n", what, got ? got : "(null)", want ? want : "(null)");
        ++g_failures;
    }

    void CheckBool(const char* what, bool got, bool want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %s, want %s\n", what, got ? "yes" : "no", want ? "yes" : "no");
        ++g_failures;
    }
}

int main()
{
    using namespace vk::limits;

    // ---- the five limits that matter --------------------------------------
    // A current Adreno/Mali answer: every limit is at least 32, so the layout
    // is exactly what the app shipped before this change.
    {
        DeviceLimits l{ 32, 32, 128, 128, 64 };
        Selection s = ChooseTextureSlots(l);
        Check("32 kept", s.slots, 32);
        CheckText("32 kept by design", s.limitedBy, "the 32-slot design");
    }
    // More than 32 on every limit does not raise the count: the translator
    // names 32 slots, and a bigger layout would gain nothing.
    {
        DeviceLimits l{ 128, 128, 4096, 4096, 256 };
        Check("no more than 32", ChooseTextureSlots(l).slots, 32);
    }
    // The guaranteed Vulkan minimum: 16 per-stage samplers, everything else
    // generous. This is the older-driver case the change exists for.
    {
        DeviceLimits l{ 16, 128, 128, 128, 64 };
        Selection s = ChooseTextureSlots(l);
        Check("16 samplers", s.slots, 16);
        CheckText("16 samplers reason", s.limitedBy, "maxPerStageDescriptorSamplers");
    }
    // The same 16 can come from the sampled-image count instead.
    {
        DeviceLimits l{ 128, 16, 128, 128, 64 };
        Selection s = ChooseTextureSlots(l);
        Check("16 sampled images", s.slots, 16);
        CheckText("16 sampled images reason", s.limitedBy, "maxPerStageDescriptorSampledImages");
    }
    // ... or from a per-set limit.
    {
        DeviceLimits l{ 32, 32, 16, 128, 64 };
        Selection s = ChooseTextureSlots(l);
        Check("16 set samplers", s.slots, 16);
        CheckText("16 set samplers reason", s.limitedBy, "maxDescriptorSetSamplers");
    }
    {
        DeviceLimits l{ 32, 32, 128, 16, 64 };
        Selection s = ChooseTextureSlots(l);
        Check("16 set images", s.slots, 16);
        CheckText("16 set images reason", s.limitedBy, "maxDescriptorSetSampledImages");
    }
    // maxPerStageResources covers all descriptors: the six the constant and
    // arena sets use are taken off first.
    {
        DeviceLimits l{ 32, 32, 128, 128, 22 };
        Selection s = ChooseTextureSlots(l);
        Check("resources leave 16", s.slots, 16);
        CheckText("resources reason", s.limitedBy, "maxPerStageResources");
    }
    {
        DeviceLimits l{ 32, 32, 128, 128, 20 };
        Check("resources leave 14", ChooseTextureSlots(l).slots, 14);
    }
    // Below the six resources already in use: no texture slot fits, and the
    // answer is a named failure rather than a clamp to zero bindings.
    {
        DeviceLimits l{ 32, 32, 128, 128, 6 };
        Selection s = ChooseTextureSlots(l);
        Check("resources exhausted", s.slots, 0);
        CheckText("resources exhausted reason", s.limitedBy, "maxPerStageResources");
    }
    // A zero answer is a broken or absent limit; start-up must not divide it
    // away.
    {
        DeviceLimits l{ 0, 32, 128, 128, 64 };
        Selection s = ChooseTextureSlots(l);
        Check("zero sampler limit", s.slots, 0);
        CheckText("zero sampler reason", s.limitedBy, "maxPerStageDescriptorSamplers");
    }

    // ---- what a shader needs ---------------------------------------------
    Check("no textures needs nothing", TextureSlotCount(0), 0);
    Check("slot 0 needs one", TextureSlotCount(1u << 0), 1);
    Check("slots 0..15 need sixteen", TextureSlotCount(0xFFFFu), 16);
    Check("slot 15 needs sixteen", TextureSlotCount(1u << 15), 16);
    Check("slot 16 needs seventeen", TextureSlotCount(1u << 16), 17);
    Check("slot 31 needs 32", TextureSlotCount(1u << 31), 32);

    CheckBool("empty mask fits 0", TextureMaskFits(0, 0), true);
    CheckBool("slot 15 fits 16", TextureMaskFits(1u << 15, 16), true);
    CheckBool("slot 16 fails 16", TextureMaskFits(1u << 16, 16), false);
    CheckBool("all slots fit 32", TextureMaskFits(0xFFFFFFFFu, 32), true);
    CheckBool("all slots fail 16", TextureMaskFits(0xFFFFFFFFu, 16), false);
    CheckBool("slot 0 fails 0", TextureMaskFits(1u << 0, 0), false);

    if (g_failures)
    {
        std::printf("%d descriptor-limit check(s) failed\n", g_failures);
        return 1;
    }
    std::printf("descriptor limits: all checks passed\n");
    return 0;
}
