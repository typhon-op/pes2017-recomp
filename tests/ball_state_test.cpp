// The ball/possession contract (runtime/ball_state.h), checked without a game.
//
// The whole point of that header is that a value the engine cannot obtain is
// reported as UNKNOWN rather than filled in, so what is pinned here is the
// surface: the four states and their names, the "what was actually read" bits,
// and that a default snapshot claims nothing at all. `Read` needs the guest and
// is exercised on a device; this check makes sure it can never be handed a
// struct whose untouched fields look like measurements.

#include "ball_state.h"

#include <cstdio>
#include <cstring>

namespace
{
    int g_failed = 0;
    int g_checks = 0;

    void Check(bool ok, const char* what)
    {
        g_checks++;
        if (!ok)
        {
            g_failed++;
            std::printf("FAIL: %s\n", what);
        }
    }
}

int main()
{
    // ---- the four states, and that each has its own name -------------------
    Check(std::strcmp(ball::Name(ball::Possession::Unknown), "UNKNOWN") == 0,
          "Unknown is named UNKNOWN");
    Check(std::strcmp(ball::Name(ball::Possession::Home), "HOME") == 0,
          "Home is named HOME");
    Check(std::strcmp(ball::Name(ball::Possession::Away), "AWAY") == 0,
          "Away is named AWAY");
    Check(std::strcmp(ball::Name(ball::Possession::Loose), "LOOSE") == 0,
          "Loose is named LOOSE");
    Check(std::uint8_t(ball::Possession::Unknown) == 0,
          "Unknown is ordinal 0, so an unwritten word is not a team");

    // ---- a default snapshot claims nothing --------------------------------
    ball::Snapshot sample;
    Check(sample.possession == ball::Possession::Unknown, "a fresh sample is Unknown");
    Check(sample.carrier == -1, "a fresh sample has no carrier");
    Check(sample.carrierTeam == 0, "a fresh sample has no team");
    Check(sample.fields == 0, "a fresh sample has read nothing");
    Check(sample.x == 0 && sample.y == 0 && sample.z == 0 && sample.yaw == 0,
          "a fresh sample has no position or heading");
    Check(sample.ballX == 0 && sample.ballY == 0 && sample.ballZ == 0,
          "a fresh sample has no ball position");

    // ---- every field is its own bit ---------------------------------------
    Check(!sample.Has(ball::Field::Possession), "nothing read: no possession");
    Check(!sample.Has(ball::Field::Carrier), "nothing read: no carrier");
    Check(!sample.Has(ball::Field::PlayerPosition), "nothing read: no player position");
    Check(!sample.Has(ball::Field::PlayerFacing), "nothing read: no facing");
    Check(!sample.Has(ball::Field::BallPosition), "nothing read: no ball position");

    sample.fields |= std::uint8_t(ball::Field::PlayerPosition);
    Check(sample.Has(ball::Field::PlayerPosition), "position reported once read");
    Check(!sample.Has(ball::Field::PlayerFacing),
          "a position does not imply a heading");
    Check(!sample.Has(ball::Field::Possession),
          "a position is not possession");

    sample.fields = std::uint8_t(ball::Field::Carrier) |
                    std::uint8_t(ball::Field::Possession);
    Check(sample.Has(ball::Field::Carrier) && sample.Has(ball::Field::Possession),
          "carrier and possession are separate bits that combine");
    Check(!sample.Has(ball::Field::PlayerPosition),
          "assigning two bits clears a third rather than leaving it set");

    // ---- the reason is never empty ---------------------------------------
    const char* why = ball::UnavailableReason();
    Check(why != nullptr && std::strlen(why) > 0,
          "an unavailable read says why, so the app can show UNKNOWN honestly");

    std::printf("%d checks, %d failures\n", g_checks, g_failed);
    return g_failed == 0 ? 0 : 1;
}
