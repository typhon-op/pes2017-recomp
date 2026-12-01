// The Mali compatibility decision, without a GPU or a driver.
//
// runtime/gpu/vulkan/mali_compat.h keeps the whole decision in one pure
// function of the mode and the two capability answers the renderer already has
// (textureCompressionBC, and whether ASTC 4x4 is sampled). This checks the
// matrix that matters:
//
//  * Off is never active, whatever the device -- the original path;
//  * Auto is active only on an ARM Mali GPU that cannot sample BC and can
//    sample ASTC, which is the one confirmed gap the workaround exists for;
//  * Auto is never active on another vendor, so a Snapdragon/Adreno build is
//    untouched whichever mode ships as the default;
//  * On is active wherever it is technically applicable, and nowhere else --
//    a device that samples BC has nothing to work around, and one without ASTC
//    has nowhere cheaper to put the texture.
#include "gpu/vulkan/mali_compat.h"

#include <cstdio>
#include <cstring>
#include <initializer_list>

namespace
{
    int g_failures = 0;

    void Check(const char* what, bool got, bool want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %s, want %s\n", what, got ? "active" : "inactive",
                    want ? "active" : "inactive");
        ++g_failures;
    }

    void CheckText(const char* what, const char* got, const char* want)
    {
        if (!std::strcmp(got, want)) return;
        std::printf("FAIL %s: got %s, want %s\n", what, got, want);
        ++g_failures;
    }
}

int main()
{
    using namespace vk::mali;

    // ---- parsing -----------------------------------------------------------
    CheckText("empty is auto", ModeName(ParseMode("")), "auto");
    CheckText("null is auto", ModeName(ParseMode(nullptr)), "auto");
    CheckText("off parses", ModeName(ParseMode("off")), "off");
    CheckText("on parses", ModeName(ParseMode("on")), "on");
    CheckText("auto parses", ModeName(ParseMode("auto")), "auto");
    // Case and stray words are not the runtime's vocabulary; the app normalises
    // before it saves, so an odd environment value is Auto rather than On.
    CheckText("On is not on", ModeName(ParseMode("On")), "auto");
    CheckText("1 is not on", ModeName(ParseMode("1")), "auto");

    // ---- Off ---------------------------------------------------------------
    // Off is the original path on every device, including the one the
    // workaround exists for.
    Check("off on Mali without BC", Decide(Mode::kOff, kArmMaliVendorID, false, true).active, false);
    Check("off on Mali with BC", Decide(Mode::kOff, kArmMaliVendorID, true, true).active, false);
    Check("off on Adreno", Decide(Mode::kOff, 0x5143, false, true).active, false);

    // ---- Auto --------------------------------------------------------------
    Check("auto on Mali: no BC, ASTC", Decide(Mode::kAuto, kArmMaliVendorID, false, true).active, true);
    Check("auto on Mali with BC", Decide(Mode::kAuto, kArmMaliVendorID, true, true).active, false);
    Check("auto on Mali without ASTC", Decide(Mode::kAuto, kArmMaliVendorID, false, false).active, false);
    // The Snapdragon zero-impact rule: Auto is inactive for every other vendor.
    Check("auto on Adreno: no BC, ASTC", Decide(Mode::kAuto, 0x5143, false, true).active, false);
    Check("auto on Adreno with BC", Decide(Mode::kAuto, 0x5143, true, true).active, false);
    Check("auto on Intel", Decide(Mode::kAuto, 0x8086, false, true).active, false);

    // ---- On ----------------------------------------------------------------
    // Forced, but only where the workaround is technically applicable: BC
    // missing and ASTC present.
    Check("on overrides the vendor", Decide(Mode::kOn, 0x5143, false, true).active, true);
    Check("on makes no sense with BC", Decide(Mode::kOn, kArmMaliVendorID, true, true).active, false);
    Check("on makes no sense without ASTC", Decide(Mode::kOn, kArmMaliVendorID, false, false).active, false);

    // ---- the reasons are never empty ---------------------------------------
    for (Mode mode : { Mode::kAuto, Mode::kOff, Mode::kOn })
    {
        for (uint32_t vendor : { kArmMaliVendorID, 0x5143u })
        {
            for (bool bc : { false, true })
            {
                for (bool astc : { false, true })
                {
                    const Decision d = Decide(mode, vendor, bc, astc);
                    if (!d.reason || !d.reason[0])
                    {
                        std::printf("FAIL a decision has no reason\n");
                        ++g_failures;
                    }
                }
            }
        }
    }

    // ---- the status record the settings page reads back ---------------------
    // Configure() leaves mode/active/reason in PES17_MALI_STATUS; the app parses
    // exactly these keys (MaliCompat.parseStatus, pinned from the Kotlin side).
    // The case that matters is an On the GPU cannot use: the record has to say
    // inactive, or Graphics would show a workaround that never ran.
    {
        char text[512];
        const Decision inert = Decide(Mode::kOn, 0x5143, true, true);
        const int n = FormatStatus(text, sizeof text, Mode::kOn, inert.active, inert.reason);
        Check("a status record is written", n > 0, true);
        Check("it names the mode that ran", std::strstr(text, "mode=on\n") != nullptr, true);
        Check("inert On records active=0", std::strstr(text, "active=0\n") != nullptr, true);
        Check("it carries the runtime's own reason", std::strstr(text, inert.reason) != nullptr, true);

        char tiny[8];
        Check("a buffer too small is refused, not truncated",
              FormatStatus(tiny, sizeof tiny, Mode::kOff, false, "x") == 0, true);

        const Decision ran = Decide(Mode::kAuto, kArmMaliVendorID, false, true);
        FormatStatus(text, sizeof text, Mode::kAuto, ran.active, ran.reason);
        Check("an active Auto records active=1", std::strstr(text, "active=1\n") != nullptr, true);
        Check("it ends after the reason line", std::strstr(text, "\nreason=") != nullptr &&
              text[std::strlen(text) - 1] == '\n', true);
        // Every reason fits the buffer the writer uses, or the record would be
        // silently lost on one device and present on another.
        for (Mode mode : { Mode::kAuto, Mode::kOff, Mode::kOn })
        {
            for (bool bc : { false, true })
            {
                for (bool astc : { false, true })
                {
                    const Decision d = Decide(mode, kArmMaliVendorID, bc, astc);
                    if (FormatStatus(text, sizeof text, mode, d.active, d.reason) <= 0)
                    {
                        std::printf("FAIL a status record does not fit: %s\n", d.reason);
                        ++g_failures;
                    }
                }
            }
        }
    }

    if (g_failures)
    {
        std::printf("%d failure(s)\n", g_failures);
        return 1;
    }
    std::printf("mali compatibility: all checks passed\n");
    return 0;
}
