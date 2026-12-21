#include <cassert>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <limits>

#include "gpu/vulkan/stage0_diagnostics.h"

namespace
{
    int g_checks = 0;
    int g_failures = 0;

    void Check(bool ok, const char* msg)
    {
        ++g_checks;
        if (!ok)
        {
            ++g_failures;
            std::fprintf(stderr, "FAIL: %s\n", msg);
        }
    }

    bool Near(double a, double b, double eps = 0.05) { return std::fabs(a - b) <= eps; }
}

int main()
{
    using namespace vk::stage0;

    // Battery temperature classification
    {
        auto missing = ClassifyBatteryTempTenths(350, false);
        Check(missing.state == SensorState::kUnavailable, "missing battery temp is unavailable");
        auto intMin = ClassifyBatteryTempTenths(INT32_MIN, true);
        Check(intMin.state == SensorState::kInvalid, "INT32_MIN battery temp is invalid");
        auto lowSentinel = ClassifyBatteryTempTenths(-400, true);
        Check(lowSentinel.state == SensorState::kInvalid, "-400 sentinel battery temp is invalid");
        auto zero = ClassifyBatteryTempTenths(0, true);
        Check(zero.state == SensorState::kInvalid, "0 battery temp is invalid");
        auto tooHot = ClassifyBatteryTempTenths(1200, true);
        Check(tooHot.state == SensorState::kInvalid, "120.0 C battery temp is invalid");
        auto valid = ClassifyBatteryTempTenths(385, true);
        Check(valid.state == SensorState::kValid && Near(valid.celsius, 38.5), "385 tenths -> 38.5 C");
    }

    // Thermal zone classification
    {
        auto missing = ClassifyThermalZone(45000, false);
        Check(missing.state == SensorState::kUnavailable, "missing zone temp is unavailable");
        auto neg = ClassifyThermalZone(-100, true);
        Check(neg.state == SensorState::kInvalid, "negative zone temp is invalid");
        auto milli = ClassifyThermalZone(58250, true);
        Check(milli.state == SensorState::kValid && Near(milli.celsius, 58.25), "58250 mC -> 58.25 C");
        auto deg = ClassifyThermalZone(42, true);
        Check(deg.state == SensorState::kValid && Near(deg.celsius, 42.0), "42 C -> 42.0 C");
        auto low = ClassifyThermalZone(5, true);
        Check(low.state == SensorState::kInvalid, "5 C zone temp is invalid");
        auto high = ClassifyThermalZone(150000, true);
        Check(high.state == SensorState::kInvalid, "150 C zone temp is invalid");
    }

    // Thermal status names
    {
        Check(!std::strcmp(ThermalStatusName(0), "NONE"), "status 0 NONE");
        Check(!std::strcmp(ThermalStatusName(3), "SEVERE"), "status 3 SEVERE");
        Check(!std::strcmp(ThermalStatusName(6), "SHUTDOWN"), "status 6 SHUTDOWN");
        Check(!std::strcmp(ThermalStatusName(-1), "UNAVAILABLE"), "status -1 UNAVAILABLE");
        Check(!std::strcmp(ThermalStatusName(99), "UNAVAILABLE"), "status 99 UNAVAILABLE");
    }

    // Swap diagnostic classification
    {
        Check(!std::strcmp(SwapDiagnosticReason(false, false, 0, 0, 0, 0), "presenter-not-running"),
              "not running");
        Check(!std::strcmp(SwapDiagnosticReason(true, false, 0, 0, 0, 0), "swapchain-never-created"),
              "never created");
        Check(!std::strcmp(SwapDiagnosticReason(true, false, 2, 0, 0, 0), "swapchain-missing"),
              "swapchain missing");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 0, 5, 0), "submitted-but-0-presented"),
              "submitted but 0 presented");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 0, 0, 3), "only-empty-presents"),
              "only empty presents");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 0, 0, 0), "0-submitted-0-presented"),
              "0 submitted 0 presented");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 10, 10, 0), "ok"),
              "healthy swap");
    }

    // Bounded frame-time ring buffer
    {
        FrameTimeRing ring;
        Check(ring.Count() == 0, "empty ring count 0");
        auto empty = ring.Snapshot();
        Check(empty.samples == 0 && empty.fps == 0.0, "empty snapshot safe");

        ring.Record(-5.0);
        ring.Record(0.0);
        ring.Record(std::numeric_limits<double>::quiet_NaN());
        ring.Record(std::numeric_limits<double>::infinity());
        Check(ring.Count() == 0, "invalid frame times ignored");

        for (int i = 1; i <= 100; ++i) ring.Record(double(i));
        auto s = ring.Snapshot();
        Check(s.samples == 100, "100 samples recorded");
        Check(Near(s.avgMs, 50.5), "avg of 1..100 is 50.5");
        Check(Near(s.p95Ms, 95.0), "p95 of 1..100 is 95");
        Check(Near(s.p99Ms, 99.0), "p99 of 1..100 is 99");
        Check(Near(s.fps, 1000.0 / 50.5), "fps matches avg");

        // Wraparound test
        ring.Reset();
        for (int i = 0; i < 400; ++i) ring.Record(16.6667);
        auto w = ring.Snapshot();
        Check(w.samples == FrameTimeRing::kCapacity, "ring capped at kCapacity");
        Check(Near(w.avgMs, 16.6667), "wrapped avg exact");
        Check(Near(w.fps, 60.0, 0.1), "wrapped fps ~60");
    }

    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
