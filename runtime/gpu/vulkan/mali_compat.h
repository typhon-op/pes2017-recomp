#pragma once
// Mali / MediaTek Helio compatibility, decided once and never re-evaluated.
//
// The one confirmed workaround here is the block-compressed family. A GPU that
// does not report textureCompressionBC (Mali-G52/G57 class parts do not, while
// they do sample ASTC) cannot take BC textures at all: the renderer already
// detects that per format (pipeline.cpp) and expands each texture to RGBA8 in
// software (texture_cache.cpp, DecodeInSoftware). Correct, but it costs memory:
// BC1's half a byte a texel becomes four (eight times) and BC2/BC3's one becomes
// four (four times), with the same multiple of the bytes sampled every frame.
// (BC4 and BC5 decode to one and two bytes a texel, not RGBA8, so their cost is
// only twice the guest's.) The same file already carries a proven
// BC-to-ASTC 4x4 transcoder, off behind an experiment switch, and ASTC 4x4 is
// one byte a texel: a quarter of the RGBA8 that replaces the texture today, but
// twice BC1's own size and exactly BC2/BC3's. So this is a saving against the
// fallback actually in use, not a compression of the original.
//
// This module is the decision about whether that transcode is used:
//
//   Off   -- never; the original untouched path.
//   Auto  -- only on an ARM Mali GPU that cannot sample BC and can sample ASTC
//            4x4, both read from the device's own capability queries.
//   On    -- wherever it is technically applicable, whatever the vendor.
//
// Nothing else is changed by any mode: depth-format selection, render passes,
// device features, the pipeline cache and the spin/backoff code are the same
// code for every value, which is what keeps a Snapdragon build identical.
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>

namespace vk::mali
{
    enum class Mode { kAuto, kOff, kOn };

    /** ARM's PCI/ Vulkan vendor id, as reported by VkPhysicalDeviceProperties. */
    constexpr uint32_t kArmMaliVendorID = 0x13B5;

    /** "auto", "off", "on"; anything else (or nothing) is Auto. */
    inline Mode ParseMode(const char* text)
    {
        if (!text || !text[0]) return Mode::kAuto;
        if (!std::strcmp(text, "off")) return Mode::kOff;
        if (!std::strcmp(text, "on")) return Mode::kOn;
        return Mode::kAuto;
    }

    inline const char* ModeName(Mode mode)
    {
        switch (mode)
        {
        case Mode::kOff:  return "off";
        case Mode::kOn:   return "on";
        default:          return "auto";
        }
    }

    struct Decision
    {
        bool active = false;
        const char* reason = "";
    };

    /**
     * The whole decision, as a pure function of the mode and the two capability
     * bits the device already answered. `bcSampled` is the device's own
     * textureCompressionBC answer, not the renderer's possibly-disabled flag: a
     * GPU that supports BC has nothing to work around even when the Adreno
     * workaround turns its sampling off.
     */
    inline Decision Decide(Mode mode, uint32_t vendorID, bool bcSampled, bool astcSampled)
    {
        const bool applicable = !bcSampled && astcSampled;
        switch (mode)
        {
        case Mode::kOff:
            return { false, "Off: the original upload path" };
        case Mode::kOn:
            return applicable
                ? Decision{ true, "On: BC textures transcode to ASTC 4x4" }
                : Decision{ false, "On, but this device samples BC or cannot sample ASTC 4x4; nothing applies" };
        case Mode::kAuto:
        default:
            if (vendorID != kArmMaliVendorID)
                return { false, "Auto: not an ARM Mali GPU" };
            return applicable
                ? Decision{ true, "Auto: Mali without BC sampling, ASTC 4x4 available" }
                : Decision{ false, "Auto: Mali, but BC sampling or no ASTC 4x4 leaves nothing to work around" };
        }
    }

    /** Called once, after the device queries and before the first texture upload. */
    void Configure(uint32_t vendorID, bool bcSampled, bool astcSampled);

    /**
     * The record Configure() leaves in PES17_MALI_STATUS, one key=value per line:
     *
     *   mode=auto        the word that was in effect for this run
     *   active=1         whether the ASTC path was actually used
     *   reason=...       the same sentence the log line carries, why it was or was not
     *
     * The settings page reads it back (MaliCompat.parseStatus) so Graphics can show
     * what the GPU did at the last start rather than only the saved word -- the one
     * thing that tells a player their On is inert on this device. Pure, so a test
     * can pin the exact text both sides agree on.
     *
     * Returns the bytes written, or 0 when the buffer is too small.
     */
    inline int FormatStatus(char* out, size_t size, Mode mode, bool active, const char* reason)
    {
        const int n = std::snprintf(out, size, "mode=%s\nactive=%d\nreason=%s\n", ModeName(mode),
                                    active ? 1 : 0, reason ? reason : "");
        return (n > 0 && size_t(n) < size) ? n : 0;
    }

    bool Active();
    Mode Current();
    const char* Reason();
}
