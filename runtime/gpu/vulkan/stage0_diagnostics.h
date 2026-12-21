#pragma once
// Stage 0 read-only diagnostics helpers.
//
// Pure header with zero Vulkan/Android dependencies so it can be host-tested
// independently of rendering. Never used to alter rendering, scheduling,
// descriptor layouts, texture handling, frame pacing, or thermal policy.
#include <algorithm>
#include <array>
#include <climits>
#include <cmath>
#include <cstddef>
#include <cstdint>

namespace vk::stage0
{
    enum class SensorState : uint8_t
    {
        kValid,
        kUnavailable,
        kInvalid
    };

    struct SensorReading
    {
        SensorState state = SensorState::kUnavailable;
        double celsius = 0.0;
    };

    inline const char* SensorStateName(SensorState state)
    {
        switch (state)
        {
        case SensorState::kValid:       return "valid";
        case SensorState::kInvalid:     return "invalid";
        default:                        return "unavailable";
        }
    }

    /**
     * Validates an Android BatteryManager.EXTRA_TEMPERATURE reading (tenths of C).
     * Never silently maps invalid/missing values to 0.0 C.
     */
    inline SensorReading ClassifyBatteryTempTenths(int32_t rawTenths, bool present = true)
    {
        if (!present) return { SensorState::kUnavailable, 0.0 };
        if (rawTenths == INT32_MIN || rawTenths <= -400) return { SensorState::kInvalid, 0.0 };
        if (rawTenths <= 0 || rawTenths > 1000) return { SensorState::kInvalid, 0.0 };
        return { SensorState::kValid, double(rawTenths) / 10.0 };
    }

    /**
     * Validates a Linux /sys/class/thermal/thermal_zoneN/temp value.
     * Values > 1000 are interpreted as millidegrees Celsius.
     */
    inline SensorReading ClassifyThermalZone(int64_t rawValue, bool present = true)
    {
        if (!present) return { SensorState::kUnavailable, 0.0 };
        if (rawValue <= 0) return { SensorState::kInvalid, 0.0 };
        const double c = (rawValue > 1000) ? (double(rawValue) / 1000.0) : double(rawValue);
        if (c < 10.0 || c > 125.0) return { SensorState::kInvalid, 0.0 };
        return { SensorState::kValid, c };
    }

    /** Maps Android PowerManager.THERMAL_STATUS_* (0..6) to a stable label. */
    inline const char* ThermalStatusName(int status)
    {
        switch (status)
        {
        case 0:  return "NONE";
        case 1:  return "LIGHT";
        case 2:  return "MODERATE";
        case 3:  return "SEVERE";
        case 4:  return "CRITICAL";
        case 5:  return "EMERGENCY";
        case 6:  return "SHUTDOWN";
        default: return "UNAVAILABLE";
        }
    }

    /**
     * Classifies swap/present state for diagnosing first-frame / "0 swaps" failures.
     */
    inline const char* SwapDiagnosticReason(bool running, bool hasSwapchain,
                                            uint64_t swapchainsMade, uint64_t presented,
                                            uint64_t submitted, uint64_t emptyPresents)
    {
        if (!running) return "presenter-not-running";
        if (!hasSwapchain) return swapchainsMade == 0 ? "swapchain-never-created" : "swapchain-missing";
        if (presented > 0) return "ok";
        if (submitted > 0) return "submitted-but-0-presented";
        if (emptyPresents > 0) return "only-empty-presents";
        return "0-submitted-0-presented";
    }

    struct FrameStats
    {
        size_t samples = 0;
        double avgMs = 0.0;
        double p95Ms = 0.0;
        double p99Ms = 0.0;
        double fps = 0.0;
    };

    /**
     * Bounded fixed-capacity ring buffer for frame-to-frame durations (ms).
     * Push is O(1) with zero heap allocation. Percentile sorting runs only on
     * explicit Snapshot() calls during report export.
     */
    class FrameTimeRing
    {
    public:
        static constexpr size_t kCapacity = 256;

        void Reset()
        {
            samples_.fill(0.0);
            write_ = 0;
            count_ = 0;
        }

        void Record(double ms)
        {
            if (!std::isfinite(ms) || ms <= 0.0 || ms > 10000.0) return;
            samples_[write_] = ms;
            write_ = (write_ + 1) % kCapacity;
            if (count_ < kCapacity) ++count_;
        }

        size_t Count() const { return count_; }

        FrameStats Snapshot() const
        {
            FrameStats out{};
            if (count_ == 0) return out;
            std::array<double, kCapacity> sorted{};
            double sum = 0.0;
            for (size_t i = 0; i < count_; ++i)
            {
                sorted[i] = samples_[i];
                sum += samples_[i];
            }
            std::sort(sorted.begin(), sorted.begin() + static_cast<std::ptrdiff_t>(count_));
            const auto percentile = [&](double p) -> double {
                const size_t idx = std::min(
                    count_ - 1,
                    static_cast<size_t>(std::ceil(p * double(count_))) - 1);
                return sorted[idx];
            };
            out.samples = count_;
            out.avgMs = sum / double(count_);
            out.p95Ms = percentile(0.95);
            out.p99Ms = percentile(0.99);
            out.fps = out.avgMs > 0.0 ? 1000.0 / out.avgMs : 0.0;
            return out;
        }

    private:
        std::array<double, kCapacity> samples_{};
        size_t write_ = 0;
        size_t count_ = 0;
    };
}
