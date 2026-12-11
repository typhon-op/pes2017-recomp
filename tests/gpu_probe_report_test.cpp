// The GPU probe's answer text (E9), without a phone or a Vulkan loader.
//
// runtime/android/gpu_probe_report.h is what the Drivers page reads through
// nativeProbeGpu. The contract: the keys the app already reads keep their
// names and meanings, the device's `api` stays the device's version while
// `loader_api` is the loader's own, `swapchain` is 1 only when the device
// offers VK_KHR_swapchain, and the extension list is bounded to whole names.
#include "android/gpu_probe_report.h"

#include <cstdio>
#include <string>

namespace
{
    int g_failures = 0;

    void Expect(const char* what, bool got, bool want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %s, want %s\n", what, got ? "yes" : "no", want ? "yes" : "no");
        ++g_failures;
    }

    void ExpectText(const char* what, const std::string& got, const char* want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got \"%s\", want \"%s\"\n", what, got.c_str(), want);
        ++g_failures;
    }

    bool Has(const std::string& text, const std::string& line)
    {
        return text.find(line + "\n") != std::string::npos;
    }
}

int main()
{
    using namespace android::gpu::report;

    Input input;
    input.vendorID = 0x5143;
    input.deviceID = 0x0605;
    input.driverID = 7;
    input.driverVersion = 512;
    input.apiVersion = (1u << 22) | (1u << 12) | 128u;
    input.loaderApiVersion = (1u << 22) | (3u << 12) | 290u;
    input.swapchain = true;
    input.deviceName = "Adreno (TM) 650";
    input.caps = "vendor=5143;device=0605";
    input.extensions = "VK_KHR_swapchain,VK_KHR_texture_compression_astc_ldr";

    const std::string text = Format(input);
    Expect("ok", Has(text, "ok=1"), true);
    Expect("vendor", Has(text, "vendor=5143"), true);
    Expect("device", Has(text, "device=0605"), true);
    Expect("driver", Has(text, "driver=7"), true);
    Expect("version", Has(text, "version=512"), true);
    // `api` keeps the raw packed number the app already parses; the dotted form
    // is the new `loader_api` line, not a change to an old key.
    Expect("device api unchanged", Has(text, "api=" + std::to_string(input.apiVersion)), true);
    Expect("name", Has(text, "name=Adreno (TM) 650"), true);
    Expect("caps unchanged", Has(text, "caps=vendor=5143;device=0605"), true);
    Expect("loader api", Has(text, "loader_api=1.3.290"), true);
    Expect("swapchain", Has(text, "swapchain=1"), true);
    Expect("extensions", Has(text, "extensions=VK_KHR_swapchain,VK_KHR_texture_compression_astc_ldr"), true);

    // A loader that cannot state a version is a Vulkan 1.0 loader, not an error.
    Input old = input;
    old.loaderApiVersion = 0;
    old.swapchain = false;
    old.extensions.clear();
    const std::string plain = Format(old);
    Expect("1.0 loader", Has(plain, "loader_api=1.0.0"), true);
    Expect("no swapchain", Has(plain, "swapchain=0"), true);
    Expect("no extensions", Has(plain, "extensions="), true);

    // The list is bounded to whole names, and a long one is cut, never mid-name.
    std::string many;
    for (int i = 0; i < 200; i++) many += (i ? "," : "") + std::string("VK_TEST_extension_") + std::to_string(i);
    Input longList = input;
    longList.extensions = many;
    const std::string cut = Format(longList);
    const size_t at = cut.find("extensions=");
    Expect("a long list is present", at != std::string::npos, true);
    const std::string line = cut.substr(at + 11, cut.find('\n', at) - at - 11);
    size_t names = 0;
    for (char c : line) if (c == ',') ++names;
    if (!line.empty()) ++names;
    Expect("at most 64 extension names", names <= kMaxExtensions, true);
    Expect("no half name at the end", line.empty() || line.back() != '_', true);
    Expect("the first name is whole", line.rfind("VK_TEST_extension_0", 0) == 0, true);

    // Version() is the dotted form, including a 1.0 packed zero.
    ExpectText("a packed 1.0.0", Version(0), "0.0.0");
    ExpectText("a packed 1.1.128", Version((1u << 22) | (1u << 12) | 128u), "1.1.128");

    if (g_failures)
    {
        std::printf("%d checks failed\n", g_failures);
        return 1;
    }
    std::printf("gpu-probe-report: all checks passed\n");
    return 0;
}
