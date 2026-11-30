// The gameplay-state signals (runtime/game_signals.h): the rules that turn the
// title's pose into facing and movement in the app's normalised frame, what a
// possession answer is allowed to be, how a stale snapshot is reported, and that
// the store a guest thread writes and an app thread reads publishes whole
// snapshots and nothing torn.
//
// None of this needs the game image: the derivation and the wire format are
// header-only, and what they cannot know (possession, the attacking direction)
// is checked to be UNKNOWN rather than a plausible-looking guess.
#include "game_signals.h"

#include <cstdio>
#include <thread>

using namespace signals;

static int g_checks = 0;
static int g_failures = 0;

static void Check(bool ok, const char* what)
{
    g_checks++;
    if (!ok)
    {
        g_failures++;
        std::printf("FAIL: %s\n", what);
    }
}

// ---- possession ------------------------------------------------------------
static void Possession()
{
    // The title says who has the ball: the user's team, the opponent, nobody.
    Check(ClassifyPossession(true, true, 3, 3) == Side::UserTeam, "possession: carrier on the user's team");
    Check(ClassifyPossession(true, true, 7, 3) == Side::Opponent, "possession: carrier on the other team");
    Check(ClassifyPossession(true, false, 0, 3) == Side::Loose, "possession: no carrier is a loose ball");
    // Without a user team there is no answer: not "user", not "opponent".
    Check(ClassifyPossession(false, true, 3, 0) == Side::Unknown,
          "possession: an unknown user team is Unknown, not a guess");
    // A loose ball is still loose when the user's team is unknown: that half of
    // the answer does not need it.
    Check(ClassifyPossession(false, false, 0, 0) == Side::Loose, "possession: loose is loose without teams");
}

// ---- attacking direction ---------------------------------------------------
static void AttackingDirection()
{
    float x = 0, y = 0;
    ForwardVector(AttackDirection::Right, x, y);
    Check(x == 1.0f && y == 0.0f, "attack: attacking right is +X");
    ForwardVector(AttackDirection::Left, x, y);
    Check(x == -1.0f && y == 0.0f, "attack: attacking left is -X");
    ForwardVector(AttackDirection::Unknown, x, y);
    Check(x == 0.0f && y == 0.0f, "attack: unknown is no direction at all");

    // The same player heading, seen from the two halves, is the same answer in
    // the app's frame: yaw 0 is "toward +X", which is forward when the team
    // attacks right and backward when it attacks left.
    Check(ClassifyFacing(true, 0.0f, AttackDirection::Right) == Facing::TowardOpponentGoal,
          "attack: heading +X while attacking right faces the opponent");
    Check(ClassifyFacing(true, 0.0f, AttackDirection::Left) == Facing::TowardOwnGoal,
          "attack: the same heading while attacking left faces your own goal");
    Check(ClassifyFacing(true, 180.0f, AttackDirection::Left) == Facing::TowardOpponentGoal,
          "attack: heading -X while attacking left faces the opponent");
}

// ---- facing ----------------------------------------------------------------
static void FacingRules()
{
    // Within 45 degrees of the opponent's goal is facing it; the boundary counts
    // as facing it, one degree past it is sideways.
    Check(ClassifyFacing(true, 44.0f, AttackDirection::Right) == Facing::TowardOpponentGoal,
          "facing: 44 degrees is still the opponent's goal");
    Check(ClassifyFacing(true, 46.0f, AttackDirection::Right) == Facing::Sideways,
          "facing: 46 degrees is across the pitch");
    Check(ClassifyFacing(true, 90.0f, AttackDirection::Right) == Facing::Sideways, "facing: square across");
    Check(ClassifyFacing(true, 135.5f, AttackDirection::Right) == Facing::TowardOwnGoal,
          "facing: past three quarters is your own goal");
    // Yaw is counter-clockwise: 270 is the other way across.
    Check(ClassifyFacing(true, 270.0f, AttackDirection::Right) == Facing::Sideways, "facing: 270 across");
    // No pose, or no direction to judge it by, is Unknown -- never a default.
    Check(ClassifyFacing(false, 0.0f, AttackDirection::Right) == Facing::Unknown, "facing: no pose is Unknown");
    Check(ClassifyFacing(true, 0.0f, AttackDirection::Unknown) == Facing::Unknown,
          "facing: no attacking direction is Unknown");
}

// ---- movement --------------------------------------------------------------
static void MovementRules()
{
    const AttackDirection right = AttackDirection::Right;
    const AttackDirection left = AttackDirection::Left;
    Check(ClassifyMovement(true, 2.0f, 0.0f, right) == Movement::TowardOpponentGoal,
          "movement: running along +X attacks toward the goal");
    Check(ClassifyMovement(true, -2.0f, 0.0f, right) == Movement::TowardOwnGoal, "movement: back toward your own");
    Check(ClassifyMovement(true, 2.0f, 0.0f, left) == Movement::TowardOwnGoal,
          "movement: the same run is backward when attacking left");
    Check(ClassifyMovement(true, 0.0f, 3.0f, right) == Movement::Lateral, "movement: across the pitch");
    Check(ClassifyMovement(true, 1.0f, 3.0f, right) == Movement::Lateral, "movement: a diagonal counts by its larger part");
    Check(ClassifyMovement(true, 3.0f, 1.0f, right) == Movement::TowardOpponentGoal,
          "movement: the other diagonal is still forward");
    // Standing still does not need a direction: it is the same answer either way.
    Check(ClassifyMovement(true, 0.0f, 0.0f, AttackDirection::Unknown) == Movement::Stationary,
          "movement: standing still is Stationary even with no direction");
    Check(ClassifyMovement(true, kStationaryUnitsPerTick * 0.5f, 0.0f, right) == Movement::Stationary,
          "movement: under the threshold is standing still");
    Check(ClassifyMovement(true, 1.0f, 0.0f, AttackDirection::Unknown) == Movement::Unknown,
          "movement: moving with no direction is Unknown");
    Check(ClassifyMovement(false, 1.0f, 0.0f, right) == Movement::Unknown, "movement: no pose is Unknown");
}

// ---- the wire format the app reads ----------------------------------------
static void WireFormat()
{
    Values values;
    values.tick = 100;
    values.x = 12.5f;
    values.y = -3.25f;
    values.yaw = 45.0f;
    values.playerId = 9;
    values.teamId = 4;
    values.possession = Side::UserTeam;
    values.attack = AttackDirection::Right;
    values.facing = Facing::TowardOpponentGoal;
    values.movement = Movement::TowardOpponentGoal;
    values.flags = kPoseValid | kPossessionValid | kAttackValid | kPlayerValid;

    int64_t out[kFieldCount]{};
    Pack(values, true, 102, out);
    Check(out[kFieldVersion] == kAbiVersion, "wire: the version leads");
    Check(out[kFieldFreshness] == int64_t(Freshness::Valid), "wire: two ticks old is valid");
    Check(out[kFieldTick] == 100 && out[kFieldAge] == 2, "wire: the tick and its age");
    Check(out[kFieldPossession] == int64_t(Side::UserTeam), "wire: possession");
    Check(out[kFieldAttackDirection] == -1 || out[kFieldAttackDirection] == 1, "wire: a direction is signed");
    Check(out[kFieldAttackDirection] == int64_t(AttackDirection::Right), "wire: attacking right is +1");
    Check(out[kFieldFacing] == int64_t(Facing::TowardOpponentGoal), "wire: facing");
    Check(out[kFieldMovement] == int64_t(Movement::TowardOpponentGoal), "wire: movement");
    Check(out[kFieldPlayerId] == 9 && out[kFieldTeamId] == 4, "wire: the ids");
    Check(out[kFieldYawMilliDegrees] == 45000, "wire: yaw in millidegrees");
    Check(out[kFieldXMilliUnits] == 12500, "wire: x in milli-units");
    Check(out[kFieldYMilliUnits] == -3250, "wire: y in milli-units, signed");
    Check((out[kFieldFlags] & kSnapshotRead) != 0, "wire: a read snapshot says so");
    Check((out[kFieldFlags] & kPoseValid) != 0, "wire: and its pose is valid");

    // Nothing published that a reader could get: no fields at all.
    int64_t none[kFieldCount]{};
    Pack(Values{}, false, 50, none);
    Check(none[kFieldFreshness] == int64_t(Freshness::Unknown), "wire: an unread store is Unknown");
    Check(none[kFieldFlags] == 0 && none[kFieldTick] == 0, "wire: with no fields invented");
    Check(none[kFieldVersion] == kAbiVersion, "wire: the version is still there to check");

    // An old snapshot is Stale, and its validity bits are cleared: an app acting
    // on half a second-old possession is worse than one that waits.
    int64_t stale[kFieldCount]{};
    Pack(values, true, 100 + kStaleAfterTicks + 1, stale);
    Check(stale[kFieldFreshness] == int64_t(Freshness::Stale), "wire: past the window is Stale");
    Check((stale[kFieldFlags] & (kPoseValid | kPossessionValid | kAttackValid | kPlayerValid)) == 0,
          "wire: a stale snapshot carries no valid fields");
    Check(stale[kFieldAge] == kStaleAfterTicks + 1, "wire: and says how old it is");
}

// ---- the store -------------------------------------------------------------
static void StoreBasics()
{
    Store store;
    Values out;
    Check(!store.Read(out), "store: nothing published yet");
    Check(store.Tick() == 0, "store: the tick starts at zero");

    Values values;
    values.tick = 1;
    values.x = 7;
    store.Publish(values);
    Check(store.Read(out) && out.x == 7 && out.tick == 1, "store: a published snapshot reads back");

    store.AdvanceTick();
    Check(store.Tick() == 1, "store: the tick advances");
    store.Reset();
    Check(!store.Read(out) && store.Tick() == 0, "store: a reset leaves nothing behind");

    Check(Store::Age(10, 4) == 6, "store: age");
    Check(Store::Age(3, 4) == 0, "store: a tick ahead of the clock is age zero, not a wrap");
}

// A guest thread writing while an app thread reads: every read either fails or
// is one whole snapshot -- the tick in it and the value written beside it always
// agree, whatever the interleaving.
static void StoreUnderConcurrency()
{
    Store store;
    std::atomic<bool> done{ false };
    Values first;
    first.tick = 1, first.x = 1.0f, first.y = 2.0f;   // the same relation the writer keeps
    store.Publish(first);

    std::thread writer([&] {
        for (uint32_t i = 2; i <= 200000; i++)
        {
            Values values;
            values.tick = i;
            values.x = float(i);
            values.y = float(i) * 2.0f;
            store.Publish(values);
            store.AdvanceTick();
        }
        done.store(true, std::memory_order_release);
    });

    int reads = 0, torn = 0, backwards = 0;
    uint64_t seen = 0;
    auto take = [&](const Values& out) {
        reads++;
        // The tick and the two values beside it were written in one publish, so
        // they always agree -- a snapshot that mixes two publishes is torn.
        if (out.x != float(out.tick) || out.y != float(out.tick) * 2.0f) torn++;
        if (out.tick < seen) backwards++;
        seen = out.tick;
    };
    while (!done.load(std::memory_order_acquire))
    {
        Values out;
        if (store.Read(out)) take(out);
    }
    writer.join();
    // And the final publish is there afterwards, whole.
    bool sawFinal = false;
    for (int i = 0; i < 1000 && !sawFinal; i++)
    {
        Values out;
        if (!store.Read(out)) continue;
        take(out);
        sawFinal = out.tick == 200000;
    }
    Check(reads > 0, "store: the reader saw snapshots while the writer ran");
    Check(torn == 0, "store: no torn snapshot was ever read");
    Check(backwards == 0, "store: the tick never went backwards for a reader");
    Check(sawFinal, "store: the last publish reads back whole");
}

int main()
{
    Possession();
    AttackingDirection();
    FacingRules();
    MovementRules();
    WireFormat();
    StoreBasics();
    StoreUnderConcurrency();
    std::printf("game_signals: %d checks, %d failures\n", g_checks, g_failures);
    return g_failures ? 1 : 0;
}
