#pragma once
// Who has the ball, from the title's own match data -- or an explicit
// "unknown", never a guess.
//
// What this build can honestly report is decided by title.h. The client-state
// chain (T_DATA_ClientStates and the four field offsets beside it) is the only
// player address the port has a name for, and it is still 0 for this title
// because the chain was never confirmed against a live match (docs/PORTING.md,
// docs/game-state-signals.md). There is no address at all for the title's match
// state machine, its ball object or its possession word, so no possession value
// is derived here: [Possession::Unknown] is what a reader gets until those
// addresses exist and are checked on a device.
//
// That is the point of this header. A classifier that was handed a value from
// nowhere -- the pad, an animation name, the camera -- would report possession
// that is wrong exactly when the match is interesting, and no test could tell.
// Instead:
//
//   * [Read] fills a [Snapshot] from real guest memory and reports whether every
//     field it claims to have filled was actually read;
//   * a field that could not be read keeps its "not known" value and is listed
//     in [Snapshot::missing];
//   * the app receives the state through JNI (runtime/android/jni.cpp,
//     nativePitchSignals) and shows UNKNOWN rather than pretending.
//
// The enum and its names are free of the guest, so tests/ball_state_test.cpp
// pins the surface on a machine with no game image.

#include <cstdint>

namespace ball
{
    // Who has the ball. Unknown and Loose are states, not failures: a loose
    // ball is a real thing the title knows, and Unknown is the answer when the
    // reader has nothing at all.
    enum class Possession : std::uint8_t
    {
        Unknown = 0,   // no verified source, or nothing readable this sample
        Home = 1,      // the home team's player is the carrier
        Away = 2,      // the away team's player is the carrier
        Loose = 3,     // nobody has it: a shot, a rebound, a deflected pass
    };

    inline const char* Name(Possession possession)
    {
        switch (possession)
        {
        case Possession::Home: return "HOME";
        case Possession::Away: return "AWAY";
        case Possession::Loose: return "LOOSE";
        case Possession::Unknown:
        default: return "UNKNOWN";
        }
    }

    // Which fields a read managed to fill. A snapshot is only ever as complete
    // as this says it is; the app must not read a field that is not set.
    enum class Field : std::uint8_t
    {
        Possession = 1u << 0,
        Carrier = 1u << 1,
        PlayerPosition = 1u << 2,
        PlayerFacing = 1u << 3,
        BallPosition = 1u << 4,
    };

    // One sample of the pitch. Every "unknown" is a defined value, so a caller
    // that ignores [fields] still cannot read uninitialised memory.
    struct Snapshot
    {
        Possession possession = Possession::Unknown;
        // The ball carrier, when the title says who it is. -1 is "no carrier":
        // the ball is loose, or nothing is known.
        int carrier = -1;
        // Where the carrier's team is: 1 home, 2 away, 0 unknown. Kept apart
        // from [possession] because a loose ball has no team and an unknown
        // carrier may still be on a known team.
        int carrierTeam = 0;
        // The carrier on the ground plane (x, y) and height (z), and the body's
        // heading in degrees counter-clockwise from +x -- the title's own yaw,
        // not the camera's.
        float x = 0, y = 0, z = 0;
        float yaw = 0;
        // The ball itself, in the same units.
        float ballX = 0, ballY = 0, ballZ = 0;
        // Which of the above were actually read.
        std::uint8_t fields = 0;

        bool Has(Field field) const
        {
            return (fields & std::uint8_t(field)) != 0;
        }
    };

    // Reads one sample out of the running title.
    //
    // Returns true when there is a live, usable sample: the guest is running, a
    // player exists, and everything the caller may read is in [out]. Returns
    // false when there is nothing to report -- a menu, a loading match, or a
    // build whose addresses are not derived -- and then [out.fields] is 0 and
    // [out.possession] is Possession::Unknown. It never guesses.
    //
    // Implemented in runtime/player.cpp, outside the diagnostics gate: the app
    // asks for this in a release build.
    bool Read(Snapshot& out);

    // Why possession is not available, in one line, for the log and the app's
    // own diagnostics. Never empty. Inline, so the check in tests/ball_state_test
    // reads the same sentence the app does without linking the guest.
    inline const char* UnavailableReason()
    {
        return "title.h has no verified client-state chain, carrier or possession address for "
               "this title; the native reader reports UNKNOWN rather than a guess "
               "(docs/game-state-signals.md)";
    }
}
