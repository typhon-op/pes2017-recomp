#include <cstdint>
#include <cstdio>
#include <cstring>

#include "gpu/vulkan/gpu_caps.h"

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

    vk::caps::DeviceCapabilityInput BaseInput()
    {
        vk::caps::DeviceCapabilityInput in{};
        in.deviceApiMajor = 1;
        in.deviceApiMinor = 3;
        in.hasDynamicRendering = true;
        in.hasExtendedDynamicState = true;
        in.hasPipelineLibraries = true;
        in.limits.maxPerStageDescriptorSamplers = 128;
        in.limits.maxPerStageDescriptorSampledImages = 128;
        in.limits.maxDescriptorSetSamplers = 512;
        in.limits.maxDescriptorSetSampledImages = 512;
        in.limits.maxPerStageResources = 256;
        in.limits.maxBoundDescriptorSets = 8;
        in.limits.maxDescriptorSetUniformBuffersDynamic = 16;
        in.limits.maxDescriptorSetStorageBuffersDynamic = 16;
        in.limits.maxPushConstantsSize = 256;
        return in;
    }
}

int main()
{
    using namespace vk::caps;

    // Vendor identification: ID first, name fallback only when vendorID == 0.
    {
        Check(IdentifyVendor(kVendorQualcomm, "Mali-G720") == GpuVendor::kQualcommAdreno,
              "vendorID 0x5143 always beats device name");
        Check(IdentifyVendor(kVendorArmMali, "Adreno 830") == GpuVendor::kArmMali,
              "vendorID 0x13B5 always beats device name");
        Check(IdentifyVendor(kVendorSamsung) == GpuVendor::kSamsungXclipse, "0x144D -> Xclipse");
        Check(IdentifyVendor(kVendorPowerVR) == GpuVendor::kPowerVR, "0x1010 -> PowerVR");
        Check(IdentifyVendor(0x9999, "Xclipse 940") == GpuVendor::kUnknown,
              "unknown non-zero vendorID is not overridden by name");
        Check(IdentifyVendor(0, "Adreno (TM) 830") == GpuVendor::kQualcommAdreno, "name fallback Adreno");
        Check(IdentifyVendor(0, "Immortalis-G720") == GpuVendor::kArmMali, "name fallback Immortalis");
        Check(IdentifyVendor(0, "Samsung Xclipse 940") == GpuVendor::kSamsungXclipse, "name fallback Xclipse");
        Check(IdentifyVendor(0, "PowerVR Rogue GE8320") == GpuVendor::kPowerVR, "name fallback PowerVR");
    }

    // Adreno (0x5143) baseline preservation check.
    {
        auto in = BaseInput();
        in.vendorID = kVendorQualcomm;
        in.supportsBC = true;
        in.bcAllSampled = true;
        in.supportsASTC4x4 = true;
        auto p = BuildProfile(in);
        Check(p.vendor == GpuVendor::kQualcommAdreno, "Adreno vendor");
        Check(p.disableHardwareBC, "Adreno keeps software BC decode by default");
        Check(p.staticStates, "Adreno keeps static depth/stencil state by default");
        Check(!p.allowPipelineLibraries, "Adreno keeps GPL off when staticStates is true");
        Check(!p.legacyMode, "Adreno keeps dynamic rendering on 1.3");
        Check(!p.maliCompat.active && !p.maliCompat.perFormat, "mali_compat Auto inactive on Adreno");
        Check(p.textureSlots.activeSlots == 32 && !p.textureSlots.clamped, "Adreno keeps 32 slots");

        // Explicit overrides work as before.
        in.forceBcHardware = true;
        in.allowAdrenoDynamicDepthState = true;
        auto po = BuildProfile(in);
        Check(!po.disableHardwareBC, "PES17_FORCE_BC_HW re-enables hw BC on Adreno");
        Check(!po.staticStates && po.allowPipelineLibraries,
              "PES17_DYNAMIC_DEPTH_STATE enables dynamic state and GPL on Adreno");
    }

    // ARM Mali (0x13B5) delegates strictly to vk::mali::Decide().
    {
        auto in = BaseInput();
        in.vendorID = kVendorArmMali;
        in.supportsBC = false;
        in.bcAllSampled = false;
        in.supportsASTC4x4 = true;
        auto p = BuildProfile(in);
        Check(p.maliCompat.active && !p.maliCompat.perFormat, "Mali without BC uses full ASTC");
        Check(!p.disableHardwareBC, "Mali does not trip Adreno BC workaround");
        Check(!p.staticStates && p.allowPipelineLibraries, "Mali allows dynamic state and GPL when supported");

        in.supportsBC = true;
        in.bcAllSampled = false;
        auto pp = BuildProfile(in);
        Check(!pp.maliCompat.active && pp.maliCompat.perFormat, "Mali with partial BC uses per-format ASTC");

        in.bcAllSampled = true;
        auto pf = BuildProfile(in);
        Check(!pf.maliCompat.active && !pf.maliCompat.perFormat, "Mali with full BC leaves ASTC off");
    }

    // Samsung Xclipse (0x144D): capability-driven, no speculative hacks.
    {
        auto in = BaseInput();
        in.vendorID = kVendorSamsung;
        in.supportsBC = true;
        in.bcAllSampled = true;
        in.supportsASTC4x4 = true;
        in.limits.maxPerStageDescriptorSamplers = 16;
        auto p = BuildProfile(in);
        Check(p.vendor == GpuVendor::kSamsungXclipse, "Xclipse vendor");
        Check(!p.disableHardwareBC, "Xclipse uses capability-based BC");
        Check(!p.staticStates && p.allowPipelineLibraries, "Xclipse uses dynamic state + GPL when supported");
        Check(!p.maliCompat.active, "mali_compat Auto inactive on Xclipse");
        Check(p.textureSlots.activeSlots == 16 && p.textureSlots.clamped, "Xclipse clamps to 16 if reported");
    }

    // PowerVR (0x1010): Vulkan 1.1 legacy fallback + descriptor clamp.
    {
        auto in = BaseInput();
        in.vendorID = kVendorPowerVR;
        in.deviceApiMinor = 1;
        in.hasDynamicRendering = false;
        in.hasExtendedDynamicState = false;
        in.hasPipelineLibraries = false;
        in.limits.maxPerStageDescriptorSamplers = 16;
        auto p = BuildProfile(in);
        Check(p.vendor == GpuVendor::kPowerVR, "PowerVR vendor");
        Check(p.legacyMode && p.staticStates && !p.allowPipelineLibraries, "PowerVR falls back cleanly to legacy");
        Check(p.textureSlots.activeSlots == 16 && p.textureSlots.clamped, "PowerVR clamps to 16 if reported");
    }

    // Properties2 / Features2 legality helper.
    {
        Check(CanQueryPhysicalDevice2(1, 3, true, false, false), "1.3 core ok");
        Check(CanQueryPhysicalDevice2(1, 1, true, false, false), "1.1 core ok");
        Check(!CanQueryPhysicalDevice2(1, 1, false, false, false), "1.1 missing fn rejected");
        Check(CanQueryPhysicalDevice2(1, 0, false, true, true), "1.0 with KHR ext+fn ok");
        Check(!CanQueryPhysicalDevice2(1, 0, true, false, false), "1.0 without KHR ext rejected");
        Check(!CanQueryPhysicalDevice2(1, 0, false, true, false), "1.0 without KHR fn rejected");
        Check(CanQueryPhysicalDevice2(1, 0, true, false, false, false), "unknown instance info falls back to core fn");
    }

    // Summary formatting.
    {
        auto in = BaseInput();
        in.vendorID = kVendorQualcomm;
        in.supportsBC = true;
        auto p = BuildProfile(in);
        char buf[256];
        Check(FormatProfileSummary(buf, sizeof(buf), p) > 0, "summary formatted");
        Check(std::strstr(buf, "qualcomm-adreno") != nullptr, "summary includes vendor");
        Check(std::strstr(buf, "slots=32(clamped=no,ok)") != nullptr, "summary includes slots");
    }

    {
        DeviceCapabilityInput in{};
        in.hasDynamicRendering = in.hasExtendedDynamicState = in.hasPipelineLibraries = true;
        in.simplePipelines = true;
        for (uint32_t id : { 0x13B5u, 0x144Du, 0x1010u, 0x9999u })
        {
            in.vendorID = id;
            const GpuProfile p = BuildProfile(in);
            Check(p.staticStates && !p.allowPipelineLibraries && !p.legacyMode && p.hasDynamicRendering,
                  "compatibility mode: static states, no GPL, dynamic rendering kept");
        }
        in.vendorID = 0x5143;
        in.allowAdrenoDynamicDepthState = true;
        Check(!BuildProfile(in).staticStates, "compatibility mode leaves Adreno alone");
    }

    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
