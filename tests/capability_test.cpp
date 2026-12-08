// What a GPU's Vulkan answers mean (runtime/gpu/capability.h). The rules are
// plain C++: which extensions add up to "ASTC is usable", which name marks an
// emulator, and that the one-line record a measurement is attributed to carries
// every field. No Vulkan header and no phone are involved, which is exactly why
// these can be checked here.
#include "gpu/capability.h"

#include <cstdio>
#include <string>

namespace
{
    int g_checks = 0;
    int g_failures = 0;

    void Check(bool ok, const std::string& what)
    {
        g_checks++;
        if (!ok)
        {
            g_failures++;
            std::printf("FAIL: %s\n", what.c_str());
        }
    }

    using vk::caps::Capabilities;
    using vk::caps::Facts;

    void AstcNeedsBothProfiles()
    {
        Facts both;
        both.astcLdr = true;
        both.astcHdr = true;
        Check(vk::caps::Derive(both).astc, "ASTC LDR and HDR is ASTC");

        Facts ldrOnly;
        ldrOnly.astcLdr = true;
        Check(!vk::caps::Derive(ldrOnly).astc, "ASTC LDR alone is not: half the textures would land on it");

        Facts hdrOnly;
        hdrOnly.astcHdr = true;
        Check(!vk::caps::Derive(hdrOnly).astc, "ASTC HDR alone is not either");

        Facts none;
        Check(!vk::caps::Derive(none).astc, "no extension is no ASTC");
    }

    void TheRestArePassedThrough()
    {
        Facts facts;
        facts.textureCompressionBC = true;
        facts.geometryShader = true;
        facts.wideLines = true;
        facts.maxClipDistances = 8;
        facts.memoryMB = 6144;
        const Capabilities capabilities = vk::caps::Derive(facts);
        Check(capabilities.bc, "BC sampling is the feature bit");
        Check(capabilities.geometryShader, "a geometry shader is the feature bit");
        Check(capabilities.wideLines, "wide lines are the feature bit");
        Check(capabilities.maxClipDistances == 8, "the clip distance count is the limit");
        Check(capabilities.memoryMB == 6144, "the memory class is the device's RAM");
    }

    void IdentityIsCarriedWhole()
    {
        Facts facts;
        facts.vendorID = 0x5143;
        facts.deviceID = 0x06050001;
        facts.driverVersion = 0x02000000;
        facts.apiVersion = 0x00401000;
        facts.deviceName = "Adreno (TM) 650";
        const Capabilities capabilities = vk::caps::Derive(facts);
        Check(capabilities.vendorID == 0x5143, "the vendor id survives");
        Check(capabilities.deviceID == 0x06050001, "the device id survives");
        Check(capabilities.driverVersion == 0x02000000, "the driver version survives");
        Check(capabilities.apiVersion == 0x00401000, "the api version survives");
        Check(capabilities.deviceName == "Adreno (TM) 650", "the device name survives");
        Check(!capabilities.software, "a real GPU is not software");
    }

    void SoftwareIsTheEmulatorsName()
    {
        Check(vk::caps::Software("SwiftShader Device (Subzero)"), "SwiftShader is software");
        Check(vk::caps::Software("llvmpipe (LLVM 15.0.7, 256 bits)"), "llvmpipe is software");
        Check(!vk::caps::Software("Adreno (TM) 650"), "Adreno is not");
        Check(!vk::caps::Software("Mali-G57 MC2"), "Mali is not");
        Check(!vk::caps::Software(""), "an empty name is not a software renderer");

        Facts emulator;
        emulator.deviceName = "SwiftShader Device (Subzero)";
        Check(vk::caps::Derive(emulator).software, "and Derive marks it");
    }

    void DescribeCarriesEveryFieldOnOneLine()
    {
        Facts facts;
        facts.vendorID = 0x13B5;
        facts.deviceID = 0x70000100;
        facts.driverVersion = 1;
        facts.apiVersion = 0x00401000;
        facts.deviceName = "Mali-G76 MC4";
        facts.astcLdr = true;
        facts.astcHdr = true;
        facts.maxClipDistances = 8;
        facts.memoryMB = 8192;
        const std::string text = vk::caps::Describe(vk::caps::Derive(facts));

        Check(text.find('\n') == std::string::npos, "the record is one line");
        for (const char* key : { "vendor=13B5", "device=70000100", "driver=1", "api=4198400",
                                 "astc=1", "bc=0", "geometry=0", "wideLines=0",
                                 "clipDistances=8", "memoryMB=8192", "software=0",
                                 "name=Mali-G76 MC4" })
            Check(text.find(key) != std::string::npos, std::string("the record carries ") + key);

        // A device that answered nothing still produces a readable record, which is
        // what a phone without Vulkan has to log instead of a guess.
        const std::string empty = vk::caps::Describe(vk::caps::Derive(Facts{}));
        Check(!empty.empty(), "an unknown device still describes itself");
        Check(empty.find("vendor=0000") != std::string::npos, "with zeroed fields");
    }
}

int main()
{
    AstcNeedsBothProfiles();
    TheRestArePassedThrough();
    IdentityIsCarriedWhole();
    SoftwareIsTheEmulatorsName();
    DescribeCarriesEveryFieldOnOneLine();
    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
