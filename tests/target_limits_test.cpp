// The render-target size check, without a GPU.
//
// runtime/gpu/vulkan/target_limits.h is what renderer_targets.cpp asks before
// vkCreateImage. The cases: a scale the device holds; a 3328-row surface at
// 1.5x on an 8192 device (holds) and on a 4096 one (refused by the image limit);
// a framebuffer limit smaller than the image limit; and an unread limit, which
// must not refuse anything.
#include "gpu/vulkan/target_limits.h"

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

    void CheckName(const char* what, const char* got, const char* want)
    {
        for (const char* a = got, *b = want; *a || *b; ++a, ++b)
        {
            if (*a == *b) continue;
            std::printf("FAIL %s: got %s, want %s\n", what, got, want);
            ++g_failures;
            return;
        }
    }
}

int main()
{
    using vk::targets::Fits;
    using vk::targets::Limit;

    // A phone that holds everything this build asks for.
    {
        const Limit limit{ 16384, 16384, 16384 };
        Check("1x frame", Fits(1280, 720, limit), true);
        Check("3x frame", Fits(3840, 2160, limit), true);
    }

    // The crowd atlas at 1.5x: 3328 title rows become 4992.
    {
        const Limit hi{ 8192, 8192, 8192 };
        const Limit lo{ 4096, 4096, 4096 };
        Check("3328 rows at 1.5x, 8192 device", Fits(1536, 4992, hi), true);
        Check("3328 rows at 1.5x, 4096 device", Fits(1536, 4992, lo), false);
    }

    // A framebuffer limit can be the smaller of the two.
    {
        const Limit limit{ 16384, 2048, 16384 };
        Check("too wide for the framebuffer", Fits(4096, 720, limit), false);
        CheckName("width names the limit", vk::targets::Reason(4096, 720, limit), "maxFramebufferWidth");
    }

    // An unread property is not a limit.
    {
        const Limit unknown{};
        Check("nothing known", Fits(16384, 16384, unknown), true);
    }

    // The image limit names itself.
    {
        const Limit limit{ 4096, 16384, 16384 };
        CheckName("height names the image limit", vk::targets::Reason(1280, 8000, limit), "maxImageDimension2D");
    }

    if (g_failures)
    {
        std::printf("%d failure(s)\n", g_failures);
        return 1;
    }
    std::printf("target-limits: all checks passed\n");
    return 0;
}
