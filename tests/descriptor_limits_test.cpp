#include <cstdint>
#include <cstdio>
#include <cstring>

#include "gpu/vulkan/descriptor_limits.h"

namespace
{
    int g_checks = 0;
    int g_failures = 0;

    void Check(bool ok, const char* msg)
    {
        ++g_checks;
        if (!ok)
        {
            ++g_failures;
            std::fprintf(stderr, "FAIL: %s\n", msg);
        }
    }

    vk::caps::DescriptorLimits HighEndLimits()
    {
        vk::caps::DescriptorLimits l{};
        l.maxPerStageDescriptorSamplers = 128;
        l.maxPerStageDescriptorSampledImages = 128;
        l.maxDescriptorSetSamplers = 512;
        l.maxDescriptorSetSampledImages = 512;
        l.maxPerStageResources = 256;
        l.maxBoundDescriptorSets = 8;
        l.maxDescriptorSetUniformBuffersDynamic = 16;
        l.maxDescriptorSetStorageBuffersDynamic = 16;
        l.maxPushConstantsSize = 256;
        return l;
    }
}

int main()
{
    using namespace vk::caps;

    // High-end GPU (e.g. Snapdragon 8 Elite): exact 32 slots, unclamped.
    {
        auto l = HighEndLimits();
        auto d = ComputeTextureSlots(l);
        Check(d.activeSlots == 32 && !d.clamped && d.sufficient, "high-end keeps 32 slots unclamped");
        Check(!std::strcmp(d.reason, "ok"), "high-end reason ok");
        auto lc = CheckFixedLayoutLimits(l);
        Check(lc.ok && lc.hasBoundSets && lc.hasDynamicUBOs && lc.hasDynamicSSBOs && lc.hasPushConstants,
              "high-end passes fixed layout checks");
    }

    // Exact boundary: 32 samplers and 38 per-stage resources (32 + 6 reserved).
    {
        auto l = HighEndLimits();
        l.maxPerStageDescriptorSamplers = 32;
        l.maxPerStageDescriptorSampledImages = 32;
        l.maxDescriptorSetSamplers = 32;
        l.maxDescriptorSetSampledImages = 32;
        l.maxPerStageResources = 32 + kReservedPerStageResources;
        auto d = ComputeTextureSlots(l);
        Check(d.activeSlots == 32 && !d.clamped && d.sufficient, "exact 32 boundary unclamped");
    }

    // Vulkan minimum spec (16 samplers per stage).
    {
        auto l = HighEndLimits();
        l.maxPerStageDescriptorSamplers = 16;
        auto d = ComputeTextureSlots(l);
        Check(d.activeSlots == 16 && d.clamped && d.sufficient, "clamped to 16 by per-stage samplers");
        Check(!std::strcmp(d.reason, "clamped-by-per-stage-samplers"), "reason per-stage samplers");
    }

    // Bottleneck: maxPerStageDescriptorSampledImages.
    {
        auto l = HighEndLimits();
        l.maxPerStageDescriptorSampledImages = 20;
        auto d = ComputeTextureSlots(l);
        Check(d.activeSlots == 20 && d.clamped && d.sufficient, "clamped to 20 by sampled images");
        Check(!std::strcmp(d.reason, "clamped-by-per-stage-sampled-images"), "reason sampled images");
    }

    // Bottleneck: maxDescriptorSetSamplers and maxDescriptorSetSampledImages.
    {
        auto l = HighEndLimits();
        l.maxDescriptorSetSamplers = 24;
        auto d = ComputeTextureSlots(l);
        Check(d.activeSlots == 24 && d.clamped && d.sufficient, "clamped to 24 by set samplers");
        Check(!std::strcmp(d.reason, "clamped-by-set-samplers"), "reason set samplers");

        l = HighEndLimits();
        l.maxDescriptorSetSampledImages = 18;
        d = ComputeTextureSlots(l);
        Check(d.activeSlots == 18 && d.clamped && d.sufficient, "clamped to 18 by set sampled images");
        Check(!std::strcmp(d.reason, "clamped-by-set-sampled-images"), "reason set sampled images");
    }

    // Bottleneck: maxPerStageResources minus reserved 6 (5 dyn UBOs + 1 dyn SSBO).
    {
        auto l = HighEndLimits();
        l.maxPerStageResources = 22; // 22 - 6 = 16
        auto d = ComputeTextureSlots(l);
        Check(d.activeSlots == 16 && d.clamped && d.sufficient, "clamped to 16 by per-stage resources");
        Check(!std::strcmp(d.reason, "clamped-by-per-stage-resources"), "reason per-stage resources");
    }

    // Zero / underflow edge cases.
    {
        auto l = HighEndLimits();
        l.maxPerStageResources = 4; // less than reserved 6
        auto d = ComputeTextureSlots(l);
        Check(d.activeSlots == 0 && d.clamped && !d.sufficient, "resources < reserved yields insufficient");
        Check(!std::strcmp(d.reason, "insufficient-limits"), "reason insufficient-limits");

        l = HighEndLimits();
        l.maxPerStageDescriptorSamplers = 0;
        d = ComputeTextureSlots(l);
        Check(d.activeSlots == 0 && d.clamped && !d.sufficient, "0 samplers yields insufficient");
    }

    // PES17_FORCE_32_SLOTS escape hatch.
    {
        auto l = HighEndLimits();
        l.maxPerStageDescriptorSamplers = 16;
        auto d = ComputeTextureSlots(l, true);
        Check(d.activeSlots == 32 && !d.clamped && d.sufficient, "force32 overrides clamp");
        Check(!std::strcmp(d.reason, "forced-32-slots"), "reason forced-32-slots");
    }

    // Fixed layout limit checks.
    {
        auto l = HighEndLimits();
        l.maxBoundDescriptorSets = 2;
        auto lc = CheckFixedLayoutLimits(l);
        Check(!lc.ok && !lc.hasBoundSets, "detects insufficient bound sets");

        l = HighEndLimits();
        l.maxDescriptorSetUniformBuffersDynamic = 4;
        lc = CheckFixedLayoutLimits(l);
        Check(!lc.ok && !lc.hasDynamicUBOs, "detects insufficient dynamic UBOs");

        l = HighEndLimits();
        l.maxDescriptorSetStorageBuffersDynamic = 0;
        lc = CheckFixedLayoutLimits(l);
        Check(!lc.ok && !lc.hasDynamicSSBOs, "detects insufficient dynamic SSBOs");

        l = HighEndLimits();
        l.maxPushConstantsSize = 32;
        lc = CheckFixedLayoutLimits(l);
        Check(!lc.ok && !lc.hasPushConstants, "detects insufficient push constants");
    }

    // Texture mask bounds helper.
    {
        Check(!MaskExceedsActiveSlots(0xFFFFFFFFu, 32), "32 active allows all bits");
        Check(!MaskExceedsActiveSlots(0x0000FFFFu, 16), "16 active allows bits 0..15");
        Check(MaskExceedsActiveSlots(0x00010000u, 16), "16 active flags bit 16");
        Check(MaskExceedsActiveSlots(0x00000001u, 0), "0 active flags bit 0");
        Check(!MaskExceedsActiveSlots(0u, 0), "0 active allows empty mask");
    }

    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
