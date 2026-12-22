#pragma once
// PES17_TEMP_LIMIT: hold the battery under a temperature the player chose by drawing
// the scene smaller. The behaviour is the PES 2018 port's (its PES_TEMP_LIMIT), read
// from its native code: once a second of rendering is counted, every 45th count looks
// at the battery, goes one step down (to three at most) at or above the limit, and one
// step back once 1.5 C under it. A step is 0.125 of the scene scale (2/16). It never
// goes below half scale, or 6/16 when the player already draws at half.
//
// Policy only: no Vulkan, no clock of its own, so tests/temp_limit_test.cpp runs it.
#include <algorithm>
#include <cstdint>

namespace vk::templimit
{
    class Governor
    {
    public:
        static constexpr int64_t kWindowNanos = 1'000'000'000;
        static constexpr int kWindowsPerDecision = 45;
        static constexpr int kMaxSteps = 3;
        static constexpr int kStep = 2;            // sixteenths
        static constexpr float kHysteresis = 1.5f; // C

        // `limit` in C, 0 (or nonsense) is off. `chosen` is the player's scale in sixteenths.
        void Configure(float limit, int chosen)
        {
            limit_ = limit > 0.0f && limit < 100.0f ? limit : 0.0f;
            chosen_ = chosen;
            steps_ = 0;
            count_ = 0;
            start_ = 0;
        }

        bool On() const { return limit_ > 0.0f; }
        float Limit() const { return limit_; }
        int Steps() const { return steps_; }
        int Floor() const { return std::min(chosen_, chosen_ > 8 ? 8 : 6); }
        // The most the scene may be drawn at now, in sixteenths.
        int Cap() const { return std::max(Floor(), chosen_ - kStep * steps_); }

        // Once a frame, with a monotonic time and the last battery reading (<= 0: none
        // yet, nothing changes). Returns true when the step changed.
        bool Frame(int64_t now, float battery)
        {
            if (!On()) return false;
            if (!start_) { start_ = now; return false; }
            if (now - start_ < kWindowNanos) return false;
            start_ = now;
            if (++count_ < kWindowsPerDecision || !(battery > 0.0f)) return false;
            count_ = 0;
            if (battery >= limit_ && steps_ < kMaxSteps) { steps_++; return true; }
            if (battery <= limit_ - kHysteresis && steps_ > 0) { steps_--; return true; }
            return false;
        }

    private:
        float limit_ = 0.0f;
        int chosen_ = 16, steps_ = 0, count_ = 0;
        int64_t start_ = 0;
    };
}
