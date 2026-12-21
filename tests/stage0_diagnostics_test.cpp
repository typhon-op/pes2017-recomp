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
        Check(!std::strcmp(SwapDiagnosticReason(false, true, 1, 5, 5, 0), "presenter-not-running"),
              "not running overrides other counts");
        Check(!std::strcmp(SwapDiagnosticReason(true, false, 0, 0, 0, 0), "no-swapchain-never-created"),
              "no swapchain never created");
        Check(!std::strcmp(SwapDiagnosticReason(true, false, 2, 0, 0, 0), "no-swapchain"),
              "no swapchain after earlier creation");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 0, 0, 0, 0), "unknown-insufficient-evidence"),
              "swapchain handle with 0 swapchainsMade is inconsistent");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 3, 2, 0), "unknown-insufficient-evidence"),
              "successfulPresents > presentAttempts is inconsistent");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 0, 5, 0), "present-attempts-but-0-succeeded"),
              "present attempts but 0 succeeded");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 0, 0, 3), "unknown-insufficient-evidence"),
              "empty path without present attempts is ambiguous");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 0, 0, 0), "no-present-attempts"),
              "no present attempts");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 10, 10, 0), "presentations-succeeded"),
              "presentations succeeded");
        Check(!std::strcmp(SwapDiagnosticReason(true, true, 1, 1, 4, 2), "presentations-succeeded"),
              "some presentations succeeded with earlier empty/failed attempts");
    }

    // Vulkan driver-properties query legality
    {
        Check(SelectDriverPropsQuery(1, 2, true, false, false, 1, 2, false) == DriverPropsQueryPath::kCore11Plus,
              "1.2 instance + 1.2 device uses core properties2");
        Check(SelectDriverPropsQuery(1, 1, true, false, false, 1, 1, true) == DriverPropsQueryPath::kCore11Plus,
              "1.1 instance + 1.1 device with VK_KHR_driver_properties uses core properties2");
        Check(SelectDriverPropsQuery(1, 1, true, false, false, 1, 1, false) == DriverPropsQueryPath::kUnavailable,
              "1.1 device without VK_KHR_driver_properties is unavailable");
        Check(SelectDriverPropsQuery(1, 3, false, false, false, 1, 3, true) == DriverPropsQueryPath::kUnavailable,
              "missing core vkGetPhysicalDeviceProperties2 fn is unavailable");
        Check(SelectDriverPropsQuery(1, 0, true, true, true, 1, 0, true) == DriverPropsQueryPath::kKhrProperties2Ext,
              "1.0 instance with KHR extension and fn uses KHR properties2");
        Check(SelectDriverPropsQuery(1, 0, true, false, true, 1, 0, true) == DriverPropsQueryPath::kUnavailable,
              "1.0 instance without KHR extension enabled is unavailable");
        Check(SelectDriverPropsQuery(1, 0, true, true, false, 1, 0, true) == DriverPropsQueryPath::kUnavailable,
              "1.0 instance without KHR fn pointer is unavailable");
        Check(SelectDriverPropsQuery(1, 0, false, true, true, 1, 0, false) == DriverPropsQueryPath::kUnavailable,
              "1.0 device without VK_KHR_driver_properties is unavailable");
        Check(!std::strcmp(DriverPropsQueryPathName(DriverPropsQueryPath::kUnavailable), "unavailable"),
              "path name unavailable");
        Check(!std::strcmp(DriverPropsQueryPathName(DriverPropsQueryPath::kCore11Plus), "core-1.1+"),
              "path name core-1.1+");
        Check(!std::strcmp(DriverPropsQueryPathName(DriverPropsQueryPath::kKhrProperties2Ext), "khr-properties2-ext"),
              "path name khr-properties2-ext");
    }

    // Bounded present-path completion interval ring buffer
    {
        FrameTimeRing ring;
        Check(ring.Count() == 0, "empty ring count 0");
        auto empty = ring.Snapshot();
        Check(empty.samples == 0 && empty.presentPathRateHz == 0.0, "empty snapshot safe");

        ring.Record(-5.0);
        ring.Record(0.0);
        ring.Record(std::numeric_limits<double>::quiet_NaN());
        ring.Record(std::numeric_limits<double>::infinity());
        Check(ring.Count() == 0, "invalid present-path intervals ignored");

        for (int i = 1; i <= 100; ++i) ring.Record(double(i));
        auto s = ring.Snapshot();
        Check(s.samples == 100, "100 samples recorded");
        Check(Near(s.avgMs, 50.5), "present-path avg of 1..100 is 50.5");
        Check(Near(s.p95Ms, 95.0), "present-path p95 of 1..100 is 95");
        Check(Near(s.p99Ms, 99.0), "present-path p99 of 1..100 is 99");
        Check(Near(s.presentPathRateHz, 1000.0 / 50.5), "present-path-derived rate matches avg");

        // Wraparound test
        ring.Reset();
        for (int i = 0; i < 400; ++i) ring.Record(16.6667);
        auto w = ring.Snapshot();
        Check(w.samples == FrameTimeRing::kCapacity, "ring capped at kCapacity");
        Check(Near(w.avgMs, 16.6667), "wrapped present-path avg exact");
        Check(Near(w.presentPathRateHz, 60.0, 0.1), "wrapped present-path-derived rate ~60/s");
    }

    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
