// PES17_DUMP_GUEST: the guest's own memory, written to disk on a timer so a
// structure can be found by comparing snapshots.
//
// Why this exists: the local client's state -- a pointer, a validity word, three
// floats of origin and a pitch/yaw pair (runtime/title.h) -- is the one address
// chain the campaign image does not give up. Its console and its debug strings
// are compiled out (docs/game-state-signals.md walks the evidence), so there is
// no `viewpos` to read and no import call site to follow. What is left is
// observation: take the same bytes twice, with the player facing different ways,
// and the heading is the value that moved by 180 degrees while everything around
// it stood still. This writes those two files.
//
// A snapshot is the title's static image -- every global, and so every pointer
// that could lead to a heap structure -- followed by the memory those pointers
// point at. The image alone would be enough if the client state were a global;
// it usually is not, which is why the pointers are chased. Nothing is written
// twice and all-zero chunks are dropped, so a snapshot is tens of megabytes,
// not the whole 512 MB bank.
//
// Reading guest memory from another thread while the title runs is racy in the
// only sense that matters: a value can be half-written. It cannot fault -- the
// bank is one committed reservation (runtime/guest_memory.h) -- and a torn read
// shows up as a chunk that fails to repeat, which is why the index records the
// time of every snapshot.
#include "guest_dump.h"

#include "diagnostics.h"

#if PES17_DIAGNOSTICS

#include "env.h"
#include "guest.h"
#include "guest_memory.h"
#include "log.h"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <string>
#include <thread>
#include <unordered_set>
#include <vector>

#ifdef PES17_ANDROID
#include "android/android.h"
#endif

namespace
{
    using Clock = std::chrono::steady_clock;

    // The snapshot's own bytes are the title's image: 0x82000000 to the first
    // heap address (guest_memory.h: the image ends at 0x840E0000). Everything a
    // global can name lives in there or in the bank the pointers lead into.
    constexpr uint32_t kImageBase = 0x82000000u;
    constexpr uint32_t kImageEnd = guest::kHeapBase;

    // Only the cached window is dumped, and only that window is chased: the
    // physical window is the same bytes again.
    constexpr uint32_t kBankEnd = guest::kHeapEnd;

    // A chunk is what one pointer buys: enough for a position, an angle, a
    // velocity and the linked-list words around them.
    constexpr uint32_t kChaseDefault = 0x400;

    // Eight snapshots is two turns' worth of evidence and about a gigabyte with
    // the default range; a run that wants more says so.
    constexpr int kCountDefault = 8;

    std::string Resolve(const char* path)
    {
        std::string text(path);
        if (text.empty() || text[0] == '/') return text;
        // A bare name goes beside the game, where the app's file manager can
        // reach it: /sdcard/Android/data/<pkg>/files/<name>.
#ifdef PES17_ANDROID
        return android::GetPaths().external + "/" + text;
#else
        return text;
#endif
    }

    bool Write(std::FILE* file, const void* bytes, size_t size)
    {
        return size == 0 || std::fwrite(bytes, 1, size, file) == size;
    }

    std::string Stamp()
    {
        const std::time_t now = std::time(nullptr);
        std::tm tm{};
#ifdef _WIN32
        localtime_s(&tm, &now);
#else
        localtime_r(&now, &tm);
#endif
        char text[32];
        std::strftime(text, sizeof text, "%Y-%m-%dT%H:%M:%S", &tm);
        return text;
    }

    // A 4-byte big-endian word of the image, which is how the guest keeps every
    // number including the pointers.
    uint32_t Word(uint32_t address)
    {
        return uint32_t(*GuestPtr<be32>(address));
    }

    // The addresses a snapshot's words point at: inside the bank, not already
    // part of the snapshot, aligned, no duplicates, and no further than `max`.
    std::vector<uint32_t> Pointers(uint32_t base, uint32_t length, uint32_t max)
    {
        std::vector<uint32_t> out;
        std::unordered_set<uint32_t> seen;
        const uint32_t end = base + length;
        for (uint32_t address = base; address + 4 <= end; address += 4)
        {
            const uint32_t value = Word(address);
            if (value < guest::kHeapBase || value >= kBankEnd) continue;
            if (value >= base && value < end) continue;          // already in the image
            if (value & 3u) continue;
            if (!seen.insert(value).second) continue;
            out.push_back(value);
            if (out.size() >= max) break;
        }
        std::sort(out.begin(), out.end());
        return out;
    }

    // Writes one snapshot: <path>.<index> is the image, <path>.<index>.chase is
    // the memory behind its pointers, <path>.<index>.ptrs says where each chunk
    // came from, and <path>.index gets a line naming all of them.
    void Snapshot(const std::string& path, int index, uint32_t base, uint32_t length,
                  uint32_t chase, uint32_t maxPointers, std::FILE* indexFile)
    {
        char name[512];
        std::snprintf(name, sizeof name, "%s.%02d", path.c_str(), index);
        const std::string image = name;
        const std::string chunks = image + ".chase";
        const std::string pointers = image + ".ptrs";

        const auto started = Clock::now();
        std::FILE* file = std::fopen(image.c_str(), "wb");
        if (!file)
        {
            LOGW("guest dump: cannot write %s", image.c_str());
            return;
        }
        const bool okImage = Write(file, GuestPtr<uint8_t>(base), length);
        const bool closed = std::fclose(file) == 0;

        std::vector<uint32_t> found = Pointers(base, length, maxPointers);
        std::vector<uint32_t> kept;
        size_t written = 0;
        std::FILE* body = std::fopen(chunks.c_str(), "wb");
        std::FILE* list = std::fopen(pointers.c_str(), "w");
        if (body && list && chase)
        {
            for (uint32_t target : found)
            {
                const uint32_t size = std::min(chase, kBankEnd - target);
                const uint8_t* source = GuestPtr<uint8_t>(target);
                // Zeroed memory is the common case for a heap pointer in an
                // image full of them; dropping it keeps a snapshot readable.
                bool any = false;
                for (uint32_t i = 0; i < size && !any; i++) any = source[i] != 0;
                if (!any) continue;
                if (!Write(body, source, size)) break;
                std::fprintf(list, "%08X %zu\n", target, written / chase);
                kept.push_back(target);
                written += size;
            }
        }
        const bool hadBody = body != nullptr && list != nullptr;
        if (body) std::fclose(body);
        if (list) std::fclose(list);

        const double ms = std::chrono::duration<double, std::milli>(Clock::now() - started).count();
        if (!okImage || !closed || !hadBody)
            LOGW("guest dump: %s could not be written whole", image.c_str());
        std::fprintf(indexFile,
                     "%02d %s base=%08X len=%08X image=%s chunks=%s ptrs=%s "
                     "pointers=%zu chunksKept=%zu bytes=%zu ms=%.1f\n",
                     index, Stamp().c_str(), base, length, image.c_str(), chunks.c_str(),
                     pointers.c_str(), found.size(), kept.size(), written, ms);
        std::fflush(indexFile);
        LOGI("guest dump: %s -- image %u bytes, %zu pointers, %zu chunks, %.1f ms", image.c_str(),
             length, found.size(), kept.size(), ms);
    }

    void Loop(std::string path, int intervalMs, int count, uint32_t base, uint32_t length,
              uint32_t chase, uint32_t maxPointers)
    {
        const std::string index = path + ".index";
        std::FILE* file = std::fopen(index.c_str(), "w");
        if (!file)
        {
            LOGW("guest dump: cannot write %s", index.c_str());
            return;
        }
        std::fprintf(file,
                     "# PES17_DUMP_GUEST -- one line per snapshot. `image` is guest\n"
                     "# memory base..base+len, big-endian as the guest keeps it; `chunks`\n"
                     "# is %u bytes per line of `ptrs` (which is `<guest address> <n>`),\n"
                     "# so chunk n starts at n*%u in `chunks`. Compare two snapshots to\n"
                     "# find a float that stepped by 180 while its neighbours stayed.\n",
                     chase, chase);
        std::fflush(file);
        LOGI("guest dump: %d snapshots of %08X..%08X every %d ms into %s", count, base,
             base + length, intervalMs, path.c_str());
        for (int index_ = 0; index_ < count; index_++)
        {
            Snapshot(path, index_, base, length, chase, maxPointers, file);
            if (index_ + 1 < count) std::this_thread::sleep_for(std::chrono::milliseconds(intervalMs));
        }
        std::fclose(file);
        LOGI("guest dump: done, %d snapshots", count);
    }
}

void guest_dump::Start()
{
    const char* path = diag::Text("PES17_DUMP_GUEST");
    if (!path) return;

    uint32_t base = uint32_t(diag::Number("PES17_DUMP_GUEST_BASE", kImageBase, 0));
    uint32_t length = uint32_t(diag::Number("PES17_DUMP_GUEST_LEN", kImageEnd - kImageBase, 0));
    // A snapshot has to be inside the bank that is committed (guest_memory.h),
    // or the read is of memory the title never had.
    if (base < guest::kCachedBase || base >= kBankEnd)
    {
        LOGW("guest dump: %08X is outside the bank; using the image", base);
        base = kImageBase;
        length = kImageEnd - kImageBase;
    }
    if (length == 0) length = kImageEnd - kImageBase;
    if (base + length > kBankEnd) length = kBankEnd - base;

    const int intervalMs = std::max(250, int(diag::Number("PES17_DUMP_GUEST_MS", 3000)));
    const int count = int(diag::Number("PES17_DUMP_GUEST_COUNT", kCountDefault));
    if (count <= 0) return;
    // A match takes a while to load; the menus are not what is being measured.
    const int afterMs = std::max(0, int(diag::Number("PES17_DUMP_GUEST_AFTER", 0) * 1000.0));
    const uint32_t chase = uint32_t(diag::Number("PES17_DUMP_GUEST_CHASE", kChaseDefault, 0));
    const uint32_t maxPointers = uint32_t(diag::Number("PES17_DUMP_GUEST_MAX", 4096));
    const std::string resolved = Resolve(path);
    std::thread([resolved, intervalMs, count, afterMs, base, length, chase, maxPointers] {
        if (afterMs > 0)
        {
            LOGI("guest dump: starting in %d ms", afterMs);
            std::this_thread::sleep_for(std::chrono::milliseconds(afterMs));
        }
        Loop(resolved, intervalMs, count, base, length, chase, maxPointers);
    }).detach();
}

#else

// A build without diagnostics still has the call in runtime/main.cpp: the
// switch cannot be set there, so there is nothing to start.
void guest_dump::Start() {}

#endif  // PES17_DIAGNOSTICS
