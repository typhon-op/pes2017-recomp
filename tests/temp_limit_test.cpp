// The battery temperature limit: timing, steps, hysteresis, floors, and what it does
// to the scene scale together with the dynamic scale controller.
#include "gpu/vulkan/temp_limit.h"
#include "gpu/vulkan/dynamic_scale.h"
#include <cstdio>

static int checks = 0, failures = 0;
#define CHECK(x) do { checks++; if (!(x)) { failures++; std::printf("FAIL line %d: %s\n", __LINE__, #x); } } while (0)

static int64_t now = 1;
// `count` one-second windows at one reading; returns how many times the step moved.
static int Run(vk::templimit::Governor& g, int count, float battery)
{
    int moved = 0;
    for (int i = 0; i < count; i++) moved += g.Frame(now += g.kWindowNanos, battery);
    return moved;
}

int main()
{
    vk::templimit::Governor g;
    g.Configure(0, 12);
    CHECK(!g.On() && Run(g, 200, 60) == 0 && g.Cap() == 12);

    g.Configure(40, 12);
    CHECK(!g.Frame(now, 45));                      // starts the clock
    CHECK(Run(g, 44, 45) == 0);
    CHECK(Run(g, 1, 45) == 1 && g.Steps() == 1 && g.Cap() == 10);
    CHECK(Run(g, 45, 40) == 1 && g.Cap() == 8);    // at the limit counts as over
    CHECK(Run(g, 45, 45) == 1 && g.Steps() == 3 && g.Cap() == 8);
    CHECK(Run(g, 90, 45) == 0 && g.Steps() == 3);
    CHECK(Run(g, 90, 39) == 0);                    // inside the hysteresis
    CHECK(Run(g, 45, 38.5f) == 1 && g.Steps() == 2);
    CHECK(Run(g, 90, 30) == 2 && g.Cap() == 12);

    g.Configure(38, 16);
    g.Frame(now, 50);
    Run(g, 135, 50);
    CHECK(g.Cap() == 10);
    g.Configure(38, 8);
    g.Frame(now, 50);
    Run(g, 135, 50);
    CHECK(g.Cap() == 6);

    // No reading yet: nothing moves, and the first reading is acted on at once.
    g.Configure(40, 12);
    g.Frame(now, 0);
    CHECK(Run(g, 100, 0) == 0);
    CHECK(Run(g, 1, 45) == 1);

    vk::dynscale::Controller c;
    c.Configure(12, 8, 13.0);
    c.SetRules(false, false);
    CHECK(!c.Frame() && c.Current() == 12);
    c.SetLimit(10);
    CHECK(c.Frame() && c.Current() == 10);
    c.SetLimit(12);
    CHECK(c.Frame() && c.Current() == 12);         // no rule to climb back: at once
    c.SetRules(false, true);
    c.SetLimit(10);
    c.Frame();
    for (int i = 0; i < 2000; i++) c.Note(1.0);
    CHECK(c.Current() == 10);                      // the load rule stays under the limit
    c.SetLimit(12);
    for (int i = 0; i < 2000; i++) c.Note(1.0);
    CHECK(c.Current() == 12);

    std::printf("%d checks, %d failures\n", checks, failures);
    return failures != 0;
}
