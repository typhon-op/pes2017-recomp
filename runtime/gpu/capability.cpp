#include "capability.h"

#include <cstdio>

bool vk::caps::Software(const std::string& deviceName)
{
    return deviceName.find("SwiftShader") != std::string::npos ||
           deviceName.find("llvmpipe") != std::string::npos;
}

vk::caps::Capabilities vk::caps::Derive(const Facts& facts)
{
    Capabilities capabilities;
    capabilities.vendorID = facts.vendorID;
    capabilities.deviceID = facts.deviceID;
    capabilities.driverVersion = facts.driverVersion;
    capabilities.apiVersion = facts.apiVersion;
    capabilities.deviceName = facts.deviceName;
    // Both ASTC profiles or none: converting a texture for a device that can only
    // carry one of them leaves half the textures on a path that cannot sample them.
    capabilities.astc = facts.astcLdr && facts.astcHdr;
    capabilities.bc = facts.textureCompressionBC;
    capabilities.geometryShader = facts.geometryShader;
    capabilities.wideLines = facts.wideLines;
    capabilities.maxClipDistances = facts.maxClipDistances;
    capabilities.memoryMB = facts.memoryMB;
    capabilities.software = Software(facts.deviceName);
    return capabilities;
}

std::string vk::caps::Describe(const Capabilities& capabilities)
{
    // One line and no name escaping: the device name is the last field, so a name
    // with '=' or ',' in it cannot make an earlier key unreadable, and the log's
    // own repeat counting does not have to treat this as a multi-line record.
    char text[512];
    std::snprintf(text, sizeof text,
                  "vendor=%04X device=%04X driver=%u api=%u astc=%d bc=%d geometry=%d wideLines=%d "
                  "clipDistances=%u memoryMB=%u software=%d name=%s",
                  capabilities.vendorID, capabilities.deviceID, capabilities.driverVersion,
                  capabilities.apiVersion, capabilities.astc ? 1 : 0, capabilities.bc ? 1 : 0,
                  capabilities.geometryShader ? 1 : 0, capabilities.wideLines ? 1 : 0,
                  capabilities.maxClipDistances, capabilities.memoryMB,
                  capabilities.software ? 1 : 0, capabilities.deviceName.c_str());
    return text;
}
