// Which Vulkan the process talks to.
//
// Android's own libvulkan.so is a loader in front of the vendor driver, and
// an application cannot tell it to use another one: the ICD list lives in
// /vendor. On Adreno hardware the vendor driver is usually the reason a
// recompiled Xbox 360 title runs badly -- or not at all -- and Mesa's Turnip
// is the reason it runs. Players import it as a zip, and this file is what
// loads it.
//
// Three ways in, tried in order:
//
//   1. libadrenotools. It makes the *platform* loader open the imported
//      driver, so Android's own WSI -- surfaces, swapchains, the buffer queue
//      -- still sits above it. This is the path that works everywhere, and
//      the one the build fetches (android/fetch_deps.sh).
//   2. The driver on its own, as a plain ICD: dlopen and ask for
//      vk_icdGetInstanceProcAddr. Some Turnip builds carry their own Android
//      WSI and work like this; those that leave WSI to the platform loader
//      will fail to present, and the run falls back.
//   3. The system's libvulkan.so, which is what a build with no imported
//      driver uses.
//
// A chosen driver that does not load is never silent: the app says so on the
// driver screen, and the run carries on with the system's.
#ifdef PES17_ANDROID

#include "android.h"
#include "driver_policy.h"
#include "driver_status.h"

namespace driver_status = android::driver::status;
#include "../log.h"

#include <dlfcn.h>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <sys/stat.h>
#include <sys/types.h>

#include <cstring>
#include <mutex>
#include <string>

#if PES17_HAVE_ADRENOTOOLS
#include <adrenotools/driver.h>
#endif

namespace
{
    std::mutex g_lock;
    std::string g_directory;      // where the zip was unpacked, or empty
    std::string g_libraryName;    // "libvulkan_freedreno.so", from meta.json
    std::string g_identity = "system";   // the imported driver's folder name, for cache keys
    std::string g_description = "not opened yet";
    bool g_customFailed = false;
    void* g_handle = nullptr;
    void* g_getInstanceProcAddr = nullptr;

    // The record (runtime/android/driver_status.h). The backend is decided
    // once, in Open(), before anything asks for vkCreateInstance; the facts
    // are filled in later from the physical device that backend enumerated.
    driver_status::Backend g_backend = driver_status::Backend::kNone;
    std::string g_backendPath;
    driver_status::Reason g_reason = driver_status::Reason::kNone;
    std::string g_sentence;
    bool g_recorded = false;      // a record exists for this run
    std::string g_requested;      // the selected folder at start, kept across a fallback
    std::string g_recordedState = "none";
    bool g_deviceKnown = false;
    uint32_t g_vendor = 0, g_device = 0, g_driverVersion = 0, g_apiVersion = 0;

    // The Android Vulkan HAL, as hardware/hwvulkan.h declares it. Declared
    // here rather than included: the NDK does not ship those headers, and all
    // that is needed of them is the layout of two structures that have not
    // changed since Android 7.
    struct hw_module_methods_t;
    struct hw_device_t;

    struct hw_module_t
    {
        uint32_t tag;
        uint16_t module_api_version;
        uint16_t hal_api_version;
        const char* id;
        const char* name;
        const char* author;
        hw_module_methods_t* methods;
        void* dso;
        uint64_t reserved[32 - 7];
    };

    struct hw_module_methods_t
    {
        int (*open)(const hw_module_t* module, const char* id, hw_device_t** device);
    };

    struct hw_device_t
    {
        uint32_t tag;
        uint32_t version;
        hw_module_t* module;
        uint64_t reserved[12];
        int (*close)(hw_device_t* device);
    };

    struct hwvulkan_device_t
    {
        hw_device_t common;
        void* EnumerateInstanceExtensionProperties;
        void* CreateInstance;
        void* GetInstanceProcAddr;
    };

    // Every entry point a Vulkan implementation may offer the caller, in the
    // order they are worth trying. vk_icdGetInstanceProcAddr is the ICD
    // interface; vkGetInstanceProcAddr is what a loader exports.
    void* EntryPoint(void* handle, std::string& how)
    {
        if (!handle) return nullptr;

        if (void* icd = dlsym(handle, "vk_icdGetInstanceProcAddr"))
        {
            // Telling the driver which ICD interface version the "loader"
            // speaks is optional, and drivers that have it behave better for
            // having been asked.
            using Negotiate = int (*)(uint32_t*);
            if (auto negotiate = reinterpret_cast<Negotiate>(dlsym(handle, "vk_icdNegotiateLoaderICDInterfaceVersion")))
            {
                uint32_t version = 5;
                negotiate(&version);
                LOGI("driver: ICD interface version %u", version);
            }
            how = "vk_icdGetInstanceProcAddr";
            return icd;
        }
        if (void* plain = dlsym(handle, "vkGetInstanceProcAddr"))
        {
            how = "vkGetInstanceProcAddr";
            return plain;
        }
        // The Android Vulkan HAL: a hw_module_t under the symbol HMI, opened
        // to get at its GetInstanceProcAddr.
        if (void* hmi = dlsym(handle, "HMI"))
        {
            auto* module = static_cast<hw_module_t*>(hmi);
            hw_device_t* device = nullptr;
            if (module->methods && module->methods->open &&
                module->methods->open(module, "vk0", &device) == 0 && device)
            {
                auto* vulkan = reinterpret_cast<hwvulkan_device_t*>(device);
                if (vulkan->GetInstanceProcAddr)
                {
                    how = "the Android Vulkan HAL";
                    return vulkan->GetInstanceProcAddr;
                }
            }
        }
        return nullptr;
    }

    std::string JoinPath(const std::string& directory, const std::string& name)
    {
        if (directory.empty()) return name;
        if (directory.back() == '/') return directory + name;
        return directory + "/" + name;
    }

    // With a trailing slash, which is how libadrenotools wants its paths.
    std::string AsDirectory(const std::string& path)
    {
        if (path.empty() || path.back() == '/') return path;
        return path + "/";
    }

    // Every early refusal inside adrenotools_open_libvulkan is a bare
    // "return nullptr" with no dlerror set, which is why a failure there
    // reads as "no reason given". Two of them are about directories that
    // have to exist before the call: the one it writes the patched driver
    // into, and the one it redirects the driver's own file writes to. So
    // they are made here, and everything it is about to be told is checked
    // and said out loud first.
    bool MakeDirectory(const std::string& path)
    {
        if (path.empty()) return false;
        std::string without = path;
        while (without.size() > 1 && without.back() == '/') without.pop_back();
        if (::mkdir(without.c_str(), 0700) == 0) return true;
        return errno == EEXIST;
    }

    bool Exists(const std::string& path)
    {
        struct stat info{};
        return ::stat(path.c_str(), &info) == 0;
    }

    // The loader and the hooks it dlopens by name. A build without them cannot
    // load anything, and the record says which one was missing.
    bool HaveHooks(const std::string& hooks)
    {
        for (const char* hook : { "libmain_hook.so", "libhook_impl.so" })
            if (!Exists(hooks + hook)) return false;
        return true;
    }

    // A folder name, for the cache key and the driver line.
    std::string Basename(const std::string& path)
    {
        std::string trimmed = path;
        while (trimmed.size() > 1 && trimmed.back() == '/') trimmed.pop_back();
        const size_t slash = trimmed.find_last_of('/');
        return slash == std::string::npos ? trimmed : trimmed.substr(slash + 1);
    }

    /**
     * What happened to the driver on this run: the Drivers page reads it back
     * to say that an imported driver failed rather than leaving a silent
     * fallback (or a crash) as the only evidence. Best effort: a run never
     * depends on it.
     *
     * Every field is in the record, not only the state: the backend and the
     * path it opened (E11), the selection stamp, the package and the driver's
     * own facts (E8). The write is atomic -- a page reading while the run
     * starts sees the old record or the new one, never half of either.
     */
    void WriteStatus(const char* state, driver_status::Reason reason, const std::string& sentence)
    {
        g_reason = reason;
        g_sentence = sentence;
        g_recordedState = state;
        g_recorded = true;

        // The line in game.log, which is the record's other copy: a support
        // report always has the backend that was chosen and what it opened.
        LOGI("driver: state=%s backend=%s path=%s driver=%s reason=%s", state,
             driver_status::BackendName(g_backend), g_backendPath.c_str(), g_identity.c_str(),
             driver_status::ReasonCode(reason));

        const char* path = ::getenv("PES17_DRIVER_STATUS");
        if (!path || !path[0]) return;

        driver_status::Record record;
        record.state = state;
        record.backend = g_backend;
        record.path = g_backendPath;
        record.driver = g_identity;
        if (const char* package = ::getenv("PES17_DRIVER_PACKAGE")) record.package = package;
        record.requested = g_requested;
        record.reason = reason;
        record.sentence = sentence;
        record.deviceKnown = g_deviceKnown;
        record.vendor = g_vendor;
        record.device = g_device;
        record.driverVersion = g_driverVersion;
        record.apiVersion = g_apiVersion;
        const std::string text = driver_status::Format(record);

        const std::string final(path);
        const std::string temporary = final + ".tmp";
        std::FILE* file = std::fopen(temporary.c_str(), "wb");
        if (!file) return;
        std::fwrite(text.data(), 1, text.size(), file);
        const bool written = std::fclose(file) == 0;
        if (!written || std::rename(temporary.c_str(), final.c_str()) != 0)
        {
            std::remove(temporary.c_str());
        }
    }

    /** Rewrites the record with the facts a device answered, if one did. */
    void RewriteWithFacts()
    {
        if (!g_recorded) return;
        WriteStatus(g_recordedState.c_str(), g_reason, g_sentence);
    }

    // Android's own loader in front of the vendor driver. Kept apart so the
    // fallback below opens exactly what a build with no imported driver opens.
    void* OpenSystem(std::string& error)
    {
        std::string how;
        for (const char* name : { "libvulkan.so", "libvulkan.so.1" })
        {
            g_handle = dlopen(name, RTLD_NOW | RTLD_LOCAL);
            if (!g_handle) continue;
            g_getInstanceProcAddr = EntryPoint(g_handle, how);
            if (g_getInstanceProcAddr)
            {
                g_description = std::string("the system's ") + name;
                g_backend = driver_status::Backend::kSystem;
                g_backendPath = name;
                LOGI("driver: %s", g_description.c_str());
                return g_getInstanceProcAddr;
            }
            dlclose(g_handle);
            g_handle = nullptr;
        }
        const char* why = dlerror();
        error = std::string("no Vulkan on this device (") + (why ? why : "libvulkan.so is missing") + ")";
        g_description = "none";
        LOGE("driver: %s", error.c_str());
        return nullptr;
    }
}

void android::driver::Select(const char* directory, const char* libraryName)
{
    std::lock_guard lock(g_lock);
    g_directory = directory ? directory : "";
    g_libraryName = libraryName ? libraryName : "";
    g_requested = g_directory;
    g_identity = (g_directory.empty() || g_libraryName.empty()) ? "system" : Basename(g_directory);
    if (g_directory.empty() || g_libraryName.empty())
        LOGI("driver: the system's Vulkan");
    else
        LOGI("driver: %s from %s", g_libraryName.c_str(), g_directory.c_str());
}

const std::string& android::driver::Description() { return g_description; }
const std::string& android::driver::SelectedIdentity() { return g_identity; }
bool android::driver::CustomDriverFailed() { return g_customFailed; }
bool android::driver::UsingCustom() { return !g_directory.empty() && !g_libraryName.empty(); }

void* android::driver::Open(std::string& error)
{
    std::lock_guard lock(g_lock);
    if (g_getInstanceProcAddr) return g_getInstanceProcAddr;

    const Paths& paths = GetPaths();
    std::string how;

    // E11: the one place a backend is chosen. Nothing here is deferred to a
    // later call: when Open returns, the record already names the backend, its
    // path and why it could not be used, and the instance that follows is
    // created on that backend. The only later change is FallBackToSystem(),
    // which rewrites the same record and says so.
    g_backend = driver_status::Backend::kNone;
    g_backendPath.clear();
    g_reason = driver_status::Reason::kNone;
    g_sentence.clear();
    if (!g_requested.empty() || g_directory.empty()) g_requested = g_directory;

    if (!g_directory.empty() && !g_libraryName.empty())
    {
        // P4: activation is not recognition. Only Adreno has a loader path this
        // project has verified, so a custom driver for any other family is
        // refused here, before any dlopen. The app passes the family key in
        // PES17_DRIVER_ACTIVATION; a missing or unknown value is refused too.
        const policy::Family family = policy::FamilyOf(::getenv("PES17_DRIVER_ACTIVATION"));
        if (!policy::AllowsCustomActivation(family))
        {
            g_customFailed = true;
            g_reason = driver_status::Reason::kPolicy;
            LOGW("driver: activation is blocked for GPU family %s; using the system's",
                 ::getenv("PES17_DRIVER_ACTIVATION") ? ::getenv("PES17_DRIVER_ACTIVATION") : "unknown");
        }
        else
        {
#if PES17_HAVE_ADRENOTOOLS
        // The imported driver, loaded so that Android's WSI stays above it.
        // The temporary folder is where the loader writes the patched copy of
        // the driver, and the redirect folder is where a driver that wants to
        // write beside itself ends up (Turnip's debug files, a shader dump).
        const std::string temporary = AsDirectory(paths.cache) + "driver_tmp/";
        const std::string redirect = AsDirectory(paths.files) + "driver_files/";
        if (!MakeDirectory(temporary))
            LOGW("driver: could not make %s", temporary.c_str());
        if (!MakeDirectory(redirect))
            LOGW("driver: could not make %s", redirect.c_str());

        // The hook libraries are dlopened by name out of the apk's own
        // library directory. If the build did not package them there is
        // nothing adrenotools can do, and it will not say so itself.
        const std::string hooks = AsDirectory(paths.nativeLib);
        for (const char* hook : { "libmain_hook.so", "libhook_impl.so" })
        {
            if (!Exists(hooks + hook))
                LOGW("driver: %s%s is missing -- it is not in this apk, so the imported"
                     " driver cannot be loaded", hooks.c_str(), hook);
        }
        if (!Exists(AsDirectory(g_directory) + g_libraryName))
            LOGW("driver: %s%s is not there", AsDirectory(g_directory).c_str(),
                 g_libraryName.c_str());

        g_handle = adrenotools_open_libvulkan(
            RTLD_NOW | RTLD_LOCAL,
            ADRENOTOOLS_DRIVER_CUSTOM | ADRENOTOOLS_DRIVER_FILE_REDIRECT,
            temporary.c_str(), paths.nativeLib.c_str(),
            AsDirectory(g_directory).c_str(), g_libraryName.c_str(),
            redirect.c_str(), nullptr);
        if (g_handle)
        {
            g_getInstanceProcAddr = EntryPoint(g_handle, how);
            if (g_getInstanceProcAddr)
            {
                g_description = g_libraryName + " (adrenotools, " + how + ")";
                g_backend = driver_status::Backend::kAdrenotools;
                g_backendPath = hooks;
                LOGI("driver: %s", g_description.c_str());
                WriteStatus("custom", driver_status::Reason::kNone, g_description);
                return g_getInstanceProcAddr;
            }
            dlclose(g_handle);
            g_handle = nullptr;
        }
        // Its refusals are silent, so the reason is worth narrowing down.
        g_reason = HaveHooks(hooks) ? driver_status::Reason::kOpen : driver_status::Reason::kHooksMissing;
        const char* err = dlerror();
        LOGW("driver: adrenotools could not load %s (%s); driver dir %s, hooks %s,"
             " redirect %s", g_libraryName.c_str(),
             err ? err : "it refused before opening anything",
             Exists(AsDirectory(g_directory) + g_libraryName) ? "ok" : "MISSING",
             Exists(hooks + "libmain_hook.so") ? "ok" : "MISSING",
             Exists(redirect) ? "ok" : "MISSING");
#endif
        // Straight dlopen. A driver that carries its own Android WSI works;
        // one that expects the platform loader above it will not present, and
        // the presenter's own checks send the run back to the system driver.
        const std::string path = JoinPath(g_directory, g_libraryName);
        g_handle = dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
        if (g_handle)
        {
            g_getInstanceProcAddr = EntryPoint(g_handle, how);
            if (g_getInstanceProcAddr)
            {
                g_description = g_libraryName + " (" + how + ")";
                g_backend = driver_status::Backend::kIcd;
                g_backendPath = path;
                LOGI("driver: %s, loaded directly", g_description.c_str());
                WriteStatus("custom", driver_status::Reason::kNone, g_description);
                return g_getInstanceProcAddr;
            }
            g_reason = driver_status::Reason::kOpen;
            LOGW("driver: %s has no Vulkan entry point", path.c_str());
            dlclose(g_handle);
            g_handle = nullptr;
        }
        else
        {
            const char* why = dlerror();
            LOGW("driver: %s would not load (%s)", path.c_str(), why ? why : "?");
#if !PES17_HAVE_ADRENOTOOLS
            // Worth spelling out, because the message above names a missing
            // system library and reads like the driver's fault. It is not:
            // a Turnip build links against libcutils and the rest of
            // /system/lib64, which an app's own linker namespace cannot see.
            // Giving it a namespace that can is the whole job of
            // libadrenotools, and this build was made without it.
            LOGW("driver: this build has no libadrenotools, so an imported driver can only be"
                 " loaded if it needs nothing from /system -- which a Turnip build does."
                 " Run android/fetch_deps.sh and build again.");
            g_reason = driver_status::Reason::kNoLoader;
#endif
        }
        g_customFailed = true;
        if (g_reason == driver_status::Reason::kNone) g_reason = driver_status::Reason::kOpen;
        }
    }

    // The system's loader.
    if (void* entry = OpenSystem(error))
    {
        if (UsingCustom())
            WriteStatus("fallback", g_reason,
                        g_reason == driver_status::Reason::kPolicy
                            ? "activation is not permitted for this GPU family; using the system's"
                            : "the imported driver could not be opened; using the system's");
        else
            WriteStatus("system", driver_status::Reason::kNone, g_description);
        return entry;
    }
    WriteStatus("none", driver_status::Reason::kNoVulkan, error);
    return nullptr;
}

bool android::driver::FallBackToSystem(std::string& error)
{
    std::lock_guard lock(g_lock);
    // The imported driver is dropped on purpose. Its instance failed to come up
    // (or no device appeared), so nothing is left half-selected: the selection
    // the player made stays in the app's settings, and the next run tries it
    // again, but this run is the phone's own Vulkan from here on.
    g_customFailed = true;
    g_directory.clear();
    g_libraryName.clear();
    g_identity = "system";
    g_handle = nullptr;
    g_getInstanceProcAddr = nullptr;
    if (void* entry = OpenSystem(error))
    {
        WriteStatus("fallback", g_reason, g_sentence.empty()
                        ? "the imported driver failed after loading; the system's is in use"
                        : g_sentence.c_str());
        return true;
    }
    WriteStatus("none", driver_status::Reason::kNoVulkan, error);
    return false;
}

const char* android::driver::BackendName()
{
    std::lock_guard lock(g_lock);
    return driver_status::BackendName(g_backend);
}

void android::driver::RecordDevice(uint32_t vendorID, uint32_t deviceID, uint32_t driverVersion,
                                   uint32_t apiVersion)
{
    std::lock_guard lock(g_lock);
    if (!g_recorded) return;
    g_deviceKnown = true;
    g_vendor = vendorID;
    g_device = deviceID;
    g_driverVersion = driverVersion;
    g_apiVersion = apiVersion;
    RewriteWithFacts();
}

void android::driver::RecordFailure(const char* code, const char* sentence)
{
    std::lock_guard lock(g_lock);
    g_reason = driver_status::ReasonOf(code);
    g_sentence = sentence ? sentence : "";
    WriteStatus("failed", g_reason, g_sentence);
}

void android::driver::ConfirmGoodFrame()
{
    std::lock_guard lock(g_lock);
    // Once per process: the first frame that reached the screen is the proof.
    static bool confirmed = false;
    if (confirmed) return;
    confirmed = true;
    const char* path = ::getenv("PES17_DRIVER_LAUNCH");
    if (!path || !path[0]) return;
    if (std::remove(path) == 0)
        LOGI("driver: the first rendered frame was presented; launch marker cleared");
}

#endif  // PES17_ANDROID
