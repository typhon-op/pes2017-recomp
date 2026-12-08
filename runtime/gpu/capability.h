#pragma once
// What this GPU can do, as the capability router reads it (P3-T01).
//
// The router's job is to turn one device's Vulkan answers into the switches a run
// starts with. Those answers arrive as a handful of booleans and numbers -- ASTC,
// BC, a geometry shader, wide lines, clip distances, the memory class -- and it is
// the *meaning* of them that the router needs, not the driver's structures: "ASTC
// is usable" is both the LDR and the HDR extension, "a software renderer" is a
// name, and a phone with no Vulkan answers nothing at all.
//
// So the Vulkan side (runtime/android/gpu_probe.cpp, which is the one place the
// app opens libvulkan to ask) fills [Facts], and the rules here -- [Derive],
// [Software], [Describe] -- turn them into [Capabilities] with no Vulkan header
// and no driver: they are checked on the host by tests/capability_test.cpp, where
// no phone exists.
#include <cstdint>
#include <string>

namespace vk::caps
{
    // What the router can ask about a device.
    struct Capabilities
    {
        uint32_t vendorID = 0;
        uint32_t deviceID = 0;
        uint32_t driverVersion = 0;
        uint32_t apiVersion = 0;
        std::string deviceName;
        // ASTC LDR *and* HDR: the runtime's BC and uncompressed-texture paths
        // upload ASTC, and a device that can only carry one of the two profiles is
        // not a device to convert for. Both or nothing.
        bool astc = false;
        // VkPhysicalDeviceFeatures::textureCompressionBC: the title's own BC1-3
        // textures can be sampled as they are.
        bool bc = false;
        // A geometry shader at all, and wide lines (lineWidth > 1), which the
        // Xenos pipeline can ask for and a phone's driver may not offer.
        bool geometryShader = false;
        bool wideLines = false;
        // VkPhysicalDeviceLimits::maxClipDistances: the guest can export clip
        // distances; zero means the port has to emulate them.
        uint32_t maxClipDistances = 0;
        // The device's total RAM in MB (android::perf::TotalMemoryMB), which is
        // what economy mode and the texture budget are sized from.
        uint32_t memoryMB = 0;
        // SwiftShader or llvmpipe: an emulator, never a profile's target.
        bool software = false;
    };

    // The raw answers, before any meaning is attached to them. Plain types only, so
    // both the Vulkan probe and a host test can build one.
    struct Facts
    {
        uint32_t vendorID = 0;
        uint32_t deviceID = 0;
        uint32_t driverVersion = 0;
        uint32_t apiVersion = 0;
        std::string deviceName;
        bool astcLdr = false;
        bool astcHdr = false;
        bool textureCompressionBC = false;
        bool geometryShader = false;
        bool wideLines = false;
        uint32_t maxClipDistances = 0;
        uint32_t memoryMB = 0;
    };

    // Whether a device name belongs to a software renderer (an emulator's
    // SwiftShader, mesa's llvmpipe). Case-sensitive on purpose: both spellings are
    // the ones the drivers report, and matching a fragment loosely would drop a real
    // GPU whose name happened to contain the word.
    bool Software(const std::string& deviceName);

    Capabilities Derive(const Facts& facts);

    // One line, key=value, for the run log: the record a measurement can be
    // attributed to (docs/IMPLEMENTATION_PROGRESS.md §9).
    std::string Describe(const Capabilities& capabilities);
}
