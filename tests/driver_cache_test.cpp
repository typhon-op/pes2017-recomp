// Cache-key isolation, without a GPU.
//
// A pipeline-cache blob and a recorded shader/pipeline list are only valid for
// the GPU and driver build that produced them. The file header already rejects
// a foreign blob; runtime/gpu/vulkan/cache_key.h puts each driver build in a
// directory of its own so a switched driver never even opens the other one's
// file. The rules checked here are the ones a wrong path would break:
//
//  * every field of (vendor, GPU, driver build, imported-driver identity) is in
//    the name, so two drivers cannot collide;
//  * a name can never climb out of the cache directory;
//  * a configured cache file keeps its file name under <root>/shaders/<key>/;
//  * no configured path means no cache, not a path with an empty key.
#include "gpu/vulkan/cache_key.h"

#include <cstdio>
#include <cstring>
#include <string>

namespace
{
    int g_failures = 0;

    void Check(const char* what, bool got, bool want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %s, want %s\n", what, got ? "yes" : "no", want ? "yes" : "no");
        ++g_failures;
    }

    void CheckText(const char* what, const std::string& got, const std::string& want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got \"%s\", want \"%s\"\n", what, got.c_str(), want.c_str());
        ++g_failures;
    }
}

int main()
{
    using namespace vk::cache;

    // ---- the key names every part that can disagree -------------------------
    {
        const Identity system{ 0x5143, 0x0000, 1, 0x06000005, "system" };
        CheckText("an Adreno system driver", Key(system), "5143_0000_d1_06000005");

        // Two system implementations on the same GPU are still apart: the
        // driverID is in the name when there is no imported folder.
        Identity otherDriver = system;
        otherDriver.driverID = 25;
        Check("a different system driverID changes the key", Key(otherDriver) != Key(system), true);

        const Identity turnip{ 0x5143, 0x0000, 1, 0x06000005, "Turnip_v26.0.0_R8" };
        CheckText("an imported driver adds its folder", Key(turnip),
                  "5143_0000_turnip_v26-0_06000005");

        const Identity mali{ 0x13B5, 0x0700, 2, 0x00000026, "PanVK_24.1" };
        CheckText("a Mali driver is a different key", Key(mali), "13b5_0700_panvk_24-1_00000026");

        // A driver updated in place changes the version half, so its old blob is
        // not offered to the new build.
        Identity updated = mali;
        updated.driverVersion = 0x00000027;
        Check("a driver update changes the key", Key(updated) != Key(mali), true);
        // Another GPU of the same vendor must be a different key too.
        Identity otherGpu = mali;
        otherGpu.deviceID = 0x0701;
        Check("another GPU changes the key", Key(otherGpu) != Key(mali), true);
    }

    // ---- a folder name cannot leave the cache directory ---------------------
    {
        CheckText("slashes and dots are folded", Sanitise("../../etc/passwd"),
                  "etc-passwd");
        CheckText("an empty name is not empty", Sanitise(""), "unknown");
        CheckText("a null name is not empty", Sanitise(nullptr), "unknown");
        CheckText("the length is bounded", Sanitise("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                                                    12), "aaaaaaaaaaaa");
    }

    // ---- the configured cache file moves under <root>/shaders/<key>/ --------
    {
        std::string path;
        Check("a full path is isolated", IsolatedPath("/data/app/cache/pipeline.vkcache", "k1", path), true);
        CheckText("it keeps the file name", path, "/data/app/cache/shaders/k1/pipeline.vkcache");

        Check("a bare name is isolated", IsolatedPath("shader_cache.bin", "k1", path), true);
        CheckText("under shaders", path, "shaders/k1/shader_cache.bin");

        Check("no configured path means no cache", IsolatedPath(nullptr, "k1", path), false);
        Check("an empty path means no cache", IsolatedPath("", "k1", path), false);
        Check("an empty key means no cache", IsolatedPath("/x/y.bin", "", path), false);
    }

    if (g_failures)
    {
        std::printf("%d failure(s)\n", g_failures);
        return 1;
    }
    std::printf("driver cache key: all checks passed\n");
    return 0;
}
