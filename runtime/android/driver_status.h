#pragma once
// The record of what happened to the selected Vulkan driver on this run.
// Written by runtime/android/driver.cpp and read back by the Drivers page
// (DriverActivity.STATUS_FILE, DriverStatus.kt). Two tasks share it:
//
//   E11  the backend (adrenotools, plain ICD, system) is chosen in one place
//        and recorded, with its path, before the first vkCreateInstance. A run
//        that cannot find a backend records `state=none` or `state=fallback`
//        with a reason code -- never a silent switch to the system driver.
//   E8   the record also carries the selection stamp (`requested`), the
//        package name, the driver's own vendor/device/version/api answers, and
//        a reason code, so the page can explain a fallback instead of guessing.
//
// The states are the five the page knows and no others:
//
//   custom    the imported driver was opened; this is the one that is loaded
//   fallback  the imported driver failed; the system driver is in use
//   failed    the attempt failed and nothing was opened
//   system    the system driver was the selection
//   none      no Vulkan implementation could be opened at all
//
// Only `custom` means "loaded". A record whose `requested` is not the stored
// selection is not evidence for that selection, which DriverStatus.kt enforces.
//
// Pure: no Android headers, no files. The writer and the test both use it.
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>

namespace android::driver::status
{
    /** Which way into Vulkan the loader took. */
    enum class Backend
    {
        kNone,        // nothing was resolved
        kAdrenotools, // libadrenotools opened the platform loader over the driver
        kIcd,         // the driver's own library was dlopened as a plain ICD
        kSystem,      // libvulkan.so, the phone's own loader
    };

    inline const char* BackendName(Backend backend)
    {
        switch (backend)
        {
        case Backend::kAdrenotools: return "adrenotools";
        case Backend::kIcd:         return "icd";
        case Backend::kSystem:      return "system";
        case Backend::kNone:
        default:                    return "none";
        }
    }

    /**
     * Why a backend was not used, or why an opened driver was dropped. The
     * names are the contract with the app (DriverVerdict/DriverActivity rows);
     * keep them short and stable.
     */
    enum class Reason
    {
        kNone,           // no failure to report
        kNoLoader,       // this build has no libadrenotools
        kHooksMissing,   // the loader or one of its hooks is not in the apk
        kOpen,           // the library would not dlopen or has no entry point
        kVerifyVendor,   // it enumerated a GPU of another vendor
        kVerifyDevice,   // the GPU's device id is not one the package declares
        kVerifyFunction, // swapchain, image size, or a later init step is missing
        kInstance,       // vkCreateInstance failed
        kSurface,        // the window had no surface for it
        kNoVulkan,       // no Vulkan implementation exists on the device
        kPolicy,         // the GPU family's activation policy blocks a custom driver
    };

    inline const char* ReasonCode(Reason reason)
    {
        switch (reason)
        {
        case Reason::kNoLoader:       return "no_loader";
        case Reason::kHooksMissing:   return "hooks_missing";
        case Reason::kOpen:           return "dlopen";
        case Reason::kVerifyVendor:   return "verify_vendor";
        case Reason::kVerifyDevice:   return "verify_device";
        case Reason::kVerifyFunction: return "verify_function";
        case Reason::kInstance:       return "instance";
        case Reason::kSurface:        return "surface";
        case Reason::kNoVulkan:       return "no_vulkan";
        case Reason::kPolicy:         return "policy";
        case Reason::kNone:
        default:                      return "none";
        }
    }

    /** The code back to the enum; an unknown code is no reason at all. */
    inline Reason ReasonOf(const char* code)
    {
        if (!code) return Reason::kNone;
        for (Reason reason : { Reason::kNoLoader, Reason::kHooksMissing, Reason::kOpen,
                               Reason::kVerifyVendor, Reason::kVerifyDevice,
                               Reason::kVerifyFunction, Reason::kInstance, Reason::kSurface,
                               Reason::kNoVulkan, Reason::kPolicy })
        {
            if (std::strcmp(code, ReasonCode(reason)) == 0) return reason;
        }
        return Reason::kNone;
    }

    /** The five states, and nothing else. */
    inline bool IsKnownState(const char* state)
    {
        if (!state) return false;
        return std::strcmp(state, "custom") == 0 || std::strcmp(state, "fallback") == 0 ||
               std::strcmp(state, "failed") == 0 || std::strcmp(state, "system") == 0 ||
               std::strcmp(state, "none") == 0;
    }

    struct Record
    {
        const char* state = "none";
        Backend backend = Backend::kNone;
        /** The library or folder the backend opened, for the log and support. */
        std::string path;
        /** The folder name of the imported driver, or "system". */
        std::string driver = "system";
        /** The package's own name (meta.json), when the app passed one. */
        std::string package;
        /** The selected folder at start: the stamp a page matches against. */
        std::string requested;
        Reason reason = Reason::kNone;
        /** The sentence the page shows, already in its final wording. */
        std::string sentence;
        /** Set once a physical device was enumerated on this backend. */
        bool deviceKnown = false;
        uint32_t vendor = 0;
        uint32_t device = 0;
        uint32_t driverVersion = 0;
        uint32_t apiVersion = 0;
    };

    /** `key=value` lines, the form DriverStatus.kt reads. */
    inline std::string Format(const Record& record)
    {
        std::string text;
        text += std::string("state=") + (IsKnownState(record.state) ? record.state : "none") + "\n";
        text += std::string("backend=") + BackendName(record.backend) + "\n";
        text += std::string("path=") + record.path + "\n";
        text += std::string("driver=") + record.driver + "\n";
        text += std::string("package=") + record.package + "\n";
        text += std::string("requested=") + record.requested + "\n";
        if (record.deviceKnown)
        {
            char facts[160];
            // driverVersion and apiVersion are the Vulkan-packed fields; the
            // page prints them as they come, so they are written in the same
            // dotted form the log uses.
            std::snprintf(facts, sizeof facts,
                          "vendor=0x%04X device=0x%04X version=%u.%u api=%u.%u.%u\n",
                          record.vendor, record.device,
                          uint32_t(record.driverVersion >> 22) & 0x3FF,
                          uint32_t(record.driverVersion >> 12) & 0x3FF,
                          uint32_t(record.apiVersion >> 22) & 0x7F,
                          uint32_t(record.apiVersion >> 12) & 0x3FF,
                          uint32_t(record.apiVersion) & 0xFFF);
            text += facts;
        }
        text += std::string("reason_code=") + ReasonCode(record.reason) + "\n";
        text += std::string("reason=") + record.sentence + "\n";
        return text;
    }
}
