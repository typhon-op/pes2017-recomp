#pragma once

// Where a block-compressed texture is sampled from: the driver, or the CPU.
//
// This is the one rule behind T-G1. It is a pure function so a host test can
// cover it without a Vulkan device:
//
//   reported         the device's textureCompressionBC feature
//   formatSampled    this format's own query (sampled, linear, copy-to)
//   forceCpu         PES17_FORCE_BC_DECOMPRESS / PES17_ADRENO_BC=all
//   adrenoDisableAll the Adreno workaround, re-enabled by that same flag
//
// The competitor APK's policy, reproduced: sample natively wherever the driver
// can, decode only the formats it cannot sample. No format is ever uploaded in
// a form the driver does not sample.
namespace vk::bc
{
    struct Route
    {
        // Whether the device feature may be enabled at all.
        bool sampling = false;
        // Whether this format has to be decoded on the CPU.
        bool software = false;
    };

    inline Route DecideRoute(bool reported, bool formatSampled, bool forceCpu,
                             bool adrenoDisableAll)
    {
        Route route;
        route.sampling = reported && !adrenoDisableAll;
        route.software = forceCpu || !route.sampling || !formatSampled;
        return route;
    }

    // The reference's per-vendor answer, as one line a device log can be read
    // for: "on" means the driver samples BC, "off" means every format is
    // decoded on the CPU.
    inline const char* RouteName(const Route& route) { return route.sampling ? "on" : "off"; }
}
