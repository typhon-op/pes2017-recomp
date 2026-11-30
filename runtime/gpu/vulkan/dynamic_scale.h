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
// One controller, two rules. `heat` is driven by the phone's thermal status,
// `load` by the GPU time the render passes took; both propose the same number,
// the scene scale, and a rule that is off proposes nothing. They cannot fight
// each other because they never decide anything on their own: the heat rule
// gives a ceiling and the load rule moves the scale under it, in this one place.
//
// What the load rule is fed is the passes' own GPU clock (Vulkan timestamp
// queries around every render pass, renderer_frame.cpp CollectPassTimings), not
// the frame's length and not a total frame time: so it is GPU work it reacts to.
// A run that is late because the CPU or the present is the limit has a frame
// time over the target with the passes under budget, and lowering the picture
// would cost quality without giving a frame back -- so that case, handed in
// through NoteFull, only ever holds a step up back; it never lowers the scale.
//
// The windows are milliseconds turned into frames for the rate the run is held
// to (ConfigureFor, from PES17_FPS_LIMIT), so a 30 fps match decides as fast as
// a 60 fps one: 90 frames was 1.5 s at 60 and 3 s at 30, and a frame the scale
// moves on is worth twice as much to a 30 fps run.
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
    // The console's frame is 1280 wide. Surfaces from here up are the full-frame
    // ones: they are drawn at the scene scale (State::SceneScaleFor) and they are
    // the ones a change rebuilds.
    inline constexpr uint32_t kFullFrameWidth = 1152;

    // The whole scene scale is a full-frame surface drawn smaller, which is only
    // what 1x internal resolution means: PES17_SCALE=2 or 3 draws at twice or three
    // times the title's sizes, where a scene scale on top of that would be a
    // multiplier of a multiplier (and the app's own row says so:
    // GraphicsOptions.sceneScaleApplies). With either, the player's scene scale is
    // theirs alone and nothing here runs.
    inline constexpr bool Applies(uint32_t internalScale) { return internalScale == 1; }

    // Whether a surface has to be made again for a change from the scale its image
    // was made at to `wanted`: the full-frame ones, and only those whose image is at
    // another size. A shadow map, an effect buffer or a kit composition keeps its
    // own size through a change, and a surface already at the new scale is left
    // alone -- rebuilding it would be a wait and an allocation for the same image.
    inline bool NeedsRescale(uint32_t guestWidth, float imageScale, float wanted)
    {
        return guestWidth >= kFullFrameWidth && imageScale != wanted;
    }

    class Controller
    {
    public:
        // Every window below is milliseconds, and is turned into frames for the rate
        // the run is held to. The numbers were measured at 60 fps; kWindow, kHeatHold,
        // kFastHold and kMinGap are that rate's counts, kept so the record and the
        // tests can name them.
        static constexpr int kReferenceFps = 60;
        static constexpr int kWindowMs = 1500;       // world frames a decision is made from
        static constexpr int kCooldownWindows = 2;   // ignored after a change: the images are new
        static constexpr int kUpWindows = 3;         // calm windows before a step up
        // A scene that suddenly costs far more than the budget -- the match intro and the
        // cutscenes run at twice a match's pass time and last a hundred frames -- is not
        // waited for through a window and two of pause: a run of frames over by half as
        // much again moves the scale at once, straight to the step that fits, and the way
        // back is as quick (one calm window, to the highest step that fits). The run has to
        // be consecutive: a frame under the threshold breaks it, so one slow frame does not.
        static constexpr int kFastFrames = 8;        // frames the sudden rule averages
        static constexpr double kFastOver = 1.5;     // of the budget, to count as sudden
        static constexpr int kFastHoldMs = 400;      // before the sudden rule may act again
        // A thermal status has to hold before it moves the picture. The service steps
        // between levels, and a status seen for a few frames -- a burst of heat, the
        // governor stepping back down -- would rebuild every full-frame surface for
        // nothing and cost a visible redraw.
        static constexpr int kHeatHoldMs = 500;      // how long a new status must hold
        // No two changes closer together than this, except a phone that has got hotter:
        // every change destroys and remakes the full-frame images, so a controller that
        // moves twice in a second costs two rebuilds to say one thing.
        static constexpr int kMinGapMs = 1000;
        // The passes' share of one frame at the selected rate: what is left is the
        // resolve, the present and the CPU's recording, which do not follow the scale.
        static constexpr double kBudgetShare = 0.78;
        // From MODERATE up the phone is warm, and a step up adds the heat back: quality
        // comes back that many times more slowly while it is.
        static constexpr int kWarmStatus = 2;
        static constexpr int kHotRestoreFactor = 2;
        // A frame over this much of the target while the passes are under budget is a
        // run the GPU is not the limit of. Hysteresis, so a run at the edge does not
        // flip the answer frame by frame.
        static constexpr double kLateOver = 1.15;
        static constexpr double kLateUnder = 1.05;
        // A frame this many times the target is a gap -- a load, a pause, a window that
        // was away -- not a slow frame: it restarts the pace window instead of becoming
        // its verdict, so one loading screen cannot hold quality back for the next one.
        static constexpr double kGapPeriods = 8.0;

        // The 60 fps counts of the windows above (1.5 s is 90 frames, not 1500/16).
        static constexpr int kWindow = kWindowMs * kReferenceFps / 1000;       // 90
        static constexpr int kHeatHold = kHeatHoldMs * kReferenceFps / 1000;   // 30
        static constexpr int kFastHold = kFastHoldMs * kReferenceFps / 1000;   // 24
        static constexpr int kMinGap = kMinGapMs * kReferenceFps / 1000;       // 60

        // `ceiling` is the scale the player chose, `floor` the least it may fall to,
        // `budgetMs` the passes' share of a frame (a frame period, less what is not
        // GPU pass time), `fps` the rate the run is held to (0: no limit, which is the
        // panel's 60).
        void Configure(int ceiling, int floor, double budgetMs, uint32_t fps = kReferenceFps)
        {
            const uint32_t rate = fps ? std::clamp(fps, 1u, 240u) : kReferenceFps;
            period_ = 1000.0 / double(rate);
            window_ = FramesFor(kWindowMs, rate);
            heatHoldN_ = FramesFor(kHeatHoldMs, rate);
            fastHoldN_ = FramesFor(kFastHoldMs, rate);
            minGap_ = FramesFor(kMinGapMs, rate);
            restoreFrames_ = 2 * window_;
            floor_ = std::clamp(floor, 4, 16);
            ceiling_ = std::clamp(ceiling, floor_, 16);
            budget_ = std::max(budgetMs, 1.0);
            current_ = ceiling_;
            ResetWindow();
            calm_ = 0;
            cooldown_ = 0;
            recover_ = 0;
            fastSum_ = 0; fastCount_ = 0; fastHold_ = 0; urgent_ = false;
            thermal_ = 0; applied_ = 0; hold_ = 0;
            paceSum_ = 0; paceFrames_ = 0; paceLate_ = false;
            frameTicks_ = 0; noteTicks_ = 0; frameChangedAt_ = 0; noteChangedAt_ = 0;
        }

        // The same, from the selected FPS limit: the target frame time is that
        // limit's period and the passes get a share of it. 30 fps is 33.33 ms and
        // 60 is 16.67, so the budget follows the limit rather than one rate.
        void ConfigureFor(int ceiling, int floor, uint32_t fps, double share = kBudgetShare)
        {
            const uint32_t rate = fps ? std::clamp(fps, 1u, 240u) : kReferenceFps;
            Configure(ceiling, floor, PeriodFor(rate) * std::clamp(share, 0.3, 0.95), rate);
        }

        // The two rules are separate choices: `heat` takes the picture down as the phone's thermal
        // status rises (and back as it falls), `load` moves it with the GPU time the passes take.
        // Both off leaves the scale where the player put it.
        void SetRules(bool heat, bool load) { heat_ = heat; load_ = load; }
        bool Heat() const { return heat_; }
        bool Load() const { return load_; }

        // android.os.PowerManager.THERMAL_STATUS_*: 0 none, 1 light, 2 moderate,
        // 3 severe, 4 critical, 5 emergency, 6 shutdown. This is what the phone reports;
        // ThermalStatus() is the level the picture has been moved to, which is the same
        // level once it has held for HeatHold() world frames.
        void SetThermal(int status)
        {
            const int next = std::clamp(status, 0, 6);
            if (next == thermal_) return;
            thermal_ = next;
            hold_ = 0;
        }

        // The status the picture is drawn for, and the one the phone reports now.
        int ThermalStatus() const { return applied_; }
        int PendingThermalStatus() const { return thermal_; }

        // The status has to hold before it is taken. Counted once per presented frame (Frame),
        // never per draw and not only on frames that redrew the world: a status that has not
        // held leaves the ceiling where it was, and a phone that heats up over a menu is heated
        // up when the match resumes.
        void HoldThermal()
        {
            if (thermal_ == applied_) { hold_ = 0; return; }
            if (++hold_ >= heatHoldN_) { applied_ = thermal_; hold_ = 0; }
        }

        // The cap the phone's own heat allows, as a share of the room between the player's
        // scale and the floor: nothing below MODERATE, a quarter at MODERATE, half at SEVERE and
        // all of it from CRITICAL. (A measured run: the phone sat at SEVERE from the first minute
        // of a match, and a table that took the picture to the floor there held it at the floor
        // for the whole match.) It is a ceiling, not a target: a GPU with no room still goes lower.
        int ThermalCeiling() const
        {
            if (!heat_) return ceiling_;
            static constexpr int kQuarters[7] = { 0, 0, 1, 2, 4, 4, 4 };
            const int range = ceiling_ - floor_;
            return ceiling_ - (range * kQuarters[applied_] + 3) / 4;
        }

        int Current() const { return current_; }
        int Ceiling() const { return ceiling_; }
        int Floor() const { return floor_; }
        double Budget() const { return budget_; }
        double Period() const { return period_; }

        // The windows, in frames at the rate this controller was configured for.
        int Window() const { return window_; }
        int HeatHold() const { return heatHoldN_; }
        int FastHold() const { return fastHoldN_; }
        int FastFrames() const { return kFastFrames; }
        int MinGap() const { return minGap_; }
        int UpWindows() const { return kUpWindows; }
        int RestoreFrames() const { return restoreFrames_; }
        // The calm windows a step up waits for: more while the phone is warm.
        int CalmWindows() const { return kUpWindows * (applied_ >= kWarmStatus ? kHotRestoreFactor : 1); }
        // True when the frames are late for something that is not the passes' GPU time.
        bool PaceLate() const { return paceLate_; }

        // Every presented frame, world frame or not. The heat rule: down at once when the phone's
        // status calls for it, and, when the load rule is not there to bring it back, up a step
        // every few seconds the status allows. Returns true when the scale changed; the caller
        // rebuilds at its next world frame, which is what the change is for. Advances nothing
        // that costs a frame: a compare and two counters.
        bool Frame()
        {
            ++frameTicks_;
            HoldThermal();
            const int hot = ThermalCeiling();
            if (current_ > hot)
            {
                // At once, gap or no gap: a hotter phone is the reason to move at all.
                Move(hot);
                frameChangedAt_ = frameTicks_;
                recover_ = 0;
                return true;
            }
            if (!heat_ || load_ || current_ >= hot) { recover_ = 0; return false; }
            // The way back a step at a time while the phone cools, and more slowly while
            // it is still warm: every step up is heat put back.
            const int wait = restoreFrames_ * (applied_ >= kWarmStatus ? kHotRestoreFactor : 1);
            if (++recover_ < wait) return false;
            // A bigger picture does not fix a frame the GPU was not the limit of.
            if (paceLate_) return false;
            if (!GapOk(frameTicks_, frameChangedAt_)) return false;
            recover_ = 0;
            Move(current_ + 1);
            frameChangedAt_ = frameTicks_;
            return true;
        }

        // One frame's pass time in milliseconds, from a frame that drew the world: the load rule.
        // Returns true when the scale changed; read it with Current().
        bool Note(double ms)
        {
            if (!load_) return false;
            ++noteTicks_;
            bool changed = false;
            // Heat first, and at once: waiting a window for a phone that has gone
            // SEVERE is waiting for CRITICAL.
            const int hot = ThermalCeiling();
            if (current_ > hot)
            {
                Move(hot);
                noteChangedAt_ = noteTicks_;
                changed = true;
            }
            if (fastHold_ > 0) fastHold_--;

            // The sudden rule, over a run of consecutive frames over the threshold. Anything
            // else -- a frame after a load, one shader's first draw -- breaks the run and is
            // left to the window below.
            if (ms > budget_ * kFastOver)
            {
                if (fastCount_ < kFastFrames) { fastSum_ += ms; ++fastCount_; }
                if (fastCount_ >= kFastFrames && fastHold_ == 0 && current_ > floor_ &&
                    GapOk(noteTicks_, noteChangedAt_))
                {
                    const double fast = fastSum_ / double(kFastFrames);
                    int target = current_ - 1;
                    while (target > floor_ && Cost(fast, target, current_) > budget_ * 0.92) target--;
                    Move(target);
                    noteChangedAt_ = noteTicks_;
                    cooldown_ = 0;
                    urgent_ = true;
                    fastHold_ = fastHoldN_;
                    fastSum_ = 0; fastCount_ = 0;
                    return true;
                }
            }
            else
            {
                fastSum_ = 0;
                fastCount_ = 0;
            }

            sum_ += ms;
            if (++frames_ < window_) return changed;
            const double average = sum_ / frames_;
            ResetWindow();
            if (cooldown_ > 0) { cooldown_--; return changed; }

            if (average > budget_)
            {
                // Over: the cost follows the pixels, which follow the square of the
                // scale, so the scale that fits is the current one times the root of
                // the budget's share of the average. At least one step, at most three.
                // Never held back by the minimum interval: the picture is over budget now.
                calm_ = 0;
                if (current_ <= floor_) return changed;       // nothing left to give
                int target = current_;
                while (target > floor_ && Cost(average, target, current_) > budget_ * 0.92) target--;
                target = std::clamp(target, std::max(floor_, current_ - 3), current_ - 1);
                Move(target);
                noteChangedAt_ = noteTicks_;
                return true;
            }

            // From here it is all steps up, and a step up is only taken when the frame
            // is late because of the passes. A run that is late for the CPU's or the
            // present's reasons keeps the picture it has: it is already paying for it.
            if (paceLate_) return changed;
            const int cap = std::min(ceiling_, ThermalCeiling());
            if (urgent_)
            {
                // After a sudden drop: back up in one go, to the highest step that still fits.
                if (current_ >= cap) { urgent_ = false; return changed; }
                // One window is what a cool phone gets. A warm one waits its slower count,
                // like any other step up: the scene is back to its old cost, but the heat is
                // still there to be added to.
                if (applied_ >= kWarmStatus && ++calm_ < CalmWindows()) return changed;
                if (!GapOk(noteTicks_, noteChangedAt_)) return changed;
                int target = current_;
                while (target < cap && Cost(average, target + 1, current_) < budget_ * 0.85) target++;
                if (target > current_ && average < budget_ * 0.65)
                {
                    Move(target);
                    noteChangedAt_ = noteTicks_;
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
                if (++calm_ >= CalmWindows()) { Move(up); noteChangedAt_ = noteTicks_; changed = true; }
            }
            else calm_ = 0;
            return changed;
        }

        // One frame's whole length, from a frame that drew the world: how far the run is from the
        // target it is held to. This is total frame time, which includes the CPU, the resolve and
        // the present -- the two rules never lower the scale on it (Note does that, from the passes'
        // own clock). It only answers whether a bigger picture is worth having.
        void NoteFull(double ms)
        {
            if (ms > period_ * kGapPeriods) { paceSum_ = 0; paceFrames_ = 0; return; }
            paceSum_ += ms;
            if (++paceFrames_ < window_) return;
            const double average = paceSum_ / paceFrames_;
            paceSum_ = 0;
            paceFrames_ = 0;
            if (average > period_ * kLateOver) paceLate_ = true;
            else if (average < period_ * kLateUnder) paceLate_ = false;
        }

    private:
        // What `ms` at scale `from` becomes at scale `to`.
        static double Cost(double ms, int to, int from)
        {
            const double r = double(to) / double(from);
            return ms * r * r;
        }

        // The target period of a rate, in milliseconds.
        static double PeriodFor(uint32_t fps) { return 1000.0 / double(fps ? std::clamp(fps, 1u, 240u) : kReferenceFps); }

        // `ms` at `fps`, rounded to the nearest whole frame and never less than one.
        static int FramesFor(int ms, uint32_t fps)
        {
            const uint32_t rate = fps ? std::clamp(fps, 1u, 240u) : kReferenceFps;
            return std::max(1, int((int64_t(ms) * int64_t(rate) + 500) / 1000));
        }

        // Whether a change may happen at tick `now`, the last one having been at `at`
        // (0: none yet, which never blocks).
        bool GapOk(int now, int at) const { return at == 0 || now - at >= minGap_; }

        void Move(int to)
        {
            current_ = std::clamp(to, floor_, ceiling_);
            cooldown_ = kCooldownWindows;
            calm_ = 0;
            ResetWindow();
        }

        void ResetWindow() { sum_ = 0; frames_ = 0; }

        bool heat_ = true, load_ = true;
        int floor_ = 8, ceiling_ = 12, current_ = 12;
        double budget_ = 13.0;
        double period_ = 1000.0 / kReferenceFps;
        int window_ = kWindow, heatHoldN_ = kHeatHold, fastHoldN_ = kFastHold, minGap_ = kMinGap;
        int restoreFrames_ = 2 * kWindow;
        int thermal_ = 0;   // what the phone reports
        int applied_ = 0;   // what it has held long enough to act on
        int hold_ = 0;      // frames the reported status has differed from it
        int recover_ = 0;
        double sum_ = 0;
        int frames_ = 0, calm_ = 0, cooldown_ = 0;
        double fastSum_ = 0;
        int fastCount_ = 0, fastHold_ = 0;
        bool urgent_ = false;
        // The pace window: total frame time against the selected target.
        double paceSum_ = 0;
        int paceFrames_ = 0;
        bool paceLate_ = false;
        // The two entry points' own clocks, for the minimum interval between changes.
        int frameTicks_ = 0, noteTicks_ = 0;
        int frameChangedAt_ = 0, noteChangedAt_ = 0;
    };
}
