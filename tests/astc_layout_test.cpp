// The layout rule that decides whether a converted texture can be uploaded as
// ASTC 4x4 (gpu::IsAstc4x4Layout, runtime/gpu/texture.h).
//
// The converted-texture store (texture_store.h) hands back whatever its record
// carries -- bytes, levels and a format label -- and only the caller knows what
// it is about to create an image of. texture_cache.cpp therefore accepts a
// record only if it names ASTC 4x4 and is laid out the way the transcoder
// (bc_decoder.cpp, TranscodeToAstc) lays one out; this checks that rule against
// the shapes it must tell apart:
//
//  * the transcoder's own output, with a mip chain, a cube and a volume;
//  * the RGBA8 software decode, four bytes a texel, which must not pass;
//  * a BC1 buffer, which must not pass -- even relabelled sixteen bytes a block;
//  * truncated, padded, overlapping and empty buffers, which must not pass.
//
// BC2/BC3 buffers have exactly ASTC's size and block counts, so no size check
// can separate them: that is what the format label beside the bytes is for.
#include "gpu/texture.h"

#include <cstdio>
#include <vector>

namespace
{
    int g_failures = 0;

    void Check(const char* what, bool got, bool want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %s, want %s\n", what, got ? "valid" : "invalid",
                    want ? "valid" : "invalid");
        ++g_failures;
    }

    // A buffer of `levels` mip levels of `width` x `height` as `bytesPerBlock`
    // blocks, packed the way TranscodeToAstc packs them: every level starting on
    // a sixteen-byte boundary; `extra` bytes are appended at the end.
    gpu::TextureData Blocks(uint32_t width, uint32_t height, uint32_t bytesPerBlock,
                            int levels, size_t extra = 0)
    {
        gpu::TextureData data;
        data.ok = true;
        data.width = width;
        data.height = height;
        data.bytesPerBlock = bytesPerBlock;
        size_t at = 0;
        for (int i = 0; i < levels; i++)
        {
            gpu::TextureData::Level level;
            level.width = width >> i ? width >> i : 1;
            level.height = height >> i ? height >> i : 1;
            level.blocksWide = (level.width + 3) / 4;
            level.blocksHigh = (level.height + 3) / 4;
            at = (at + 15) & ~size_t(15);
            level.offset = at;
            level.size = size_t(level.blocksWide) * level.blocksHigh * bytesPerBlock;
            at += level.size;
            data.levels.push_back(level);
        }
        data.blocksWide = data.levels.empty() ? 0 : data.levels[0].blocksWide;
        data.blocksHigh = data.levels.empty() ? 0 : data.levels[0].blocksHigh;
        data.bytes.assign(at + extra, 0);
        return data;
    }
}

int main()
{
    // ---- what the transcoder produces --------------------------------------
    Check("one ASTC level", gpu::IsAstc4x4Layout(Blocks(64, 64, 16, 1)), true);
    Check("a mip chain, some levels not a multiple of four wide",
          gpu::IsAstc4x4Layout(Blocks(64, 32, 16, 4)), true);
    Check("a texture smaller than a block", gpu::IsAstc4x4Layout(Blocks(2, 2, 16, 1)), true);

    {
        gpu::TextureData cube = Blocks(32, 32, 16, 1);
        cube.layers = 6;
        gpu::TextureData::Level& level = cube.levels[0];
        level.layers = 6;
        level.size = 6 * size_t(level.blocksWide) * level.blocksHigh * 16;
        cube.bytes.assign(level.size, 0);
        Check("six faces in one level", gpu::IsAstc4x4Layout(cube), true);
    }
    {
        gpu::TextureData volume = Blocks(32, 32, 16, 1);
        volume.volume = true;
        gpu::TextureData::Level& level = volume.levels[0];
        level.depth = 8;
        level.size = 8 * size_t(level.blocksWide) * level.blocksHigh * 16;
        volume.bytes.assign(level.size, 0);
        Check("eight slices of a volume", gpu::IsAstc4x4Layout(volume), true);
    }

    // ---- what it must refuse ----------------------------------------------
    // The RGBA8 software decode: four bytes a texel, one block a texel.
    {
        gpu::TextureData rgba = Blocks(64, 64, 4, 1);
        Check("RGBA8 decode data", gpu::IsAstc4x4Layout(rgba), false);
    }
    // A BC1 buffer is eight bytes a block. Relabelled sixteen it still has BC1's
    // block count but half the bytes ASTC would need.
    {
        gpu::TextureData bc1 = Blocks(64, 64, 8, 1);
        Check("BC1 data", gpu::IsAstc4x4Layout(bc1), false);
        bc1.bytesPerBlock = 16;
        Check("BC1 data relabelled sixteen bytes a block", gpu::IsAstc4x4Layout(bc1), false);
    }
    // A record whose payload was cut short.
    {
        gpu::TextureData cut = Blocks(64, 64, 16, 2);
        cut.bytes.resize(cut.bytes.size() - 16);
        Check("a truncated payload", gpu::IsAstc4x4Layout(cut), false);
    }
    // A payload with bytes beyond its last level, which no level describes.
    Check("padding past the last level", gpu::IsAstc4x4Layout(Blocks(64, 64, 16, 1, 16)), false);
    // A level that claims to start where the previous one does.
    {
        gpu::TextureData overlapped = Blocks(64, 64, 16, 2);
        overlapped.levels[1].offset = overlapped.levels[0].offset;
        Check("a level inside another", gpu::IsAstc4x4Layout(overlapped), false);
    }
    // A level that claims more blocks than it holds.
    {
        gpu::TextureData lie = Blocks(64, 64, 16, 1);
        lie.levels[0].size *= 2;
        Check("a level larger than its bytes", gpu::IsAstc4x4Layout(lie), false);
    }
    {
        gpu::TextureData empty;
        empty.bytesPerBlock = 16;
        Check("no levels at all", gpu::IsAstc4x4Layout(empty), false);
    }
    {
        gpu::TextureData none = Blocks(64, 64, 16, 1);
        none.levels[0].blocksWide = 0;
        Check("a level with no blocks", gpu::IsAstc4x4Layout(none), false);
    }

    if (g_failures)
    {
        std::printf("%d failure(s)\n", g_failures);
        return 1;
    }
    std::printf("astc layout: all checks passed\n");
    return 0;
}
