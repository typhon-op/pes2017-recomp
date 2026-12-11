#pragma once
// The text the GPU probe answers with (E9), kept apart from the Vulkan calls so
// it can be checked on a machine with no phone.
//
// The keys the app reads today are unchanged: `ok`, `vendor`, `device`,
// `driver`, `version`, `api`, `name`, `caps`. E9 adds what UD3's verdict needs
// and what a driver report is missing without:
//
//   loader_api   the loader's own Vulkan version (vkEnumerateInstanceVersion)
//   swapchain    1 when VK_KHR_swapchain is on the device, 0 when not
//   extensions   the device's extension names, comma separated and bounded
//
// A phone with no Vulkan still answers only `ok=0`, which is the app's
// "not detected" -- never a guessed vendor.
#include <cstdint>
#include <cstdio>
#include <string>

namespace android::gpu::report
{
    // How many extension names and characters the line carries. A phone reports
    // about 30; the bound keeps the answer inside the JNI buffer while leaving
    // room for a device that reports more.
    inline constexpr size_t kMaxExtensions = 64;
    inline constexpr size_t kMaxExtensionChars = 1920;

    struct Input
    {
        uint32_t vendorID = 0;
        uint32_t deviceID = 0;
        uint32_t driverID = 0;
        uint32_t driverVersion = 0;   // the device's, as Vulkan packs it
        uint32_t apiVersion = 0;      // the device's
        uint32_t loaderApiVersion = 0;  // 0: the loader could not say (Vulkan 1.0)
        bool swapchain = false;
        const char* deviceName = "";
        const char* caps = "";
        /** Comma separated, already joined; empty when none were enumerated. */
        std::string extensions;
    };

    /** The `api=x.y.z` form, which is also the record's. */
    inline std::string Version(uint32_t packed)
    {
        char text[32];
        std::snprintf(text, sizeof text, "%u.%u.%u", (packed >> 22) & 0x7F,
                      (packed >> 12) & 0x3FF, packed & 0xFFF);
        return text;
    }

    inline std::string Format(const Input& input)
    {
        std::string text;
        char line[256];
        // `api` stays the device's version: it is what a driver build is
        // attributed to, and the loader's own version is a separate fact.
        std::snprintf(line, sizeof line,
                      "ok=1\nvendor=%04X\ndevice=%04X\ndriver=%u\nversion=%u\napi=%u\nname=%s\n",
                      input.vendorID, input.deviceID, input.driverID,
                      input.driverVersion, input.apiVersion, input.deviceName);
        text += line;
        text += "caps=" + std::string(input.caps) + "\n";
        text += "loader_api=" + (input.loaderApiVersion ? Version(input.loaderApiVersion) : "1.0.0") + "\n";
        text += std::string("swapchain=") + (input.swapchain ? "1" : "0") + "\n";

        std::string extensions = input.extensions;
        if (extensions.size() > kMaxExtensionChars)
        {
            // Cut at a comma so no half name is reported.
            extensions.resize(kMaxExtensionChars);
            const size_t comma = extensions.find_last_of(',');
            if (comma != std::string::npos) extensions.resize(comma);
        }
        size_t names = 0;
        for (char c : extensions) if (c == ',') ++names;
        if (!extensions.empty()) ++names;
        if (names > kMaxExtensions)
        {
            // Keep the first kMaxExtensions names whole.
            size_t at = 0;
            for (size_t i = 0; i < kMaxExtensions; i++)
            {
                const size_t comma = extensions.find(',', at);
                if (comma == std::string::npos) { at = extensions.size(); break; }
                at = comma + 1;
            }
            extensions.resize(at > 0 ? at - 1 : 0);
        }
        text += "extensions=" + extensions + "\n";
        return text;
    }
}
