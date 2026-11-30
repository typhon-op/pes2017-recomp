# Pillar 1: ARM64 CPU Thread Affinity & Dynamic SoC Scheduler

## Overview
Modern mobile processors use heterogeneous multi-core architectures (ARM big.LITTLE / DynamIQ), typically divided into three distinct CPU clusters:
1. **Prime / Super Core** (1× Cortex-X1 / X2 / X3 / X4 / X925): Highest single-core IPC and clock speed (~3.0 - 3.4 GHz).
2. **Performance / Gold Cluster** (3-5× Cortex-A78 / A715 / A720): High sustained IPC (~2.6 - 2.8 GHz).
3. **Efficiency / Silver Cluster** (2-4× Cortex-A55 / A510 / A520): Low power, low IPC (~1.8 - 2.0 GHz).

Without explicit thread affinity, the Linux CFS (Completely Fair Scheduler) and Android Energy-Aware Scheduling (EAS) will periodically migrate heavy CPU threads to efficiency cores to conserve battery, causing abrupt frame drops from 60 FPS down to 25-30 FPS.

---

## Architecture & Pinning Matrix

```
       SoC Core Map                       Assigned Engine Threads
┌───────────────────────────┐           ┌─────────────────────────────────────────┐
│ Core 7 (Prime Cortex-X)   │ <=======> │ Main Recompiled Game Loop Thread        │
├───────────────────────────┤           ├─────────────────────────────────────────┤
│ Cores 5-6 (Gold Cortex-A) │ <=======> │ Vulkan Command Recorder & Submit Thread │
├───────────────────────────┤           ├─────────────────────────────────────────┤
│ Cores 2-4 (Gold Cortex-A) │ <=======> │ Audio Engine (AAudio) & Shader Warmup   │
├───────────────────────────┤           ├─────────────────────────────────────────┤
│ Cores 0-1 (Silver A55)    │ <=======> │ OS Background Services & Logcat Only    │
└───────────────────────────┘           └─────────────────────────────────────────┘
```

---

## Implementation Details

### 1. Topology Discovery (`/sys/devices/system/cpu/`) -- `runtime/cpu_topology.h`

At startup the engine reads, for every core:

```
/sys/devices/system/cpu/cpu{N}/cpu_capacity
/sys/devices/system/cpu/cpu{N}/cpufreq/cpuinfo_max_freq
```

`cpu_capacity` (the kernel's own EAS capacity, 1024 for the fastest core) is what
separates the clusters: a core is **performance** at 60% of the fastest core's capacity
and **prime** at 95%. The clock is read as well, and is the fallback for a kernel that
publishes no capacity -- and the two masks the renderer uses are still the clock's, so
a correction to detection does not move a placement that was measured under the clock
rule. The split is **not** "the highest-frequency core plus the next two to four":

- `prime` -- the fastest cluster (one X core on a 1+3+4, the four gold cores on a 4+4).
- `perf` -- every core at or above 60% capacity.
- `worker` -- the rest.
- `clockPerf` -- the clock's 75% mask, kept separately for `RenderCore`.

A clock-only rule reads a 2+6 Helio G (six A55 at 1.8 GHz, two A75 at 2.0) as eight fast
cores and then makes `worker` identical to `perf`: the split silently does nothing.
Capacity reads it as two prime/performance cores and six workers. The masks are logged
once per process:

    pinning: PES17_PINNING="..." taken as auto; clusters prime 0xC0 perf 0xC0 worker 0x3F (0xFF by clock) of 8 cores, from capacity

### 2. Thread Affinity Binding (`sched_setaffinity`)

Threads ask for a role (`ThreadAffinityRole` in `runtime/platform.h`) and
`SetThreadAffinity` picks the mask: the main loop takes `prime`, the title's own threads
take `perf`, audio and shader warmup take `worker`, and the renderer's threads take
`clockPerf` only on Mali (or when asked). The mask is intersected with the cores the
process is actually allowed to use, and a refusal is logged rather than left silent:

```cpp
void SetThreadAffinity(ThreadAffinityRole role)
{
    // ... targetMask chosen by role, from the clusters above ...
    cpu_set_t cpuset;
    CPU_ZERO(&cpuset);
    for (int i = 0; i < 32; ++i)
        if (targetMask & (1u << i)) CPU_SET(i, &cpuset);
    // what a device cpuset or a vendor booster forbids is dropped, not fatal
    sched_setaffinity(0, sizeof(cpu_set_t), &cpuset);
}
```

---

## Validation & Metrics
1. Inspect thread placement with `top -H` and `perf` via adb.
2. Confirm the main PPC execution thread remains pinned to Core 7 with zero migration events under thermal load.
3. Validate frame time stability in the in-game HUD (`PES17_REPORT`).
