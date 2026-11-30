# Pillar 3: Adaptive Memory Budgeting & LMK-Safe Stability

## Overview
Android devices run under tight unified memory constraints. System RAM is shared simultaneously between the CPU, the GPU (Vulkan allocations), the display server (SurfaceFlinger), and background OS daemons.

The Android **Low Memory Killer Daemon (LMKD)** will terminate any process that approaches device out-of-memory limits. For guaranteed stability across 4 GB and 6 GB devices, the game's total resident set size (RSS) must stay **strictly below 1.0 GB RAM**.

---

## Technical Solutions

### 1. Active texture cache with a memory-sized budget and three-pass eviction

- The budget is set from the phone's own RAM by `runtime/android/perf.cpp`:
  `clamp(MemTotal/6, 128, 1024)` MB, and 1536 MB on a "12 GB" phone (MemTotal >= 11 GB).
  It is exported as `PES17_TEXTURE_BUDGET_MB` before the renderer starts, so the number
  in `perf:` is the number the cache uses.
- `onTrimMemory` lowers it rather than freeing everything: the budget becomes
  `max(budget/4, 64 MB)`, and the full budget is restored when the system says there is
  memory again. The old behaviour quartered the cache on every transient backgrounding,
  which meant re-uploading every texture for ever on a phone that was merely pausing.
- Eviction runs every 32 frames (64 off Android) from `TextureCache::Evict`, to three
  quarters of the budget:
  - **Pass 1**: textures not bound for `kUnusedFrames + kSweepFrames` (120 + 32 frames
    on Android, 600 + 64 elsewhere), oldest first.
  - **Pass 2 (high pressure)**: textures not bound in the last 16 frames.
  - **Pass 3**: whatever is still over goes, oldest first, holding back only what the
    frame being recorded has bound. Without it, both earlier passes can legitimately
    find no candidate -- a match streams more than 16 frames' worth of textures -- and
    the cache sat over a budget the app had already reported to the system as met,
    which is what the low-memory killer acts on.
- What the cache holds is bounded by the budget, not by the count of textures: a
  texture evicted and drawn again is uploaded again (`textures: evicted` in the log is
  the cost, and a high count with a stable `fstats:` is normal on a phone at the
  minimum).

### 2. 16 KB Memory Page Kernel Compatibility
Android 14 and Android 15 introduce support for 16 KB physical memory page sizes (replacing the traditional 4 KB page size).
- All native memory allocations, mmap mappings, and guest physical address space reservations must be aligned to 16,384 bytes (`0x4000`).
- Builds compiled with `-Wl,-z,max-page-size=16384` ensure seamless compatibility on Google Pixel 8/9 and newer flagships.

