#pragma once
// PES17_DYNAMIC_SCALE: the scene's render scale, moved while the match runs.
//
// The match is heat-bound (docs/performance.md): at a skin temperature of 47-48 C
// the GPU is held to 305-400 MHz and the same frame costs half as much again.
// A scale chosen for a cool phone is wrong ten minutes in. This holds the passes'
// GPU time under a share of the frame and lowers the scale when it is over, and
// takes the phone's own thermal status (PowerManager's THERMAL_STATUS_*) as a
// ceiling, so it backs off before the status reaches CRITICAL rather than after.
//
// It is the policy only: no Vulkan, no clock, nothing it cannot be tested without.
// The renderer feeds it the GPU time of each world frame and, at a frame boundary,
// asks whether the scale moved (renderer_frame.cpp).
//
// The scale is counted in sixteenths of 1280x720, as the renderer rounds it:
// 16 is 1280x720, 12 is 960x540, 8 is 640x360.
#include <algorithm>
#include <cstdint>

namespace vk::dynscale
{
    class Controller
    {
    public:
        static constexpr int kWindow = 90;           // world frames a decision is made from
        static constexpr int kCooldownWindows = 2;   // ignored after a change: the images are new
        static constexpr int kUpWindows = 3;         // calm windows before a step up
        // A scene that suddenly costs far more than the budget -- the match intro and the
        // cutscenes run at twice a match's pass time and last a hundred frames -- is not
        // waited for through a 90-frame window and two of pause: a few frames over by half
        // as much again move the scale at once, straight to the step that fits, and the
        // way back is as quick (one calm window, to the highest step that fits).
        static constexpr int kFastFrames = 8;        // frames the sudden rule averages
        static constexpr double kFastOver = 1.5;     // of the budget, to count as sudden
        static constexpr int kFastHold = 24;         // frames before it may act again

        // `ceiling` is the scale the player chose, `floor` the least it may fall to,
        // `budgetMs` the passes' share of a frame (a frame period, less what is not
        // GPU pass time).
        void Configure(int ceiling, int floor, double budgetMs)
        {
            floor_ = std::clamp(floor, 4, 16);
            ceiling_ = std::clamp(ceiling, floor_, 16);
            budget_ = std::max(budgetMs, 1.0);
            current_ = ceiling_;
            ResetWindow();
            calm_ = 0;
            cooldown_ = 0;
            recover_ = 0;
            fastSum_ = 0; fastFrames_ = 0; fastHold_ = 0; urgent_ = false;
            tempValid_ = false; tempQuarters_ = 0; tempPending_ = 0; tempPendingCount_ = 0;
        }

        // The two rules are separate choices: `heat` takes the picture down as the phone's thermal
        // status rises (and back as it falls), `load` moves it with the GPU time the passes take.
        // Both off leaves the scale where the player put it.
        void SetRules(bool heat, bool load) { heat_ = heat; load_ = load; }
        bool Heat() const { return heat_; }
        bool Load() const { return load_; }

        // PES17_COOLER_BIAS: the heat rule reads the same table one thermal status earlier, so a
        // phone Android calls merely LIGHT already gives a quarter of the room and a SEVERE one all
        // of it. For a phone in a case, in a warm room, or held at the edge of throttling: it gives
        // the picture up before the GPU is clocked down rather than after. It is a property of the
        // heat rule, so it does nothing while that rule is off.
        void SetCooler(bool cooler) { cooler_ = cooler; }
        bool Cooler() const { return cooler_; }

        // PES17_TEMP_LIMIT: a target for the SoC's own temperature in whole degrees Celsius,
        // or 0 for off. This is the reading the app samples (a thermal zone, or the battery
        // as a flagged last resort) and hands over with SetDeviceTemperature. The limit is a
        // ceiling on the same quarter table the thermal status uses, so the two cannot
        // disagree about how far down the picture may go, and it never touches the player's
        // internal resolution (PES17_SCALE): only the scene scale this controller moves.
        void SetTemperatureLimitC(int celsius)
        {
            tempLimitC_ = celsius > 0 ? std::clamp(celsius, 20, 70) : 0;
            tempValid_ = false;
            tempQuarters_ = 0;
            tempPending_ = 0;
            tempPendingCount_ = 0;
        }
        int TemperatureLimitC() const { return tempLimitC_; }

        // One sample of the device temperature, in tenths of a degree Celsius. Outside
        // 20.0-110.0 C it is not a temperature this phone can report, so it reads as "no
        // sensor": the limit stops acting rather than acting on 0 C as if it were cool.
        // A step needs two samples in the new band (the dwell), and the way back up needs
        // HEAT_HYSTERESIS_C below the threshold, so a reading that wobbles on the boundary
        // cannot move the picture.
        void SetDeviceTemperature(int tenthsC)
        {
            if (tempLimitC_ <= 0) { tempValid_ = false; tempQuarters_ = 0; tempPendingCount_ = 0; return; }
            if (tenthsC < 200 || tenthsC > 1100)
            {
                tempValid_ = false;
                tempQuarters_ = 0;
                tempPending_ = 0;
                tempPendingCount_ = 0;
                return;
            }
            tempValid_ = true;
            tempTenths_ = tenthsC;
            int band = BandFor(tenthsC);
            // Recovering: nothing moves until the reading is 2.0 C below the limit, and then
            // one band at a time, so a phone that cools quickly still gets a stable picture
            // rather than a jump straight back to the top.
            if (band < tempQuarters_)
            {
                const int over = tenthsC - tempLimitC_ * 10;
                band = over > -10 * kHysteresisC ? tempQuarters_
                                                 : std::max(band, tempQuarters_ - 1);
            }
            if (band == tempQuarters_) { tempPendingCount_ = 0; return; }
            if (band == tempPending_)
            {
                if (++tempPendingCount_ >= 2) { tempQuarters_ = band; tempPendingCount_ = 0; }
            }
            else { tempPending_ = band; tempPendingCount_ = 1; }
        }
        bool TemperatureValid() const { return tempLimitC_ > 0 && tempValid_; }
        int DeviceTemperatureTenths() const { return tempValid_ ? tempTenths_ : 0; }

        // The ceiling the temperature allows, in sixteenths: the player's own scale less the
        // band's share of the room to the floor (0, 1/4, 1/2, 3/4, all of it).
        int TemperatureCeiling() const
        {
            if (tempLimitC_ <= 0 || !tempValid_) return ceiling_;
            static constexpr int kBandQuarters[5] = { 0, 1, 2, 3, 4 };
            const int range = ceiling_ - floor_;
            return ceiling_ - (range * kBandQuarters[tempQuarters_] + 3) / 4;
        }

        // The one cap every rule obeys: the player's scale, the phone's thermal status, and
        // the temperature target. Nothing may raise the picture above it.
        int Cap() const { return std::min(ceiling_, std::min(ThermalCeiling(), TemperatureCeiling())); }

        /** Which of the three ceilings set Cap() (E10). */
        enum class CapSource { kPlayer, kHeat, kTemperature };

        // The strictest input wins, and ties go to the temperature target: it is the
        // player's own number, so naming it explains the picture better than naming
        // the phone's status. A cap equal to the player's scale means no ceiling moved.
        CapSource CapCeiling() const
        {
            const int heat = ThermalCeiling();
            const int temperature = TemperatureCeiling();
            if (temperature < ceiling_ && temperature <= heat) return CapSource::kTemperature;
            if (heat < ceiling_) return CapSource::kHeat;
            return CapSource::kPlayer;
        }

        static const char* CapName(CapSource source)
        {
            switch (source)
            {
            case CapSource::kHeat:        return "heat";
            case CapSource::kTemperature: return "temperature";
            case CapSource::kPlayer:
            default:                      return "player";
            }
        }

        // Whether any rule can move the scale: either switch, or a temperature limit that is
        // being read. A limit with no sensor reporting still leaves the controller active so
        // that a reading arriving later takes effect; it simply caps nothing until then.
        bool Active() const { return heat_ || load_ || tempLimitC_ > 0; }

        // android.os.PowerManager.THERMAL_STATUS_*: 0 none, 1 light, 2 moderate,
        // 3 severe, 4 critical, 5 emergency, 6 shutdown.
        void SetThermal(int status) { thermal_ = std::clamp(status, 0, 6); }

        // The cap the phone's own heat allows, as a share of the room between the player's
        // scale and the floor: nothing below MODERATE, a quarter at MODERATE, half at SEVERE and
        // all of it from CRITICAL. (A measured run: the phone sat at SEVERE from the first minute
        // of a match, and a table that took the picture to the floor there held it at the floor
        // for the whole match.) It is a ceiling, not a target: a GPU with no room still goes lower.
        int ThermalCeiling() const
        {
            if (!heat_) return ceiling_;
            static constexpr int kQuarters[7] = { 0, 0, 1, 2, 4, 4, 4 };
            // The cooler bias is this table read one status early; the last statuses stay at "all
            // of it", so a phone already at SEVERE is not told to go below the floor.
            const int status = std::min(6, thermal_ + (cooler_ ? 1 : 0));
            const int range = ceiling_ - floor_;
            return ceiling_ - (range * kQuarters[status] + 3) / 4;
        }

        int Current() const { return current_; }
        int Ceiling() const { return ceiling_; }
        int Floor() const { return floor_; }
        double Budget() const { return budget_; }

        // Every frame presented. The heat rule: down at once when the phone's status calls for
        // it, and, when the load rule is not there to bring it back, up a step every few seconds
        // the status allows. Returns true when the scale changed.
        bool Frame()
        {
            const int hot = Cap();
            if (current_ > hot)
            {
                Move(hot);
                recover_ = 0;
                return true;
            }
            // Recovery belongs to the heat rule and to the temperature target; with both off
            // the scale stays where the load rule or the player left it.
            if (!(heat_ || tempLimitC_ > 0) || load_ || current_ >= hot) { recover_ = 0; return false; }
            if (++recover_ < 2 * kWindow) return false;
            recover_ = 0;
            Move(current_ + 1);
            return true;
        }

        // One frame's pass time in milliseconds, from a frame that drew the world: the load rule.
        // Returns true when the scale changed; read it with Current().
        bool Note(double ms)
        {
            if (!load_) return false;
            bool changed = false;
            // Heat first, and at once: waiting a window for a phone that has gone
            // SEVERE is waiting for CRITICAL. The temperature target is part of the cap
            // (Cap()), so the load rule can never climb back into it.
            const int hot = Cap();
            if (current_ > hot)
            {
                Move(hot);
                changed = true;
            }
            if (fastHold_ > 0) fastHold_--;
            fastSum_ += ms;
            if (++fastFrames_ >= kFastFrames)
            {
                const double fast = fastSum_ / fastFrames_;
                fastSum_ = 0; fastFrames_ = 0;
                if (fastHold_ == 0 && fast > budget_ * kFastOver && current_ > floor_)
                {
                    int target = current_ - 1;
                    while (target > floor_ && Cost(fast, target, current_) > budget_ * 0.92) target--;
                    Move(target);
                    cooldown_ = 0;
                    urgent_ = true;
                    fastHold_ = kFastHold;
                    return true;
                }
            }
            sum_ += ms;
            if (++frames_ < kWindow) return changed;
            const double average = sum_ / frames_;
            ResetWindow();
            if (cooldown_ > 0) { cooldown_--; return changed; }

            if (average > budget_)
            {
                // Over: the cost follows the pixels, which follow the square of the
                // scale, so the scale that fits is the current one times the root of
                // the budget's share of the average. At least one step, at most three.
                calm_ = 0;
                if (current_ <= floor_) return changed;       // nothing left to give
                int target = current_;
                while (target > floor_ && Cost(average, target, current_) > budget_ * 0.92) target--;
                target = std::clamp(target, std::max(floor_, current_ - 3), current_ - 1);
                Move(target);
                return true;
            }

            const int cap = Cap();
            if (urgent_)
            {
                // After a sudden drop: back up in one go, to the highest step that still fits.
                if (current_ >= cap) { urgent_ = false; return changed; }
                int target = current_;
                while (target < cap && Cost(average, target + 1, current_) < budget_ * 0.85) target++;
                if (target > current_ && average < budget_ * 0.65)
                {
                    Move(target);
                    cooldown_ = 0;
                    if (current_ >= cap) urgent_ = false;
                    return true;
                }
                return changed;
            }
            // Room to spare, and room enough for the next step up to still fit.
            const int up = std::min(current_ + 1, cap);
            if (up > current_ && average < budget_ * 0.65 && Cost(average, up, current_) < budget_ * 0.85)
            {
                if (++calm_ >= kUpWindows) { Move(up); changed = true; }
            }
            else calm_ = 0;
            return changed;
        }

    private:
        static constexpr int kHysteresisC = 2;   // below the threshold before a step back up

        // Which quarter band a reading falls in, relative to the limit: 0 at or below it,
        // then one band per degree above (0-1 C, 1-2 C, 2-3 C), and the floor from 3 C above.
        int BandFor(int tenthsC) const
        {
            const int over = tenthsC - tempLimitC_ * 10;
            if (over <= 0) return 0;
            const int bands = (over + 9) / 10;
            return std::min(bands, 4);
        }

        // What `ms` at scale `from` becomes at scale `to`.
        static double Cost(double ms, int to, int from)
        {
            const double r = double(to) / double(from);
            return ms * r * r;
        }

        void Move(int to)
        {
            current_ = std::clamp(to, floor_, ceiling_);
            cooldown_ = kCooldownWindows;
            calm_ = 0;
            ResetWindow();
        }

        void ResetWindow() { sum_ = 0; frames_ = 0; }

        bool heat_ = true, load_ = true, cooler_ = false;
        int recover_ = 0;
        int floor_ = 8, ceiling_ = 12, current_ = 12;
        double budget_ = 13.0;
        int thermal_ = 0;
        double sum_ = 0;
        int frames_ = 0, calm_ = 0, cooldown_ = 0;
        double fastSum_ = 0;
        int fastFrames_ = 0, fastHold_ = 0;
        bool urgent_ = false;
        int tempLimitC_ = 0;      // PES17_TEMP_LIMIT, 0 = off
        bool tempValid_ = false;  // a usable reading has arrived
        int tempTenths_ = 0;      // the last usable reading
        int tempQuarters_ = 0;    // the applied band, 0-4
        int tempPending_ = 0;     // the band waiting for its second sample
        int tempPendingCount_ = 0;
    };
}
