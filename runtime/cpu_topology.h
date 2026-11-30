#pragma once
// Which cores are prime, performance and worker, from what a phone will say
// about them.
//
// Two answers are read, in this order:
//
//   cpu_capacity       the scheduler's own rating of a core (1024 = the best).
//                      It sees what a clock cannot: a Helio G85's Cortex-A55s
//                      run at 1.8 GHz against its A75s' 2.0, so a clock
//                      threshold wide enough to keep a 4+4's gold cluster keeps
//                      a 2+6's little cores too -- every core counts as fast,
//                      `worker` ends up equal to `perf`, and every role built
//                      for three clusters silently does nothing on exactly the
//                      Helio G and 2+6 MediaTek phones they were meant for.
//   cpuinfo_max_freq   the fallback: 95% of the fastest is the prime cluster,
//                      75% the performance one. Unchanged, so a device with no
//                      cpu_capacity keeps the arrangement its measurements were
//                      taken under.
//
// The prime cluster is always read from the clock: it is the cluster the main
// recompiled loop runs on, every measurement in docs/performance.md was taken
// with that thread on the fastest cores, and cpu_capacity's steps can be coarse
// enough to make a 1+3 of otherwise identical cores look like one.
//
// `clockPerf` is the performance mask the clock alone gives. The render threads
// use it, so correcting the cluster split above does not move them: the POCO X7
// Pro's consumer placement was measured with that mask.
//
// Header-only and free of sysfs, so tests/cpu_topology_test.cpp can pin the
// classification for the shapes this port is reported on: 4+4 (Snapdragon 845),
// 1+3+4 (8 Gen 1, Dimensity 8200), 2+6 (Helio G85/G99) and uniform parts.
#include <algorithm>
#include <cstdint>

namespace cpu_topology
{
    struct Core
    {
        uint32_t maxKhz = 0;     // /sys/devices/system/cpu/cpuN/cpufreq/cpuinfo_max_freq
        uint32_t capacity = 0;   // /sys/devices/system/cpu/cpuN/cpu_capacity, 0 when absent
    };

    struct Clusters
    {
        uint32_t prime = 0;       // the main recompiled loop
        uint32_t perf = 0;        // the title's own threads
        uint32_t worker = 0;      // audio, file I/O and the shader warmup
        uint32_t clockPerf = 0;   // the performance mask as the clock sees it
        uint32_t cores = 0;
        const char* source = "none";   // "capacity", "clock", "fallback" or "none"

        bool Discovered() const { return cores > 1 && (prime | perf | worker) != 0; }
    };

    inline uint32_t Count(uint32_t mask)
    {
        uint32_t n = 0;
        while (mask) { mask &= mask - 1; ++n; }
        return n;
    }

    // What a shape read off the core count alone gives, for a kernel that will
    // say nothing about its cores (an emulator, a locked-down ROM).
    inline Clusters FromCoreCount(uint32_t cores)
    {
        Clusters out;
        out.cores = cores;
        out.source = "fallback";
        if (cores >= 8)
        {
            out.prime = 1u << 7;
            out.perf = (1u << 4) | (1u << 5) | (1u << 6);
            out.worker = 0x0Fu;
        }
        else if (cores >= 4)
        {
            out.prime = 1u << (cores - 1);
            for (uint32_t i = 0; i < cores / 2; i++) out.worker |= 1u << i;
            for (uint32_t i = cores / 2; i < cores; i++) out.perf |= 1u << i;
        }
        else
        {
            const uint32_t all = (1u << cores) - 1u;
            out.prime = out.perf = out.worker = all;
        }
        out.clockPerf = out.perf;
        return out;
    }

    inline Clusters Classify(const Core* cores, uint32_t count)
    {
        Clusters out;
        if (!cores || count == 0) return out;
        out.cores = std::min(count, 32u);

        uint32_t bestClock = 0, bestCapacity = 0;
        bool everyCapacity = true;
        for (uint32_t i = 0; i < out.cores; i++)
        {
            bestClock = std::max(bestClock, cores[i].maxKhz);
            bestCapacity = std::max(bestCapacity, cores[i].capacity);
            if (!cores[i].capacity) everyCapacity = false;
        }
        // A core whose capacity is missing is not a slow core: without an
        // answer for every core the clock is the only complete one.
        if (!bestClock && !bestCapacity) return FromCoreCount(out.cores);
        if (!everyCapacity) bestCapacity = 0;

        if (bestClock)
        {
            const uint32_t primeCut = bestClock - bestClock / 20;      // 95%
            const uint32_t perfCut = bestClock - bestClock / 4;        // 75%
            for (uint32_t i = 0; i < out.cores; i++)
            {
                if (cores[i].maxKhz >= primeCut) out.prime |= 1u << i;
                if (cores[i].maxKhz >= perfCut) out.clockPerf |= 1u << i;
            }
        }
        else
        {
            for (uint32_t i = 0; i < out.cores; i++)
                if (cores[i].capacity >= bestCapacity - bestCapacity / 20) out.prime |= 1u << i;
        }

        if (bestCapacity)
        {
            // The scheduler's own split: a core within 60% of the best is fast.
            // On a 2+2+4 that keeps the prime and performance clusters; on the
            // G85's 2+6 it keeps only the two A75s (1024 against the A55s' 516).
            out.source = "capacity";
            const uint32_t perfCut = bestCapacity * 6 / 10;
            for (uint32_t i = 0; i < out.cores; i++)
            {
                if (cores[i].capacity >= perfCut) out.perf |= 1u << i;
                else out.worker |= 1u << i;
            }
        }
        else
        {
            out.source = "clock";
            const uint32_t perfCut = bestClock - bestClock / 4;
            for (uint32_t i = 0; i < out.cores; i++)
            {
                if (cores[i].maxKhz >= perfCut) out.perf |= 1u << i;
                else out.worker |= 1u << i;
            }
        }

        // Every core is fast on a uniform part: there is no efficiency cluster
        // to move the audio and I/O work to, so it keeps the fast one.
        if (!out.perf) out.perf = out.prime;
        if (!out.prime) out.prime = out.perf;
        if (!out.worker) out.worker = out.perf;
        if (!out.clockPerf) out.clockPerf = out.perf;
        if (!out.prime) return FromCoreCount(out.cores);
        return out;
    }
}
