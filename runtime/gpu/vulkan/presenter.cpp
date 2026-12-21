#include "presenter.h"
#include "stage0_diagnostics.h"
#include "../../diagnostics.h"
#include "../../env.h"
#include "../../display_clock.h"
#include "../../frame_rate.h"
#include "../../log.h"
#include "../../pacing.h"
#include "../../crash.h"
#include "../../platform.h"
#include "../../console.h"
#include "../../stutters.h"
#include "../../signin.h"
#include "../../online/service.h"
#ifdef PES17_ANDROID
#include "../../android/driver_policy.h"
#endif

#include <cstdlib>

#if !defined(PES17_HAVE_VULKAN) || (!defined(PES17_USE_SDL) && !defined(PES17_ANDROID))
// Without a loader or a window system there is nothing to present to; the rest
// of the runtime carries on headless.
bool     vk::Start()           { return false; }
void     vk::StopPresenting()  {}
void     vk::Stop()            {}
void     vk::ShowImage(void*, uint32_t, uint32_t, uint64_t) {}
void     vk::WaitUntilTaken(uint64_t) {}
uint64_t vk::GuestBlankPeriod() { return 0; }
bool     vk::Running()         { return false; }
uint64_t vk::PresentedFrames() { return 0; }
std::string vk::PresenterReport() { return "presenter: none (headless build)\n"; }
#else

#include <atomic>
#include <condition_variable>
#include <cstdlib>
#include <cstring>
#include <cmath>
#include <deque>
#include <mutex>
#include <shared_mutex>
#include <thread>
#include <chrono>
#include <algorithm>
#include <utility>
#include <vector>

#include "capture.h"
#include "pipeline.h"
#include "renderer.h"

#ifdef PES17_USE_SDL
#include <SDL3/SDL.h>
#include <SDL3/SDL_vulkan.h>
#endif
#ifdef PES17_ANDROID
#include <android/native_window.h>
#include "../../android/android.h"
// The surface extension's declarations. A build that loads Vulkan at run
// time has had this already (loader.h); one that links it has not.
#ifndef VK_USE_PLATFORM_ANDROID_KHR
#define VK_USE_PLATFORM_ANDROID_KHR 1
#endif
#endif
#include <vulkan/vulkan.h>
#include "loader.h"
#include "util.h"
#include "upscaler.h"
#include "framegen.h"

namespace
{
    constexpr uint32_t kWidth = 1280;
    constexpr uint32_t kHeight = 720;
    constexpr uint32_t kFramesInFlight = 2;

    struct Frame
    {
        VkCommandBuffer commands = VK_NULL_HANDLE;
        VkSemaphore acquired = VK_NULL_HANDLE;
        VkSemaphore rendered = VK_NULL_HANDLE;
        VkFence inFlight = VK_NULL_HANDLE;
    };

    struct Presenter
    {
#ifdef PES17_USE_SDL
        SDL_Window* window = nullptr;
#endif
#ifdef PES17_ANDROID
        // The surface the activity owns. It goes away every time the player
        // leaves the game and comes back as a different one; `generation`
        // is how the loop notices.
        ANativeWindow* nativeWindow = nullptr;
        uint64_t generation = 0;
#endif
        VkInstance instance = VK_NULL_HANDLE;
        VkSurfaceKHR surface = VK_NULL_HANDLE;
        VkPhysicalDevice physical = VK_NULL_HANDLE;
        VkDevice device = VK_NULL_HANDLE;
        uint32_t queueFamily = 0;
        VkQueue queue = VK_NULL_HANDLE;

        VkSwapchainKHR swapchain = VK_NULL_HANDLE;
        VkFormat swapchainFormat = VK_FORMAT_UNDEFINED;
        VkExtent2D extent{ kWidth, kHeight };
        std::vector<VkImage> images;
        // The window changed size, or the swapchain said it no longer fits:
        // remade before the next frame. A window of no size -- minimised -- has
        // nothing to remake it for, and frames are skipped until it has one.
        bool remakeSwapchain = false;
        // The surface reports a rotation this renderer does not apply, and
        // the swapchain was made with identity on purpose (see below). Vulkan
        // answers every acquire and every present with SUBOPTIMAL for as long
        // as that is true, which is correct and permanent -- it must not be
        // read as "remake me".
        bool suboptimalIsExpected = false;
        bool fullscreen = false;
        uint64_t swapchainsMade = 0;

        VkCommandPool pool = VK_NULL_HANDLE;
        Frame frames[kFramesInFlight]{};
        uint32_t frameIndex = 0;

        // The sign-in screen (signin.h), laid over the frame while it is open:
        // its picture, the image it is copied to and the buffer it goes by.
        struct Overlay
        {
            signin::Image picture;
            VkImage image = VK_NULL_HANDLE;
            VkDeviceMemory imageMemory = VK_NULL_HANDLE;
            VkBuffer staging = VK_NULL_HANDLE;
            VkDeviceMemory stagingMemory = VK_NULL_HANDLE;
            void* mapped = nullptr;
            uint32_t width = 0, height = 0;
            uint64_t uploaded = 0;       // the picture's version the image holds
            bool everUploaded = false;
        } overlay;

        std::thread worker;
        std::atomic<bool> running{ false };
        std::atomic<bool> ready{ false };
        std::atomic<uint64_t> presented{ 0 };
        // What each present showed, for PresenterReport: the frame through the upscaler, the frame
        // through the plain blit, a present with nothing to show, and frames let go unshown.
        std::atomic<uint64_t> upscaledPresents{ 0 }, blitPresents{ 0 }, emptyPresents{ 0 }, droppedFrames{ 0 };
        // Stage 0.1 read-only diagnostics (never read by rendering or pacing logic).
        std::atomic<uint64_t> stage0PresentAttempts{ 0 };      // incremented before vkQueuePresentKHR
        std::atomic<uint64_t> stage0SuccessfulPresents{ 0 };   // vkQueuePresentKHR returned VK_SUCCESS or VK_SUBOPTIMAL_KHR
        std::atomic<bool> stage0HasPresentResult{ false };
        std::atomic<int> stage0LastPresentResult{ int(VK_SUCCESS) };
        std::atomic<uint64_t> stage0QueueSubmitAttempts{ 0 };  // incremented before presenter primary vkQueueSubmit
        std::atomic<bool> stage0HasQueueSubmitResult{ false };
        std::atomic<int> stage0LastQueueSubmitResult{ int(VK_SUCCESS) };
        uint32_t stage0InstanceApiVersion = VK_API_VERSION_1_0;
        bool stage0HasGetProps2Ext = false;
        std::mutex stage0FrameLock;
        vk::stage0::FrameTimeRing stage0Frames;                // present-path completion intervals (not display FPS)
        uint64_t stage0LastPresentPathNs = 0;

        // The frames the renderer has finished and the window has not shown
        // yet, oldest first. Each is shown once, in order: the window used to
        // show whichever frame was newest when the title asked for a present,
        // and a frame finishing about then was shown twice or never.
        struct Queued
        {
            VkImage image = VK_NULL_HANDLE;
            uint32_t width = 0, height = 0;
            uint64_t serial = 0;
        };
        std::mutex lock;
        std::condition_variable wake, takenWake, spaceWake;
        std::deque<Queued> frameQueue;
        uint64_t taken = 0;                  // the last frame copied out or let go
        std::atomic<uint64_t> lastQueued{ 0 };

        // When each present reaches the screen (VK_KHR_present_wait), from a
        // thread of its own, which is what the guest's blank follows.
        bool presentWait = false;
        PFN_vkWaitForPresentKHR waitForPresent = nullptr;
        std::thread waiter;
        std::mutex waitLock;
        std::condition_variable waitWake;
        std::deque<uint64_t> waiting;        // present ids not yet seen on screen
        // Held shared while waiting on the swapchain, exclusive to replace it.
        std::shared_mutex swapchainLife;

        // The display's clock, as the presents reaching it measure it.
        double nominalNs = 0;                // from the display mode; 0 = not followed
        double periodNs = 0;
        int64_t lastShownNs = -1;
        uint64_t lastShownId = 0;
        bool exactRate = false;              // the display mode gave its rate exactly
        double buffered = 1.0;               // frames queued behind the one on screen
        uint64_t shownOnTime = 0, stretched = 0;
        uint64_t behindCount[4]{};           // 0, 1, 2, 3+ frames behind at each
        std::atomic<uint64_t> guestPeriodNs{ 0 };
        std::atomic<int64_t> guestPeriodAt{ 0 };

        // Pacing (tfix5, pacing.h). Display timing is optional: the measured
        // clock in display_clock.h is the FIFO fallback, and 0 here means the
        // driver was not asked. Read once as the run starts.
        bool displayTiming = false;
        PFN_vkGetRefreshCycleDurationGOOGLE getRefreshCycleDuration = nullptr;
        PFN_vkGetPastPresentationTimingGOOGLE getPastPresentationTiming = nullptr;
        double displayPeriodNs = 0;          // the driver's refresh cycle
        int64_t timingPhaseNs = 0;           // an actual present, driver's clock
        int64_t timingNextNs = 0;            // the boundary asked for last
        int64_t timingTargetNs = 0;          // the frame timeline's last target
        int64_t timingPolledNs = 0;
        bool timingTimebase = false;         // actual times match steady_clock
        pacing::Mode pacingMode = pacing::Mode::Auto;
        pacing::Strategy pacingStrategy = pacing::Strategy::Original;
        bool tracePacing = false;
        uint64_t traceCount = 0, traceLastId = 0;
        int64_t traceLastNs = 0, traceGridNs = 0;
        int64_t traceMinNs = 0, traceMaxNs = 0, traceSumNs = 0;
        int64_t tracePhaseMin = 0, tracePhaseMax = 0;
        uint64_t traceIntervals = 0;
        uint64_t traceBlanks[5]{};
        bool traceHaveGrid = false, traceHaveInterval = false, traceHavePhase = false;
    };

    Presenter g;

    bool Check(VkResult r, const char* what)
    {
        if (r == VK_SUCCESS) return true;
        LOGW("vulkan: %s failed (%d)", what, int(r));
        return false;
    }

    // Under VK_INSTANCE_LAYERS=VK_LAYER_KHRONOS_validation, what the layer
    // reports goes into this log. Left to itself it prints to stdout, which
    // is block-buffered into a file and never flushed at this runtime's exit:
    // a run with a hundred errors read as a clean one.
    std::atomic<uint64_t> g_validationMessages{ 0 };
    VkDebugUtilsMessengerEXT g_messenger = VK_NULL_HANDLE;

    VKAPI_ATTR VkBool32 VKAPI_CALL Validation(VkDebugUtilsMessageSeverityFlagBitsEXT severity,
                                              VkDebugUtilsMessageTypeFlagsEXT,
                                              const VkDebugUtilsMessengerCallbackDataEXT* data,
                                              void*)
    {
        const uint64_t n = g_validationMessages.fetch_add(1, std::memory_order_relaxed);
        if (n < 500)
            LOGW("validation %s: %s",
                 severity >= VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT ? "error" : "warning",
                 data && data->pMessage ? data->pMessage : "?");
        return VK_FALSE;
    }

    bool Validating()
    {
        const char* layers = std::getenv("VK_INSTANCE_LAYERS");
        return layers && std::strstr(layers, "validation");
    }

    // Whether the installed loader/driver offers an instance-level extension
    // (VK_KHR_get_physical_device_properties2, VK_KHR_maintenance1 ...).
    bool InstanceHasExtension(const char* name)
    {
        uint32_t count = 0;
        if (vkEnumerateInstanceExtensionProperties(name, &count, nullptr) != VK_SUCCESS || !count)
            return false;
        std::vector<VkExtensionProperties> offered(count);
        if (vkEnumerateInstanceExtensionProperties(name, &count, offered.data()) != VK_SUCCESS)
            return false;
        for (const auto& e : offered)
            if (std::strcmp(e.extensionName, name) == 0) return true;
        return false;
    }

    bool CreateInstance()
    {
        std::vector<const char*> extensions;
#ifdef PES17_ANDROID
        // Android has one window system and it is always there.
        extensions.push_back(VK_KHR_SURFACE_EXTENSION_NAME);
        extensions.push_back("VK_KHR_android_surface");
#else
        uint32_t extensionCount = 0;
        const char* const* sdlExtensions = SDL_Vulkan_GetInstanceExtensions(&extensionCount);
        if (!sdlExtensions) { LOGW("vulkan: SDL has no instance extensions (%s)", SDL_GetError()); return false; }
        extensions.assign(sdlExtensions, sdlExtensions + extensionCount);
#endif

        VkApplicationInfo app{ VK_STRUCTURE_TYPE_APPLICATION_INFO };
        app.pApplicationName = "pes17recomp";
        // 1.0 is the floor: negative viewport heights (VK_KHR_maintenance1
        // before that) are an extension too, and 1.0 is the version the APK
        // advertises on its Play-store device filter. Everything newer is
        // optional and asked for by extension or checked at device time.
        // The highest the loader will admit to, capped at 1.3. It matters:
        // dynamic rendering and extended dynamic state are core there, and
        // a driver that has them in core rather than as extensions can only
        // be asked for them by an application that says it targets 1.3.
        app.apiVersion = VK_API_VERSION_1_0;
#if defined(PES17_VULKAN_DYNAMIC)
        if (vkEnumerateInstanceVersion)
#endif
        {
            uint32_t available = 0;
            if (vkEnumerateInstanceVersion(&available) == VK_SUCCESS)
            {
                if (available >= VK_API_VERSION_1_3)
                    app.apiVersion = VK_API_VERSION_1_3;
                else if (available >= VK_API_VERSION_1_1)
                    app.apiVersion = VK_API_VERSION_1_1;
            }
        }

        // The loader would name these itself on Android; everywhere else they
        // come from SDL's list. A 1.0 instance has to name what 1.1 and 1.2
        // make core, because the runtime asks for maintenance1's negative
        // viewport and for `vkGetPhysicalDeviceProperties2` / `...Features2`
        // (properties2's pNext chain, the depth resolve and driver
        // properties read here and in pipeline.cpp) and those are pre-1.1
        // extensions behind both.
        bool hasGetProps2Ext = false;
        if (app.apiVersion < VK_API_VERSION_1_1)
        {
            if (vkGetInstanceProcAddr(VK_NULL_HANDLE, "vkEnumerateInstanceExtensionProperties") &&
                InstanceHasExtension(VK_KHR_GET_PHYSICAL_DEVICE_PROPERTIES_2_EXTENSION_NAME))
            {
                extensions.push_back(VK_KHR_GET_PHYSICAL_DEVICE_PROPERTIES_2_EXTENSION_NAME);
                hasGetProps2Ext = true;
            }
            if (InstanceHasExtension(VK_KHR_MAINTENANCE1_EXTENSION_NAME))
                extensions.push_back(VK_KHR_MAINTENANCE1_EXTENSION_NAME);
        }
        g.stage0InstanceApiVersion = app.apiVersion;
        g.stage0HasGetProps2Ext = hasGetProps2Ext;
        vk::pipeline::SetInstanceApiInfo(app.apiVersion, hasGetProps2Ext);

        VkDebugUtilsMessengerCreateInfoEXT messenger{
            VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CREATE_INFO_EXT };
        messenger.messageSeverity = VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT |
                                    VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT;
        messenger.messageType = VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT |
                                VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT;
        messenger.pfnUserCallback = Validation;
        const bool validating = Validating();
        if (validating) extensions.push_back(VK_EXT_DEBUG_UTILS_EXTENSION_NAME);

        VkInstanceCreateInfo info{ VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO };
        info.pNext = validating ? &messenger : nullptr;   // instance creation's own messages
        info.pApplicationInfo = &app;
        info.enabledExtensionCount = uint32_t(extensions.size());
        info.ppEnabledExtensionNames = extensions.data();
        if (!Check(vkCreateInstance(&info, nullptr, &g.instance), "vkCreateInstance")) return false;
#if defined(PES17_VULKAN_DYNAMIC)
        // Everything past this point is called through the driver's own
        // entry points rather than a link-time symbol (loader.h).
        vk::loader::LoadInstance(g.instance);
#endif
        if (validating)
        {
            auto create = reinterpret_cast<PFN_vkCreateDebugUtilsMessengerEXT>(
                vkGetInstanceProcAddr(g.instance, "vkCreateDebugUtilsMessengerEXT"));
            if (!create || create(g.instance, &messenger, nullptr, &g_messenger) != VK_SUCCESS)
                LOGW("vulkan: validation asked for, but its messages cannot be caught");
            else
                LOGI("vulkan: validation messages go to this log");
        }
        return true;
    }

    bool PickDevice()
    {
        uint32_t count = 0;
        vkEnumeratePhysicalDevices(g.instance, &count, nullptr);
        if (!count) { LOGW("vulkan: no physical devices"); return false; }
        std::vector<VkPhysicalDevice> devices(count);
        vkEnumeratePhysicalDevices(g.instance, &count, devices.data());

        // Prefer a discrete device, but take whatever can present.
        VkPhysicalDevice fallback = VK_NULL_HANDLE;
        uint32_t fallbackFamily = 0;
        for (VkPhysicalDevice candidate : devices)
        {
            uint32_t families = 0;
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &families, nullptr);
            std::vector<VkQueueFamilyProperties> properties(families);
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &families, properties.data());

            for (uint32_t i = 0; i < families; i++)
            {
                if (!(properties[i].queueFlags & VK_QUEUE_GRAPHICS_BIT)) continue;
                VkBool32 canPresent = VK_FALSE;
                vkGetPhysicalDeviceSurfaceSupportKHR(candidate, i, g.surface, &canPresent);
                if (!canPresent) continue;

                VkPhysicalDeviceProperties info{};
                vkGetPhysicalDeviceProperties(candidate, &info);
                if (info.deviceType == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU)
                {
                    g.physical = candidate; g.queueFamily = i;
                    LOGI("vulkan: %s", info.deviceName);
                    return true;
                }
                if (!fallback) { fallback = candidate; fallbackFamily = i; }
                break;
            }
        }
        if (!fallback) { LOGW("vulkan: no device can present to the window"); return false; }
        g.physical = fallback; g.queueFamily = fallbackFamily;
        VkPhysicalDeviceProperties info{};
        vkGetPhysicalDeviceProperties(g.physical, &info);
        LOGI("vulkan: %s", info.deviceName);
        return true;
    }

    // An imported driver is not trusted just because it produced an instance:
    // a PanVK/Turnip build can come up on the wrong device (or on none), and a
    // package for another vendor can load and answer with a GPU the title was
    // never measured on. Only what the renderer genuinely needs is checked
    // here (runtime/android/driver_policy.h):
    //  * the GPU is the vendor, and one of the device ids, the package is for;
    //  * it is hardware, not a software rasteriser that happens to enumerate;
    //  * it can present (VK_KHR_swapchain) and its images hold a 1280-wide frame.
    // Dynamic rendering, extended dynamic state, a Vulkan 1.3 instance and a
    // hardware compressed-texture format are deliberately NOT required: the
    // renderer has a classic render-pass path for Vulkan 1.1 drivers and
    // decodes BC textures in software. Requiring either would reject a driver
    // PES renders with, and the steps after this one (vkCreateDevice, the
    // swapchain, command pool, pipeline layouts) are what decide the rest.
    bool VerifyCustomDriver(android::driver::policy::Check& failure)
    {
#ifdef PES17_ANDROID
        failure = android::driver::policy::Check::kNone;
        if (!android::driver::UsingCustom()) return true;

        VkPhysicalDeviceProperties p{};
        vkGetPhysicalDeviceProperties(g.physical, &p);

        android::driver::policy::Capabilities caps{};
        caps.vendorID = p.vendorID;
        caps.deviceID = p.deviceID;
        caps.deviceName = p.deviceName;
        caps.maxImageDimension2D = p.limits.maxImageDimension2D;
        caps.hasSwapchain = vk::pipeline::DeviceHasExtension(g.physical, VK_KHR_SWAPCHAIN_EXTENSION_NAME);
        if (const char* expected = env::Text("PES17_DRIVER_EXPECT_VENDOR"))
            caps.expectedVendor = uint32_t(std::strtoul(expected, nullptr, 16));
        // The device ids the selected package declares, when it declares any.
        static uint32_t declaredDevices[16];
        caps.expectedDevices = declaredDevices;
        caps.expectedDeviceCount = android::driver::policy::ParseDeviceIds(
            env::Text("PES17_DRIVER_EXPECT_DEVICE"), declaredDevices, 16);

        failure = android::driver::policy::Verify(caps);
        if (android::driver::policy::Failed(failure))
        {
            LOGW("vulkan: the imported driver is not usable (%s): %04X:%04X %s, image limit %u",
                 android::driver::policy::Describe(failure), p.vendorID, p.deviceID, p.deviceName,
                 p.limits.maxImageDimension2D);
            return false;
        }
        LOGI("vulkan: imported driver verified: %04X:%04X %s, driver %08X (Vulkan %u.%u, %s)",
             p.vendorID, p.deviceID, p.deviceName, p.driverVersion,
             VK_API_VERSION_MAJOR(p.apiVersion), VK_API_VERSION_MINOR(p.apiVersion),
             p.apiVersion >= VK_API_VERSION_1_3 ? "core 1.3" : "pre-1.3; the renderer's own path decides");
#else
        (void)failure;
#endif
        return true;
    }

    // The renderer draws on this device when there is a window, so it is made
    // the way pipeline.cpp makes its own, with the swapchain beside.
    bool CreateDevice()
    {
        std::vector<const char*> extensions{ VK_KHR_SWAPCHAIN_EXTENSION_NAME };
        // Present ids and waiting on them say when a frame reached the
        // screen, which is the display's clock.
        VkPhysicalDevicePresentIdFeaturesKHR presentId{
            VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PRESENT_ID_FEATURES_KHR };
        VkPhysicalDevicePresentWaitFeaturesKHR presentWait{
            VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PRESENT_WAIT_FEATURES_KHR };
        void* features = nullptr;
        if (vk::pipeline::DeviceHasExtension(g.physical, VK_KHR_PRESENT_ID_EXTENSION_NAME) &&
            vk::pipeline::DeviceHasExtension(g.physical, VK_KHR_PRESENT_WAIT_EXTENSION_NAME))
        {
            presentId.pNext = &presentWait;
            VkPhysicalDeviceFeatures2 query{ VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2 };
            query.pNext = &presentId;
            vkGetPhysicalDeviceFeatures2(g.physical, &query);
            if (presentId.presentId && presentWait.presentWait)
            {
                extensions.push_back(VK_KHR_PRESENT_ID_EXTENSION_NAME);
                extensions.push_back(VK_KHR_PRESENT_WAIT_EXTENSION_NAME);
                presentWait.pNext = nullptr;
                features = &presentId;
                g.presentWait = true;
            }
        }
        // VK_GOOGLE_display_timing (optional): the driver's own refresh cycle
        // and the time a present actually reached the panel. It is what lets a
        // 30 FPS frame ask for every second refresh instead of guessing.
        const bool displayTimingOffered =
            vk::pipeline::DeviceHasExtension(g.physical, VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME);
        if (displayTimingOffered) extensions.push_back(VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME);
        void* device = nullptr;
        void* queue = nullptr;
        if (!vk::pipeline::CreateDevice(g.physical, g.queueFamily, extensions.data(),
                                        uint32_t(extensions.size()), &device, &queue, features))
            return false;
        g.device = static_cast<VkDevice>(device);
        g.queue = static_cast<VkQueue>(queue);
        if (displayTimingOffered)
        {
            g.getRefreshCycleDuration = reinterpret_cast<PFN_vkGetRefreshCycleDurationGOOGLE>(
                vkGetDeviceProcAddr(g.device, "vkGetRefreshCycleDurationGOOGLE"));
            g.getPastPresentationTiming = reinterpret_cast<PFN_vkGetPastPresentationTimingGOOGLE>(
                vkGetDeviceProcAddr(g.device, "vkGetPastPresentationTimingGOOGLE"));
            g.displayTiming = g.getRefreshCycleDuration && g.getPastPresentationTiming;
        }
        if (!g.displayTiming)
            LOGI("vulkan: no VK_GOOGLE_display_timing; 30 fps pacing follows the measured display clock");
        if (g.presentWait)
        {
            g.waitForPresent = reinterpret_cast<PFN_vkWaitForPresentKHR>(
                vkGetDeviceProcAddr(g.device, "vkWaitForPresentKHR"));
            g.presentWait = g.waitForPresent != nullptr;
        }
        if (!g.presentWait)
            LOGW("vulkan: the device cannot say when a present reaches the screen"
                 " (VK_KHR_present_wait); the guest's blank keeps its own 60 Hz clock");
        return true;
    }

    bool CreateSwapchain()
    {
        VkSurfaceCapabilitiesKHR caps{};
        vkGetPhysicalDeviceSurfaceCapabilitiesKHR(g.physical, g.surface, &caps);
        // The surface says what size it is, except where the window system
        // leaves it to the application (both dimensions at the maximum), and
        // then the window's own size in pixels is the answer, held within
        // what the surface allows.
        if (caps.currentExtent.width != UINT32_MAX) g.extent = caps.currentExtent;
        else
        {
            int width = 0, height = 0;
#ifdef PES17_ANDROID
            if (g.nativeWindow)
            {
                width = ANativeWindow_getWidth(g.nativeWindow);
                height = ANativeWindow_getHeight(g.nativeWindow);
            }
#else
            SDL_GetWindowSizeInPixels(g.window, &width, &height);
#endif
            g.extent.width = std::clamp(uint32_t(std::max(width, 0)),
                                        caps.minImageExtent.width, caps.maxImageExtent.width);
            g.extent.height = std::clamp(uint32_t(std::max(height, 0)),
                                         caps.minImageExtent.height, caps.maxImageExtent.height);
        }
        if (!g.extent.width || !g.extent.height) return false;   // minimised: nothing to make

        uint32_t formatCount = 0;
        vkGetPhysicalDeviceSurfaceFormatsKHR(g.physical, g.surface, &formatCount, nullptr);
        if (!formatCount) return false;
        std::vector<VkSurfaceFormatKHR> formats(formatCount);
        vkGetPhysicalDeviceSurfaceFormatsKHR(g.physical, g.surface, &formatCount, formats.data());
        VkSurfaceFormatKHR chosen = formats[0];
        for (const auto& f : formats)
            if (f.format == VK_FORMAT_B8G8R8A8_UNORM) { chosen = f; break; }
        g.swapchainFormat = chosen.format;

        VkSwapchainCreateInfoKHR info{ VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR };
        info.surface = g.surface;
        info.minImageCount = std::max(caps.minImageCount, 2u);
        info.imageFormat = chosen.format;
        info.imageColorSpace = chosen.colorSpace;
        info.imageExtent = g.extent;
        info.imageArrayLayers = 1;
        // The renderer's frame is blitted in, so a transfer destination.
        info.imageUsage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
        info.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
        // How the frame sits on the panel.
        //
        // A phone's panel is wired portrait, so a landscape window reports
        // currentTransform as ROTATE_90. Passing that back says "my frame is
        // already turned to match" -- and this renderer's is not, it draws
        // the console's landscape frame square on. The result is a picture
        // lying on its side, which is what the first run on a phone showed.
        //
        // Identity instead, where the surface allows it: the compositor then
        // turns the frame, which it is going to be doing for the system bars
        // anyway. It costs a pass the pre-rotated path would not, and the
        // alternative is rotating every frame in the blit below -- worth
        // doing one day, not worth an upside-down menu today.
        info.preTransform = (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR)
                                ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
                                : caps.currentTransform;
        g.suboptimalIsExpected = info.preTransform != caps.currentTransform;
        // Once. This is remade on every rotation and every resize, and a line
        // a frame is its own performance problem.
        static bool toldAboutTheTransform = false;
        if (g.suboptimalIsExpected && !std::exchange(toldAboutTheTransform, true))
            LOGI("vulkan: the panel is mounted %s; the compositor turns the frame",
                 caps.currentTransform == VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR  ? "a quarter turn"
                 : caps.currentTransform == VK_SURFACE_TRANSFORM_ROTATE_180_BIT_KHR ? "upside down"
                 : caps.currentTransform == VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR ? "three quarters round"
                                                                                    : "at some angle");
        else if (caps.currentTransform != VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR)
            LOGW("vulkan: the surface will not take an identity transform; the picture may be"
                 " rotated");
        info.compositeAlpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
        info.presentMode = VK_PRESENT_MODE_FIFO_KHR;      // always supported
        info.clipped = VK_TRUE;
        // The one being replaced, if any, so the driver can carry over what it
        // can; it is destroyed once the new one exists.
        VkSwapchainKHR old = g.swapchain;
        info.oldSwapchain = old;

        VkSwapchainKHR made = VK_NULL_HANDLE;
        const bool ok = Check(vkCreateSwapchainKHR(g.device, &info, nullptr, &made),
                              "vkCreateSwapchainKHR");
        {
            // Nothing waits on a present of the old one once it is gone.
            std::unique_lock life(g.swapchainLife);
            if (old) vkDestroySwapchainKHR(g.device, old, nullptr);
            g.swapchain = ok ? made : VK_NULL_HANDLE;
            std::lock_guard waiting(g.waitLock);
            g.waiting.clear();
            g.lastShownNs = -1;
        }
        if (!ok) return false;
        g.swapchainsMade++;

        // The exact refresh cycle, for the 30 FPS boundary. A remade swapchain
        // starts a new grid: the phase and the asked-for boundary go with it.
        g.displayPeriodNs = 0;
        g.timingPhaseNs = 0;
        g.timingNextNs = 0;
        g.timingTargetNs = 0;
        g.timingTimebase = false;
        // Only the smooth modes use the driver's clock; Compatibility keeps
        // the refresh rate the app reported, as it did before tfix5.
        if (g.displayTiming && g.getRefreshCycleDuration && frame_rate::PresentInOrder())
        {
            VkRefreshCycleDurationGOOGLE duration{};
            if (g.getRefreshCycleDuration(g.device, g.swapchain, &duration) == VK_SUCCESS &&
                duration.refreshDuration > 0)
            {
                g.displayPeriodNs = double(duration.refreshDuration);
                g.periodNs = g.displayPeriodNs;
                LOGI("vulkan: display refresh cycle %.4f ms", g.displayPeriodNs / 1e6);
            }
        }

        uint32_t imageCount = 0;
        vkGetSwapchainImagesKHR(g.device, g.swapchain, &imageCount, nullptr);
        g.images.resize(imageCount);
        vkGetSwapchainImagesKHR(g.device, g.swapchain, &imageCount, g.images.data());
        LOGI("vulkan: swapchain %ux%u, %u images", g.extent.width, g.extent.height, imageCount);
        return true;
    }

    bool CreateFrames()
    {
        VkCommandPoolCreateInfo poolInfo{ VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO };
        poolInfo.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
        poolInfo.queueFamilyIndex = g.queueFamily;
        if (!Check(vkCreateCommandPool(g.device, &poolInfo, nullptr, &g.pool), "vkCreateCommandPool"))
            return false;

        for (auto& frame : g.frames)
        {
            VkCommandBufferAllocateInfo allocate{ VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO };
            allocate.commandPool = g.pool;
            allocate.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
            allocate.commandBufferCount = 1;
            if (!Check(vkAllocateCommandBuffers(g.device, &allocate, &frame.commands), "vkAllocateCommandBuffers"))
                return false;

            VkSemaphoreCreateInfo semaphore{ VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO };
            VkFenceCreateInfo fence{ VK_STRUCTURE_TYPE_FENCE_CREATE_INFO };
            fence.flags = VK_FENCE_CREATE_SIGNALED_BIT;
            if (!Check(vkCreateSemaphore(g.device, &semaphore, nullptr, &frame.acquired), "vkCreateSemaphore") ||
                !Check(vkCreateSemaphore(g.device, &semaphore, nullptr, &frame.rendered), "vkCreateSemaphore") ||
                !Check(vkCreateFence(g.device, &fence, nullptr, &frame.inFlight), "vkCreateFence"))
                return false;
        }
        return true;
    }

    // Only the presenter's own command buffers touch the swapchain images, so
    // waiting for its two fences is enough to replace it; the renderer's queue
    // work carries on. A window without a size keeps the old swapchain, which
    // stays unusable, and every frame until it has one is skipped.
    void RemakeSwapchain()
    {
        VkFence fences[kFramesInFlight];
        for (uint32_t i = 0; i < kFramesInFlight; i++) fences[i] = g.frames[i].inFlight;
        vk::pipeline::Failed(vkWaitForFences(g.device, kFramesInFlight, fences, VK_TRUE, UINT64_MAX),
                             "the presenter's fences before a resize");
        if (CreateSwapchain()) g.remakeSwapchain = false;
    }

    // Where the frame lands in a window of another shape: as large as fits
    // at the frame's own proportions, centred, the rest black. Nothing is
    // squashed, and the window can be any shape at all. Under PES17_ASPECT the
    // title's cameras were made for that shape (main.cpp's Widen), so the frame
    // is shown at it rather than at its own 16:9.
    void Letterbox(uint32_t frameWidth, uint32_t frameHeight, VkOffset3D& from, VkOffset3D& to)
    {
        static const double aspect = env::Real("PES17_ASPECT");
        if (aspect > 16.0 / 9.0 + 0.01 && aspect <= 3.0)
            frameWidth = std::max(uint32_t(frameHeight * aspect + 0.5), 1u);
        const uint64_t byWidth = uint64_t(g.extent.width) * frameHeight;
        const uint64_t byHeight = uint64_t(g.extent.height) * frameWidth;
        uint32_t width = g.extent.width, height = g.extent.height;
        if (byWidth > byHeight) width = uint32_t(byHeight / frameHeight);   // wider than the frame
        else height = uint32_t(byWidth / frameWidth);                       // taller than the frame
        width = std::max(width, 1u);
        height = std::max(height, 1u);
        from = { int32_t((g.extent.width - width) / 2), int32_t((g.extent.height - height) / 2), 0 };
        to = { from.x + int32_t(width), from.y + int32_t(height), 1 };
    }

    void Waiter();

    // The guest's blank follows the display when the display runs at the
    // console's 60 Hz and the device can say when a present reaches it. A
    // display at another rate cannot show 60 frames a second evenly anyway,
    // and the title keeps its own 60.
    void FollowTheDisplay()
    {
        double hz = 0;
#ifdef PES17_ANDROID
        // Display.getRefreshRate, as the app reported it. A phone that can
        // run at 90 or 120 is asked for 60 by the app where it can, because
        // the console's frame is a 60 Hz frame and a display at 90 shows
        // every other one twice.
        hz = android::RefreshHz();
        // The swapchain's own refresh cycle is exact -- 59.94 included -- when
        // the driver offers display timing; otherwise the app's reported rate.
        g.exactRate = g.displayPeriodNs > 0;
#else
        if (const SDL_DisplayMode* mode = SDL_GetCurrentDisplayMode(SDL_GetDisplayForWindow(g.window)))
        {
            // The mode's exact rate, from its pixel clock and totals, when
            // the window system gives it; otherwise measured (SawDisplayed).
            g.exactRate = mode->refresh_rate_denominator != 0;
            hz = g.exactRate ? double(mode->refresh_rate_numerator) / mode->refresh_rate_denominator
                             : double(mode->refresh_rate);
        }
#endif
        g.periodNs = g.displayPeriodNs > 0 ? g.displayPeriodNs
                                           : 1e9 / (hz > 0 ? hz : 60.0);
        if (!g.presentWait) return;
        if (hz >= 59.0 && hz <= 61.0)
        {
            g.nominalNs = g.periodNs;
            LOGI("vulkan: the display runs at %.4f Hz; the guest's blank follows it", hz);
        }
        else
            LOGI("vulkan: the display runs at %.3f Hz, not 60; the guest's blank keeps its own"
                 " clock", hz);
        g.waiter = std::thread(Waiter);
    }

    // How much longer the guest's blank may be than the display's while
    // latency drains: 0.5%, a frame in about three seconds, and nobody sees it.
    constexpr double kNudge = 0.005;

    int64_t Nanoseconds()
    {
        return std::chrono::duration_cast<std::chrono::nanoseconds>(
                   std::chrono::steady_clock::now().time_since_epoch()).count();
    }

    // ---- pacing (tfix5, pacing.h) -----------------------------------------

    // What PES17_TRACE_PACING prints: the presents' spacing as the panel
    // actually took them, and how far they sat from the even-boundary grid.
    // A real device run is the only thing that can turn "scheduled" into
    // "smooth"; this is the evidence it is read from.
    void LogPacingTrace()
    {
        if (!g.traceIntervals) return;
        LOGI("pacing: %llu presents, interval mean %.3f ms min %.3f max %.3f, "
             "blanks 1:%llu 2:%llu 3:%llu 4:%llu, phase error %+.3f..%+.3f ms",
             (unsigned long long)g.traceCount,
             double(g.traceSumNs) / double(g.traceIntervals) / 1e6,
             double(g.traceMinNs) / 1e6, double(g.traceMaxNs) / 1e6,
             (unsigned long long)g.traceBlanks[1], (unsigned long long)g.traceBlanks[2],
             (unsigned long long)g.traceBlanks[3], (unsigned long long)g.traceBlanks[4],
             double(g.tracePhaseMin) / 1e6, double(g.tracePhaseMax) / 1e6);
    }

    void TracePresent(uint64_t id, int64_t at)
    {
        if (!g.tracePacing || g.periodNs <= 0) return;
        if (g.traceLastId && id <= g.traceLastId) return;
        // A driver reporting another epoch is not a present time to measure.
        if (std::llabs(at - Nanoseconds()) > 1'000'000'000) return;
        if (!g.traceHaveGrid) { g.traceGridNs = at; g.traceHaveGrid = true; }
        if (g.traceLastNs > 0)
        {
            const int64_t gap = at - g.traceLastNs;
            const long blanks = std::lround(double(gap) / g.periodNs);
            if (blanks >= 0 && blanks < 5) g.traceBlanks[blanks]++;
            if (!g.traceHaveInterval)
            {
                g.traceMinNs = g.traceMaxNs = gap;
                g.traceHaveInterval = true;
            }
            else
            {
                g.traceMinNs = std::min(g.traceMinNs, gap);
                g.traceMaxNs = std::max(g.traceMaxNs, gap);
            }
            g.traceSumNs += gap;
            g.traceIntervals++;
            // The grid the error is measured against is the display's, so it
            // means the same thing at 30, 45 and 55: how far this present was
            // from a refresh boundary.
            const int64_t error = pacing::PhaseError(at, g.periodNs, g.traceGridNs, 1);
            if (!g.traceHavePhase)
            {
                g.tracePhaseMin = g.tracePhaseMax = error;
                g.traceHavePhase = true;
            }
            else
            {
                g.tracePhaseMin = std::min(g.tracePhaseMin, error);
                g.tracePhaseMax = std::max(g.tracePhaseMax, error);
            }
        }
        g.traceLastNs = at;
        g.traceLastId = id;
        if (++g.traceCount % 120 == 0) LogPacingTrace();
    }

    // Asks the driver what has reached the panel since the last call. Only the
    // presenter thread calls it: the timing query and the present beside it are
    // not entered from two threads.
    void PollDisplayTiming()
    {
        if (g.pacingStrategy != pacing::Strategy::DisplayTiming) return;
        if (!g.displayTiming || !g.getPastPresentationTiming || !g.swapchain) return;
        const int64_t now = Nanoseconds();
        if (g.timingPolledNs && now - g.timingPolledNs < 50'000'000) return;
        g.timingPolledNs = now;
        VkPastPresentationTimingGOOGLE timings[8]{};
        uint32_t count = 8;
        const VkResult r = g.getPastPresentationTiming(g.device, g.swapchain, &count, timings);
        if (r != VK_SUCCESS && r != VK_INCOMPLETE) return;
        for (uint32_t i = 0; i < count; i++)
        {
            const int64_t at = int64_t(timings[i].actualPresentTime);
            // The desired-present-time chain and these timestamps share one
            // timebase on Android (CLOCK_MONOTONIC). A driver answering in
            // another epoch would schedule frames into the future forever, so
            // it is measured but not used.
            if (std::llabs(at - now) > 1'000'000'000) continue;
            g.timingTimebase = true;
            g.timingPhaseNs = at;
            if (g.periodNs > 0)
            {
                display_clock::Publish(uint64_t(g.periodNs), at, now);
                TracePresent(timings[i].presentID, at);
            }
        }
    }

    // The desired present time for this frame: the display boundary that the
    // frame's own deadline lands on. The deadline advances by the exact frame
    // period from an origin, never by the boundary that was asked for, so a
    // limit that does not divide the panel (45 or 55 on 60 Hz) alternates the
    // short and long gaps and does not slowly drift out of the selected rate.
    // 0 is the driver's "no preference", which keeps the original FIFO present
    // for the first frame before a phase has been measured and for a frame that
    // is already too close to a boundary to be queued for it.
    int64_t DesiredPresentNs(int64_t nowNs)
    {
        if (g.pacingStrategy != pacing::Strategy::DisplayTiming) return 0;
        if (!g.timingTimebase || !g.timingPhaseNs || !(g.displayPeriodNs > 0)) return 0;
        const int64_t framePeriod = pacing::FramePeriodNs(frame_rate::Limit());
        if (framePeriod <= 0) return 0;

        int64_t target = g.timingTargetNs > 0 ? g.timingTargetNs + framePeriod : nowNs;
        // A stalled frame does not owe the ones it missed: move the timeline to
        // the present instead of asking for a boundary that has already gone.
        if (target + framePeriod < nowNs)
            target += ((nowNs - target) / framePeriod) * framePeriod;

        int64_t at = pacing::NextBoundary(target, g.displayPeriodNs, g.timingPhaseNs, 1);
        // Two frames must never ask for the same boundary, or one is lost.
        if (g.timingNextNs > 0 && at <= g.timingNextNs)
            at = pacing::NextBoundary(g.timingNextNs + 1, g.displayPeriodNs, g.timingPhaseNs, 1);
        g.timingTargetNs = target;
        // Half a millisecond away: FIFO will put it on the next blank anyway,
        // and asking for the one after would add a blank instead of removing one.
        if (at - nowNs < 500'000) return 0;
        g.timingNextNs = at;
        return at;
    }

    // The mode the app saved, and what this device can do with it. Read once,
    // as every PES17_* switch is; a change needs the next match.
    void ChoosePacing()
    {
        g.pacingMode = frame_rate::PacingMode();
        g.pacingStrategy = pacing::Choose(g.pacingMode, frame_rate::Limit(),
                                          { g.displayTiming, g.presentWait });
        g.tracePacing = env::Flag("PES17_TRACE_PACING");
        LOGI("pacing: mode %s, strategy %s, limit %u, display timing %d, present wait %d",
             pacing::ModeName(g.pacingMode), pacing::StrategyName(g.pacingStrategy),
             frame_rate::Limit(), int(g.displayTiming), int(g.presentWait));
    }

    // Frame `id` reached the screen at `at` (under waitLock). A frame held on
    // screen longer than a blank is a stutter; the guest's blank is set to the
    // display's, a touch longer while more than one frame waits behind the
    // one on screen, so latency a stall built up drains away unseen. It is
    // never set shorter: a frame late once leaves one frame in hand from then
    // on, which is double buffering, and when the renderer cannot keep up,
    // hurrying the title only gives it more to fall behind on.
    //
    // The display's period comes from its mode where the mode says it
    // exactly. Measured from these completions it read 17.1 ms against the
    // panel's 16.67 in a run where frames were often late -- late completions
    // pull an average up -- and the guest's blank followed it down to 58.5 Hz.
    // On the console the blank the title counts is the display's own; a
    // timer of ours beside it drifts, and every so often a frame is shown
    // twice or waits a frame longer.
    void SawDisplayed(uint64_t id, int64_t at)
    {
        const uint64_t queued = g.lastQueued.load(std::memory_order_relaxed);
        // Off the blank nothing waits its turn behind the frame on screen:
        // the frames after it are let go for the newest (DrawOneFrame).
        const double behind = frame_rate::Console() && queued > id ? double(queued - id) : 0.0;
        if (g.lastShownNs >= 0 && id > g.lastShownId)
        {
            const double gap = double(at - g.lastShownNs);
            const uint64_t frames = id - g.lastShownId;
            const long blanks = std::lround(gap / g.periodNs);
            // Only a gap no longer than the period can be trusted to measure it.
            if (!g.exactRate && frames == 1 && gap <= g.periodNs * 1.02 && gap > g.periodNs * 0.9)
                g.periodNs += (gap - g.periodNs) / 256.0;
            if (blanks > long(frames))
                stutters::Displayed(id, uint32_t(blanks - long(frames)), gap / 1e6);
        }
        g.lastShownNs = at;
        g.lastShownId = id;
        g.buffered += (behind - g.buffered) / 16.0;
        g.behindCount[std::min<uint64_t>(uint64_t(behind), 3)]++;
        if (!g.nominalNs) return;
        const double stretch = g.buffered > 1.5 ? kNudge : 0.0;
        (stretch > 0 ? g.stretched : g.shownOnTime)++;
        g.guestPeriodNs.store(uint64_t(g.periodNs * (1.0 + stretch)), std::memory_order_relaxed);
        g.guestPeriodAt.store(at, std::memory_order_relaxed);
        // The software pacer and the guest's blank follow this phase; it is
        // the only measured display clock on a driver without display timing.
        // One clock owner: the driver's actual-present times when display
        // timing is live, else present_wait's completion.
        if (g.periodNs > 0 && !(g.displayTiming && g.timingTimebase))
            display_clock::Publish(uint64_t(g.periodNs), at, Nanoseconds());
        if (!g.displayTiming) TracePresent(id, at);
    }

    // Waits on each present in turn until it is on the screen. Its own thread,
    // as DXVK does it: the window thread cannot wait on the display without
    // falling behind the frames it has to show.
    void Waiter()
    {
        crash::RegisterThread("vulkan present wait");
        while (g.running.load(std::memory_order_relaxed))
        {
            uint64_t id = 0;
            {
                std::unique_lock lock(g.waitLock);
                g.waitWake.wait_for(lock, std::chrono::milliseconds(50),
                                    [] { return !g.waiting.empty() || !g.running; });
                if (g.waiting.empty()) continue;
                id = g.waiting.front();
            }
            VkResult r = VK_ERROR_OUT_OF_DATE_KHR;
            {
                std::shared_lock life(g.swapchainLife);
                if (g.swapchain)
                    r = g.waitForPresent(g.device, g.swapchain, id, 20'000'000);   // 20 ms
            }
            if (r == VK_TIMEOUT) continue;   // still waiting; lets a resize in
            const int64_t at = Nanoseconds();
            std::lock_guard lock(g.waitLock);
            // A resize cleared the list, and this id went with the old swapchain.
            if (g.waiting.empty() || g.waiting.front() != id) continue;
            g.waiting.pop_front();
            if (r == VK_SUCCESS) SawDisplayed(id, at);
            else g.lastShownNs = -1;
        }
    }

    // The frames queued up to now are let go without being shown: there is
    // no swapchain to show them in (a minimised window), and the renderer must
    // not wait on a window that cannot take them.
    void LetGo()
    {
        std::lock_guard lock(g.lock);
        if (g.frameQueue.empty()) return;
        g.taken = std::max(g.taken, g.frameQueue.back().serial);
        g.frameQueue.clear();
        g.takenWake.notify_all();
        g.spaceWake.notify_all();
    }

    // Shows the oldest queued frame, or with `idle` the window's own colour
    // before the renderer has finished any.
    void DestroyOverlay()
    {
        auto& o = g.overlay;
        if (o.image) vkDestroyImage(g.device, o.image, nullptr);
        if (o.imageMemory) vkFreeMemory(g.device, o.imageMemory, nullptr);
        if (o.staging) vkDestroyBuffer(g.device, o.staging, nullptr);
        if (o.stagingMemory) vkFreeMemory(g.device, o.stagingMemory, nullptr);
        o.image = VK_NULL_HANDLE; o.imageMemory = VK_NULL_HANDLE;
        o.staging = VK_NULL_HANDLE; o.stagingMemory = VK_NULL_HANDLE;
        o.mapped = nullptr; o.width = o.height = 0; o.everUploaded = false;
    }

    bool CreateOverlay(uint32_t width, uint32_t height)
    {
        auto& o = g.overlay;
        VkPhysicalDeviceMemoryProperties memory{};
        vkGetPhysicalDeviceMemoryProperties(g.physical, &memory);

        VkImageCreateInfo image{ VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO };
        image.imageType = VK_IMAGE_TYPE_2D;
        image.format = VK_FORMAT_B8G8R8A8_UNORM;
        image.extent = { width, height, 1 };
        image.mipLevels = 1;
        image.arrayLayers = 1;
        image.samples = VK_SAMPLE_COUNT_1_BIT;
        image.tiling = VK_IMAGE_TILING_OPTIMAL;
        image.usage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        image.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        if (!Check(vkCreateImage(g.device, &image, nullptr, &o.image), "the sign-in screen's image")) return false;
        VkMemoryRequirements needs{};
        vkGetImageMemoryRequirements(g.device, o.image, &needs);
        VkMemoryAllocateInfo allocate{ VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO };
        allocate.allocationSize = needs.size;
        allocate.memoryTypeIndex = vk::util::FindMemory(memory, needs.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        if (allocate.memoryTypeIndex == UINT32_MAX ||
            !Check(vkAllocateMemory(g.device, &allocate, nullptr, &o.imageMemory), "the sign-in screen's memory") ||
            !Check(vkBindImageMemory(g.device, o.image, o.imageMemory, 0), "the sign-in screen's memory"))
            return false;

        VkBufferCreateInfo buffer{ VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO };
        buffer.size = VkDeviceSize(width) * height * 4;
        buffer.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
        if (!Check(vkCreateBuffer(g.device, &buffer, nullptr, &o.staging), "the sign-in screen's buffer")) return false;
        vkGetBufferMemoryRequirements(g.device, o.staging, &needs);
        allocate.allocationSize = needs.size;
        allocate.memoryTypeIndex = vk::util::FindMemory(memory, needs.memoryTypeBits,
            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        if (allocate.memoryTypeIndex == UINT32_MAX ||
            !Check(vkAllocateMemory(g.device, &allocate, nullptr, &o.stagingMemory), "the sign-in screen's buffer") ||
            !Check(vkBindBufferMemory(g.device, o.staging, o.stagingMemory, 0), "the sign-in screen's buffer") ||
            !Check(vkMapMemory(g.device, o.stagingMemory, 0, VK_WHOLE_SIZE, 0, &o.mapped), "the sign-in screen's buffer"))
            return false;
        o.width = width;
        o.height = height;
        return true;
    }

    // The sign-in screen over the middle of the swapchain image, which is in
    // TRANSFER_DST layout. It is opaque, so a copy does it.
    void DrawOverlay(const Frame& frame, VkImage target)
    {
        auto& o = g.overlay;
        if (!signin::Picture(g.extent.height, o.picture)) return;
        const uint32_t width = o.picture.width, height = o.picture.height;
        if (width > g.extent.width || height > g.extent.height) return;

        const bool resized = width != o.width || height != o.height;
        if (resized || o.uploaded != o.picture.version || !o.everUploaded)
        {
            // The other frames' commands may still be reading the image and
            // the buffer; this happens at a press of a button, not per frame.
            for (const Frame& other : g.frames)
                if (&other != &frame) vkWaitForFences(g.device, 1, &other.inFlight, VK_TRUE, UINT64_MAX);
            if (resized)
            {
                DestroyOverlay();
                if (!CreateOverlay(width, height)) { DestroyOverlay(); return; }
            }
            std::memcpy(o.mapped, o.picture.pixels.data(), o.picture.pixels.size());
            vk::util::Barrier(frame.commands, o.image, VK_IMAGE_ASPECT_COLOR_BIT,
                              VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                              0, VK_ACCESS_TRANSFER_WRITE_BIT,
                              VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
            VkBufferImageCopy copy{};
            copy.imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
            copy.imageExtent = { width, height, 1 };
            vkCmdCopyBufferToImage(frame.commands, o.staging, o.image,
                                   VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &copy);
            vk::util::Barrier(frame.commands, o.image, VK_IMAGE_ASPECT_COLOR_BIT,
                              VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                              VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                              VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
            o.uploaded = o.picture.version;
            o.everUploaded = true;
        }

        // The frame's blit wrote where this one writes.
        vk::util::Barrier(frame.commands, target, VK_IMAGE_ASPECT_COLOR_BIT,
                          VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                          VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_WRITE_BIT,
                          VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        VkImageBlit blit{};
        blit.srcSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
        blit.srcOffsets[1] = { int32_t(width), int32_t(height), 1 };
        blit.dstSubresource = blit.srcSubresource;
        const int32_t left = int32_t(g.extent.width - width) / 2, top = int32_t(g.extent.height - height) / 2;
        blit.dstOffsets[0] = { left, top, 0 };
        blit.dstOffsets[1] = { left + int32_t(width), top + int32_t(height), 1 };
        vkCmdBlitImage(frame.commands, o.image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                       target, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_NEAREST);
    }

    // The next swapchain image and a frame slot to fill it from. False when there is none this time:
    // the swapchain is out of date (remade before the next frame) or the acquire failed.
    bool Acquire(Frame*& slot, uint32_t& imageIndex)
    {
        Frame& frame = g.frames[g.frameIndex];
        if (vk::pipeline::Failed(vkWaitForFences(g.device, 1, &frame.inFlight, VK_TRUE, UINT64_MAX),
                                 "the presenter's fence"))
            return false;

        // FIFO: this is where the window waits for the display, with the
        // frame it will show still in the queue, so the queue's length is
        // how far the renderer is ahead of the screen.
        VkResult acquired = vkAcquireNextImageKHR(g.device, g.swapchain, UINT64_MAX,
                                                  frame.acquired, VK_NULL_HANDLE, &imageIndex);
        // Out of date: nothing was acquired, and the semaphore is untouched;
        // remade next frame. Suboptimal: an image was acquired and is shown,
        // since the semaphore it signals has to be waited on, and then remade.
        if (acquired == VK_ERROR_OUT_OF_DATE_KHR) { g.remakeSwapchain = true; return false; }
        if (acquired == VK_SUBOPTIMAL_KHR) { if (!g.suboptimalIsExpected) g.remakeSwapchain = true; }
        else if (acquired != VK_SUCCESS) return false;
        slot = &frame;
        return true;
    }

    // Starts `frame`'s commands with swapchain image `image` made ready to be copied into.
    void Begin(Frame& frame, VkImage image)
    {
        vkResetFences(g.device, 1, &frame.inFlight);
        vkResetCommandBuffer(frame.commands, 0);

        VkCommandBufferBeginInfo begin{ VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO };
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        vkBeginCommandBuffer(frame.commands, &begin);

        // At the transfer stage, which the acquire's semaphore holds back, so the
        // transition does not run before the image is ours.
        vk::util::Barrier(frame.commands, image, VK_IMAGE_ASPECT_COLOR_BIT,
                          VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                          0, VK_ACCESS_TRANSFER_WRITE_BIT,
                          VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
    }

    // A picture of `width` x `height` in TRANSFER_SRC layout, scaled to the window at its own
    // proportions, into swapchain image `image` (TRANSFER_DST).
    void DrawPicture(Frame& frame, VkImage image, VkImage picture, uint32_t width, uint32_t height)
    {
        // The bars are cleared first; the clear covers the whole image and the blit
        // paints over the middle, which is cheaper than working out the bars.
        VkImageBlit blit{};
        blit.srcSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
        blit.srcOffsets[1] = { int32_t(width), int32_t(height), 1 };
        blit.dstSubresource = blit.srcSubresource;
        Letterbox(width, height, blit.dstOffsets[0], blit.dstOffsets[1]);
        const bool bars = blit.dstOffsets[0].x || blit.dstOffsets[0].y;
        if (bars)
        {
            VkClearColorValue black{};
            VkImageSubresourceRange range{ VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 };
            vkCmdClearColorImage(frame.commands, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                                 &black, 1, &range);
            vk::util::Barrier(frame.commands, image, VK_IMAGE_ASPECT_COLOR_BIT,
                              VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                              VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                              VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_WRITE_BIT,
                              VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        }
        // FSR 1 to the picture's size, then a 1:1 copy into place; the bilinear blit when it
        // is off or cannot run.
        const uint32_t pictureWidth = uint32_t(blit.dstOffsets[1].x - blit.dstOffsets[0].x);
        const uint32_t pictureHeight = uint32_t(blit.dstOffsets[1].y - blit.dstOffsets[0].y);
        const VkImage upscaled = vk::upscale::Enabled()
            ? vk::upscale::Record(g.device, g.physical, frame.commands, g.frameIndex, picture,
                                  width, height, pictureWidth, pictureHeight)
            : VK_NULL_HANDLE;
        (upscaled ? g.upscaledPresents : g.blitPresents).fetch_add(1, std::memory_order_relaxed);
        if (upscaled)
        {
            blit.srcOffsets[1] = { int32_t(pictureWidth), int32_t(pictureHeight), 1 };
            vkCmdBlitImage(frame.commands, upscaled, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                           image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_NEAREST);
        }
        else
            vkCmdBlitImage(frame.commands, picture, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                           image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_LINEAR);
    }

    // Ends `frame`'s commands, submits them, lets the renderer have frame `taken` back (0 for none)
    // and presents swapchain image `imageIndex`; `presentId` (0 for none) is what the present wait
    // follows. Moves on to the next frame slot. False when the submission failed.
    bool SubmitAndPresent(Frame& frame, uint32_t imageIndex, uint64_t taken, uint64_t presentId)
    {
        VkImage image = g.images[imageIndex];
        DrawOverlay(frame, image);

        vk::util::Barrier(frame.commands, image, VK_IMAGE_ASPECT_COLOR_BIT,
                          VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
                          VK_ACCESS_TRANSFER_WRITE_BIT, 0,
                          VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
        vkEndCommandBuffer(frame.commands);

        VkPipelineStageFlags wait = VK_PIPELINE_STAGE_TRANSFER_BIT;
        VkSubmitInfo submit{ VK_STRUCTURE_TYPE_SUBMIT_INFO };
        submit.waitSemaphoreCount = 1;
        submit.pWaitSemaphores = &frame.acquired;
        submit.pWaitDstStageMask = &wait;
        submit.commandBufferCount = 1;
        submit.pCommandBuffers = &frame.commands;
        submit.signalSemaphoreCount = 1;
        submit.pSignalSemaphores = &frame.rendered;
        // The GPU thread submits to this queue too, and Vulkan requires a queue
        // to be externally synchronised for a present as for a submission. Two
        // holds rather than one, so a submission of the renderer's can go
        // between them.
        VkResult submitRes = VK_SUCCESS;
        g.stage0QueueSubmitAttempts.fetch_add(1, std::memory_order_relaxed);
        {
            std::lock_guard queueLock(vk::pipeline::QueueMutex());
            submitRes = vkQueueSubmit(g.queue, 1, &submit, frame.inFlight);
        }
        g.stage0LastQueueSubmitResult.store(int(submitRes), std::memory_order_relaxed);
        g.stage0HasQueueSubmitResult.store(true, std::memory_order_relaxed);
        if (submitRes != VK_SUCCESS)
        {
            vk::pipeline::Failed(submitRes, "the presenter's submission");
            VkSubmitInfo emptySubmit{ VK_STRUCTURE_TYPE_SUBMIT_INFO };
            std::lock_guard queueLock(vk::pipeline::QueueMutex());
            vkQueueSubmit(g.queue, 1, &emptySubmit, frame.inFlight);
            return false;
        }
        // The copy is in the queue ahead of anything the renderer submits from
        // now on, so the renderer may draw over the image.
        if (taken)
        {
            std::lock_guard lock(g.lock);
            g.taken = std::max(g.taken, taken);
            g.takenWake.notify_all();
        }
        if (presentId) stutters::Shown(presentId);

        VkPresentInfoKHR present{ VK_STRUCTURE_TYPE_PRESENT_INFO_KHR };
        present.waitSemaphoreCount = 1;
        present.pWaitSemaphores = &frame.rendered;
        present.swapchainCount = 1;
        present.pSwapchains = &g.swapchain;
        present.pImageIndices = &imageIndex;
        // The frame's serial is its present id: they only ever go up.
        VkPresentIdKHR id{ VK_STRUCTURE_TYPE_PRESENT_ID_KHR };
        id.swapchainCount = 1;
        id.pPresentIds = &presentId;
        // VK_GOOGLE_display_timing: ask for the next even boundary and let the
        // driver report when the frame actually landed. 0 is "no preference",
        // which is the first frame and the Compatibility/fallback path.
        VkPresentTimesInfoGOOGLE times{ VK_STRUCTURE_TYPE_PRESENT_TIMES_INFO_GOOGLE };
        VkPresentTimeGOOGLE time{};
        if (g.pacingStrategy == pacing::Strategy::DisplayTiming && presentId)
        {
            const int64_t desired = DesiredPresentNs(Nanoseconds());
            time.presentID = presentId;
            time.desiredPresentTime = uint64_t(std::max<int64_t>(desired, 0));
            times.swapchainCount = 1;
            times.pTimes = &time;
            present.pNext = &times;
            if (g.presentWait) times.pNext = &id;
        }
        else if (g.presentWait && presentId) present.pNext = &id;
        // Out of date and suboptimal here mean the window changed under the
        // present: the swapchain is remade before the next frame. Only a lost
        // device is a failure.
        g.stage0PresentAttempts.fetch_add(1, std::memory_order_relaxed);
        const VkResult presented = [&] {
            std::lock_guard queueLock(vk::pipeline::QueueMutex());
            return vkQueuePresentKHR(g.queue, &present);
        }();
        g.stage0LastPresentResult.store(int(presented), std::memory_order_relaxed);
        g.stage0HasPresentResult.store(true, std::memory_order_relaxed);
        if (presented == VK_SUCCESS || presented == VK_SUBOPTIMAL_KHR)
            g.stage0SuccessfulPresents.fetch_add(1, std::memory_order_relaxed);
        if (presented == VK_ERROR_OUT_OF_DATE_KHR ||
            (presented == VK_SUBOPTIMAL_KHR && !g.suboptimalIsExpected))
            g.remakeSwapchain = true;
        else
            vk::pipeline::Failed(presented, "present");
        if (g.presentWait && presentId &&
            (presented == VK_SUCCESS || presented == VK_SUBOPTIMAL_KHR))
        {
            std::lock_guard waiting(g.waitLock);
            g.waiting.push_back(presentId);
            g.waitWake.notify_one();
        }

        g.frameIndex = (g.frameIndex + 1) % kFramesInFlight;
        // Existing counter: counts present-path completions regardless of VkResult.
        // Stage 0.1 tracks successful presentations separately in stage0SuccessfulPresents.
        g.presented.fetch_add(1, std::memory_order_relaxed);
        {
            // Intervals between consecutive present-path completions (NOT confirmed display FPS).
            const uint64_t nowNs = uint64_t(std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now().time_since_epoch()).count());
            std::lock_guard lock(g.stage0FrameLock);
            if (g.stage0LastPresentPathNs > 0 && nowNs > g.stage0LastPresentPathNs)
                g.stage0Frames.Record(double(nowNs - g.stage0LastPresentPathNs) / 1e6);
            g.stage0LastPresentPathNs = nowNs;
        }
        return true;
    }

    // Shows the oldest queued frame, or with `idle` the window's own colour
    // before the renderer has finished any. Under frame generation
    // (framegen.h) a real frame is two presents: the frame made between it
    // and the one before, then the frame itself, a blank later.
    void DrawOneFrame(bool idle)
    {
        if (g.remakeSwapchain) RemakeSwapchain();
        if (g.remakeSwapchain || !g.swapchain) { LetGo(); return; }

        Frame* slot = nullptr;
        uint32_t imageIndex = 0;
        if (!Acquire(slot, imageIndex)) return;
        Frame& frame = *slot;

        Presenter::Queued shown;
        if (!idle)
        {
            std::lock_guard lock(g.lock);
            // Compatibility -- and every limit that is not 30 -- keeps the
            // original rule: off the blank the title finishes frames whenever
            // it likes, and the display takes one a blank, so the newest is
            // shown and the ones before it are let go.
            //
            // Smooth/Auto at 30 show every valid frame in order instead. The
            // renderer waits on WaitUntilTaken before drawing the next, so the
            // queue is normally two deep; ExcessToDrop is a ceiling for a
            // presenter that has stopped, not the normal path.
            if (!frame_rate::PresentInOrder())
            {
                while (!frame_rate::Console() && g.frameQueue.size() > 1)
                {
                    g.taken = std::max(g.taken, g.frameQueue.front().serial);
                    g.frameQueue.pop_front();
                    g.droppedFrames.fetch_add(1, std::memory_order_relaxed);
                    g.takenWake.notify_all();
                }
            }
            else
            {
                const size_t excess = pacing::ExcessToDrop(
                    g.frameQueue.size(), frame_rate::PacingMode(), frame_rate::Limited());
                for (size_t i = 0; i < excess && !g.frameQueue.empty(); ++i)
                {
                    g.taken = std::max(g.taken, g.frameQueue.front().serial);
                    g.frameQueue.pop_front();
                    g.droppedFrames.fetch_add(1, std::memory_order_relaxed);
                    g.takenWake.notify_all();
                }
            }
            if (!g.frameQueue.empty())
            {
                shown = g.frameQueue.front();
                g.frameQueue.pop_front();
            }
            // A producer waiting in ShowImage may continue.
            g.spaceWake.notify_all();
        }

        VkImage image = g.images[imageIndex];
        Begin(frame, image);

        const bool picture = shown.image && shown.width && shown.height;
        vk::framegen::Result generated;
        if (picture && vk::framegen::Wanted(frame_rate::Limit(), g.periodNs))
            generated = vk::framegen::Record(g.device, g.physical, frame.commands, shown.image,
                                             shown.width, shown.height, Nanoseconds(), g.periodNs, shown.serial);
        else if (picture)
            vk::framegen::Reset();
        const bool made = generated.made && generated.real;

        if (picture)
            // The renderer's frame is in TRANSFER_SRC layout, and its owner does not draw into it
            // again until this copy is submitted (WaitUntilTaken).
            DrawPicture(frame, image, made ? generated.made : shown.image, shown.width, shown.height);
        else
        {
            g.emptyPresents.fetch_add(1, std::memory_order_relaxed);
            // A recognisably "nothing rendered yet" colour rather than black, so
            // a blank window is distinguishable from a dead one.
            VkClearColorValue colour{};
            colour.float32[0] = 0.06f; colour.float32[1] = 0.07f; colour.float32[2] = 0.10f; colour.float32[3] = 1.0f;
            VkImageSubresourceRange range{ VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 };
            vkCmdClearColorImage(frame.commands, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &colour, 1, &range);
        }
        // A made frame carries no present id: the id is the real frame's, on its own present.
        if (!SubmitAndPresent(frame, imageIndex, shown.serial, made ? 0 : shown.serial) || !made) return;

        // The real frame, from framegen's copy of it: the renderer has its image back already.
        // FIFO holds this present until the made one has had its blank.
        if (g.remakeSwapchain || !Acquire(slot, imageIndex)) return;
        image = g.images[imageIndex];
        Begin(*slot, image);
        DrawPicture(*slot, image, generated.real, shown.width, shown.height);
        SubmitAndPresent(*slot, imageIndex, 0, shown.serial);
    }

    // Destroys everything built on the GPU and its instance. `releaseWindow`
    // is false when a failed bring-up is being retried with the system driver:
    // the activity's window is still the one the new surface presents to.
    void Teardown(bool releaseWindow = true)
    {
        if (g.device)
        {
            vkDeviceWaitIdle(g.device);
            DestroyOverlay();
            vk::upscale::Destroy(g.device);
            vk::framegen::Destroy(g.device);
            for (auto& frame : g.frames)
            {
                if (frame.acquired) vkDestroySemaphore(g.device, frame.acquired, nullptr);
                if (frame.rendered) vkDestroySemaphore(g.device, frame.rendered, nullptr);
                if (frame.inFlight) vkDestroyFence(g.device, frame.inFlight, nullptr);
            }
            if (g.pool) vkDestroyCommandPool(g.device, g.pool, nullptr);
            if (g.swapchain) vkDestroySwapchainKHR(g.device, g.swapchain, nullptr);
#if defined(PES17_VULKAN_DYNAMIC)
            vk::loader::ForgetDevice();
#endif
            vkDestroyDevice(g.device, nullptr);
            g.pool = VK_NULL_HANDLE;
            g.swapchain = VK_NULL_HANDLE;
            g.device = VK_NULL_HANDLE;
            for (auto& frame : g.frames) frame = Frame{};
        }
        if (g.surface) vkDestroySurfaceKHR(g.instance, g.surface, nullptr);
        if (g_messenger)
        {
            LOGI("vulkan: %llu validation messages", (unsigned long long)g_validationMessages.load());
            if (auto destroy = reinterpret_cast<PFN_vkDestroyDebugUtilsMessengerEXT>(
                    vkGetInstanceProcAddr(g.instance, "vkDestroyDebugUtilsMessengerEXT")))
                destroy(g.instance, g_messenger, nullptr);
            g_messenger = VK_NULL_HANDLE;
        }
        if (g.instance) vkDestroyInstance(g.instance, nullptr);
#ifdef PES17_USE_SDL
        if (g.window) SDL_DestroyWindow(g.window);
        g.window = nullptr;
#endif
#ifdef PES17_ANDROID
        if (releaseWindow && g.nativeWindow)
        {
            android::ReleaseWindow(g.nativeWindow);
            g.nativeWindow = nullptr;
            android::WindowReleased();
        }
#endif
        g.surface = VK_NULL_HANDLE;
        g.instance = VK_NULL_HANDLE;
        g.images.clear();
    }

#ifdef PES17_ANDROID
    // The Vulkan surface for the window the activity handed over.
    bool CreateSurfaceForWindow()
    {
#if defined(PES17_VULKAN_DYNAMIC)
        if (!vkCreateAndroidSurfaceKHR)
        {
            LOGE("vulkan: this driver has no VK_KHR_android_surface, so it cannot present");
            android::SetStatus("This graphics driver cannot present to the screen."
                               " Switch back to the system driver.");
            return false;
        }
#endif
        VkAndroidSurfaceCreateInfoKHR info{ VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR };
        info.window = g.nativeWindow;
        return Check(vkCreateAndroidSurfaceKHR(g.instance, &info, nullptr, &g.surface),
                     "vkCreateAndroidSurfaceKHR");
    }

    // The activity's surface changed: it was destroyed, or destroyed and made
    // again. Everything built on the old one goes -- in this order, and
    // before surfaceDestroyed is allowed to return -- and the new one, if
    // there is one by now, gets a swapchain.
    void AdoptNewSurface()
    {
        const uint64_t generation = android::WindowGeneration();

        if (g.device)
        {
            // Nothing of ours may still be reading or presenting the images.
            // The renderer submits to the same queue, so its lock is what
            // makes waiting for the device meaningful.
            std::lock_guard held(vk::pipeline::QueueMutex());
            vk::pipeline::Failed(vkDeviceWaitIdle(g.device), "the device before a surface change");
        }
        if (g.swapchain)
        {
            std::unique_lock life(g.swapchainLife);
            vkDestroySwapchainKHR(g.device, g.swapchain, nullptr);
            g.swapchain = VK_NULL_HANDLE;
            std::lock_guard waiting(g.waitLock);
            g.waiting.clear();
            g.lastShownNs = -1;
        }
        if (g.surface)
        {
            vkDestroySurfaceKHR(g.instance, g.surface, nullptr);
            g.surface = VK_NULL_HANDLE;
        }
        if (g.nativeWindow)
        {
            android::ReleaseWindow(g.nativeWindow);
            g.nativeWindow = nullptr;
            // surfaceDestroyed is waiting on exactly this.
            android::WindowReleased();
        }
        LetGo();

        g.generation = generation;
        g.nativeWindow = android::AcquireWindow();
        if (!g.nativeWindow) return;          // gone for now; the loop waits
        if (!CreateSurfaceForWindow()) return;
        g.remakeSwapchain = true;
        RemakeSwapchain();
        LOGI("vulkan: presenting to the new surface (%ux%u)", g.extent.width, g.extent.height);
    }
#endif

    bool Bring()
    {
#ifdef PES17_ANDROID
        std::string error;
        if (!vk::loader::Opened() && !vk::loader::Open(error))
        {
            LOGE("vulkan: %s", error.c_str());
            android::SetStatus(("No Vulkan driver could be opened: " + error).c_str());
            return false;
        }
        // The game thread runs ahead of the activity's layout; the first
        // surface can be a moment away.
        while (android::Running() && !android::WaitForWindow(250)) {}
        if (!android::Running()) return false;
        g.generation = android::WindowGeneration();
        g.nativeWindow = android::AcquireWindow();
        if (!g.nativeWindow) { LOGW("vulkan: no surface to present to"); return false; }
        // The first attempt may be with an imported driver, so a failure here
        // is not the end: the driver is dropped and the phone's own libvulkan.so
        // is tried in its place. A run must not die -- or keep a half-selected
        // driver -- because a package loaded but could not make an instance or
        // find a GPU. The selection the player made is left in the app's
        // settings for the next start; this run is the system's.
        const bool custom = android::driver::UsingCustom();
        std::string how;
        auto bringUp = [&](android::driver::policy::Check& failure) -> bool {
            failure = android::driver::policy::Check::kNone;
            if (!CreateInstance()) {
                failure = android::driver::policy::Check::kInstance;
                return false;
            }
            if (!CreateSurfaceForWindow()) {
                failure = android::driver::policy::Check::kSurface;
                return false;
            }
            if (!PickDevice()) {
                failure = android::driver::policy::Check::kDevice;
                return false;
            }
            if (!VerifyCustomDriver(failure)) return false;
            // What the renderer itself needs to initialise. A driver that comes
            // up but cannot make a device, swapchain, command pool or pipeline
            // layouts is as unusable as one that fails identification, and gets
            // the same system-driver fallback below.
            if (!CreateDevice()) {
                failure = android::driver::policy::Check::kRequiredFunction;
                return false;
            }
            if (!CreateSwapchain()) {
                failure = android::driver::policy::Check::kRequiredFunction;
                return false;
            }
            if (!CreateFrames()) {
                failure = android::driver::policy::Check::kRequiredFunction;
                return false;
            }
            if (!vk::pipeline::Initialise(g.device, g.physical, g.queue, g.queueFamily, g.instance))
            {
                failure = android::driver::policy::Check::kRequiredFunction;
                return false;
            }
            return true;
        };
        android::driver::policy::Check failure = android::driver::policy::Check::kNone;
        bool up = bringUp(failure);
        if (!up)
        {
            // Whatever came up is dropped in full before the loader changes:
            // pipeline objects on this device, the device, swapchain, frames,
            // surface and instance. Keeping the activity's window for the retry.
            vk::pipeline::Shutdown();
            Teardown(false);
        }
        if (!up && android::driver::policy::ShouldFallBack(custom, failure))
        {
            std::string error;
            LOGW("vulkan: the imported driver failed (%s); falling back to the system's",
                 android::driver::policy::Describe(failure));
            android::SetStatus((std::string("Imported driver failed: ") +
                                android::driver::policy::Describe(failure) +
                                ". Using the system driver.").c_str());
            if (vk::loader::ReopenSystem(error))
            {
                up = bringUp(failure);
                if (!up)
                {
                    LOGW("vulkan: the system driver failed too (%s)",
                         android::driver::policy::Describe(failure));
                    vk::pipeline::Shutdown();
                    Teardown(false);
                }
            }
            else
            {
                LOGE("vulkan: the system driver could not be opened either (%s)", error.c_str());
                android::SetStatus(("The system Vulkan driver could not be opened: " + error).c_str());
            }
        }
        if (!up)
        {
            // Nothing is left initialised. The window stays with the activity
            // until presenter shutdown, as it did before an init failure.
            Teardown(false);
            android::SetStatus(android::driver::policy::Describe(failure));
            return false;
        }
        android::SetStatus((std::string("Running on ") + vk::pipeline::DeviceName()).c_str());
        return true;
#else
        if (!SDL_InitSubSystem(SDL_INIT_VIDEO))
        {
            LOGW("vulkan: SDL video would not start (%s)", SDL_GetError());
            return false;
        }
        // Resizable, and fullscreen from the start under PES17_FULLSCREEN=1 --
        // borderless at the desktop's resolution, which SDL gives a window
        // asked for fullscreen without a mode of its own. F8 toggles it.
        g.fullscreen = env::Flag("PES17_FULLSCREEN");
        g.window = SDL_CreateWindow("Modern Warfare 2", kWidth, kHeight,
                                    SDL_WINDOW_VULKAN | SDL_WINDOW_RESIZABLE |
                                    (g.fullscreen ? SDL_WINDOW_FULLSCREEN : 0));
        if (!g.window) { LOGW("vulkan: no window (%s)", SDL_GetError()); return false; }
        if (!CreateInstance()) return false;
        if (!SDL_Vulkan_CreateSurface(g.window, g.instance, nullptr, &g.surface))
        {
            LOGW("vulkan: no surface (%s)", SDL_GetError());
            return false;
        }
        if (!PickDevice() || !CreateDevice() || !CreateSwapchain() || !CreateFrames())
            return false;
        SDL_ShowWindow(g.window);
        SDL_RaiseWindow(g.window);
        // Everything else that touches the GPU -- the texture cache, the
        // renderer -- allocates against this device rather than one of its own,
        // because an image cannot be shared between two.
        vk::pipeline::Initialise(g.device, g.physical, g.queue, g.queueFamily, g.instance);
        return true;
#endif
    }

    void Worker()
    {
        crash::RegisterThread("vulkan presenter");
        platform::SetThreadAffinity(platform::ThreadAffinityRole::RenderCore);
#ifdef PES17_ANDROID
        android::perf::AddHintThread(true);
#endif
        if (!Bring())
        {
            LOGW("vulkan: presenting disabled, continuing headless");
            g.running = false;
            g.ready = true;
            return;
        }
        ChoosePacing();
        FollowTheDisplay();
        g.ready = true;
        LOGI("vulkan: presenter running");

        while (g.running.load(std::memory_order_relaxed))
        {
#ifdef PES17_ANDROID
            // The app asked for the run to end.
            if (!android::Running()) break;
            // The activity's surface came, went, or was replaced.
            if (android::WindowGeneration() != g.generation) AdoptNewSurface();
            // Nothing to present to, or nothing worth presenting: the frames
            // the renderer finishes are let go at once, so the guest never
            // waits on a window that is not there.
            if (!g.surface || !g.swapchain || android::Paused())
            {
                LetGo();
                std::unique_lock lock(g.lock);
                g.wake.wait_for(lock, std::chrono::milliseconds(32));
                continue;
            }
#else
            SDL_Event event;
            while (SDL_PollEvent(&event))
                // Not `g.running = false`: that stops the pump, and with nothing
                // pumping, the window stops repainting and SDL stops seeing the
                // keyboard and the pad, which looks like a freeze while the guest
                // runs on headless forever. Ending the process is what closing the
                // window means. The shutdown joins this thread, so it runs on one
                // of its own and this loop keeps the window alive until it lands.
                if (event.type == SDL_EVENT_QUIT ||
                    event.type == SDL_EVENT_WINDOW_CLOSE_REQUESTED)
                    crash::RequestExit("the window was closed");
                // F10, F11, F9, F7 and F5 are diagnostics.
                // F10 captures the next frames that draw the world. A defect
                // that only appears in motion has to be caught by somebody
                // watching for it; no time chosen in advance will do.
                else if (diag::kOn && event.type == SDL_EVENT_KEY_DOWN && !event.key.repeat &&
                         event.key.scancode == SDL_SCANCODE_F10)
                    vk::capture::RequestNow(4);
                // F11 captures every world frame until pressed again, for
                // flicker: which frame goes wrong is not known in advance.
                // Not F12, which is RenderDoc's own key.
                else if (diag::kOn && event.type == SDL_EVENT_KEY_DOWN && !event.key.repeat &&
                         event.key.scancode == SDL_SCANCODE_F11)
                    vk::capture::ToggleStream();
                // F9 asks the title where the player stands, so a spot seen in
                // play can be given back to setviewpos. The answer is printed
                // under PES17_ENGINE_LOG=1.
                else if (diag::kOn && event.type == SDL_EVENT_KEY_DOWN && !event.key.repeat &&
                         event.key.scancode == SDL_SCANCODE_F9)
                {
                    console::RunNow("viewpos");
                    LOGI("console: F9 -- viewpos asked for");
                }
                // F5 runs the console command PES17_F5 names: `noclip`, say, once
                // a level's opening is behind.
                else if (diag::kOn && event.type == SDL_EVENT_KEY_DOWN && !event.key.repeat &&
                         event.key.scancode == SDL_SCANCODE_F5 && diag::Text("PES17_F5"))
                {
                    console::RunNow(diag::Text("PES17_F5"));
                    LOGI("console: F5 -- %s", diag::Text("PES17_F5"));
                }
                // F7: "I saw a flash just now" -- a mark in the log, and the
                // frames before it written out when PES17_FLASH_FRAMES keeps them.
                // Under PES17_STUTTERS it marks a hitch instead.
                else if (diag::kOn && event.type == SDL_EVENT_KEY_DOWN && !event.key.repeat &&
                         event.key.scancode == SDL_SCANCODE_F7)
                {
                    if (stutters::On()) stutters::Mark("F7");
                    else vk::renderer::FlashSeen("F7");
                }
                // F6 opens the online service's invitation, when it has one:
                // Steam's overlay, with a friend list to pick from.
                else if (event.type == SDL_EVENT_KEY_DOWN && !event.key.repeat &&
                         event.key.scancode == SDL_SCANCODE_F6)
                {
                    if (auto* service = online::Get()) service->InviteFriends();
                }
                // F8 toggles fullscreen. The size change that follows arrives as
                // an event like any other resize.
                else if (event.type == SDL_EVENT_KEY_DOWN && !event.key.repeat &&
                         event.key.scancode == SDL_SCANCODE_F8)
                {
                    g.fullscreen = !g.fullscreen;
                    if (!SDL_SetWindowFullscreen(g.window, g.fullscreen))
                    {
                        LOGW("vulkan: fullscreen would not toggle (%s)", SDL_GetError());
                        g.fullscreen = !g.fullscreen;
                    }
                }
                // The window's size in pixels changed -- dragged, maximised,
                // fullscreen -- and the swapchain has to be its size.
                else if (event.type == SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED ||
                         event.type == SDL_EVENT_WINDOW_RESIZED)
                    g.remakeSwapchain = true;
#endif  // PES17_ANDROID

            // What reached the panel since the last time, for the phase the
            // 30 FPS pacer and the trace use.
            PollDisplayTiming();

            // A frame to show, or 16 ms to go round the events again. Until the
            // renderer has finished one, the window shows its own colour.
            bool queued = false;
            {
                std::unique_lock lock(g.lock);
                g.wake.wait_for(lock, std::chrono::milliseconds(16),
                                [] { return !g.frameQueue.empty() || !g.running; });
                queued = !g.frameQueue.empty();
            }
            if (!g.running) break;
            if (queued) DrawOneFrame(false);
            else if (!g.presented.load(std::memory_order_relaxed)) DrawOneFrame(true);
        }
        LOGI("vulkan: presenter stopped after %llu frames, %llu swapchains",
             (unsigned long long)g.presented.load(), (unsigned long long)g.swapchainsMade);
    }
}

bool vk::Start()
{
    // Every build opens it; PES17_WINDOW=0 keeps it shut, for a headless
    // measurement run. On Android there is nothing else to be: the activity
    // is already on screen waiting for frames.
    const bool window = !env::Text("PES17_WINDOW") || env::Flag("PES17_WINDOW");
    if (!window) return false;

    g.running = true;
    g.worker = std::thread(Worker);
    while (!g.ready.load(std::memory_order_acquire)) std::this_thread::yield();
    return g.running.load();
}

void vk::ShowImage(void* image, uint32_t width, uint32_t height, uint64_t serial)
{
    if (!g.running.load(std::memory_order_relaxed)) return;
    std::unique_lock lock(g.lock);
    if (frame_rate::PresentInOrder())
    {
        // Backpressure, not a drop: when the presenter already holds a full
        // queue the renderer waits here instead of building a backlog that
        // would only add input latency. The wait is bounded so a window that
        // has stopped taking frames cannot hold the guest forever.
        const size_t capacity = pacing::QueueCapacity(frame_rate::PacingMode(), frame_rate::Limited());
        g.spaceWake.wait_for(lock, std::chrono::milliseconds(250), [&] {
            return g.frameQueue.size() < capacity || !g.running.load(std::memory_order_relaxed);
        });
        while (g.frameQueue.size() >= capacity && g.running.load(std::memory_order_relaxed))
        {
            g.taken = std::max(g.taken, g.frameQueue.front().serial);
            g.frameQueue.pop_front();
            g.droppedFrames.fetch_add(1, std::memory_order_relaxed);
            g.takenWake.notify_all();
        }
    }
    g.frameQueue.push_back({ static_cast<VkImage>(image), width, height, serial });
    g.lastQueued.store(serial, std::memory_order_relaxed);
    g.wake.notify_one();
}

void vk::WaitUntilTaken(uint64_t serial)
{
    if (!serial || !g.running.load(std::memory_order_relaxed)) return;
#ifdef PES17_ANDROID
    // The activity is not in front: there is no surface to copy the frame
    // out to, and waiting a quarter of a second for one, every frame, is a
    // game running at 4 fps in the background with the phone getting hot.
    if (android::Paused())
    {
        std::lock_guard lock(g.lock);
        while (!g.frameQueue.empty() && g.frameQueue.front().serial <= serial)
            g.frameQueue.pop_front();
        g.taken = std::max(g.taken, serial);
        return;
    }
#endif
    std::unique_lock lock(g.lock);
    if (g.takenWake.wait_for(lock, std::chrono::milliseconds(250),
                             [&] { return g.taken >= serial || !g.running; }))
        return;
    // A quarter of a second without the window taking a frame: it is hidden
    // or its display has stopped. The game does not wait on a window.
    while (!g.frameQueue.empty() && g.frameQueue.front().serial <= serial) g.frameQueue.pop_front();
    g.taken = std::max(g.taken, serial);
    static std::atomic<uint32_t> told{ 0 };
    if (told.fetch_add(1) < 4)
        LOGW("vulkan: the window took no frame in 250 ms; frames up to %llu let go unshown",
             (unsigned long long)serial);
}

uint64_t vk::GuestBlankPeriod()
{
    const uint64_t period = g.guestPeriodNs.load(std::memory_order_relaxed);
    // Nothing reached the screen for half a second (minimised, or no window
    // yet): there is no display clock to follow.
    if (!period || Nanoseconds() - g.guestPeriodAt.load(std::memory_order_relaxed) > 500'000'000)
        return 0;
    return period;
}

// The window thread has to stop before anything that owns an image it might be
// showing is torn down, but the device has to outlive that teardown -- so
// stopping and destroying are two steps rather than one.
void vk::StopPresenting()
{
    if (!g.worker.joinable()) return;
    g.running = false;
    { std::lock_guard lock(g.lock); g.wake.notify_all(); g.takenWake.notify_all(); g.spaceWake.notify_all(); }
    { std::lock_guard lock(g.waitLock); g.waitWake.notify_all(); }
    g.worker.join();
    if (g.waiter.joinable())
    {
        g.waiter.join();
        LOGI("vulkan: the display's blank measured %.1f us; frames behind the one on screen"
             " when it was shown: 0 x%llu, 1 x%llu, 2 x%llu, 3+ x%llu; the guest's blank ran"
             " at the display's for %llu, longer for %llu",
             g.periodNs / 1000.0, (unsigned long long)g.behindCount[0],
             (unsigned long long)g.behindCount[1], (unsigned long long)g.behindCount[2],
             (unsigned long long)g.behindCount[3],              (unsigned long long)g.shownOnTime, (unsigned long long)g.stretched);
        if (g.tracePacing) LogPacingTrace();
    }
}

void vk::Stop()
{
    StopPresenting();
    Teardown();
}

bool vk::Running() { return g.running.load(); }
uint64_t vk::PresentedFrames() { return g.presented.load(); }

std::string vk::PresenterReport()
{
    std::string out;
    char line[512];
    auto add = [&](const char* format, auto... args) {
        snprintf(line, sizeof(line), format, args...);
        out += line;
    };
    add("presenter: running %d, swapchains made %llu, %zu swapchain images, %ux%u, present mode FIFO\n",
        int(g.running.load()), (unsigned long long)g.swapchainsMade, g.images.size(), g.extent.width, g.extent.height);
    add("presenter: %u frames in flight, present_wait %d, suboptimal expected %d, fullscreen %d\n",
        kFramesInFlight, int(g.presentWait), int(g.suboptimalIsExpected), int(g.fullscreen));
    add("pacing: mode %s, strategy %s, display timing %d, display period %.4f ms\n",
        pacing::ModeName(g.pacingMode), pacing::StrategyName(g.pacingStrategy),
        int(g.displayTiming), g.displayPeriodNs / 1e6);
    add("presents: %llu total, %llu through the upscaler, %llu through the plain blit, %llu with nothing to show, "
        "%llu frames let go unshown (newest-wins when the title is off the blank)\n",
        (unsigned long long)g.presented.load(), (unsigned long long)g.upscaledPresents.load(),
        (unsigned long long)g.blitPresents.load(), (unsigned long long)g.emptyPresents.load(),
        (unsigned long long)g.droppedFrames.load());
    add("display clock: nominal %.3f ms (exact %d), measured %.3f ms, on time %llu, stretched %llu, "
        "behind 0/1/2/3+: %llu/%llu/%llu/%llu\n",
        g.nominalNs / 1e6, int(g.exactRate), g.periodNs / 1e6, (unsigned long long)g.shownOnTime,
        (unsigned long long)g.stretched, (unsigned long long)g.behindCount[0], (unsigned long long)g.behindCount[1],
        (unsigned long long)g.behindCount[2], (unsigned long long)g.behindCount[3]);
    add("upscaler: %s now\n", vk::upscale::Enabled() ? "on" : "off");
    add("framegen: %s now, %llu frames made\n", vk::framegen::Wanted(frame_rate::Limit(), g.periodNs) ? "on" : "off",
        (unsigned long long)vk::framegen::MadeFrames());

    if (g.physical)
    {
        VkPhysicalDeviceProperties props{};
        vkGetPhysicalDeviceProperties(g.physical, &props);
        add("device: %s, type %u, vendor 0x%x, device 0x%x\n", props.deviceName, unsigned(props.deviceType),
            props.vendorID, props.deviceID);
        add("vulkan: API %u.%u.%u, driver version 0x%x (%u.%u.%u)\n", VK_API_VERSION_MAJOR(props.apiVersion),
            VK_API_VERSION_MINOR(props.apiVersion), VK_API_VERSION_PATCH(props.apiVersion), props.driverVersion,
            VK_API_VERSION_MAJOR(props.driverVersion), VK_API_VERSION_MINOR(props.driverVersion),
            VK_API_VERSION_PATCH(props.driverVersion));
        VkPhysicalDeviceFeatures features{};
        vkGetPhysicalDeviceFeatures(g.physical, &features);
        add("features: textureCompressionBC %d, ASTC_LDR %d, ETC2 %d, sampleRateShading %d, independentBlend %d\n",
            int(features.textureCompressionBC), int(features.textureCompressionASTC_LDR),
            int(features.textureCompressionETC2), int(features.sampleRateShading), int(features.independentBlend));
        add("limits: maxImageDimension2D %u, maxFramebufferWidth %u, maxColorAttachments %u, maxPerStageDescriptorSamplers %u\n",
            props.limits.maxImageDimension2D, props.limits.maxFramebufferWidth, props.limits.maxColorAttachments,
            props.limits.maxPerStageDescriptorSamplers);
        add("stage0.descriptor_limits: maxPerStageSamplers %u, maxPerStageSampledImages %u, "
            "maxSetSamplers %u, maxSetSampledImages %u, maxPerStageResources %u, "
            "maxBoundSets %u, maxDynUBOs %u, maxDynSSBOs %u\n",
            props.limits.maxPerStageDescriptorSamplers,
            props.limits.maxPerStageDescriptorSampledImages,
            props.limits.maxDescriptorSetSamplers,
            props.limits.maxDescriptorSetSampledImages,
            props.limits.maxPerStageResources,
            props.limits.maxBoundDescriptorSets,
            props.limits.maxDescriptorSetUniformBuffersDynamic,
            props.limits.maxDescriptorSetStorageBuffersDynamic);
        {
            const bool deviceHasDriverPropsExt =
                vk::pipeline::DeviceHasExtension(g.physical, VK_KHR_DRIVER_PROPERTIES_EXTENSION_NAME);
#if defined(PES17_VULKAN_DYNAMIC)
            const bool hasGetProps2CoreFn = (vkGetPhysicalDeviceProperties2 != nullptr);
#else
            const bool hasGetProps2CoreFn = true;
#endif
            PFN_vkGetPhysicalDeviceProperties2KHR getProps2Khr = nullptr;
            if (g.stage0InstanceApiVersion < VK_API_VERSION_1_1 &&
                g.stage0HasGetProps2Ext && g.instance
#if defined(PES17_VULKAN_DYNAMIC)
                && vkGetInstanceProcAddr
#endif
                )
            {
                getProps2Khr = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2KHR>(
                    vkGetInstanceProcAddr(g.instance, "vkGetPhysicalDeviceProperties2KHR"));
            }
            const auto queryPath = vk::stage0::SelectDriverPropsQuery(
                VK_API_VERSION_MAJOR(g.stage0InstanceApiVersion),
                VK_API_VERSION_MINOR(g.stage0InstanceApiVersion),
                hasGetProps2CoreFn,
                g.stage0HasGetProps2Ext,
                getProps2Khr != nullptr,
                VK_API_VERSION_MAJOR(props.apiVersion),
                VK_API_VERSION_MINOR(props.apiVersion),
                deviceHasDriverPropsExt);
            if (queryPath != vk::stage0::DriverPropsQueryPath::kUnavailable)
            {
                VkPhysicalDeviceDriverProperties driver{ VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES };
                VkPhysicalDeviceProperties2 props2{ VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2 };
                props2.pNext = &driver;
                if (queryPath == vk::stage0::DriverPropsQueryPath::kCore11Plus)
                    vkGetPhysicalDeviceProperties2(g.physical, &props2);
                else
                    getProps2Khr(g.physical, &props2);
                add("stage0.driver: id %u, name '%s', info '%s' (via %s)\n",
                    unsigned(driver.driverID), driver.driverName, driver.driverInfo,
                    vk::stage0::DriverPropsQueryPathName(queryPath));
            }
            else
            {
                add("stage0.driver: unavailable (instanceApi %u.%u, deviceApi %u.%u, "
                    "hasDriverPropsExt %d, hasProps2Core %d, hasProps2Ext %d)\n",
                    VK_API_VERSION_MAJOR(g.stage0InstanceApiVersion),
                    VK_API_VERSION_MINOR(g.stage0InstanceApiVersion),
                    VK_API_VERSION_MAJOR(props.apiVersion),
                    VK_API_VERSION_MINOR(props.apiVersion),
                    int(deviceHasDriverPropsExt),
                    int(hasGetProps2CoreFn),
                    int(g.stage0HasGetProps2Ext));
            }
        }
        {
            constexpr VkFormatFeatureFlags kNeeded = VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT |
                VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT | VK_FORMAT_FEATURE_TRANSFER_DST_BIT;
            auto fmtOk = [&](VkFormat f) {
                VkFormatProperties fp{};
                vkGetPhysicalDeviceFormatProperties(g.physical, f, &fp);
                return (fp.optimalTilingFeatures & kNeeded) == kNeeded ? 1 : 0;
            };
            add("stage0.formats: BC1=%d/%d BC2=%d/%d BC3=%d/%d BC4=%d BC5=%d ASTC4x4=%d/%d\n",
                fmtOk(VK_FORMAT_BC1_RGBA_UNORM_BLOCK), fmtOk(VK_FORMAT_BC1_RGBA_SRGB_BLOCK),
                fmtOk(VK_FORMAT_BC2_UNORM_BLOCK), fmtOk(VK_FORMAT_BC2_SRGB_BLOCK),
                fmtOk(VK_FORMAT_BC3_UNORM_BLOCK), fmtOk(VK_FORMAT_BC3_SRGB_BLOCK),
                fmtOk(VK_FORMAT_BC4_UNORM_BLOCK), fmtOk(VK_FORMAT_BC5_UNORM_BLOCK),
                fmtOk(VK_FORMAT_ASTC_4x4_UNORM_BLOCK), fmtOk(VK_FORMAT_ASTC_4x4_SRGB_BLOCK));
        }
        if (g.surface)
        {
            uint32_t modes = 0;
            vkGetPhysicalDeviceSurfacePresentModesKHR(g.physical, g.surface, &modes, nullptr);
            std::vector<VkPresentModeKHR> list(modes);
            if (modes) vkGetPhysicalDeviceSurfacePresentModesKHR(g.physical, g.surface, &modes, list.data());
            out += "surface present modes:";
            for (VkPresentModeKHR mode : list) { add(" %d", int(mode)); }
            out += "\n";
        }
        uint32_t count = 0;
        vkEnumerateDeviceExtensionProperties(g.physical, nullptr, &count, nullptr);
        std::vector<VkExtensionProperties> extensions(count);
        if (count) vkEnumerateDeviceExtensionProperties(g.physical, nullptr, &count, extensions.data());
        out += "device extensions:";
        for (const VkExtensionProperties& e : extensions) { out += ' '; out += e.extensionName; }
        out += "\n";
    }
    {
        vk::stage0::FrameStats stats{};
        {
            std::lock_guard lock(g.stage0FrameLock);
            stats = g.stage0Frames.Snapshot();
        }
        const uint64_t presentAttempts = g.stage0PresentAttempts.load(std::memory_order_relaxed);
        const uint64_t successfulPresents = g.stage0SuccessfulPresents.load(std::memory_order_relaxed);
        const uint64_t presentPathCompletions = g.presented.load(std::memory_order_relaxed);
        const uint64_t queueSubmitAttempts = g.stage0QueueSubmitAttempts.load(std::memory_order_relaxed);
        const uint64_t empty = g.emptyPresents.load(std::memory_order_relaxed);
        const bool hasPresentResult = g.stage0HasPresentResult.load(std::memory_order_relaxed);
        const bool hasQueueSubmitResult = g.stage0HasQueueSubmitResult.load(std::memory_order_relaxed);
        const char* reason = vk::stage0::SwapDiagnosticReason(
            g.running.load(std::memory_order_relaxed), g.swapchain != VK_NULL_HANDLE,
            g.swapchainsMade, successfulPresents, presentAttempts, empty);
        char lastPresentBuf[32];
        if (hasPresentResult)
            snprintf(lastPresentBuf, sizeof(lastPresentBuf), "%d",
                     g.stage0LastPresentResult.load(std::memory_order_relaxed));
        else
            snprintf(lastPresentBuf, sizeof(lastPresentBuf), "unavailable");
        char lastQueueSubmitBuf[32];
        if (hasQueueSubmitResult)
            snprintf(lastQueueSubmitBuf, sizeof(lastQueueSubmitBuf), "%d",
                     g.stage0LastQueueSubmitResult.load(std::memory_order_relaxed));
        else
            snprintf(lastQueueSubmitBuf, sizeof(lastQueueSubmitBuf), "unavailable");
        add("stage0.present_path: samples %zu, derivedRate %.1f/s, avg %.2f ms, p95 %.2f ms, p99 %.2f ms\n",
            stats.samples, stats.presentPathRateHz, stats.avgMs, stats.p95Ms, stats.p99Ms);
        add("stage0.swap: presentAttempts %llu, successfulPresents %llu, presentPathCompletions %llu, "
            "empty %llu, queueSubmitAttempts %llu, lastQueueSubmitResult %s, lastPresentResult %s, reason %s\n",
            (unsigned long long)presentAttempts, (unsigned long long)successfulPresents,
            (unsigned long long)presentPathCompletions, (unsigned long long)empty,
            (unsigned long long)queueSubmitAttempts, lastQueueSubmitBuf, lastPresentBuf, reason);
        add("stage1.gpu_profile: %s\n", vk::pipeline::GpuProfileSummary());
        add("stage1.texture_slots: active %u, clamped %d\n",
            vk::pipeline::ActiveTextureSlots(), int(vk::pipeline::ClampedTextureSlots()));
    }
    return out;
}

#endif  // PES17_HAVE_VULKAN && PES17_USE_SDL
