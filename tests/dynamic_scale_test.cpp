// The policy that moves the scene's render scale while a match runs
// (runtime/gpu/vulkan/dynamic_scale.h). It is pure arithmetic over frame times
// and a thermal status, so every rule is checked here without a phone: a frame
// over budget lowers the scale and one with room to spare raises it, but only
// slowly; heat caps it before the GPU is throttled; a change is followed by a
// pause so the new images' first frames are not read as a verdict; and the scale
// never leaves the player's ceiling or the floor.
#include "gpu/vulkan/dynamic_scale.h"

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

    // `windows` windows of `ms` a frame; returns how many changes they made.
    int Run(Controller& c, double ms, int windows)
    {
        int changes = 0;
        for (int i = 0; i < windows * Controller::kWindow; i++)
            if (c.Note(ms)) changes++;
        return changes;
    }

    void Overrun()
    {
        Controller c;
        c.Configure(12, 8, 13.0);
        Check(c.Current() == 12, "starts at the player's scale");
        // 16 ms at 12/16 over a 13 ms budget: the root of 13*0.92/16 is 0.86, so 12 -> 10.
        Run(c, 16.0, 1);
        Check(c.Current() < 12, "over budget lowers the scale");
        Check(c.Current() >= 9, "one decision is at most three sixteenths");
        const int after = c.Current();
        // The next window is ignored (the images are new), the one after is read.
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
        c.Configure(12, 8, 13.0);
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
        c.Configure(12, 8, 13.0);
        for (int i = 0; i < Controller::kFastFrames - 1; i++) Check(!c.Note(28.0), "the sudden rule waits for its frames");
        Check(c.Note(28.0), "and moves the scale at the end of them");
        Check(c.Current() == 8, "to the floor when nothing less fits");
        // Back: one calm window, straight to the ceiling.
        Run(c, 4.0, 1);
        Check(c.Current() == 12, "a calm window after a sudden drop returns to the ceiling in one step");

        Controller w;
        w.Configure(16, 8, 13.0);
        for (int i = 0; i < Controller::kFastFrames; i++) w.Note(30.0);
        Check(w.Current() == 10, "the step that fits, not always the floor");
        // Held for a moment so the first frames of the new images are not read as a verdict.
        for (int i = 0; i < Controller::kFastHold - Controller::kFastFrames; i++) w.Note(30.0);
        Check(w.Current() == 10, "the sudden rule does not act again at once");

        // Not sudden: 1.4 times the budget is the ordinary rule's to handle, over a window.
        Controller n;
        n.Configure(12, 8, 13.0);
        for (int i = 0; i < Controller::kWindow - 1; i++) n.Note(18.0);
        Check(n.Current() == 12, "an overrun short of half again waits for its window");

        // Without the load rule nothing here applies.
        Controller h;
        h.Configure(12, 8, 13.0);
        h.SetRules(true, false);
        for (int i = 0; i < 40; i++) h.Note(40.0);
        Check(h.Current() == 12, "the heat rule alone ignores frame times");
    }

    void NoFlapping()
    {
        Controller c;
        c.Configure(12, 8, 13.0);
        // 11.5 ms is under the budget, but not by enough that a step up would stay under it.
        const int changes = Run(c, 11.5, 40);
        Check(changes == 0, "a frame near the budget changes nothing");
        Check(c.Current() == 12, "and the scale stays");
    }

    void Heat()
    {
        Controller c;
        c.Configure(12, 8, 13.0);
        c.SetThermal(1);
        Check(c.ThermalCeiling() == 12, "light heat is no limit");
        c.SetThermal(2);
        Check(c.ThermalCeiling() == 11, "moderate heat takes a quarter of the room");
        c.SetThermal(3);
        Check(c.ThermalCeiling() == 10, "severe heat takes half of it");
        c.SetThermal(4);
        Check(c.ThermalCeiling() == 8, "critical heat takes all of it");
        c.SetThermal(3);
        // Heat acts on the next frame, not after a window.
        Check(c.Note(5.0), "a status above the scale moves it at once, with time to spare");
        Check(c.Current() == 10, "to the heat's ceiling");
        // The heat's ceiling is not a target: a GPU over budget goes lower still.
        Run(c, 30.0, 10);
        Check(c.Current() == 8, "a GPU with no room goes below the ceiling");
        c.SetThermal(0);
        Run(c, 4.0, 20);
        Check(c.Current() == 12, "and it comes back when the phone has cooled and the GPU has room");

        // A scale that has no room above the floor has nothing to take.
        Controller f;
        f.Configure(8, 8, 13.0);
        f.SetThermal(4);
        Check(f.ThermalCeiling() == 8, "a ceiling at the floor stays");
        // A full 1280x720 scale: eight sixteenths of room.
        Controller w;
        w.Configure(16, 8, 13.0);
        w.SetThermal(2);
        Check(w.ThermalCeiling() == 14, "a quarter of eight");
        w.SetThermal(3);
        Check(w.ThermalCeiling() == 12, "half of eight");
    }

    // Cooler mode (PES17_COOLER_BIAS): the same heat table read one thermal status
    // earlier. It has to lower the picture where the bias-less rule does nothing
    // (LIGHT) and take all of the room where that rule takes half (SEVERE), while a
    // cool phone keeps its scale and the bias stays inert with the heat rule off.
    void Cooler()
    {
        Controller plain;
        plain.Configure(16, 8, 13.0);
        plain.SetThermal(1);
        Check(plain.ThermalCeiling() == 16, "setup: LIGHT is no limit without the bias");
        plain.SetThermal(2);
        Check(plain.ThermalCeiling() == 14, "setup: MODERATE takes a quarter");

        Controller c;
        c.Configure(16, 8, 13.0);
        c.SetCooler(true);
        Check(c.Cooler(), "the bias reads back");
        c.SetThermal(0);
        Check(c.ThermalCeiling() == 16, "a cool phone keeps the picture");
        c.SetThermal(1);
        Check(c.ThermalCeiling() == 14, "cooler: LIGHT already takes a quarter of the room");
        c.SetThermal(2);
        Check(c.ThermalCeiling() == 12, "cooler: MODERATE takes half");
        c.SetThermal(3);
        Check(c.ThermalCeiling() == 8, "cooler: SEVERE takes all of it, to the floor");
        c.SetThermal(6);
        Check(c.ThermalCeiling() == 8, "and a phone past the table stays at the floor");

        // It moves the picture on the frame the status arrives, like the rule it biases.
        Controller d;
        d.Configure(12, 8, 13.0);
        d.SetCooler(true);
        d.SetThermal(1);
        Check(d.Note(5.0) && d.Current() == 11, "the biased ceiling moves the scale at once");

        // With the heat rule off there is no ceiling to bias.
        Controller e;
        e.Configure(12, 8, 13.0);
        e.SetCooler(true);
        e.SetRules(false, false);
        e.SetThermal(4);
        Check(e.ThermalCeiling() == 12, "cooler is a property of the heat rule");
        Check(!e.Note(5.0) && e.Current() == 12, "and moves nothing while that rule is off");
    }

    void Rules()
    {
        // Heat alone: the GPU time says nothing, the status moves the picture and brings it back.
        Controller h;
        h.Configure(12, 8, 13.0);
        h.SetRules(true, false);
        Run(h, 50.0, 5);
        Check(h.Current() == 12, "without the load rule a GPU over budget changes nothing");
        h.SetThermal(3);
        Check(h.Frame() && h.Current() == 10, "heat alone still lowers the picture at once");
        h.SetThermal(0);
        int frames = 0;
        while (h.Current() < 12 && frames < 5000) { h.Frame(); frames++; }
        Check(h.Current() == 12, "and brings it back, a step at a time, when the phone has cooled");
        Check(frames >= 2 * Controller::kWindow, "not faster than a step every couple of seconds");

        // Load alone: the status is ignored.
        Controller l;
        l.Configure(12, 8, 13.0);
        l.SetRules(false, true);
        l.SetThermal(4);
        Check(l.ThermalCeiling() == 12, "without the heat rule the status is no limit");
        Check(!l.Frame() && l.Current() == 12, "and does not move the picture");
        Run(l, 30.0, 8);
        Check(l.Current() == 8, "the load rule still lowers it");

        // Neither: nothing moves.
        Controller n;
        n.Configure(12, 8, 13.0);
        n.SetRules(false, false);
        n.SetThermal(6);
        Run(n, 50.0, 5);
        Check(!n.Frame() && n.Current() == 12, "with both off the scale stays");
    }

    // The rules against the internal multiplier (PES17_SCALE). The renderer
    // configures this controller from the *scene* scale and the frame rate --
    // `g.dynScale.Configure(sceneScale * 16, 8, 0.78 * one frame)` in
    // renderer.cpp -- and nothing in the policy reads the internal scale, so a
    // picture above 1x is lowered by heat exactly as it is at 1x. That holds only
    // while the call site is not gated on the multiplier, which is why this walks
    // every scale the settings offer rather than one.
    //
    // The loop is the one the renderer closes: a frame's pass time grows with the
    // pixels the scene covers -- the internal scale times the sixteenths the
    // controller chose -- so a correct controller settles where the passes fit the
    // budget, never below the floor, and then holds still.
    void EveryInternalScale()
    {
        // GraphicsOptions.INTERNAL_SCALE (50..300) as multipliers.
        const double internals[] = { 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 3.0 };
        // GraphicsOptions.SCENE_PERCENT (50, 60, 75, 100), rounded to sixteenths
        // as renderer.cpp rounds it.
        const int ceilings[] = { 8, 10, 12, 16 };
        const double budget = 13.0;    // a 60 Hz frame less what is not GPU pass time
        for (double internal : internals)
        {
            for (int ceiling : ceilings)
            {
                char where[80];
                std::snprintf(where, sizeof where, "at %.2fx, scene %d/16", internal, ceiling);
                // 16 ms a frame at 1x is a phone that cannot hold 60 at full size;
                // the same picture at 1.75x costs three times as much.
                const double base = 16.0 * internal * internal;
                auto cost = [&](int sixteenths)
                {
                    const double r = double(sixteenths) / double(ceiling);
                    return base * r * r;
                };
                Controller c;
                c.Configure(ceiling, 8, budget);
                for (int frame = 0; frame < 1200; frame++) c.Note(cost(c.Current()));
                int settled = 0;
                for (int frame = 0; frame < 300; frame++)
                    if (c.Note(cost(c.Current()))) settled++;
                Check(settled == 0, std::string(where) + ": the scale stops moving once it fits");
                Check(c.Current() >= c.Floor(), std::string(where) + ": never below the floor");
                Check(c.Current() <= c.Ceiling(), std::string(where) + ": never above the player's scale");
                if (ceiling == c.Floor())
                {
                    // A scene already at the floor has nothing to give, however hot.
                    Check(c.Current() == 8, std::string(where) + ": a scene at the floor stays there");
                }
                else if (cost(ceiling) > budget)
                {
                    Check(c.Current() < ceiling, std::string(where) + ": an over-budget scene is lowered");
                    // Either it fits the budget, or the floor is still over it and there
                    // is nothing left to give -- which is the floor, not a guess.
                    Check(cost(c.Current()) <= budget * 1.02 || c.Current() == c.Floor(),
                          std::string(where) + ": settles where the passes fit, or at the floor");
                }
                else
                {
                    Check(c.Current() == ceiling, std::string(where) + ": a scene inside the budget stays");
                }
            }
        }
    }

    // Heat above 1x. What the renderer passes there is ceiling 16, floor 8 (the
    // app sends the scene at 1.0 until the player moves it), so the phone's status
    // alone has to lower a 1.75x or 2x picture and give it back when it cools. This
    // is the case the removed `if (g.scale <= 1.0f)` gate took away.
    void HeatAboveOne()
    {
        Controller c;
        c.Configure(16, 8, 13.0);
        c.SetRules(true, false);          // the status alone: no frame time involved
        Check(c.Current() == 16, "above 1x it starts at the scene size the app sent");
        c.SetThermal(3);                  // THERMAL_STATUS_SEVERE: half of the room
        Check(c.Frame(), "at 2x SEVERE heat still moves the picture");
        Check(c.Current() == 12, "to half of the room between 16 and the floor");
        c.SetThermal(4);                  // CRITICAL: all of it
        Check(c.Frame() && c.Current() == 8, "and CRITICAL takes it to the floor, above 1x too");
        c.SetThermal(0);
        int frames = 0;
        while (c.Current() < 16 && frames < 5000) { c.Frame(); frames++; }
        Check(c.Current() == 16, "a cooled phone gets the scene size back above 1x");
        Check(frames >= 2 * Controller::kWindow, "not faster than a step every couple of seconds");
    }

    // The temperature target (PES17_TEMP_LIMIT, dynamic_scale.h SetTemperatureLimitC /
    // SetDeviceTemperature): a measured SoC reading caps the same quarter table the thermal
    // status does. The limit is a ceiling and never the player's internal resolution, a step
    // needs two samples, the way back up needs 2 C of hysteresis, and an unusable reading is
    // "no sensor" rather than "0 C".
    void Temperature()
    {
        // No limit: the reading changes nothing at all, which is the proof that the feature
        // costs nothing when it is off.
        Controller none;
        none.Configure(16, 8, 13.0);
        none.SetDeviceTemperature(460);
        Check(!none.TemperatureValid(), "no limit: a reading is not used");
        Check(none.TemperatureCeiling() == 16, "no limit: no ceiling");
        Check(none.Cap() == 16, "no limit: the cap is the player's scale");

        // Two samples above the limit, and one per degree after that.
        Controller c;
        c.Configure(16, 8, 13.0);
        c.SetRules(false, false);      // the temperature target alone
        c.SetTemperatureLimitC(42);
        Check(c.TemperatureLimitC() == 42, "the limit reads back");
        c.SetDeviceTemperature(440);
        Check(c.TemperatureCeiling() == 16, "the first sample moves nothing");
        c.SetDeviceTemperature(440);
        Check(c.TemperatureValid(), "the second sample is accepted");
        Check(c.TemperatureCeiling() == 12, "44 C at a 42 C limit takes half the room");
        c.SetDeviceTemperature(450); c.SetDeviceTemperature(450);
        Check(c.TemperatureCeiling() == 10, "45 C takes three quarters of the room");
        c.SetDeviceTemperature(460); c.SetDeviceTemperature(460);
        Check(c.TemperatureCeiling() == 8, "46 C takes all of it, to the floor");

        // Hysteresis: 1 C below the limit is not recovery; 2 C below is.
        c.SetDeviceTemperature(410); c.SetDeviceTemperature(410);
        Check(c.TemperatureCeiling() == 8, "41 C does not recover a step 46 C gave up");
        c.SetDeviceTemperature(400); c.SetDeviceTemperature(400);
        Check(c.TemperatureCeiling() == 10, "40 C is 2 C below and recovers one band");

        // A target with both switches off still moves the picture, and gives it back.
        Controller d;
        d.Configure(16, 8, 13.0);
        d.SetRules(false, false);
        d.SetTemperatureLimitC(40);
        d.SetDeviceTemperature(420); d.SetDeviceTemperature(420);
        Check(d.Active(), "a limit makes the controller active on its own");
        Check(d.Frame() && d.Current() == 12, "and moves the scale at the next frame");
        for (int round = 0; round < 4; round++)
        {
            d.SetDeviceTemperature(380); d.SetDeviceTemperature(380);
            for (int i = 0; i < 4 * Controller::kWindow && d.Current() < 16; i++) d.Frame();
        }
        Check(d.Current() == 16, "a cooled phone gets the whole picture back");

        // Alternating samples either side of the boundary: the dwell needs two in a row.
        Controller e;
        e.Configure(16, 8, 13.0);
        e.SetTemperatureLimitC(40);
        for (int i = 0; i < 20; i++) e.SetDeviceTemperature(i % 2 ? 470 : 350);
        Check(e.TemperatureCeiling() == 16, "a reading that alternates moves nothing");

        // Unusable readings: absent, absurd, negative. None of them may read as cool.
        Controller f;
        f.Configure(16, 8, 13.0);
        f.SetTemperatureLimitC(42);
        f.SetDeviceTemperature(460); f.SetDeviceTemperature(460);
        Check(f.TemperatureCeiling() == 8, "setup: hot");
        for (int bad : { 0, -10, 50, 199, 1101, 2000 })
        {
            f.SetDeviceTemperature(bad); f.SetDeviceTemperature(bad);
            Check(!f.TemperatureValid(), "an unusable reading is no sensor");
            Check(f.TemperatureCeiling() == 16, "and it caps nothing");
        }

        // The load rule cannot climb above the temperature cap.
        Controller g;
        g.Configure(16, 8, 13.0);
        g.SetTemperatureLimitC(42);
        g.SetDeviceTemperature(460); g.SetDeviceTemperature(460);
        Check(g.TemperatureCeiling() == 8, "setup: the temperature holds the floor");
        for (int i = 0; i < 20 * Controller::kWindow; i++) g.Note(1.0);
        Check(g.Current() == 8, "a cheap frame does not raise the picture past the temperature");

        // The status and the temperature compose by the smaller cap, not by one winning.
        Controller h;
        h.Configure(16, 8, 13.0);
        h.SetThermal(2);                // MODERATE: 14
        h.SetTemperatureLimitC(42);
        h.SetDeviceTemperature(460); h.SetDeviceTemperature(460);
        Check(h.ThermalCeiling() == 14 && h.TemperatureCeiling() == 8, "setup: two ceilings");
        Check(h.Cap() == 8, "the smaller cap is the one that acts");

        // The player's scale stays the ceiling: the temperature never raises it.
        Controller k;
        k.Configure(12, 8, 13.0);
        k.SetTemperatureLimitC(38);
        k.SetDeviceTemperature(250); k.SetDeviceTemperature(250);
        Check(k.TemperatureCeiling() == 12, "a cool phone keeps the player's scale");
        Check(k.Ceiling() == 12, "and the ceiling is still the player's");
    }

    // E10: one cap, three inputs, and the log can name the one that set it.
    // Every combination of the heat rule, the cooler bias and the temperature
    // limit stays between the floor and the player's scale, and the named
    // ceiling agrees with the cap it produced.
    void Ceilings()
    {
        for (int player : { 8, 12, 16 })
        for (int status = 0; status <= 6; status++)
        for (bool heat : { false, true })
        for (bool cooler : { false, true })
        for (int limit : { 0, 38, 40, 42 })
        for (int reading : { 0, 300, 380, 410, 450, 700 })
        {
            Controller c;
            c.Configure(player, 8, 13.0);
            c.SetRules(heat, false);
            c.SetCooler(cooler);
            c.SetThermal(status);
            c.SetTemperatureLimitC(limit);
            c.SetDeviceTemperature(reading);
            c.SetDeviceTemperature(reading);
            const int cap = c.Cap();
            if (cap > player || cap < c.Floor())
            {
                std::printf("FAIL: cap %d outside [%d, %d] (player %d, heat %d, cooler %d, status %d, limit %d, reading %d)\n",
                            cap, c.Floor(), player, heat, cooler, status, limit, reading);
                ++g_failures;
            }
            ++g_checks;
            const auto source = c.CapCeiling();
            const bool named = (source == Controller::CapSource::kPlayer && cap == player) ||
                               (source == Controller::CapSource::kHeat && cap == c.ThermalCeiling() &&
                                c.ThermalCeiling() < player) ||
                               (source == Controller::CapSource::kTemperature &&
                                cap == c.TemperatureCeiling() && c.TemperatureCeiling() < player);
            if (!named)
            {
                std::printf("FAIL: the named ceiling does not explain the cap\n");
                ++g_failures;
            }
            ++g_checks;
            // The names are the log's vocabulary.
            Check(std::string(Controller::CapName(source)) == "player" ||
                      std::string(Controller::CapName(source)) == "heat" ||
                      std::string(Controller::CapName(source)) == "temperature",
                  "a ceiling name is one of the three the log uses");
        }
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
    }
}

int main()
{
    Overrun();
    Recovery();
    Sudden();
    NoFlapping();
    Heat();
    Cooler();
    Rules();
    EveryInternalScale();
    HeatAboveOne();
    Temperature();
    Ceilings();
    Bounds();
    std::printf("%d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
