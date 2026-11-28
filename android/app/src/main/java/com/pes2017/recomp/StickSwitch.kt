package com.pes2017.recomp

/**
 * The one authority on the MATCH/MENU switch above the movement socket.
 *
 * The switch follows one piece of state -- is the title's menu up? -- and every
 * input that can answer it goes through this class. There is no second latch in
 * the view, no timer, and no callback that can move the switch on its own: the
 * caller feeds in what happened (a press, the engine's flow, a pause) and
 * applies the stage this class returns.
 *
 * The game answers the question in two ways, and they are not equally good:
 *
 *  * The engine's *named flow* (`runtime/match_state.h`) is pushed the moment
 *    the title enters a procedure. `Menus` is a menu; `Match/...` is the match
 *    flow. It is authoritative, and it is what resets the pad's own knowledge.
 *  * The title's own in-match pause sheet -- Resume, Game Plan, Substitutions
 *    -- stays inside the `Match/...` flow: the engine keeps calling it a
 *    match. Nothing in the engine says when that sheet opens or closes, so
 *    the pad follows the two keys that do: START (which toggles it) and Cross
 *    (which is its Resume while it is untouched). Those are read as press
 *    edges -- a held START is one press, not sixty -- and only while the match
 *    is actually being played.
 *
 * The result is idempotent by construction: [publish] only reports a stage when
 * it differs from the one the switch already holds, so asking for MATCH in
 * MATCH cannot cause a side effect, and a fast START/START or START/Cross pair
 * is two transitions in the order the player made them, never a suppressed one.
 *
 * Pure and free of `Context`, so `StickSwitchTest` checks every sequence without
 * a device.
 */
class StickSwitch {

    companion object {
        /** No tap override: auto owns the switch. */
        const val NO_OVERRIDE = Int.MIN_VALUE
    }

    /**
     * Whether the switch follows the game at all ([Prefs.stickAuto]). Turning it
     * off forgets everything the pad inferred, so turning it back on starts from
     * the engine's answer instead of a menu that may have closed meanwhile.
     *
     * It starts off, which is [Prefs.DEFAULT_STICK_AUTO]: a fresh installation
     * uses the Manual mode, and Auto is a choice the player makes.
     */
    var auto: Boolean = Prefs.DEFAULT_STICK_AUTO
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                mode = null
                override = NO_OVERRIDE
                menu = false
                navigated = false
                resumedUnder = null
            }
        }

    /** What the title named last, sampled twice a second. */
    var phase: GamePhase = GamePhase.UNKNOWN
        private set

    /** What the engine named last, pushed on the change. */
    var matchState: MatchState = MatchState.UNKNOWN
        private set

    /** Whether the app has paused the guest (its menu, the editor, the way out). */
    var paused: Boolean = false
        private set

    /**
     * The title's own in-match pause sheet, as the pad followed it. START opens
     * it in a match and closes it again; Cross on its untouched Resume closes
     * it; anything the engine names that is not the match closes it.
     */
    var menu: Boolean = false
        private set

    /** The stage last asked for, or null when the switch has no answer. */
    var mode: Int? = null
        private set

    /** Why [mode] was last asked for, for the logcat line. */
    var because: String = ""
        private set

    /** Whether a thumb or a d-pad has walked the sheet since it opened. */
    private var navigated = false

    /** The state a tap on the pill was made in, while auto is on. */
    private var override = NO_OVERRIDE

    /**
     * The engine's answer when a resume outranked it: the press is fresher than
     * a menu the engine has not stopped naming yet, and the pad holds MATCH
     * until the engine names the match again. Cleared by that confirmation, never
     * by a clock.
     */
    private var resumedUnder: Pair<GamePhase, MatchState>? = null

    // ---- the inputs ----------------------------------------------------------

    /** Recompute from the state the game is in now. */
    fun sync(): Int? = publish(decide())

    fun onPaused(value: Boolean): Int? {
        if (paused == value) return null
        paused = value
        return publish(decide())
    }

    fun onPhase(value: GamePhase): Int? {
        if (phase == value) return null
        phase = value
        // With no named flow, the coarse sample is the only engine answer. A
        // sample that says the match is back does close the pad's sheet -- that
        // is the title playing again, which is what the sheet was covering. A
        // sample that says menus does not: it can lag behind a resume, and the
        // press the pad followed is fresher than a menu the title already left.
        if (matchState == MatchState.UNKNOWN && value == GamePhase.MATCH) closeMenu()
        return publish(decide())
    }

    fun onMatchState(value: MatchState): Int? {
        if (matchState == value) return null
        matchState = value
        when (value) {
            // The title really is in a menu: whatever the pad thought was open
            // is not, and the engine's answer is the rule again.
            MatchState.MENUS -> closeMenu()
            // The engine named the match: the resume is confirmed.
            MatchState.IN_PLAY, MatchState.LOADING -> resumedUnder = null
            MatchState.UNKNOWN -> Unit
        }
        return publish(decide())
    }

    /**
     * One START press edge from the pad, already on its way to the title.
     *
     * In the title's menus, and while a match is still loading (`MatchSetup`,
     * where START is the title's own skip through the pre-match), the press is
     * the title's and changes nothing. In play it opens the pause sheet, and
     * closes it when it is already open.
     */
    fun onStart(): Int? {
        if (!auto || paused) return null
        if (!engineInMatch()) return null
        if (matchState == MatchState.LOADING) return null
        if (menu) {
            closeMenu()
            if (!engineInMatch()) resumedUnder = phase to matchState
        } else {
            menu = true
            navigated = false
            resumedUnder = null
        }
        return publish(decide())
    }

    /**
     * One Cross/A press edge. While the sheet is open and nothing has been
     * navigated, A is its Resume: the match is back on this press, not on the
     * engine's next sample. Once a thumb has walked the sheet, Cross selects the
     * highlighted row instead and the sheet stays open.
     */
    fun onCross(): Int? {
        if (!auto || paused || !menu || navigated) return null
        closeMenu()
        if (!engineInMatch()) resumedUnder = phase to matchState
        return publish(decide())
    }

    /** A stick, a d-pad or the pill used while the sheet is up. */
    fun onNavigate() {
        if (menu) navigated = true
    }

    /**
     * A tap on the pill, which the player applied by hand: it stands while the
     * game stays in the state it was made in, and auto takes the switch back the
     * moment that changes.
     */
    fun onTap(applied: Int) {
        if (!auto) return
        override = key()
        mode = applied
        because = "the player's tap"
    }

    /** The state a tap is made in: phase, pause and the pad's sheet together. */
    fun key(): Int =
        (phase.ordinal * 2 + if (paused) 1 else 0) * 2 + if (menu) 1 else 0

    // ---- the rule ------------------------------------------------------------

    private fun decide(): Int? {
        if (!auto) return null
        if (override != NO_OVERRIDE) {
            if (override == key()) return null
            override = NO_OVERRIDE
        }
        // The app's own pause is a menu whatever the title is doing.
        if (paused) return Prefs.STAGE_TWO
        // A resume stands over a menu the engine is still naming.
        if (resumedUnder != null) {
            if (engineInMatch()) resumedUnder = null else return Prefs.STAGE_ONE
        }
        if (matchState == MatchState.MENUS) return Prefs.STAGE_TWO
        if (matchState == MatchState.UNKNOWN && phase == GamePhase.MENUS) return Prefs.STAGE_TWO
        if (menu) return Prefs.STAGE_TWO
        if (engineInMatch()) return Prefs.STAGE_ONE
        // Nothing named yet, and no sheet: leave the player's switch alone rather
        // than guess (a build whose signal is broken must behave like Manual).
        return null
    }

    /** The engine's answer: the named flow wins where there is one. */
    private fun engineInMatch(): Boolean = when (matchState) {
        MatchState.LOADING, MatchState.IN_PLAY -> true
        MatchState.MENUS -> false
        MatchState.UNKNOWN -> phase == GamePhase.MATCH
    }

    private fun closeMenu() {
        menu = false
        navigated = false
        resumedUnder = null
    }

    /** One stage change, and only one: a repeat of the current stage is silence. */
    private fun publish(next: Int?): Int? {
        if (!auto || next == null) return null
        if (next == mode) return null
        mode = next
        because = reason(next)
        return next
    }

    private fun reason(next: Int): String = when {
        paused -> "paused"
        next == Prefs.STAGE_ONE && resumedUnder != null -> "resumed"
        next == Prefs.STAGE_TWO && menu -> "the title's pause sheet"
        next == Prefs.STAGE_TWO && matchState == MatchState.MENUS -> "the engine's menu"
        next == Prefs.STAGE_TWO -> "the menus"
        matchState == MatchState.IN_PLAY || matchState == MatchState.LOADING -> "the match flow"
        else -> "the match"
    }
}
