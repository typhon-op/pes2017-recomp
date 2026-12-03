#pragma once
// PES17_DUMP_GUEST: guest memory to disk on a timer, for finding a structure by
// comparing snapshots instead of by symbols.
//
// The client-state chain (runtime/title.h's five zeroes) is the one thing the
// campaign image cannot give up statically: its console and its debug strings
// are compiled out (docs/game-state-signals.md). Two snapshots taken with the
// player standing the same way but facing opposite ways, or one before and one
// after a turn, differ in the one float that is the heading -- and in the
// pointer that leads to it -- so they can be found by subtraction.
//
// The switch is diagnostic: a release build (PES17_DIAGNOSTICS=0) reads nothing
// and this file's body does not exist. See docs/switches.md for the switches.
namespace guest_dump
{
    // Starts the timer when PES17_DUMP_GUEST names a path. Called once, from the
    // same place the other recorders start (runtime/main.cpp); returns at once,
    // and does nothing at all when the switch is unset.
    void Start();
}
