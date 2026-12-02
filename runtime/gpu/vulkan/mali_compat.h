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
//   Auto  -- only on an ARM Mali GPU that cannot sample all of BC and can sample
//            ASTC 4x4, both read from the device's own capability queries.
//   On    -- wherever it is technically applicable, whatever the vendor.
//
// A custom Mali driver (PanVK) is a second case worth naming: it may report BC
// sampling for some formats and not others. Those missing formats take the same
// ASTC route, while the ones the loaded driver really does sample keep the
// driver's own path -- so a package is never credited with BC support it does
// not have, and a texture is converted at most once.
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
        /** No BC sampling at all: every BC1-BC3 texture takes the ASTC route. */
        bool active = false;
        /** Some BC formats sample, some do not: only the missing ones take ASTC. */
        bool perFormat = false;
        const char* reason = "";
    };

    /**
     * The whole decision, as a pure function of the mode and the capability bits
     * the device already answered. `bcSampled` is the device's own
     * textureCompressionBC answer, not the renderer's possibly-disabled flag: a
     * GPU that supports BC has nothing to work around even when the Adreno
     * workaround turns its sampling off. `bcAllSampled` says whether every BC
     * format the title uses passed that per-format check as well -- a custom
     * PanVK build can report the feature and still miss a format.
     */
    inline Decision Decide(Mode mode, uint32_t vendorID, bool bcSampled, bool bcAllSampled,
                           bool astcSampled)
    {
        const bool none = !bcSampled && astcSampled;
        const bool partial = bcSampled && !bcAllSampled && astcSampled;
        switch (mode)
        {
        case Mode::kOff:
            return { false, false, "Off: the original upload path" };
        case Mode::kOn:
            if (none) return { true, false, "On: BC textures transcode to ASTC 4x4" };
            if (partial) return { false, true, "On: the formats this driver cannot sample transcode to ASTC 4x4" };
            return { false, false, "On, but this device samples every BC format or cannot sample ASTC 4x4;"
                                   " nothing applies" };
        case Mode::kAuto:
        default:
            if (vendorID != kArmMaliVendorID)
                return { false, false, "Auto: not an ARM Mali GPU" };
            if (none) return { true, false, "Auto: Mali without BC sampling, ASTC 4x4 available" };
            if (partial) return { false, true, "Auto: this Mali driver samples only some BC formats;"
                                                " the rest transcode to ASTC 4x4" };
            return { false, false, "Auto: Mali, but BC sampling or no ASTC 4x4 leaves nothing to work around" };
        }
    }

    /**
     * Whether one texture is transcoded to ASTC rather than uploaded in the
     * driver's own format. `formatSampled` is that format's own query, so a
     * driver's real BC support always wins; `astcAvailable` is the ASTC 4x4
     * answer. This is the single place the choice is made, which is what keeps a
     * texture from being converted twice: the caller either uploads the guest
     * bytes, the driver path, or one ASTC conversion.
     */
    inline bool UseAstcFor(bool explicitAstc, bool maliAll, bool maliPerFormat,
                           bool formatSampled, bool astcAvailable)
    {
        if (formatSampled || !astcAvailable) return false;
        return explicitAstc || maliAll || maliPerFormat;
    }

    /** Called once, after the device queries and before the first texture upload. */
    void Configure(uint32_t vendorID, bool bcSampled, bool bcAllSampled, bool astcSampled);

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
    /** Some BC formats are unsampled and take the ASTC route individually. */
    bool PerFormat();
    Mode Current();
    const char* Reason();
}
