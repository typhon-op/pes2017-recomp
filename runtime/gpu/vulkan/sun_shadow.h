#pragma once
// E5: the sun shadow map is the one 1024x2048 depth surface that holds the two
// cascades (docs/performance.md, renderer_resolve.cpp). The scene's depth
// prepass is a different surface at the frame's own size, so it can never match
// this test. Kept pure so the gate is host-tested.
#include <cstdint>

namespace vk::renderer::sun_shadow
{
    inline bool IsShadowMap(bool depth, uint32_t width, uint32_t height)
    {
        return depth && width == 1024 && height == 2048;
    }
}
