#pragma once
// Where a GPU's persisted pipeline and shader caches live.
//
// The cache blobs a driver produces are only valid for the GPU and driver that
// produced them. The files already carry a header that names the vendor, device,
// driver version and pipeline-cache UUID, so a foreign blob is rejected rather
// than used; the path below is the other half of that, putting each
// (vendor, GPU, driver, driver build) in a directory of its own. Without it a
// player who switches to an imported driver still opens the stock driver's
// blobs, which the header check then discards after the file has been read.
//
// The layout is the one the app documents:
//
//   cache/shaders/<vendor>_<gpu_id>_<driver_id>_<driver_version>/
//
// `vendor` and `gpu_id` are the Vulkan ids in hex, driver_id is either the
// driver's Vulkan driverID or an imported driver's own folder name, and
// driver_version is VkPhysicalDeviceProperties.driverVersion in hex. The name
// is sanitised to [a-z0-9_-] so a driver folder can never escape the cache
// directory.
//
// Header-only and platform-free, so the rule is checked without a GPU
// (tests/driver_cache_test.cpp) rather than on one phone.
#include <cstdint>
#include <cstdio>
#include <string>
#ifdef _WIN32
#   include <direct.h>
#else
#   include <sys/stat.h>
#   include <sys/types.h>
#endif

namespace vk::cache
{
    struct Identity
    {
        uint32_t vendorID = 0;
        uint32_t deviceID = 0;
        uint32_t driverID = 0;       // VkPhysicalDeviceProperties::driverID
        uint32_t driverVersion = 0;  // VkPhysicalDeviceProperties::driverVersion
        /** An imported driver's folder name, or null/empty for the system's. */
        const char* custom = nullptr;
    };

    /** A token that is safe as a path component. Empty becomes "unknown". */
    inline std::string Sanitise(const char* text, size_t limit = 40)
    {
        std::string out;
        if (!text) return "unknown";
        for (const char* p = text; *p && out.size() < limit; ++p)
        {
            const char c = *p;
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_')
                out.push_back(c);
            else if (c >= 'A' && c <= 'Z')
                out.push_back(char(c - 'A' + 'a'));
            else if (out.empty() || out.back() != '-')
                out.push_back('-');
        }
        while (!out.empty() && out.back() == '-') out.pop_back();
        const size_t first = out.find_first_not_of('-');
        if (first == std::string::npos) return "unknown";
        if (first) out.erase(0, first);
        return out;
    }

    /**
     * `5143_0000_qualcomm_06000005` style, with the imported driver's folder
     * appended when one is selected. Not readable prose -- it is a directory
     * name -- but it separates every pair of driver builds that can disagree.
     */
    inline std::string Key(const Identity& id)
    {
        char vendor[16];
        char device[16];
        char driver[16];
        char driverId[16];
        std::snprintf(vendor, sizeof vendor, "%04x", id.vendorID & 0xFFFFu);
        std::snprintf(device, sizeof device, "%04x", id.deviceID & 0xFFFFu);
        std::snprintf(driver, sizeof driver, "%08x", id.driverVersion);
        std::snprintf(driverId, sizeof driverId, "%x", id.driverID);
        // An imported driver is identified by its own folder name. The phone's
        // driver has no folder, so the Vulkan driverID stands in -- two
        // implementations can share a version number without being the same
        // driver (a Qualcomm build and a Mesa one, say).
        std::string identity = Sanitise(id.custom, 12);
        if (identity == "system" || identity == "unknown")
            identity = std::string("d") + driverId;
        return std::string(vendor) + "_" + device + "_" + identity + "_" + driver;
    }

    /**
     * The configured cache file moved under `<root>/shaders/<key>/`. A path with
     * a directory keeps its file name; a bare file name gets the key directory
     * before it. Returns false when there is no configured path.
     */
    inline bool IsolatedPath(const char* configured, const std::string& key, std::string& out)
    {
        if (!configured || !configured[0] || key.empty()) return false;
        std::string path(configured);
        const size_t slash = path.find_last_of('/');
        const std::string name = slash == std::string::npos ? path : path.substr(slash + 1);
        const std::string parent = slash == std::string::npos ? std::string() : path.substr(0, slash);
        if (parent.empty())
            out = "shaders/" + key + "/" + name;
        else
            out = parent + "/shaders/" + key + "/" + name;
        return true;
    }

    /** Copy `from` over `to` through a temporary, so a reader never sees half a file. */
    inline void CopyThroughTemp(const std::string& from, const std::string& to)
    {
        std::FILE* source = std::fopen(from.c_str(), "rb");
        if (!source) return;
        const std::string temporary = to + ".tmp";
        std::FILE* target = std::fopen(temporary.c_str(), "wb");
        if (!target)
        {
            std::fclose(source);
            return;
        }
        bool ok = true;
        char buffer[64 * 1024];
        while (true)
        {
            const size_t read = std::fread(buffer, 1, sizeof buffer, source);
            if (read == 0) break;
            if (std::fwrite(buffer, 1, read, target) != read) { ok = false; break; }
        }
        if (std::fclose(source) != 0) ok = false;
        if (std::fclose(target) != 0) ok = false;
        if (ok && std::rename(temporary.c_str(), to.c_str()) == 0) return;
        std::remove(temporary.c_str());
    }

#ifdef _WIN32
    inline long long ModifiedAt(const std::string&) { return -1; }
#else
    inline long long ModifiedAt(const std::string& path)
    {
        struct stat info{};
        if (::stat(path.c_str(), &info) != 0) return -1;
#ifdef __APPLE__
        return (long long)info.st_mtimespec.tv_sec;
#else
        return (long long)info.st_mtime;
#endif
    }
#endif

    /**
     * Bring a cache written before the split into this driver's directory.
     *
     * The app writes the bundled shader seed to the old single-file path; the
     * runtime now reads per-driver files. A missing target takes the old file,
     * and a newer one replaces it -- the app only rewrites that file when the
     * bundled seed is richer than what was installed. A file that is not newer
     * is left alone, so a player's warmed cache is not traded for the seed.
     */
    inline void AdoptNewer(const std::string& legacy, const std::string& target)
    {
#ifdef _WIN32
        (void)legacy;
        (void)target;
        return;
#else
        if (legacy.empty() || target.empty()) return;
        const long long source = ModifiedAt(legacy);
        if (source < 0) return;
        const long long existing = ModifiedAt(target);
        if (existing >= 0 && source <= existing) return;
        CopyThroughTemp(legacy, target);
#endif
    }

    /** mkdir -p for the directory part of `file`. Best effort, as a cache is. */
    inline void MakeParents(const std::string& file)
    {
        const size_t slash = file.find_last_of('/');
        if (slash == std::string::npos || slash == 0) return;
        const std::string directory = file.substr(0, slash);
        std::string partial;
        for (size_t i = 0; i < directory.size(); ++i)
        {
            partial.push_back(directory[i]);
            if (directory[i] == '/' || i + 1 == directory.size())
            {
                if (partial.empty() || partial == "/") continue;
#ifdef _WIN32
                _mkdir(partial.c_str());
#else
                ::mkdir(partial.c_str(), 0700);
#endif
            }
        }
    }
}
