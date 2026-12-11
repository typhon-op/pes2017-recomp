// E4: the deferred-destruction ring, without a GPU.
#include "gpu/vulkan/retire_ring.h"

#include <cstdio>
#include <string>

namespace
{
    int failures = 0;

    void Check(bool ok, const std::string& what)
    {
        if (!ok)
        {
            std::printf("FAIL: %s\n", what.c_str());
            ++failures;
        }
    }
}

int main()
{
    using vk::renderer::retire::Ring;

    // Empty: nothing is due and nothing is held.
    {
        Ring<int> ring;
        Check(ring.Size() == 0, "a new ring is empty");
        Check(ring.Collect(0).empty(), "an empty ring collects nothing");
        Check(ring.Get().retired == 0 && ring.Get().flushed == 0, "counters start at zero");
    }

    // Ordering: a resource is held for exactly keepFrames frames.
    {
        Ring<int> ring(32, 1ull << 20, 3);
        Check(ring.Retire(1, 10, 100).empty(), "nothing is forced");
        Check(ring.Collect(100).empty(), "the frame it was retired in is not due");
        Check(ring.Collect(102).empty(), "one frame early is not due");
        const auto due = ring.Collect(103);
        Check(due.size() == 1 && due.front() == 1, "the third frame flushes it, oldest first");
        Check(ring.Size() == 0, "the ring is empty after the flush");
        Check(ring.Get().retired == 1 && ring.Get().flushed == 1, "retired and flushed are counted");
    }

    // FIFO across several retirements in one frame.
    {
        Ring<int> ring(32, 1ull << 20, 2);
        ring.Retire(1, 1, 10);
        ring.Retire(2, 1, 10);
        ring.Retire(3, 1, 10);
        const auto due = ring.Collect(12);
        Check(due.size() == 3 && due[0] == 1 && due[1] == 2 && due[2] == 3,
              "collection keeps retirement order");
    }

    // Entry limit: the oldest is forced out, even before its window ends.
    {
        Ring<int> ring(4, 1ull << 20, 10);
        for (int i = 0; i < 4; ++i) Check(ring.Retire(i, 1, 0).empty(), "fits at first");
        const auto forced = ring.Retire(4, 1, 0);
        Check(forced.size() == 1 && forced[0] == 0, "the oldest is forced at the entry cap");
        Check(ring.Size() == 4, "the ring stays at its cap");
        Check(ring.Get().forced == 1, "forced evictions are counted");
    }

    // Byte limit.
    {
        Ring<int> ring(32, 100, 10);
        Check(ring.Retire(1, 60, 0).empty(), "60 bytes fit");
        const auto forced = ring.Retire(2, 60, 0);
        Check(forced.size() == 1 && forced[0] == 1, "the byte cap evicts the oldest");
        Check(ring.Bytes() == 60, "held bytes follow the eviction");
        ring.Retire(3, 40, 0);
        Check(ring.Bytes() == 100, "the cap is inclusive");
    }

    // Accounting follows Collect and Drain.
    {
        Ring<int> ring(32, 1ull << 20, 0);
        ring.Retire(1, 7, 5);
        ring.Retire(2, 11, 5);
        Check(ring.Get().bytesHeld == 18 && ring.Get().entries == 2, "held bytes and entries");
        const auto due = ring.Collect(5);
        Check(due.size() == 2, "keepFrames 0 flushes at once");
        Check(ring.Get().bytesHeld == 0 && ring.Get().entries == 0, "the counters follow the flush");
    }
    {
        Ring<int> ring;
        ring.Retire(1, 5, 0);
        ring.Retire(2, 5, 0);
        const auto all = ring.Drain();
        Check(all.size() == 2, "Drain returns everything");
        Check(ring.Size() == 0 && ring.Bytes() == 0, "Drain empties the ring");
        Check(ring.Drain().empty(), "a second Drain returns nothing");
    }

    // Repeated scale changes: a long churn keeps the caps and the counts exact.
    {
        Ring<int> ring(8, 64, 2);
        int retired = 0;
        int forced = 0;
        for (uint64_t frame = 0; frame < 1000; ++frame)
        {
            for (int resource = 0; resource < 3; ++resource)
            {
                const auto out = ring.Retire(resource, 8, frame);
                forced += int(out.size());
                ++retired;
            }
            ring.Collect(frame);
            Check(ring.Size() <= 8, "the entry cap holds through the churn");
            Check(ring.Bytes() <= 64, "the byte cap holds through the churn");
        }
        Check(ring.Get().retired == uint64_t(retired), "every retirement is counted once");
        Check(ring.Get().forced == uint64_t(forced), "every forced eviction is counted once");
        Check(ring.Get().retired == ring.Get().flushed + ring.Get().entries + ring.Get().forced,
              "retired = flushed + held + forced");
    }

    if (failures == 0) std::printf("ok: retire ring (%d checks)\n", 0);
    return failures == 0 ? 0 : 1;
}
