// The driver run record, without a phone or a driver (E8, E11).
//
// runtime/android/driver_status.h is what driver.cpp writes to
// driver_status.txt and what DriverStatus.kt reads back. The contract:
//
//  * only the five states the page knows are ever written, and `custom` is the
//    only one that means "loaded";
//  * the backend that was chosen is named, with the path it opened, so a run
//    cannot switch backend silently (E11);
//  * the selection stamp (`requested`) and package name travel with the
//    record, so a page never reads an old run as proof of the new selection;
//  * the device facts are written in the dotted form the log uses, and are
//    absent until a device actually answered (E8);
//  * every failure has a reason code and a sentence.
#include "android/driver_status.h"

#include <cstdio>
#include <cstring>
#include <string>

namespace
{
    int g_failures = 0;

    void Expect(const char* what, bool got, bool want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %s, want %s\n", what, got ? "yes" : "no", want ? "yes" : "no");
        ++g_failures;
    }

    void ExpectText(const char* what, const std::string& got, const char* want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got \"%s\", want \"%s\"\n", what, got.c_str(), want);
        ++g_failures;
    }

    bool Has(const std::string& text, const char* line)
    {
        return text.find(std::string(line) + "\n") != std::string::npos;
    }
}

int main()
{
    using namespace android::driver::status;

    // ---- a loaded driver, with facts -----------------------------------------
    Record loaded;
    loaded.state = "custom";
    loaded.backend = Backend::kAdrenotools;
    loaded.path = "/data/app/lib/arm64";
    loaded.driver = "turnip-24.3";
    loaded.package = "Turnip for Adreno 6xx";
    loaded.requested = "/data/user/0/app/files/drivers/imported/turnip-24.3";
    loaded.deviceKnown = true;
    loaded.vendor = 0x5143;
    loaded.device = 0x0605;
    // 512.615 packed the way VkPhysicalDeviceProperties does.
    loaded.driverVersion = (512u << 22) | (615u << 12);
    // 1.1.128.
    loaded.apiVersion = (1u << 22) | (1u << 12) | 128u;

    const std::string text = Format(loaded);
    Expect("state line", Has(text, "state=custom"), true);
    Expect("backend line", Has(text, "backend=adrenotools"), true);
    Expect("path line", Has(text, "path=/data/app/lib/arm64"), true);
    Expect("driver line", Has(text, "driver=turnip-24.3"), true);
    Expect("package line", Has(text, "package=Turnip for Adreno 6xx"), true);
    Expect("requested line", Has(text, "requested=/data/user/0/app/files/drivers/imported/turnip-24.3"), true);
    Expect("facts line", Has(text, "vendor=0x5143 device=0x0605 version=512.615 api=1.1.128"), true);
    Expect("reason code line", Has(text, "reason_code=none"), true);
    Expect("reason line", Has(text, "reason="), true);

    // ---- the system driver, no facts yet ------------------------------------
    Record system;
    system.state = "system";
    system.backend = Backend::kSystem;
    system.path = "libvulkan.so";
    const std::string plain = Format(system);
    Expect("system state", Has(plain, "state=system"), true);
    Expect("system backend", Has(plain, "backend=system"), true);
    Expect("no facts before a device", plain.find("vendor=") == std::string::npos, true);
    Expect("driver defaults to system", Has(plain, "driver=system"), true);

    // ---- an imported driver that fell back ----------------------------------
    Record fallback;
    fallback.state = "fallback";
    fallback.backend = Backend::kSystem;
    fallback.driver = "turnip-24.3";
    fallback.requested = "/drivers/imported/turnip-24.3";
    fallback.reason = Reason::kHooksMissing;
    fallback.sentence = "the imported driver could not be opened; using the system's";
    const std::string fell = Format(fallback);
    Expect("fallback state", Has(fell, "state=fallback"), true);
    Expect("fallback code", Has(fell, "reason_code=hooks_missing"), true);
    Expect("fallback sentence", Has(fell, "reason=the imported driver could not be opened; using the system's"), true);

    // ---- unknown states never reach the file --------------------------------
    Record bogus;
    bogus.state = "active";
    Expect("unknown state becomes none", Has(Format(bogus), "state=none"), true);

    // ---- the codes round-trip ------------------------------------------------
    for (Reason reason : { Reason::kNone, Reason::kNoLoader, Reason::kHooksMissing, Reason::kOpen,
                           Reason::kVerifyVendor, Reason::kVerifyDevice, Reason::kVerifyFunction,
                           Reason::kInstance, Reason::kSurface, Reason::kNoVulkan, Reason::kPolicy })
    {
        if (ReasonOf(ReasonCode(reason)) != reason)
        {
            std::printf("FAIL reason code %s does not round-trip\n", ReasonCode(reason));
            ++g_failures;
        }
    }
    Expect("an unknown code is no reason", ReasonOf("made_up") == Reason::kNone, true);
    ExpectText("no code for none", ReasonCode(Reason::kNone), "none");

    // ---- the page's own states ----------------------------------------------
    for (const char* state : { "custom", "fallback", "failed", "system", "none" })
        Expect(state, IsKnownState(state), true);
    Expect("active is not a state", IsKnownState("active"), false);
    Expect("loaded is not a state", IsKnownState("loaded"), false);

    ExpectText("policy code", ReasonCode(Reason::kPolicy), "policy");

    // ---- backend names -------------------------------------------------------
    ExpectText("adrenotools name", BackendName(Backend::kAdrenotools), "adrenotools");
    ExpectText("icd name", BackendName(Backend::kIcd), "icd");
    ExpectText("system name", BackendName(Backend::kSystem), "system");

    if (g_failures)
    {
        std::printf("%d checks failed\n", g_failures);
        return 1;
    }
    std::printf("driver-status: all checks passed\n");
    return 0;
}
