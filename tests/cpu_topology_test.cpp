// The cluster split the affinity roles are built from (runtime/cpu_topology.h),
// checked against the shapes this port is reported on. A phone whose clusters
// are read as one loses the worker split silently, which is the state the Helio
// G reports were in: nothing in the log said the audio and warmup threads were
// never moved.
#include "cpu_topology.h"

#include <cstdio>
#include <cstring>

using cpu_topology::Core;
using cpu_topology::Clusters;

static int g_checks = 0;
static int g_failures = 0;

static void Check(bool ok, const char* what)
{
    g_checks++;
    if (!ok)
    {
        g_failures++;
        std::printf("FAIL: %s\n", what);
    }
}

static Core Same(uint32_t khz, uint32_t capacity) { return Core{ khz, capacity }; }

// 4+4: gold cores 7..4, silver 3..0. Snapdragon 845 (4x A75 2.80 + 4x A55 1.77),
// Adreno 630 -- the POCO F1 of the report.
static void Snapdragon845()
{
    Core cores[8];
    for (int i = 0; i < 4; i++) cores[i] = Same(1766, 512);
    for (int i = 4; i < 8; i++) cores[i] = Same(2803, 1024);
    const Clusters c = cpu_topology::Classify(cores, 8);
    Check(c.Discovered(), "845: discovered");
    Check(std::strcmp(c.source, "capacity") == 0, "845: capacity decides");
    Check(c.prime == 0xF0, "845: the main loop keeps the four gold cores");
    Check(c.perf == 0xF0, "845: the title's threads get the gold cluster");
    Check(c.worker == 0x0F, "845: audio and warmup go to the silver cluster");
    Check(c.clockPerf == 0xF0, "845: the render threads' mask is the gold cluster");
}

// 2+6: six A55s at 1.8 GHz, two A75s at 2.0. A Helio G85 (Mali-G52 MC2). By
// clock every core is within 75% of the fastest, so the old rule put all eight
// in `perf` and then made `worker` equal to it: no split at all.
static void HelioG85()
{
    Core cores[8];
    for (int i = 0; i < 6; i++) cores[i] = Same(1800, 516);
    for (int i = 6; i < 8; i++) cores[i] = Same(2000, 1024);
    const Clusters c = cpu_topology::Classify(cores, 8);
    Check(std::strcmp(c.source, "capacity") == 0, "G85: capacity decides");
    Check(c.prime == 0xC0, "G85: the two A75s are the prime cluster");
    Check(c.perf == 0xC0, "G85: only the A75s are fast by capacity");
    Check(c.worker == 0x3F, "G85: the six A55s are the worker cluster");
    Check(c.clockPerf == 0xFF, "G85: the clock alone still calls every core fast");
    Check(cpu_topology::Count(c.perf) < 4, "G85: a fast cluster too small for the title's threads");
}

// 2+6 with the A55s at 2.0 against A76s at 2.2 (Helio G99): the clock is even
// less able to tell them apart.
static void HelioG99()
{
    Core cores[8];
    for (int i = 0; i < 6; i++) cores[i] = Same(2000, 500);
    for (int i = 6; i < 8; i++) cores[i] = Same(2200, 1024);
    const Clusters c = cpu_topology::Classify(cores, 8);
    Check(c.prime == 0xC0, "G99: the A76s are prime");
    Check(c.perf == 0xC0, "G99: the A76s are the performance cluster");
    Check(c.worker == 0x3F, "G99: the A55s are the worker cluster");
}

// 1+3+4: one X2 at 3.19, three A710 at 2.55, four A510 at 1.80. Snapdragon 8
// Gen 1 (Adreno 730), one of the phones in the report.
static void Snapdragon8Gen1()
{
    Core cores[8];
    for (int i = 0; i < 4; i++) cores[i] = Same(1795, 300);
    for (int i = 4; i < 7; i++) cores[i] = Same(2550, 800);
    cores[7] = Same(3187, 1024);
    const Clusters c = cpu_topology::Classify(cores, 8);
    Check(c.prime == 0x80, "8G1: the main loop keeps the prime core");
    Check(c.perf == 0xF0, "8G1: the title's threads get prime + the A710s");
    Check(c.worker == 0x0F, "8G1: the A510s are the worker cluster");
    Check(c.clockPerf == 0xF0, "8G1: the render mask is unchanged by capacity");
}

// 1+3+4 with three 3.0 GHz A78s beside a 3.1: Dimensity 8200 Ultimate. The
// clock's 95% keeps all four, as it always has, so the main thread's cluster
// does not narrow when capacity is used.
static void Dimensity8200()
{
    Core cores[8];
    for (int i = 0; i < 4; i++) cores[i] = Same(2000, 400);
    for (int i = 4; i < 7; i++) cores[i] = Same(3000, 900);
    cores[7] = Same(3100, 1024);
    const Clusters c = cpu_topology::Classify(cores, 8);
    Check(c.prime == 0xF0, "8200: the four A78s are the prime cluster");
    Check(c.perf == 0xF0, "8200: and the performance cluster");
    Check(c.worker == 0x0F, "8200: the A55s are the worker cluster");
}

// No cpu_capacity at all (a kernel without it): the clock rule, exactly as it
// was, so the arrangement every measurement was taken under is preserved.
static void ClockOnly()
{
    Core cores[8];
    for (int i = 0; i < 4; i++) cores[i] = Same(1800, 0);
    for (int i = 4; i < 8; i++) cores[i] = Same(2800, 0);
    const Clusters c = cpu_topology::Classify(cores, 8);
    Check(std::strcmp(c.source, "clock") == 0, "clock: the clock decides");
    Check(c.prime == 0xF0, "clock: gold is prime");
    Check(c.perf == 0xF0, "clock: gold is the performance cluster");
    Check(c.worker == 0x0F, "clock: silver is the worker cluster");

    // One core without a capacity is not a slow core: the other answer is used.
    Core partial[8];
    for (int i = 0; i < 4; i++) partial[i] = Same(1800, 516);
    for (int i = 4; i < 8; i++) partial[i] = Same(2800, 1024);
    partial[3].capacity = 0;
    const Clusters p = cpu_topology::Classify(partial, 8);
    Check(std::strcmp(p.source, "clock") == 0, "clock: a missing capacity falls back");
    Check(p.worker == 0x0F, "clock: and the split is still right");
}

// A uniform part: four equal cores, so there is no cluster to move work to.
static void Uniform()
{
    Core cores[4];
    for (int i = 0; i < 4; i++) cores[i] = Same(1800, 1024);
    const Clusters c = cpu_topology::Classify(cores, 4);
    Check(c.prime == 0xF, "uniform: every core is prime");
    Check(c.perf == 0xF, "uniform: every core is fast");
    Check(c.worker == 0xF, "uniform: nothing is set aside");
}

// A kernel that says nothing about its cores: the shape from the count alone,
// which is what the runtime did for an emulator before either file existed.
static void Fallback()
{
    Core cores[8];
    const Clusters c = cpu_topology::Classify(cores, 8);
    Check(std::strcmp(c.source, "fallback") == 0, "fallback: named");
    Check(c.prime == 0x80, "fallback: 8 cores give one prime");
    Check(c.perf == 0x70, "fallback: and three performance cores");
    Check(c.worker == 0x0F, "fallback: and four worker cores");

    // One core is not a topology; nothing may be pinned from it.
    Core one[1] = { Same(1800, 1024) };
    const Clusters single = cpu_topology::Classify(one, 1);
    Check(!single.Discovered(), "single: not discovered");
}

int main()
{
    Snapdragon845();
    HelioG85();
    HelioG99();
    Snapdragon8Gen1();
    Dimensity8200();
    ClockOnly();
    Uniform();
    Fallback();
    std::printf("cpu_topology: %d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
