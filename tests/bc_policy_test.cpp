// The BC sampling decision, without a GPU.
//
// runtime/gpu/vulkan/bc_policy.h is what pipeline.cpp and texture_cache.cpp
// both read. The cases that matter:
//
//   * a driver that reports BC samples it: no CPU decode (T-G1's default);
//   * a driver that reports BC but not one format decodes only that format;
//   * PES17_FORCE_BC_DECOMPRESS / PES17_ADRENO_BC=all puts every format on
//     the CPU, which is the escape hatch and the old Adreno default;
//   * a device with no BC at all decodes everything, which is the only thing
//     it can do.
#include "gpu/vulkan/bc_policy.h"

#include <cstdio>

namespace
{
    int g_failures = 0;

    void Check(const char* what, bool got, bool want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %d, want %d\n", what, int(got), int(want));
        ++g_failures;
    }
}

int main()
{
    using vk::bc::DecideRoute;

    // A driver that samples BC1..BC5: hardware, nothing decoded.
    {
        const auto r = DecideRoute(true, true, false, false);
        Check("reported: sampling", r.sampling, true);
        Check("reported: not software", r.software, false);
    }

    // Reported, but this format fails its own query: only that one decodes.
    {
        const auto r = DecideRoute(true, false, false, false);
        Check("per-format miss: sampling", r.sampling, true);
        Check("per-format miss: software", r.software, true);
    }

    // No BC at all: the feature stays off and every format decodes.
    {
        const auto r = DecideRoute(false, false, false, false);
        Check("no BC: sampling", r.sampling, false);
        Check("no BC: software", r.software, true);
    }

    // The old Adreno workaround, now opt-in: feature off, all on the CPU.
    {
        const auto r = DecideRoute(true, true, false, true);
        Check("Adreno all: sampling", r.sampling, false);
        Check("Adreno all: software", r.software, true);
    }

    // Forced CPU decode on a capable driver.
    {
        const auto r = DecideRoute(true, true, true, false);
        Check("forced CPU: sampling", r.sampling, true);
        Check("forced CPU: software", r.software, true);
    }

    if (g_failures)
    {
        std::printf("%d failure(s)\n", g_failures);
        return 1;
    }
    std::printf("bc-policy: all checks passed\n");
    return 0;
}
