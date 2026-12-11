#pragma once
// E4: the deferred-destruction ring for GPU resources.
//
// A Vulkan image, view, framebuffer or memory allocation may still be read by
// work already submitted when the renderer decides it is done with it. Freeing
// it at that moment is what the runtime used to avoid with vkDeviceWaitIdle,
// which stops the whole device on every scale change. This ring holds the
// handles for a few completed frames instead, and the renderer destroys them at
// BeginFrame once the frame slots that could name them have been waited for.
//
// Pure and header-only, so tests/retire_ring_test.cpp covers the ordering,
// the limits and the accounting without a GPU.
#include <cstddef>
#include <cstdint>
#include <deque>
#include <vector>

namespace vk::renderer::retire
{
    template <typename T>
    class Ring
    {
    public:
        struct Counters
        {
            uint64_t retired = 0;   // resources handed to the ring
            uint64_t flushed = 0;   // destroyed after their frames completed
            uint64_t forced = 0;    // evicted early because a cap was reached
            uint64_t bytesHeld = 0; // bytes still held by the ring
            uint64_t entries = 0;   // resources still held
        };

        explicit Ring(size_t maxEntries = 32, uint64_t maxBytes = 256ull << 20,
                      uint64_t keepFrames = 3)
            : maxEntries_(maxEntries ? maxEntries : 1), maxBytes_(maxBytes),
              keepFrames_(keepFrames)
        {
        }

        /**
         * Hands one resource to the ring. Returns the payloads that had to be
         * destroyed now because a cap was reached; the caller must make the GPU
         * safe before destroying them (the renderer waits for the device).
         */
        std::vector<T> Retire(T payload, uint64_t bytes, uint64_t frame)
        {
            std::vector<T> forced;
            while (!entries_.empty() &&
                   (entries_.size() + 1 > maxEntries_ || bytesHeld_ + bytes > maxBytes_))
            {
                forced.push_back(entries_.front().payload);
                bytesHeld_ -= entries_.front().bytes;
                ++counters_.forced;
                entries_.pop_front();
            }
            entries_.push_back(Entry{ payload, bytes, frame });
            bytesHeld_ += bytes;
            ++counters_.retired;
            counters_.bytesHeld = bytesHeld_;
            counters_.entries = entries_.size();
            return forced;
        }

        /** The resources whose keep window has passed, oldest first. */
        std::vector<T> Collect(uint64_t frame)
        {
            std::vector<T> ready;
            while (!entries_.empty() && frame >= entries_.front().frame + keepFrames_)
            {
                ready.push_back(entries_.front().payload);
                bytesHeld_ -= entries_.front().bytes;
                ++counters_.flushed;
                entries_.pop_front();
            }
            counters_.bytesHeld = bytesHeld_;
            counters_.entries = entries_.size();
            return ready;
        }

        /** Everything still held, for device teardown. */
        std::vector<T> Drain()
        {
            std::vector<T> all;
            all.reserve(entries_.size());
            while (!entries_.empty())
            {
                all.push_back(entries_.front().payload);
                bytesHeld_ -= entries_.front().bytes;
                ++counters_.flushed;
                entries_.pop_front();
            }
            counters_.bytesHeld = 0;
            counters_.entries = 0;
            return all;
        }

        Counters Get() const { return counters_; }
        size_t Size() const { return entries_.size(); }
        uint64_t Bytes() const { return bytesHeld_; }
        uint64_t KeepFrames() const { return keepFrames_; }

    private:
        struct Entry
        {
            T payload;
            uint64_t bytes = 0;
            uint64_t frame = 0;
        };

        std::deque<Entry> entries_;
        size_t maxEntries_;
        uint64_t maxBytes_;
        uint64_t keepFrames_;
        uint64_t bytesHeld_ = 0;
        Counters counters_;
    };
}
