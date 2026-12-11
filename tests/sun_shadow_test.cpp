// E5: the sun-shadow gate, without a GPU.
#include "gpu/vulkan/sun_shadow.h"

#include <cstdio>

int main()
{
    using vk::renderer::sun_shadow::IsShadowMap;
    int failures = 0;
    if (!IsShadowMap(true, 1024, 2048)) { std::printf("FAIL: the shadow map is not recognised\n"); ++failures; }
    if (IsShadowMap(false, 1024, 2048)) { std::printf("FAIL: a colour surface matched\n"); ++failures; }
    if (IsShadowMap(true, 1280, 720)) { std::printf("FAIL: the scene depth prepass matched\n"); ++failures; }
    if (IsShadowMap(true, 1024, 1024)) { std::printf("FAIL: a square depth surface matched\n"); ++failures; }
    if (IsShadowMap(true, 2048, 1024)) { std::printf("FAIL: a transposed surface matched\n"); ++failures; }
    if (failures == 0) std::printf("ok: sun shadow gate\n");
    return failures == 0 ? 0 : 1;
}
