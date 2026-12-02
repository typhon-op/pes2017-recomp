#include "mali_compat.h"

#include <cstdio>
#include <string>

#include "../../env.h"
#include "../../log.h"

namespace vk::mali
{
    namespace
    {
        Mode g_mode = Mode::kAuto;
        Decision g_decision{};

        /**
         * The record the settings page reads. Written beside a temporary and
         * renamed into place: Graphics (another process) may read it while a run is
         * starting, and half a file would read as "no record at all". Best effort --
         * a failed write costs the page its note, never the run.
         */
        void WriteStatus(Mode mode, const Decision& decision)
        {
            const char* path = env::Text("PES17_MALI_STATUS");
            if (!path) return;
            char text[512];
            if (!FormatStatus(text, sizeof text, mode, decision.active, decision.reason)) return;
            const std::string final(path);
            const std::string temporary = final + ".tmp";
            std::FILE* file = std::fopen(temporary.c_str(), "w");
            if (!file)
            {
                LOGW("vulkan: cannot write %s", final.c_str());
                return;
            }
            const size_t length = std::strlen(text);
            const bool written = std::fwrite(text, 1, length, file) == length;
            if (std::fclose(file) != 0 || !written || std::rename(temporary.c_str(), final.c_str()) != 0)
            {
                LOGW("vulkan: cannot write %s", final.c_str());
                std::remove(temporary.c_str());
            }
        }
    }

    Mode Current() { return g_mode; }
    bool Active() { return g_decision.active; }
    bool PerFormat() { return g_decision.perFormat; }
    const char* Reason() { return g_decision.reason; }

    void Configure(uint32_t vendorID, bool bcSampled, bool bcAllSampled, bool astcSampled)
    {
        const char* text = env::Text("PES17_MALI_COMPAT");
        g_mode = ParseMode(text);
        const bool known = !text || !text[0] || !std::strcmp(text, "auto") ||
                           !std::strcmp(text, "off") || !std::strcmp(text, "on");
        if (!known)
            LOGW("vulkan: PES17_MALI_COMPAT=%s is not auto, off or on; Auto instead", text);
        g_decision = Decide(g_mode, vendorID, bcSampled, bcAllSampled, astcSampled);
        LOGI("vulkan: mali compatibility %s (vendor %04X, BC sampling %s, every BC format %s,"
             " ASTC 4x4 %s): %s",
             ModeName(g_mode), vendorID, bcSampled ? "yes" : "no", bcAllSampled ? "yes" : "no",
             astcSampled ? "yes" : "no", g_decision.reason);
        WriteStatus(g_mode, g_decision);
    }
}
