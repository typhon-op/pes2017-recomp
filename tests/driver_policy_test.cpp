// What a selected custom driver must prove before PES uses it, without a GPU.
//
// runtime/android/driver_policy.h holds the rule presenter.cpp applies after an
// imported driver has loaded. The contract these tests pin down:
//
//  * only the renderer's own requirements are checked: identity (vendor, and
//    the package's declared device ids), hardware, swapchain, image size;
//  * optional capabilities -- dynamic rendering, extended dynamic state, a
//    Vulkan 1.3 instance, BC or ASTC sampling -- are NOT reasons to reject a
//    driver, because the renderer has a classic render-pass path and a software
//    BC decoder;
//  * a wrong vendor or a GPU outside the package's declared ids is rejected;
//  * missing required functionality, and a failure at any initialisation stage,
//    means the system driver is opened instead;
//  * the system driver itself is never "fallen back from", and every failure
//    has a sentence for the status line and log.
#include "android/driver_policy.h"

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <initializer_list>

namespace
{
    int g_failures = 0;

    void Expect(const char* what, bool got, bool want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %s, want %s\n", what, got ? "yes" : "no", want ? "yes" : "no");
        ++g_failures;
    }

    void ExpectCheck(const char* what, android::driver::policy::Check got,
                     android::driver::policy::Check want)
    {
        if (got == want) return;
        std::printf("FAIL %s: got %d, want %d\n", what, int(got), int(want));
        ++g_failures;
    }
}

int main()
{
    using namespace android::driver::policy;

    // A driver that answers with the right vendor and device, presents, and has
    // full-size images. Nothing here describes dynamic rendering, extended
    // dynamic state, a Vulkan version or a compressed-texture format: a usable
    // driver must not be asked for them.
    auto usable = [] {
        Capabilities caps{};
        caps.expectedVendor = 0x13B5;
        caps.vendorID = 0x13B5;
        caps.deviceID = 0x70001000;
        caps.deviceName = "Mali-G78";
        caps.hasSwapchain = true;
        caps.maxImageDimension2D = 8192;
        return caps;
    };

    // ---- an otherwise matching driver is not rejected for missing optional
    //      capabilities (none of them exist in Capabilities at all) -----------
    ExpectCheck("a matching driver with no optional capabilities is usable",
                Verify(usable()), Check::kNone);
    Expect("a usable driver is kept", ShouldFallBack(true, Verify(usable())), false);

    // ---- identity is still mandatory ---------------------------------------
    {
        Capabilities caps = usable();
        caps.vendorID = 0x5143;   // an Adreno answered a Mali package
        ExpectCheck("the wrong vendor is rejected", Verify(caps), Check::kIdentification);
        Expect("the wrong vendor falls back", ShouldFallBack(true, Verify(caps)), true);
    }
    {
        const uint32_t declared[] = { 0x70001000, 0x70002000 };
        Capabilities caps = usable();
        caps.expectedDevices = declared;
        caps.expectedDeviceCount = 2;
        caps.deviceID = 0x70002000;
        ExpectCheck("a declared device id is accepted", Verify(caps), Check::kNone);
        caps.deviceID = 0x99999999;
        ExpectCheck("a device outside the package's ids is rejected",
                    Verify(caps), Check::kIdentification);
    }
    {
        Capabilities caps = usable();
        caps.deviceName = "SwiftShader Device";
        ExpectCheck("a software rasteriser is rejected", Verify(caps), Check::kIdentification);
        caps.deviceName = "";
        ExpectCheck("a driver that names no GPU is rejected", Verify(caps), Check::kIdentification);
    }

    // ---- only the renderer's required functionality ------------------------
    {
        Capabilities caps = usable();
        caps.hasSwapchain = false;
        ExpectCheck("no swapchain is a required-function failure",
                    Verify(caps), Check::kRequiredFunction);
        Expect("a required-function failure falls back", ShouldFallBack(true, Verify(caps)), true);
    }
    {
        Capabilities caps = usable();
        caps.maxImageDimension2D = 1024;
        ExpectCheck("images too small for a 1280-wide frame are a required-function failure",
                    Verify(caps), Check::kRequiredFunction);
    }

    // ---- failures at each initialisation stage fall back -------------------
    for (Check check : { Check::kInstance, Check::kSurface, Check::kDevice,
                         Check::kIdentification, Check::kRequiredFunction })
    {
        Expect("a failed custom driver falls back", ShouldFallBack(true, check), true);
        Expect("the failure is recognised", Failed(check), true);
        Expect("the system driver has nothing to fall back to", ShouldFallBack(false, check), false);
    }
    Expect("a working custom driver is kept", ShouldFallBack(true, Check::kNone), false);
    Expect("no failure is no failure", Failed(Check::kNone), false);

    // ---- the package's declared ids are parsed the way the app sends them --
    {
        uint32_t ids[8]{};
        Expect("a comma-separated list is parsed",
               ParseDeviceIds("0x70001000, 13B5;5143", ids, 8) == 3, true);
        Expect("hex values survive", ids[0] == 0x70001000 && ids[1] == 0x13B5 && ids[2] == 0x5143, true);
        Expect("no declaration parses to none", ParseDeviceIds("", ids, 8) == 0, true);
        Expect("a null declaration parses to none", ParseDeviceIds(nullptr, ids, 8) == 0, true);
        Expect("malformed entries are skipped, not read as zero",
               ParseDeviceIds("zzz,0x1234", ids, 8) == 1 && ids[0] == 0x1234, true);
    }

    // ---- activation is a separate decision from recognition (P4) -----------
    Expect("Adreno activation is permitted",
           AllowsCustomActivation(FamilyOf("adreno")), true);
    Expect("Mali activation is blocked", AllowsCustomActivation(FamilyOf("mali")), false);
    Expect("PowerVR activation is blocked", AllowsCustomActivation(FamilyOf("powervr")), false);
    Expect("Xclipse activation is blocked", AllowsCustomActivation(FamilyOf("xclipse")), false);
    Expect("a missing family is blocked", AllowsCustomActivation(FamilyOf(nullptr)), false);
    Expect("an unknown family is blocked", AllowsCustomActivation(FamilyOf("radeon")), false);

    // ---- every failure has a sentence for the status line and log ----------
    for (Check check : { Check::kNone, Check::kInstance, Check::kSurface, Check::kDevice,
                         Check::kIdentification, Check::kRequiredFunction })
    {
        const char* text = Describe(check);
        if (!text || !text[0] || !std::strcmp(text, "unknown"))
        {
            std::printf("FAIL a state has no description\n");
            ++g_failures;
        }
    }

    if (g_failures)
    {
        std::printf("%d failure(s)\n", g_failures);
        return 1;
    }
    std::printf("driver policy: all checks passed\n");
    return 0;
}
