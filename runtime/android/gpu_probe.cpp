// What GPU this phone actually has, asked of Android's own Vulkan.
//
// The Drivers page has to know whether the phone is Adreno or Mali before it
// lets the player pick a package, and the answer cannot come from Build.MODEL,
// the manufacturer, or a chipset name: the same marketing name is sold with
// different parts, and a device name is a string the OEM writes. Vulkan's
// VkPhysicalDeviceProperties is the one answer the driver itself gives.
//
// This probe deliberately ignores the player's imported driver: it opens
// `libvulkan.so` by name, which is the platform loader in front of the vendor
// driver. It runs in the launcher process, where no custom driver is selected.
// A phone with no Vulkan, or a loader that will not create an instance, gets
// ok=false -- which the app shows as "not detected" rather than guessing.
//
// Nothing here keeps a device open: the instance is destroyed before returning.
#ifdef PES17_ANDROID

#include "android.h"

#include <dlfcn.h>

#include <cstring>
#include <string>
#include <vector>

#ifndef VK_NO_PROTOTYPES
#   define VK_NO_PROTOTYPES 1
#endif
#include <vulkan/vulkan.h>

namespace
{
    template <typename Pointer>
    Pointer Entry(void* library, const char* name)
    {
        return library ? reinterpret_cast<Pointer>(dlsym(library, name)) : nullptr;
    }

    // The first GPU that is not a software renderer, preferring the vendor this
    // app ships compatibility work for. A phone exposes one physical device in
    // practice; the loop is what makes an emulator's SwiftShader answer not be
    // mistaken for hardware.
    bool IsHardware(const VkPhysicalDeviceProperties& properties)
    {
        if (properties.deviceType == VK_PHYSICAL_DEVICE_TYPE_CPU) return false;
        return std::strstr(properties.deviceName, "SwiftShader") == nullptr &&
               std::strstr(properties.deviceName, "llvmpipe") == nullptr;
    }
}

android::gpu::Probe android::gpu::ProbeSystem()
{
    Probe result;

    void* library = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!library) library = dlopen("libvulkan.so.1", RTLD_NOW | RTLD_LOCAL);
    if (!library) return result;

    const auto getInstanceProcAddr = Entry<PFN_vkGetInstanceProcAddr>(library, "vkGetInstanceProcAddr");
    if (!getInstanceProcAddr) return result;
    const auto createInstance =
        reinterpret_cast<PFN_vkCreateInstance>(getInstanceProcAddr(nullptr, "vkCreateInstance"));
    if (!createInstance) return result;

    VkApplicationInfo application{ VK_STRUCTURE_TYPE_APPLICATION_INFO };
    application.pApplicationName = "pes17recomp";
    application.applicationVersion = 1;
    application.pEngineName = "pes17recomp";
    application.engineVersion = 1;
    // 1.0: an instance is created only to enumerate. Asking for a newer version
    // here would exclude a 1.0 driver from answering at all.
    application.apiVersion = VK_API_VERSION_1_0;

    VkInstanceCreateInfo info{ VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO };
    info.pApplicationInfo = &application;

    VkInstance instance = VK_NULL_HANDLE;
    if (createInstance(&info, nullptr, &instance) != VK_SUCCESS || !instance) return result;

    const auto enumerate = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(
        getInstanceProcAddr(instance, "vkEnumeratePhysicalDevices"));
    const auto properties = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(
        getInstanceProcAddr(instance, "vkGetPhysicalDeviceProperties"));
    const auto properties2 = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2>(
        getInstanceProcAddr(instance, "vkGetPhysicalDeviceProperties2"));
    const auto destroy =
        reinterpret_cast<PFN_vkDestroyInstance>(getInstanceProcAddr(instance, "vkDestroyInstance"));

    if (enumerate && properties)
    {
        uint32_t count = 0;
        if (enumerate(instance, &count, nullptr) == VK_SUCCESS && count > 0)
        {
            std::vector<VkPhysicalDevice> devices(count);
            if (enumerate(instance, &count, devices.data()) == VK_SUCCESS)
            {
                bool found = false;
                for (VkPhysicalDevice device : devices)
                {
                    VkPhysicalDeviceProperties p{};
                    properties(device, &p);
                    if (!IsHardware(p)) continue;
                    // driverID is VK_KHR_driver_properties, not the 1.0 struct.
                    uint32_t driverID = 0;
                    if (properties2)
                    {
                        VkPhysicalDeviceDriverProperties driver{
                            VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES };
                        VkPhysicalDeviceProperties2 more{
                            VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2 };
                        more.pNext = &driver;
                        properties2(device, &more);
                        driverID = uint32_t(driver.driverID);
                    }
                    // A vendor this app knows wins over "the first one", so a
                    // device that exposes a software device beside its GPU is
                    // still classified from the GPU.
                    const bool known = p.vendorID == 0x5143 || p.vendorID == 0x13B5;
                    if (!found || known)
                    {
                        result.ok = true;
                        result.vendorID = p.vendorID;
                        result.deviceID = p.deviceID;
                        result.driverID = driverID;
                        result.driverVersion = p.driverVersion;
                        result.apiVersion = p.apiVersion;
                        result.deviceName = p.deviceName;
                        found = true;
                        if (known) break;
                    }
                }
            }
        }
    }

    if (destroy) destroy(instance, nullptr);
    // The library stays loaded on purpose: its instance is gone, and unloading a
    // loader the rest of the process may reach for is not worth the risk.
    return result;
}

#endif  // PES17_ANDROID
