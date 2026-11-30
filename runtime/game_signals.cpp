// The producer of the gameplay-state signals (runtime/game_signals.h): one
// sample per pad poll on the guest thread.
//
// The only source this build has is the local client's pose, and only when the
// title's chain has been derived: runtime/title.h still says 0 for all five
// constants, so the read below compiles out and every field stays UNKNOWN. That
// is deliberate -- see the header for why guessing possession or the attacking
// direction from the camera, the score or the touch input is not an option.
//
// Filling the chain in is all that is needed: the read, the velocity between two
// samples and the facing/movement rules below are already here and tested
// (tests/game_signals_test.cpp). Possession and the attacking direction need a
// structure this tree has no constant for yet; the seam is marked below, and a
// session that traces it adds one read and one classification, no interface
// change: the fields, their validity bits and the wire format stay as they are.
#include "game_signals.h"
#include "title.h"
#include "guest.h"
#include "log.h"

#include <bit>
#include <cmath>

namespace
{
    signals::Store g_store;

    // The pose the last sample read, so two of them make a velocity. Kept here
    // rather than in the store: it is the producer's own history, not something
    // a reader is told.
    struct LastPose
    {
        bool valid = false;
        float x = 0, y = 0;
    };
    LastPose g_last;

    float ReadFloat(uint32_t address) { return std::bit_cast<float>(uint32_t(*GuestPtr<be32>(address))); }
    uint32_t ReadWord(uint32_t address) { return *GuestPtr<be32>(address); }

    // The title's own `viewpos` chain (runtime/title.h, docs/game-state-signals.md):
    // a pointer to the local client's state, a validity word, the origin as three
    // floats and the angles as pitch then yaw. The same arithmetic player::Locate
    // does for the diagnostics, without needing the diagnostics build.
    bool ReadPose(signals::Values& out)
    {
#if T_DATA_ClientStates
        const uint32_t client = ReadWord(T_DATA_ClientStates);
        if (!client) return false;
        if (!ReadWord(client + T_CLIENT_VALID)) return false;
        out.x = ReadFloat(client + T_CLIENT_ORIGIN);
        out.y = ReadFloat(client + T_CLIENT_ORIGIN + 4);
        out.z = ReadFloat(client + T_CLIENT_ORIGIN + 8);
        out.pitch = ReadFloat(client + T_CLIENT_ANGLES);
        out.yaw = ReadFloat(client + T_CLIENT_ANGLES + 4);
        // A state being written as it is read, or one that has never been.
        if (!std::isfinite(out.x) || !std::isfinite(out.y) || !std::isfinite(out.yaw) ||
            !std::isfinite(out.pitch) || !std::isfinite(out.z))
            return false;
        return std::fabs(out.x) < 1e6f && std::fabs(out.y) < 1e6f;
#else
        (void)out;
        return false;
#endif
    }

    // ---- the seam for possession and the attacking direction ----------------
    // The two fields with no source in this tree. A session that traces the
    // title's match object adds here:
    //
    //   * the carrier: which player the ball belongs to, or that nobody does;
    //   * the carrier's team number and the user's;
    //   * the user's team's attacking direction for this half.
    //
    // and fills `possession` (via signals::ClassifyPossession) and `attack` with
    // their validity bits set (kPossessionValid, kAttackValid). Nothing else in
    // the interface changes. Until then both are Unknown and the app is told so.
    void ReadMatchState(signals::Values& out)
    {
        out.possession = signals::Side::Unknown;
        out.attack = signals::AttackDirection::Unknown;
    }
}

signals::Store& signals::Global() { return g_store; }

void signals::Sample()
{
    Store& store = Global();
    store.AdvanceTick();
    const uint64_t tick = store.Tick();

    Values values;
    values.tick = tick;
    const bool pose = ReadPose(values);
    if (pose)
    {
        values.flags |= kPoseValid;
        // World units per tick, from the sample before this one. A gap in the
        // read (a pause, a load) leaves the velocity at zero rather than
        // inventing a jump across the map.
        if (g_last.valid)
        {
            values.vx = values.x - g_last.x;
            values.vy = values.y - g_last.y;
        }
        g_last = { true, values.x, values.y };
    }
    else
    {
        g_last.valid = false;
    }

    ReadMatchState(values);
    // Derived here, on the producer's thread, so a reader never does arithmetic
    // on a field that was not valid when it was published.
    values.facing = ClassifyFacing(pose, values.yaw, values.attack);
    values.movement = ClassifyMovement(pose, values.vx, values.vy, values.attack);
    store.Publish(values);

    // Once, so a log says which half of the interface this build can answer.
    static bool told = false;
    if (!told)
    {
        told = true;
        LOGI("signals: gameplay state v%u -- pose %s, possession and attacking direction %s",
             kAbiVersion, pose ? "available" : "UNKNOWN (runtime/title.h's client chain is 0)",
             "UNKNOWN (no traced source)");
    }
}
