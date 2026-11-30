#pragma once
// Gameplay-state signals for the Android layer: what the engine can tell an
// overlay about the match, versioned, read-only, and never a guess.
//
// This exists for the touch macros that come next (Double Touch first): a macro
// needs to know whether the controlled player has the ball, which way his team
// attacks, which way he is facing and which way he is running, and how old that
// answer is. Nothing here changes the simulation, the input path or the pad: it
// is a snapshot the app reads.
//
// WHAT IS DELIVERED AND WHAT IS NOT
//
// The transport, the derivation and the freshness rules are in this build and
// are tested on the host (tests/game_signals_test.cpp). What is *not* in this
// build is a source for most of the fields, because the title's match structures
// have not been traced yet:
//
//   * Pose (x, y, z, yaw, pitch) -- the local client's chain, exactly the one the
//     title's own `viewpos` command walks (runtime/title.h: T_DATA_ClientStates,
//     T_CLIENT_VALID, T_CLIENT_ORIGIN, T_CLIENT_ANGLES). Those five constants are
//     still 0 ("not derived for this title"), so in today's build the reader
//     compiles out and pose is UNKNOWN. Filling them in activates it: the code
//     that reads the chain and derives facing/movement from it is already here
//     (runtime/game_signals.cpp), not a comment.
//   * Attacking direction, possession, player and team ids -- no constant for
//     them exists in this tree at all, and guessing one (from the team selection,
//     from the score, from which way the camera looks) is exactly what this
//     interface must not do. They are UNKNOWN with their validity bits clear.
//
// A macro written against this interface therefore has to treat UNKNOWN as "the
// macro does not run", which is the same discipline the pad already follows for
// possession (docs/touch-controls.md): the app switches pads by hand because the
// engine cannot report it.
//
// COORDINATES AND UNITS
//
//   * World: the title's own units, the ones setviewpos and the route files use.
//     x and y are the ground plane, z is height. No conversion to metres is
//     established anywhere in this project.
//   * yaw: degrees, counter-clockwise from +X, the same convention as
//     player::Where and the walk's turn helper.
//   * pitch: degrees, positive looking *down*.
//   * velocity: world units per tick, where a tick is one pad poll
//     (runtime/kernel/input.cpp) -- about one guest frame, several times a frame
//     at most.
//   * Attacking direction is normalised: the app never has to know whether the
//     user's team plays left-to-right this half. "Forward" is always toward the
//     opponent goal, whichever side of the pitch that is.
//
// THREADING
//
// The producer is the guest thread (every pad poll); readers are the app's
// threads. The store is two snapshots and an atomic index: the writer fills the
// back one and releases it, a reader copies the front one and re-checks that no
// second publish happened while it copied. No locks, no allocation, no blocking;
// a reader that lost the race retries a bounded number of times and then reports
// "no answer" rather than a torn one.
//
// Header-only so the rules are pinned on the host without a game image.
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace signals
{
    // Bumped when a field is added, reordered or given a new meaning. The app
    // refuses a version it does not know (GameSignals.kt), so an old APK beside
    // a new engine shows nothing rather than a wrong answer.
    inline constexpr uint32_t kAbiVersion = 1;

    // ---- what the snapshot says -------------------------------------------
    enum class Side : uint8_t
    {
        Unknown = 0,     // no source, or the ball is not attributable
        UserTeam = 1,    // the app's own team has it
        Opponent = 2,
        Loose = 3,       // nobody does: a loose ball, a goal kick in flight
    };

    enum class AttackDirection : int8_t
    {
        Unknown = 0,
        Left = -1,       // this team attacks toward -X
        Right = 1,       // toward +X
    };

    enum class Facing : uint8_t
    {
        Unknown = 0,          // no pose, or no attacking direction to judge it by
        TowardOpponentGoal = 1,
        TowardOwnGoal = 2,
        Sideways = 3,         // across the pitch; includes standing square to it
    };

    enum class Movement : uint8_t
    {
        Unknown = 0,          // no pose, no velocity, or no attacking direction
        TowardOpponentGoal = 1,
        TowardOwnGoal = 2,
        Lateral = 3,
        Stationary = 4,
    };

    enum class Freshness : uint8_t
    {
        Unknown = 0,     // nothing has been published, or the snapshot could not be read
        Valid = 1,       // published within kStaleAfterTicks
        Stale = 2,       // published, but the guest has not updated it since
    };

    // Per-group validity: a field is only meaningful when its bit is set, so
    // "unknown" and "zero" can never be confused.
    enum Flags : uint32_t
    {
        kPoseValid = 1u << 0,
        kPossessionValid = 1u << 1,
        kAttackValid = 1u << 2,
        kPlayerValid = 1u << 3,
        kSnapshotRead = 1u << 4,   // set by Pack: the reader got a whole snapshot
    };

    // A tick older than this is Stale rather than Valid. Ticks are pad polls,
    // and the title polls the pad at least once a frame: six is a fifth of a
    // second at 30 Hz, long enough that a normal frame is never called stale and
    // short enough that a paused or hung guest is.
    inline constexpr uint32_t kStaleAfterTicks = 6;

    // Below this speed (world units per tick) a player is standing still. This is
    // a threshold, not a rule the title has: 96 world units is "close" to the
    // walk's target and a stride is a few units a tick, so anything under a
    // twentieth of a unit per tick is noise on the position read.
    inline constexpr float kStationaryUnitsPerTick = 0.05f;

    // cos(45 degrees): within a quarter turn of the opponent's goal is facing it,
    // within a quarter turn of your own is facing back.
    inline constexpr float kFacingCos = 0.70710678f;

    // ---- one observation ---------------------------------------------------
    // Plain data, published whole. Every field is meaningful only when its group
    // is valid; the reader decides nothing on its own.
    struct Values
    {
        uint64_t tick = 0;            // the poll this came from
        float x = 0, y = 0, z = 0;    // world units, ground plane and height
        float yaw = 0, pitch = 0;     // degrees
        float vx = 0, vy = 0;         // world units per tick, ground plane
        uint32_t playerId = 0;        // the controlled player, 0 = none known
        uint32_t teamId = 0;          // and his team
        Side possession = Side::Unknown;
        AttackDirection attack = AttackDirection::Unknown;
        Facing facing = Facing::Unknown;
        Movement movement = Movement::Unknown;
        uint32_t flags = 0;           // kPoseValid | kPossessionValid | ...
    };

    // ---- the rules ---------------------------------------------------------
    // Forward along the pitch for a team attacking `direction`, as a unit vector
    // on the ground plane. The app's "forward" is always this, so a macro does
    // not care which half it is.
    inline void ForwardVector(AttackDirection direction, float& x, float& y)
    {
        x = direction == AttackDirection::Right ? 1.0f
          : direction == AttackDirection::Left ? -1.0f : 0.0f;
        y = 0.0f;
    }

    // Which way the body points, judged by the team's attacking direction: a
    // heading within 45 degrees of the opponent's goal is facing it, within 45 of
    // your own is facing back, anything else is across the pitch. Unknown when
    // either half of the question is missing -- the pose is the body's heading,
    // not the camera's (docs/game-state-signals.md), and without a direction the
    // answer is meaningless.
    inline Facing ClassifyFacing(bool poseValid, float yawDegrees, AttackDirection direction)
    {
        if (!poseValid || direction == AttackDirection::Unknown) return Facing::Unknown;
        const float forwardX = direction == AttackDirection::Right ? 1.0f : -1.0f;
        // Heading as a unit vector: yaw is counter-clockwise from +X.
        constexpr float kDegreesToRadians = 3.14159265358979f / 180.0f;
        const float cosYaw = std::cos(yawDegrees * kDegreesToRadians);
        const float along = forwardX * cosYaw;
        if (along >= kFacingCos) return Facing::TowardOpponentGoal;
        if (along <= -kFacingCos) return Facing::TowardOwnGoal;
        return Facing::Sideways;
    }

    // Which way the player is travelling, in the same normalised frame: the part
    // of the velocity along the attack axis decides forward or back, the rest is
    // lateral. Standing still is its own answer, so a macro can tell "not moving
    // yet" from "running across".
    inline Movement ClassifyMovement(bool poseValid, float vx, float vy, AttackDirection direction)
    {
        if (!poseValid) return Movement::Unknown;
        const float speed = std::sqrt(vx * vx + vy * vy);
        // Standing still needs no direction: it is the same answer either way.
        if (speed < kStationaryUnitsPerTick) return Movement::Stationary;
        if (direction == AttackDirection::Unknown) return Movement::Unknown;
        const float forwardX = direction == AttackDirection::Right ? 1.0f : -1.0f;
        const float along = forwardX * vx;
        const float across = vy;
        // More across than along is lateral; a diagonal counts by its larger part.
        if (std::fabs(along) >= std::fabs(across))
            return along > 0 ? Movement::TowardOpponentGoal : Movement::TowardOwnGoal;
        return Movement::Lateral;
    }

    // Whose ball it is, from the carrier's team and the user's. `hasCarrier` is
    // false when the title says nobody has it (a loose ball); `userTeamKnown` is
    // false when this build cannot name the user's team, in which case even a
    // carrier answer is Unknown rather than a coin toss between the two.
    inline Side ClassifyPossession(bool userTeamKnown, bool hasCarrier,
                                   uint32_t carrierTeam, uint32_t userTeam)
    {
        if (!hasCarrier) return Side::Loose;
        if (!userTeamKnown) return Side::Unknown;
        return carrierTeam == userTeam ? Side::UserTeam : Side::Opponent;
    }

    // ---- the published snapshot -------------------------------------------
    // A seqlock over two buffers: the writer marks the sequence odd, fills the
    // buffer that pair belongs to, then makes it even again; a reader takes the
    // sequence, copies, and takes it again -- an odd or a changed value means the
    // copy is discarded and tried again, a bounded number of times. The two
    // compiler fences are what keep the copy between the two reads; without them
    // a compiler is free to sink it past the second check and hand out a snapshot
    // that was being written (tests/game_signals_test.cpp's two-thread check).
    class Store
    {
    public:
        void Publish(const Values& values)
        {
            const uint32_t start = sequence_.load(std::memory_order_relaxed);
            sequence_.store(start + 1, std::memory_order_relaxed);   // odd: a write is under way
            std::atomic_signal_fence(std::memory_order_seq_cst);
            buffers_[((start + 1) >> 1) & 1u] = values;
            std::atomic_signal_fence(std::memory_order_seq_cst);
            sequence_.store(start + 2, std::memory_order_release);
        }

        // False when no publish has happened, or when a reader could not get a
        // whole snapshot in a bounded number of tries (a reader that lost the race
        // eight times running -- it does not spin for ever on the guest thread's
        // schedule).
        bool Read(Values& out) const
        {
            for (int attempt = 0; attempt < 8; attempt++)
            {
                const uint32_t start = sequence_.load(std::memory_order_acquire);
                if (start < 2) return false;                 // nothing published yet
                if (start & 1u) continue;                    // a publish is in progress
                // Sequence 2m means the last completed publish is m - 1, in the
                // buffer that publish wrote (Publish's own index).
                std::atomic_signal_fence(std::memory_order_seq_cst);
                const Values copy = buffers_[((start >> 1) - 1) & 1u];
                std::atomic_signal_fence(std::memory_order_seq_cst);
                std::atomic_thread_fence(std::memory_order_acquire);
                if (sequence_.load(std::memory_order_relaxed) == start) { out = copy; return true; }
            }
            return false;
        }

        void Reset()
        {
            sequence_.store(0, std::memory_order_release);
            buffers_[0] = Values{};
            buffers_[1] = Values{};
            ticks_.store(0, std::memory_order_release);
        }

        // The producer's own clock: one per pad poll.
        uint64_t Tick() const { return ticks_.load(std::memory_order_acquire); }
        void AdvanceTick() { ticks_.fetch_add(1, std::memory_order_acq_rel); }

        // How old a snapshot is, in ticks, given what the producer's clock says
        // now. Wraps to 0 rather than underflowing at a Reset.
        static uint64_t Age(uint64_t now, uint64_t published)
        {
            return now > published ? now - published : 0;
        }

        const Values& Buffer(uint32_t which) const { return buffers_[which % 2]; }

    private:
        Values buffers_[2];
        // Two stores a publish: odd while one is being written, and the pair
        // number says which buffer holds it.
        std::atomic<uint32_t> sequence_{ 0 };
        std::atomic<uint64_t> ticks_{ 0 };
    };

    Store& Global();

    // Called once per pad poll on the guest thread: advances the tick and, when
    // this build has a source, samples, derives and publishes. Never blocks and
    // allocates nothing.
    void Sample();

    // ---- what the app reads ------------------------------------------------
    // The JNI array (NativeBridge.nativeGameSignals) is these fields, in this
    // order, as jlong. Floats are scaled to integers: yaw in millidegrees, x and
    // y in milli-units, so a long carries them exactly and the Kotlin side does
    // not need a second array.
    enum Index : uint32_t
    {
        kFieldVersion = 0,
        kFieldFlags = 1,
        kFieldFreshness = 2,
        kFieldTick = 3,
        kFieldAge = 4,
        kFieldPossession = 5,
        kFieldAttackDirection = 6,
        kFieldFacing = 7,
        kFieldMovement = 8,
        kFieldPlayerId = 9,
        kFieldTeamId = 10,
        kFieldYawMilliDegrees = 11,
        kFieldXMilliUnits = 12,
        kFieldYMilliUnits = 13,
        kFieldCount = 14,
    };

    inline int64_t Milli(float value) { return int64_t(value * 1000.0f); }

    // Packs one read for the app. `read` is what Store::Read answered and
    // `nowTick` the producer's clock: a snapshot older than kStaleAfterTicks is
    // reported Stale and its per-group validity bits are cleared, because a
    // macro acting on half a second-old possession is worse than one that waits.
    inline void Pack(const Values& values, bool read, uint64_t nowTick, int64_t out[kFieldCount])
    {
        for (uint32_t i = 0; i < kFieldCount; i++) out[i] = 0;
        out[kFieldVersion] = kAbiVersion;
        if (!read) { out[kFieldFreshness] = int64_t(Freshness::Unknown); return; }
        const uint64_t age = Store::Age(nowTick, values.tick);
        const bool stale = age > kStaleAfterTicks;
        out[kFieldFreshness] = int64_t(stale ? Freshness::Stale : Freshness::Valid);
        out[kFieldTick] = int64_t(values.tick);
        out[kFieldAge] = int64_t(age);
        out[kFieldFlags] = int64_t(values.flags | kSnapshotRead) &
                           int64_t(stale ? ~uint32_t(kPoseValid | kPossessionValid |
                                                     kAttackValid | kPlayerValid | kSnapshotRead)
                                         : ~0u);
        if (stale) return;
        out[kFieldPossession] = int64_t(values.possession);
        out[kFieldAttackDirection] = int64_t(values.attack);
        out[kFieldFacing] = int64_t(values.facing);
        out[kFieldMovement] = int64_t(values.movement);
        out[kFieldPlayerId] = int64_t(values.playerId);
        out[kFieldTeamId] = int64_t(values.teamId);
        out[kFieldYawMilliDegrees] = Milli(values.yaw);
        out[kFieldXMilliUnits] = Milli(values.x);
        out[kFieldYMilliUnits] = Milli(values.y);
    }
}
