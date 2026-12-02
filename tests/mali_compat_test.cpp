// The Mali compatibility decision, without a GPU or a driver.
//
// runtime/gpu/vulkan/mali_compat.h keeps the whole decision in one pure
// function of the mode and the capability answers the renderer already has
// (textureCompressionBC, whether every BC format passed its own query, and
// whether ASTC 4x4 is sampled). This checks the matrix that matters:
//
//  * Off is never active, whatever the device -- the original path;
//  * Auto is active only on an ARM Mali GPU that cannot sample BC and can
//    sample ASTC, which is the one confirmed gap the workaround exists for;
//  * Auto is never active on another vendor, so a Snapdragon/Adreno build is
//    untouched whichever mode ships as the default;
//  * a Mali driver that samples only some BC formats activates the ASTC route
//    per format, leaving the sampled ones on the driver's own path;
//  * On is active wherever it is technically applicable, and nowhere else.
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
        std::printf("FAIL %s: got %s, want %s\n", what, got ? "yes" : "no", want ? "yes" : "no");
        ++g_failures;
    }

    void CheckActive(const char* what, vk::mali::Decision got, bool active, bool perFormat)
    {
        Check(what, got.active, active);
        Check(what, got.perFormat, perFormat);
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
    CheckActive("off on Mali without BC", Decide(Mode::kOff, kArmMaliVendorID, false, false, true), false, false);
    CheckActive("off on Mali with partial BC", Decide(Mode::kOff, kArmMaliVendorID, true, false, true), false, false);
    CheckActive("off on Adreno", Decide(Mode::kOff, 0x5143, false, false, true), false, false);

    // ---- Auto --------------------------------------------------------------
    CheckActive("auto on Mali: no BC, ASTC", Decide(Mode::kAuto, kArmMaliVendorID, false, false, true), true, false);
    CheckActive("auto on Mali: every BC format", Decide(Mode::kAuto, kArmMaliVendorID, true, true, true), false, false);
    CheckActive("auto on Mali: some BC formats", Decide(Mode::kAuto, kArmMaliVendorID, true, false, true), false, true);
    CheckActive("auto on Mali without ASTC", Decide(Mode::kAuto, kArmMaliVendorID, false, false, false), false, false);
    // The Snapdragon zero-impact rule: Auto is inactive for every other vendor,
    // including a driver that reports only some BC formats.
    CheckActive("auto on Adreno: no BC, ASTC", Decide(Mode::kAuto, 0x5143, false, false, true), false, false);
    CheckActive("auto on Adreno: partial BC", Decide(Mode::kAuto, 0x5143, true, false, true), false, false);
    CheckActive("auto on Intel", Decide(Mode::kAuto, 0x8086, false, false, true), false, false);

    // ---- On ----------------------------------------------------------------
    // Forced, but only where the workaround is technically applicable.
    CheckActive("on overrides the vendor", Decide(Mode::kOn, 0x5143, false, false, true), true, false);
    CheckActive("on with partial BC", Decide(Mode::kOn, 0x5143, true, false, true), false, true);
    CheckActive("on makes no sense with all BC", Decide(Mode::kOn, kArmMaliVendorID, true, true, true), false, false);
    CheckActive("on makes no sense without ASTC", Decide(Mode::kOn, kArmMaliVendorID, false, false, false), false, false);

    // ---- the per-format path -----------------------------------------------
    // A texture takes ASTC only when its own format is not sampled and ASTC is
    // available. A driver's real support always wins, which is what prevents a
    // conversion on a format it can handle -- and, with the caller's single
    // branch, prevents converting a converted texture again.
    Check("sampled format keeps the driver path",
          UseAstcFor(false, true, false, true, true), false);
    Check("unsampled format on an all-BC driver",
          UseAstcFor(false, false, false, false, true), false);
    Check("unsampled format on a Mali without BC",
          UseAstcFor(false, true, false, false, true), true);
    Check("unsampled format on a partial-BC driver",
          UseAstcFor(false, false, true, false, true), true);
    Check("partial driver keeps the formats it samples",
          UseAstcFor(false, false, true, true, true), false);
    Check("no ASTC on the device means no conversion",
          UseAstcFor(false, true, true, false, false), false);
    Check("the experiment switch still forces ASTC",
          UseAstcFor(true, false, false, false, true), true);
    Check("the experiment switch still respects a sampled format",
          UseAstcFor(true, false, false, true, true), false);

    // ---- the reasons are never empty ---------------------------------------
    for (Mode mode : { Mode::kAuto, Mode::kOff, Mode::kOn })
    {
        for (uint32_t vendor : { kArmMaliVendorID, 0x5143u })
        {
            for (bool bc : { false, true })
            {
                for (bool all : { false, true })
                {
                    for (bool astc : { false, true })
                    {
                        const Decision d = Decide(mode, vendor, bc, all, astc);
                        if (!d.reason || !d.reason[0])
                        {
                            std::printf("FAIL a decision has no reason\n");
                            ++g_failures;
                        }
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
        const Decision inert = Decide(Mode::kOn, 0x5143, true, true, true);
        const int n = FormatStatus(text, sizeof text, Mode::kOn, inert.active, inert.reason);
        Check("a status record is written", n > 0, true);
        Check("it names the mode that ran", std::strstr(text, "mode=on\n") != nullptr, true);
        Check("inert On records active=0", std::strstr(text, "active=0\n") != nullptr, true);
        Check("it carries the runtime's own reason", std::strstr(text, inert.reason) != nullptr, true);

        char tiny[8];
        Check("a buffer too small is refused, not truncated",
              FormatStatus(tiny, sizeof tiny, Mode::kOff, false, "x") == 0, true);

        const Decision ran = Decide(Mode::kAuto, kArmMaliVendorID, false, false, true);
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
                for (bool all : { false, true })
                {
                    for (bool astc : { false, true })
                    {
                        const Decision d = Decide(mode, kArmMaliVendorID, bc, all, astc);
                        if (FormatStatus(text, sizeof text, mode, d.active, d.reason) <= 0)
                        {
                            std::printf("FAIL a status record does not fit: %s\n", d.reason);
                            ++g_failures;
                        }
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
