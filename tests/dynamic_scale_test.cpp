// The policy that moves the scene's render scale while a match runs
// (runtime/gpu/vulkan/dynamic_scale.h). It is pure arithmetic over frame times
// and a thermal status, so every rule is checked here without a phone: a frame
// over budget lowers the scale and one with room to spare raises it, but only
// slowly; heat caps it before the GPU is throttled; a change is followed by a
// pause and a minimum interval, so the full-frame images are not rebuilt for
// nothing; a status has to hold before it moves the picture; and a frame that is
// late for reasons the GPU is not -- the CPU, the present -- holds a step up
// back without ever lowering the scale, because a smaller picture would not help.
//
// The windows are milliseconds turned into frames for the selected FPS limit, so
// every rate from 30 to 60 is checked: the same pass time is over budget at 60 and
// comfortably under it at 30, and neither is measured against a hardcoded 30.
#include "gpu/vulkan/dynamic_scale.h"

#include <cmath>
#include <cstdio>
#include <string>

namespace
{
    int g_checks = 0;
    int g_failures = 0;

    void Check(bool ok, const std::string& what)
    {
        g_checks++;
        if (!ok)
        {
            g_failures++;
            std::printf("FAIL: %s\n", what.c_str());
        }
    }

    using vk::dynscale::Controller;

    constexpr int kRates[] = { 30, 35, 40, 45, 50, 55, 60 };
    // The windows at each rate above, in frames: 1.5 s, 0.5 s and 1 s of that rate.
    constexpr int kWindows[] = { 45, 53, 60, 68, 75, 83, 90 };
    constexpr int kHolds[] = { 15, 18, 20, 23, 25, 28, 30 };
    constexpr int kGaps[] = { 30, 35, 40, 45, 50, 55, 60 };

    double Period(int fps) { return 1000.0 / double(fps); }

    // `windows` windows of `ms` a frame; returns how many changes they made.
    int Run(Controller& c, double ms, int windows)
    {
        int changes = 0;
        for (int i = 0; i < windows * c.Window(); i++)
            if (c.Note(ms)) changes++;
        return changes;
    }

    // Lets a status hold for as long as the controller asks, and reports whether any of
    // those frames moved the picture.
    bool Settle(Controller& c)
    {
        bool changed = false;
        for (int i = 0; i < c.HeatHold(); i++) changed = c.Frame() || changed;
        return changed;
    }

    // Every supported limit: the budget is that limit's frame, the windows are that
    // limit's frames, and pressure and recovery work the same at each of them.
    void Rates()
    {
        for (int i = 0; i < int(sizeof kRates / sizeof kRates[0]); i++)
        {
            const int fps = kRates[i];
            Controller c;
            c.ConfigureFor(12, 8, uint32_t(fps));
            const std::string at = " at " + std::to_string(fps) + " fps";

            Check(std::abs(c.Budget() - Period(fps) * Controller::kBudgetShare) < 1e-9,
                  "the budget is the selected frame's share" + at);
            Check(std::abs(c.Period() - Period(fps)) < 1e-12, "and the period is the selected one" + at);
            Check(c.Window() == kWindows[i], "the window is 1.5 s of that rate" + at);
            Check(c.HeatHold() == kHolds[i], "a status holds half a second of that rate" + at);
            Check(c.MinGap() == kGaps[i], "and a change may come once a second" + at);

            // Heat's ceiling does not depend on the rate: the same status takes the same
            // quarter of the room at 30 as at 60.
            c.SetThermal(3);
            Check(Settle(c) && c.Current() == 10, "severe heat takes half the room" + at);
            c.SetThermal(1);
            Settle(c);

            // Sustained pressure walks it down, and calm frames walk it back up.
            Controller p;
            p.ConfigureFor(12, 8, uint32_t(fps));
            Run(p, 1.3 * p.Budget(), 6);
            Check(p.Current() == 8, "a frame over budget walks down to the floor" + at);
            Run(p, 0.4 * p.Budget(), 40);
            Check(p.Current() == 12, "and calm frames bring the player's scale back" + at);

            // A paced frame is the target, not pressure; a frame well over it is.
            Controller q;
            q.ConfigureFor(12, 8, uint32_t(fps));
            for (int n = 0; n < 5 * q.Window(); n++) { q.Note(1.0); q.NoteFull(Period(fps)); }
            Check(!q.PaceLate(), "a frame that meets the target is not late" + at);
            for (int n = 0; n < 2 * q.Window(); n++) q.NoteFull(1.4 * Period(fps));
            Check(q.PaceLate(), "a frame well over it is" + at);
        }

        // The load rule is not a 30 fps rule: 20 ms of pass time is under a 30 fps
        // budget and well over a 60 fps one.
        Controller slow;
        slow.ConfigureFor(12, 8, 30);
        Run(slow, 20.0, 3);
        Check(slow.Current() == 12, "20 ms is under a 30 fps budget");
        Controller fast;
        fast.ConfigureFor(12, 8, 60);
        Run(fast, 20.0, 3);
        Check(fast.Current() < 12, "and over a 60 fps one");
    }

    void Overrun()
    {
        Controller c;
        c.ConfigureFor(12, 8, 60);
        Check(c.Current() == 12, "starts at the player's scale");
        // 16 ms at 12/16 over a 13 ms budget: the root of 13*0.92/16 is 0.86, so 12 -> 10.
        Run(c, 16.0, 1);
        Check(c.Current() < 12, "over budget lowers the scale");
        Check(c.Current() >= 9, "one decision is at most three sixteenths");
        const int after = c.Current();
        // The next windows are ignored (the images are new), the one after is read.
        Run(c, 18.0, Controller::kCooldownWindows);
        Check(c.Current() == after, "a change is followed by a pause");
        Run(c, 30.0, 4);
        Check(c.Current() == 8, "a frame far over the budget walks down to the floor");
        Run(c, 30.0, 4);
        Check(c.Current() == 8, "and stays there: there is nothing below the floor");
    }

    void Recovery()
    {
        Controller c;
        c.ConfigureFor(12, 8, 60);
        Run(c, 17.0, 20);   // over the budget, but not a sudden jump: a step at a time
        Check(c.Current() == 8, "setup: at the floor");
        // 4 ms is far under budget even three steps up (4 * (9/8)^2 = 5).
        Run(c, 4.0, Controller::kUpWindows - 1);
        Check(c.Current() == 8, "it waits for several calm windows before a step up");
        Run(c, 4.0, 1);
        Check(c.Current() == 9, "then goes up one");
        Run(c, 4.0, 60);
        Check(c.Current() == 12, "and no higher than the player's scale");
    }

    // A scene that costs twice a match (the intro, a cutscene) moves the scale within a few
    // frames and, once it is over, moves it back in one decision.
    void Sudden()
    {
        Controller c;
        c.ConfigureFor(12, 8, 60);
        for (int i = 0; i < c.FastFrames() - 1; i++) Check(!c.Note(28.0), "the sudden rule waits for its frames");
        Check(c.Note(28.0), "and moves the scale at the end of them");
        Check(c.Current() == 8, "to the floor when nothing less fits");
        // Back: one calm window, straight to the ceiling.
        Run(c, 4.0, 1);
        Check(c.Current() == 12, "a calm window after a sudden drop returns to the ceiling in one step");

        Controller w;
        w.ConfigureFor(16, 8, 60);
        for (int i = 0; i < w.FastFrames(); i++) w.Note(30.0);
        Check(w.Current() == 10, "the step that fits, not always the floor");
        // Held for a moment so the first frames of the new images are not read as a verdict.
        for (int i = 0; i < w.FastHold() - w.FastFrames(); i++) w.Note(30.0);
        Check(w.Current() == 10, "the sudden rule does not act again at once");

        // Not sudden: 1.4 times the budget is the ordinary rule's to handle, over a window.
        Controller n;
        n.ConfigureFor(12, 8, 60);
        for (int i = 0; i < n.Window() - 1; i++) n.Note(18.0);
        Check(n.Current() == 12, "an overrun short of half again waits for its window");

        // Without the load rule nothing here applies.
        Controller h;
        h.ConfigureFor(12, 8, 60);
        h.SetRules(true, false);
        for (int i = 0; i < 40; i++) h.Note(40.0);
        Check(h.Current() == 12, "the heat rule alone ignores frame times");
    }

    void NoFlapping()
    {
        Controller c;
        c.ConfigureFor(12, 8, 60);
        // 11.5 ms is under the budget, but not by enough that a step up would stay under it.
        const int changes = Run(c, 11.5, 40);
        Check(changes == 0, "a frame near the budget changes nothing");
        Check(c.Current() == 12, "and the scale stays");
    }

    void Heat()
    {
        // Heat alone, so Frame is the only thing that moves the scale.
        Controller c;
        c.ConfigureFor(12, 8, 60);
        c.SetRules(true, false);
        c.SetThermal(1);
        Settle(c);
        Check(c.ThermalCeiling() == 12, "light heat is no limit");
        c.SetThermal(2);
        Settle(c);
        Check(c.ThermalCeiling() == 11, "moderate heat takes a quarter of the room");
        c.SetThermal(3);
        Check(Settle(c) && c.Current() == 10, "severe heat takes half of it, and the picture moves");
        c.SetThermal(4);
        Check(Settle(c) && c.Current() == 8, "critical heat takes all of it");
        c.SetThermal(3);
        // Cooling is the slow way back: a step every couple of seconds, never at once.
        int frames = 0;
        while (c.Current() < 10 && frames < 10000) { c.Frame(); frames++; }
        Check(c.Current() == 10, "and it comes back a step at a time as the phone cools");
        Check(frames >= 2 * c.Window(), "not before a couple of seconds at each step");

        // The heat's ceiling is not a target: a GPU over budget goes lower still.
        Controller l;
        l.ConfigureFor(12, 8, 60);
        l.SetThermal(3);
        Settle(l);
        Run(l, 30.0, 10);
        Check(l.Current() == 8, "a GPU with no room goes below the heat's ceiling");

        // A scale that has no room above the floor has nothing to take.
        Controller f;
        f.ConfigureFor(8, 8, 60);
        f.SetThermal(4);
        Check(f.ThermalCeiling() == 8, "a ceiling at the floor stays");
        // A full 1280x720 scale: eight sixteenths of room.
        Controller w;
        w.ConfigureFor(16, 8, 60);
        w.SetThermal(2);
        Settle(w);
        Check(w.ThermalCeiling() == 14, "a quarter of eight");
        w.SetThermal(3);
        Settle(w);
        Check(w.ThermalCeiling() == 12, "half of eight");
    }

    // A status has to hold before it is acted on: one read at a higher level, or a level
    // the phone leaves again a few frames later, must not rebuild the scene.
    void HeatHolds()
    {
        Controller c;
        c.ConfigureFor(12, 8, 60);
        c.SetRules(true, false);
        c.SetThermal(4);
        int moved = 0;
        for (int i = 0; i < c.HeatHold() - 1; i++) moved += c.Frame() ? 1 : 0;
        Check(moved == 0, "a status that has not held moves nothing");
        Check(c.PendingThermalStatus() == 4 && c.ThermalStatus() == 0, "it is reported, not taken");
        Check(c.Frame() && c.Current() == 8, "the frame it has held, it moves the picture");
        Check(c.ThermalStatus() == 4, "and it is the status the picture is drawn for");

        // Flipping between levels short of the hold restarts the wait every time.
        int changes = 0;
        for (int round = 0; round < 20; round++)
        {
            c.SetThermal(0);
            for (int i = 0; i < c.HeatHold() - 1; i++) changes += c.Frame() ? 1 : 0;
            c.SetThermal(4);
            for (int i = 0; i < c.HeatHold() - 1; i++) changes += c.Frame() ? 1 : 0;
        }
        Check(changes == 0, "a level that keeps flipping never moves the picture");
        Check(c.Current() == 8 && c.ThermalStatus() == 4, "and the picture stays where it was");

        // The same hold at every rate: half a second of that rate's frames.
        for (int i = 0; i < int(sizeof kRates / sizeof kRates[0]); i++)
        {
            Controller r;
            r.ConfigureFor(12, 8, uint32_t(kRates[i]));
            r.SetRules(true, false);
            r.SetThermal(4);
            for (int n = 0; n < r.HeatHold() - 1; n++) r.Frame();
            Check(r.Current() == 12, "a status short of its hold moves nothing at " + std::to_string(kRates[i]) + " fps");
            Check(r.Frame() && r.Current() == 8, "and moves it once it holds at " + std::to_string(kRates[i]) + " fps");
        }
    }

    // The hold counts presented frames, not frames that redrew the world: a status that
    // changes while a menu or a cutscene is on screen is obeyed by the time the match
    // resumes. Where the rebuild goes is the renderer's decision (a world frame); the
    // controller needs nothing but Frame().
    void HeatOnAnyFrame()
    {
        Controller c;
        c.ConfigureFor(12, 8, 60);
        c.SetRules(true, false);
        c.SetThermal(4);
        int frames = 0;
        while (c.Current() == 12 && frames < 1000) { c.Frame(); frames++; }
        Check(c.Current() == 8, "a status moves the scale with no world frame fed");
        Check(frames == c.HeatHold(), "after its hold of presented frames, and no later");
        c.SetThermal(0);
        frames = 0;
        while (c.Current() < 12 && frames < 10000) { c.Frame(); frames++; }
        Check(c.Current() == 12, "and it comes back with no world frame fed either");
    }

    void Rules()
    {
        // Heat alone: the GPU time says nothing, the status moves the picture and brings it back.
        Controller h;
        h.ConfigureFor(12, 8, 60);
        h.SetRules(true, false);
        Run(h, 50.0, 5);
        Check(h.Current() == 12, "without the load rule a GPU over budget changes nothing");
        h.SetThermal(3);
        Check(Settle(h) && h.Current() == 10, "heat alone still lowers the picture once it holds");
        h.SetThermal(0);
        int frames = 0;
        while (h.Current() < 12 && frames < 10000) { h.Frame(); frames++; }
        Check(h.Current() == 12, "and brings it back, a step at a time, when the phone has cooled");
        Check(frames >= 2 * h.Window(), "not faster than a step every couple of seconds");

        // Load alone: the status is ignored, and there is no heat overhead.
        Controller l;
        l.ConfigureFor(12, 8, 60);
        l.SetRules(false, true);
        l.SetThermal(4);
        Check(l.ThermalCeiling() == 12, "without the heat rule the status is no limit");
        Check(!l.Frame() && l.Current() == 12, "and does not move the picture");
        Run(l, 30.0, 8);
        Check(l.Current() == 8, "the load rule still lowers it");

        // Neither: nothing moves, whatever the phone reports.
        Controller n;
        n.ConfigureFor(12, 8, 60);
        n.SetRules(false, false);
        n.SetThermal(6);
        Run(n, 50.0, 5);
        Check(!n.Frame() && n.Current() == 12, "with both off the scale stays");
        for (int i = 0; i < 10 * n.Window(); i++) n.Frame();
        Check(n.Current() == 12, "and stays for as long as the match runs");
    }

    // A frame the GPU is not the limit of: the passes are cheap and the frame is late.
    // Nothing is lowered -- a smaller picture would not give the frame back -- and a step
    // up waits until the frame meets the target.
    void CpuBound()
    {
        Controller c;
        c.ConfigureFor(12, 8, 60);
        Run(c, 30.0, 6);
        Check(c.Current() == 8, "setup: the pass time took it to the floor");
        for (int i = 0; i < 40 * c.Window(); i++) { c.Note(5.0); c.NoteFull(30.0); }
        Check(c.PaceLate(), "a 30 ms frame at 60 fps is late");
        Check(c.Current() == 8, "and a late frame the passes do not explain keeps the picture small");
        // The frame reaches its target: quality comes back, a step at a time.
        for (int i = 0; i < 40 * c.Window(); i++) { c.Note(5.0); c.NoteFull(16.0); }
        Check(!c.PaceLate(), "a frame at the target is not late");
        Check(c.Current() == 12, "and the player's scale comes back");

        // Total frame time alone never lowers the scale, however slow the run is.
        Controller n;
        n.ConfigureFor(12, 8, 60);
        for (int i = 0; i < 20 * n.Window(); i++) { n.Note(9.0); n.NoteFull(60.0); }
        Check(n.PaceLate() && n.Current() == 12, "total frame time alone never lowers the scale");

        // A gap -- a load, a pause -- is not a slow frame: it restarts the pace window
        // rather than making the next one look CPU-bound.
        Controller g;
        g.ConfigureFor(12, 8, 60);
        for (int i = 0; i < 2 * g.Window(); i++) { g.Note(9.0); g.NoteFull(16.0); }
        Check(!g.PaceLate(), "setup: the frames meet the target");
        g.NoteFull(2000.0);
        for (int i = 0; i < 2 * g.Window(); i++) { g.Note(9.0); g.NoteFull(16.0); }
        Check(!g.PaceLate(), "a two-second load gap is not a late run");

        // With the heat rule alone the same hold applies: a warm phone whose frames are
        // late is not given more pixels for nothing.
        Controller h;
        h.ConfigureFor(12, 8, 60);
        h.SetRules(true, false);
        h.SetThermal(3);
        Settle(h);
        Check(h.Current() == 10, "setup: severe heat at 10");
        for (int i = 0; i < 40 * h.Window(); i++) { h.Frame(); h.NoteFull(40.0); }
        Check(h.Current() == 10, "a heat-only restore waits while the frames are late");
    }

    // Thermal and load together: one controller, so the heat gives a ceiling and the load
    // rule moves the picture under it; cooling gives the room back, not the pixels.
    void HeatAndLoad()
    {
        Controller c;
        c.ConfigureFor(12, 8, 60);
        c.SetRules(true, true);
        c.SetThermal(4);
        for (int i = 0; i < c.HeatHold(); i++) c.Frame();
        Check(c.ThermalStatus() == 4 && c.Current() == 8, "critical heat takes the picture to the floor");
        c.SetThermal(0);
        for (int i = 0; i < c.HeatHold(); i++) c.Frame();
        Check(c.ThermalCeiling() == 12, "the ceiling returns when it cools");
        Check(c.Current() == 8, "and the picture does not jump back with it");
        Run(c, 4.0, Controller::kCooldownWindows + Controller::kUpWindows);
        Check(c.Current() == 9, "it comes back a calm window at a time");
        Run(c, 4.0, 60);
        Check(c.Current() == 12, "up to the player's scale, and no higher");

        // A GPU with no room goes below the heat's ceiling, and comes back to it, not past.
        Controller s;
        s.ConfigureFor(12, 8, 60);
        s.SetThermal(3);
        for (int i = 0; i < s.HeatHold(); i++) s.Frame();
        Check(s.Current() == 10, "setup: severe heat at 10");
        Run(s, 40.0, 10);
        Check(s.Current() == 8, "a GPU with no room goes below the heat's ceiling");
        Run(s, 4.0, 80);
        Check(s.Current() == 10 && s.ThermalStatus() == 3, "and stops at the ceiling, not at the player's scale");

        // While the phone is warm the way back is slower: the same calm frames take twice
        // as long to give a step back, so the heat is not put back as fast as it was lost.
        Controller w;
        w.ConfigureFor(12, 8, 60);
        w.SetThermal(3);
        for (int i = 0; i < w.HeatHold(); i++) w.Frame();
        Run(w, 40.0, 10);
        Check(w.Current() == 8, "setup: at the floor, still SEVERE");
        int changes = 0;
        for (int i = 0; i < w.UpWindows() * w.Window(); i++) changes += w.Note(3.0) ? 1 : 0;
        Check(changes == 0, "a warm phone does not take its quality back at the cool rate");
        int windows = 0;
        while (w.Current() == 8 && windows < 2 * w.CalmWindows())
        {
            for (int i = 0; i < w.Window(); i++) changes += w.Note(3.0) ? 1 : 0;
            windows++;
        }
        Check(changes > 0 && w.Current() > 8, "but it does come back");
        Check(windows >= w.UpWindows(), "after more calm windows than a cool phone waits");
        Check(w.Current() <= 10, "a step at a time, and no higher than the heat allows");
    }

    // Nothing changes before the minimum interval: a change is a rebuild of every
    // full-frame image, so the controller may not move twice a second.
    void MinGap()
    {
        Controller c;
        c.ConfigureFor(16, 8, 60);
        for (int i = 0; i < c.FastFrames() - 1; i++) Check(!c.Note(30.0), "the sudden rule waits for its run");
        Check(c.Note(30.0), "and moves at the end of it");
        const int afterFirst = c.Current();
        Check(afterFirst > 8 && afterFirst < 16, "to the step that fits");
        Check(c.MinGap() == Controller::kMinGap, "the interval is a second at 60 fps");

        int changes = 0, notes = 0;
        for (; notes < c.MinGap() - 1; notes++) changes += c.Note(30.0) ? 1 : 0;
        Check(changes == 0 && c.Current() == afterFirst, "no second change inside the interval");
        int later = 0;
        while (!later && notes < 8 * c.MinGap()) { later += c.Note(30.0) ? 1 : 0; notes++; }
        Check(later == 1, "and one once it has passed");
    }

    // A menu, a loading screen or a pause: no world frame is fed, so nothing moves
    // however many frames go by. Isolated slow frames are averaged away too.
    void MenusAndLoading()
    {
        Controller c;
        c.ConfigureFor(12, 8, 60);
        int changes = 0;
        for (int i = 0; i < 20 * c.Window(); i++) changes += c.Frame() ? 1 : 0;
        Check(changes == 0 && c.Current() == 12, "a menu frame moves nothing");

        // One slow frame in a window of good ones: (89 * 8 + 200) / 90 is 10.1 ms, under 13.
        for (int i = 0; i < c.Window() - 1; i++) changes += c.Note(8.0) ? 1 : 0;
        changes += c.Note(200.0) ? 1 : 0;
        Check(changes == 0 && c.Current() == 12, "a single slow frame is averaged away");
        // And it does not start the sudden rule's run: a good frame breaks it.
        changes += c.Note(8.0) ? 1 : 0;
        for (int i = 0; i < c.FastFrames() - 1; i++) changes += c.Note(30.0) ? 1 : 0;
        Check(changes == 0, "a burst shorter than the sudden rule's run moves nothing");
        Check(c.Note(30.0), "a run of its length does");
    }

    void Bounds()
    {
        Controller c;
        c.Configure(20, 2, 13.0);
        Check(c.Ceiling() == 16, "the ceiling is at most 1280x720");
        Check(c.Floor() == 4, "the floor is at least 4 sixteenths");
        c.Configure(10, 12, 13.0);
        Check(c.Ceiling() == 12 && c.Floor() == 12, "a ceiling under the floor is the floor");
        Run(c, 50.0, 4);
        Check(c.Current() == 12, "a scale pinned by its bounds does not move");
        c.Configure(16, 8, 0.0);
        Check(c.Budget() >= 1.0, "a nonsense budget is kept sane");
        // No limit (0) is the panel's 60: the controller is never configured for 0 fps.
        Controller u;
        u.ConfigureFor(12, 8, 0);
        Check(std::abs(u.Budget() - Period(60) * Controller::kBudgetShare) < 1e-9, "an unlimited run is budgeted at 60");
        Check(u.Window() == Controller::kWindow, "with 60's window");
    }

    // Which surfaces a change rebuilds, and when the whole thing is off: the scene scale
    // is only a full-frame surface drawn smaller at 1x internal resolution, so 2x and 3x
    // leave the player's picture alone.
    void Rescale()
    {
        using vk::dynscale::NeedsRescale;
        using vk::dynscale::kFullFrameWidth;
        Check(NeedsRescale(1280, 0.75f, 0.5f), "the full frame is rebuilt at a new scale");
        Check(NeedsRescale(kFullFrameWidth, 1.0f, 0.5f), "from the console's 1280-wide frame down");
        Check(!NeedsRescale(1280, 0.5f, 0.5f), "a surface already at the new scale is not");
        Check(!NeedsRescale(1024, 0.75f, 0.5f), "a shadow map or an effect buffer keeps its size");
        Check(NeedsRescale(2048, 0.9f, 0.9f) == false, "and nothing is rebuilt when nothing moved");
        Check(vk::dynscale::Applies(1), "the scene scale applies at 1x internal resolution");
        Check(!vk::dynscale::Applies(2) && !vk::dynscale::Applies(3),
              "and not at 2x or 3x, where the player's multiplier is the only one");
    }
}

int main()
{
    Rates();
    Overrun();
    Recovery();
    Sudden();
    NoFlapping();
    Heat();
    HeatHolds();
    HeatOnAnyFrame();
    Rules();
    CpuBound();
    HeatAndLoad();
    MinGap();
    MenusAndLoading();
    Bounds();
    Rescale();
    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
