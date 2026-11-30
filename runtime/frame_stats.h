#pragma once
// Frame-interval statistics: what the `fstats:` line reports.
//
// The rest of the instrumentation counts events -- stutters.h counts frames
// lost and the blanks a frame was held, pacing_trace.h prints mean/min/max of
// the presents' spacing. Mean and max cannot tell a smooth 55 FPS from a 60 FPS
// run with a spike every second, which is the difference the phone reports are
// about, so this keeps the intervals themselves and answers with percentiles and
// the 1% low.
//
// One window is one line in game.log: 600 presents, about ten seconds at 60.
// Everything here is arithmetic on doubles; it opens no device and reads no
// clock, so tests/frame_stats_test.cpp checks it without a phone.
#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstring>

namespace frame_stats
{
    struct Summary
    {
        size_t count = 0;
        double fps = 0;          // frames a second over the window, from its own intervals
        double meanMs = 0;
        double p50Ms = 0, p90Ms = 0, p99Ms = 0;
        double worstMs = 0;
        double low1Ms = 0;       // the mean of the slowest 1%: the "1% low"
        size_t overOneAndAHalf = 0, overTwice = 0;   // frames over 1.5x and 2x the target
    };

    class Window
    {
    public:
        // Ten seconds at 60, with room for a burst: a window that fills is
        // halved rather than stopped, so a long stall cannot freeze the count.
        static constexpr size_t kCapacity = 1024;

        void Add(double ms)
        {
            if (!std::isfinite(ms) || ms < 0) return;
            if (count_ == kCapacity)
            {
                const size_t keep = kCapacity / 2;
                std::memmove(samples_, samples_ + (kCapacity - keep), keep * sizeof(double));
                count_ = keep;
            }
            samples_[count_++] = ms;
        }

        void Reset() { count_ = 0; }

        size_t Count() const { return count_; }

        // The window's numbers. `targetMs` is the frame period the run is paced
        // to (16.667 at 60, 1000/45 at 45); 0 leaves the spike counts at zero.
        // Does not reset: the caller decides when a window ends.
        Summary Take(double targetMs) const
        {
            Summary s;
            if (!count_) return s;
            std::copy(samples_, samples_ + count_, sorted_);
            std::sort(sorted_, sorted_ + count_);

            double sum = 0;
            for (size_t i = 0; i < count_; ++i) sum += sorted_[i];
            s.count = count_;
            s.meanMs = sum / double(count_);
            s.fps = sum > 0 ? double(count_) * 1000.0 / sum : 0.0;
            s.p50Ms = Percentile(50.0);
            s.p90Ms = Percentile(90.0);
            s.p99Ms = Percentile(99.0);
            s.worstMs = sorted_[count_ - 1];

            const size_t slowest = std::max<size_t>(1, size_t(std::lround(double(count_) / 100.0)));
            double tail = 0;
            for (size_t i = count_ - slowest; i < count_; ++i) tail += sorted_[i];
            s.low1Ms = tail / double(slowest);

            if (targetMs > 0)
                for (size_t i = 0; i < count_; ++i)
                {
                    if (sorted_[i] > targetMs * 1.5) s.overOneAndAHalf++;
                    if (sorted_[i] > targetMs * 2.0) s.overTwice++;
                }
            return s;
        }

    private:
        // Linear interpolation between the two samples either side, as numpy's
        // default does: for a smooth run every percentile is the period itself.
        double Percentile(double p) const
        {
            if (!count_) return 0;
            if (count_ == 1) return sorted_[0];
            const double x = (p / 100.0) * double(count_ - 1);
            const size_t lo = size_t(std::floor(x));
            const double frac = x - double(lo);
            const size_t hi = std::min(lo + 1, count_ - 1);
            return sorted_[lo] * (1.0 - frac) + sorted_[hi] * frac;
        }

        double samples_[kCapacity]{};
        double mutable sorted_[kCapacity]{};
        size_t count_ = 0;
    };
}
