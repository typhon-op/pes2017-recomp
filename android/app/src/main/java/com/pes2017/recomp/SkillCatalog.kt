package com.pes2017.recomp

/**
 * The PES 2017 skill catalogue as timed macros.
 *
 * This is the app's own table, not the runtime's: the engine packaged with this
 * build has no entry point that plays a left-stick exit or a button sequence, so
 * a macro is assembled here and sent to the pad one guest frame at a time
 * ([SkillMacro] and [SkillPlayback]). The indices are stored in saved layouts,
 * so a skill may be appended at the end but never inserted, removed or shuffled.
 *
 * Each step is a held pad state for a number of milliseconds plus the neutral
 * gap that follows it. Nothing is expressed in frames here: [SkillMacro] turns
 * milliseconds into guest frames at the run's own rate, so a 60 ms flick is two
 * frames at 30 fps and four at 60 fps and the move keeps its real duration
 * instead of speeding up with the frame rate.
 *
 * The right-stick halves come from the title's command list and from
 * docs/skill-moves.md; the left-stick exits and the button halves come from the
 * same sheet. Timings are tuning values, not Konami's own, and no macro has been
 * played inside the title: docs/skill-moves.md holds the device checklist.
 */
object SkillCatalog {

    /** Eight directions, in the pad's own orientation: +Y is up the screen. */
    enum class Dir(val x: Float, val y: Float) {
        NONE(0f, 0f),
        RIGHT(1f, 0f),
        UP_RIGHT(0.7071f, 0.7071f),
        UP(0f, 1f),
        UP_LEFT(-0.7071f, 0.7071f),
        LEFT(-1f, 0f),
        DOWN_LEFT(-0.7071f, -0.7071f),
        DOWN(0f, -1f),
        DOWN_RIGHT(0.7071f, -0.7071f);

        /**
         * The same throw on the other side of the body: X negated, Y kept. This
         * is what the sheet's "facing left" column is for every family whose
         * exit is vertical or a diagonal, and it is its own inverse, so
         * mirroring twice gives the original direction back.
         */
        val mirror: Dir
            get() = when (this) {
                RIGHT -> LEFT
                UP_RIGHT -> UP_LEFT
                UP -> UP
                UP_LEFT -> UP_RIGHT
                LEFT -> RIGHT
                DOWN_LEFT -> DOWN_RIGHT
                DOWN -> DOWN
                DOWN_RIGHT -> DOWN_LEFT
                NONE -> NONE
            }

        /**
         * The same direction turned [steps] sectors counter-clockwise (the
         * order of this enum), wrapped either way. It is what an on-device
         * `directionDegrees` offset in [SkillTuning] applies, and 0 is the
         * identity, so a build with no file is the sheet's own directions.
         * NONE stays neutral: there is no direction to turn.
         */
        fun rotated(steps: Int): Dir {
            if (this == NONE) return NONE
            val turn = ((steps % 8) + 8) % 8
            if (turn == 0) return this
            return entries[((ordinal - 1 + turn) % 8) + 1]
        }
    }

    /**
     * Which way the carrier points on screen, and so which way its stick throws
     * have to go. Every macro here is authored facing right, because the sheet is
     * written that way (docs/skill-moves.md); [Facing.LEFT] plays the same skill
     * mirrored -- or the explicit left sequence, where the sheet's left column is
     * not a mirror of its right one.
     *
     * This is the sheet's two-column view only. The wheel itself plays
     * [PlayerOrientation], which carries the player's actual heading; [Facing] is
     * kept because it is the pair of columns the catalogue was written in and the
     * tests name.
     */
    enum class Facing { RIGHT, LEFT }

    /**
     * What a direction is written against.
     *
     * [BODY] is the player's own body, which is what the whole sheet's right-stick
     * column is: turn the player round and the strip has to go the other way.
     * [PITCH] is the pitch itself -- an input given toward the opponent's goal,
     * which stays goalward whoever the player happens to be facing (the
     * sombrero's left stick).
     */
    enum class Frame { BODY, PITCH }

    /**
     * The pad bits a macro may press. They are the same values as
     * [NativeBridge]'s, repeated so this file and its test never need the
     * Android side; SkillMacroTest checks them against NativeBridge.
     */
    object Bits {
        const val R3 = 0x0080
        const val RB = 0x0200
        const val A = 0x1000
        const val B = 0x2000
        const val X = 0x4000
    }

    /**
     * The tuning ranges from the request, in milliseconds. A tap and a flick
     * are deliberately different lengths: a flick has to be long enough for the
     * title to see a direction, a tap only for the button edge.
     */
    object Timing {
        /** Button tap: 50-80 ms. */
        const val TAP = 65

        /** RS flick: 60-100 ms. */
        const val FLICK = 80

        /** One direction of a multi-part RS combo: 60-90 ms. */
        const val COMBO = 75

        /** A held direction (hold RS, hold R3): 120-200 ms. */
        const val HOLD = 160

        /** RS + LS held together: 120-200 ms. */
        const val BOTH = 160

        /** The LS exit that finishes a move. */
        const val EXIT = 140

        /** Neutral gap between inputs: 30-60 ms. */
        const val NEUTRAL = 45

        /** The gap inside a double tap / double click: 50-100 ms. */
        const val DOUBLE_GAP = 70
    }

    /** One held state and the gap after it. */
    class Step(
        val ms: Int,
        val rs: Dir = Dir.NONE,
        val ls: Dir = Dir.NONE,
        val buttons: Int = 0,
        val rt: Boolean = false,
        val gapMs: Int = 0,
        /** What [rs] is written against: the body, or the pitch. */
        val rsFrame: Frame = Frame.BODY,
        /** What [ls] is written against: the body, or the pitch. */
        val lsFrame: Frame = Frame.BODY,
        /**
         * Which named timing this step is: `tap`, `flick`, `leg`, `beat`,
         * `hold`, `both`, `exit`, `run`, or empty for a step no file may
         * override. [SkillTuning] replaces the milliseconds by this name, so
         * the file can move one family's hold without touching the others.
         */
        val key: String = "",
    ) {
        /** The same step with both sticks thrown the other way round the body. */
        fun mirrored(): Step = Step(ms, rs.mirror, ls.mirror, buttons, rt, gapMs, rsFrame, lsFrame, key)

        /**
         * The same step for the player's actual facing. Returns the same instance
         * when nothing changes, so an unmirrored sequence is not rewritten.
         */
        fun resolved(orientation: PlayerOrientation): Step {
            val px = orientation.padDirection(rs, rsFrame)
            val py = orientation.padDirection(ls, lsFrame)
            return if (px == rs && py == ls) this
                   else Step(ms, px, py, buttons, rt, gapMs, rsFrame, lsFrame, key)
        }
    }

    /** One skill: a name the editor shows and the steps that play it. */
    class Skill(
        val id: String,
        val name: String,
        val short: String,
        val group: String,
        val steps: List<Step>,
        /** The ability the title needs, or "" when it needs none. */
        val ability: String = "",
        /** What the player supplies, or why the entry exists, for the editor. */
        val note: String = "",
        /**
         * The left-facing sequence, written out, for the entries whose left
         * column the sheet does not leave to a mirror. Null means "mirror
         * [steps]", which is what every other skill does.
         */
        val leftSteps: List<Step>? = null,
    ) {
        /**
         * What this skill plays when the carrier faces [facing], in the sheet's
         * own two-column view.
         */
        fun stepsFor(facing: Facing): List<Step> = stepsFor(PlayerOrientation.of(facing))

        /**
         * What this skill plays for the player's actual facing.
         *
         * Resolved once per macro, never per frame: the move itself turns the
         * body, so a facing re-read mid-sequence would mirror the rest of it.
         *
         * The explicit left sequence is the sheet's 180-degree column and is used
         * only there; any other facing is the canonical sequence transformed, so a
         * body pointed down-left still plays the right move instead of falling off
         * a two-valued switch.
         */
        fun stepsFor(orientation: PlayerOrientation): List<Step> = when {
            orientation.isExactlyLeft && leftSteps != null ->
                leftSteps.map { it.resolved(orientation.asCanonical()) }
            else -> steps.map { it.resolved(orientation) }
        }
    }

    // ---- step builders -------------------------------------------------------

    /** One RS flick, then a neutral gap. */
    private fun flick(dir: Dir) =
        Step(Timing.FLICK, rs = dir, gapMs = Timing.NEUTRAL, key = "flick")

    /** One leg of a multi-part RS gesture: no gap, so it reads as one sweep. */
    private fun leg(dir: Dir) = Step(Timing.COMBO, rs = dir, key = "leg")

    /** An RS leg that is also a separation: the gap makes the next flick an edge. */
    private fun legGap(dir: Dir) = Step(Timing.COMBO, rs = dir, gapMs = Timing.NEUTRAL, key = "leg")

    /**
     * The legs of one rotation, as a sweep: a quarter circle through its own
     * diagonal, with no neutral between the legs.
     *
     * [leg] has no gap on purpose. A gap after every leg is what made the title
     * read "right, pause, up" as two separate flicks instead of one quarter
     * circle, and the sweep is the whole move.
     */
    private fun sweep(vararg dirs: Dir): List<Step> = dirs.map { leg(it) }

    /** A neutral beat with nothing held, between two gestures that follow each other. */
    private fun beat() = Step(Timing.NEUTRAL, key = "beat")

    /** The LS half the player would otherwise supply: full throw, then a gap. */
    private fun exit(dir: Dir) = Step(Timing.EXIT, ls = dir, gapMs = Timing.NEUTRAL, key = "exit")

    /** RS and LS held at the same time. */
    private fun both(rs: Dir, ls: Dir) =
        Step(Timing.BOTH, rs = rs, ls = ls, gapMs = Timing.NEUTRAL, key = "both")

    /** A button tap. */
    private fun tap(bits: Int) =
        Step(Timing.TAP, buttons = bits, gapMs = Timing.NEUTRAL, key = "tap")

    /** A button tap that starts a pair: the gap is the double-tap window. */
    private fun tapPair(bits: Int) =
        Step(Timing.TAP, buttons = bits, gapMs = Timing.DOUBLE_GAP, key = "tap")

    /** A button held for [ms], optionally with a stick direction. */
    private fun hold(ms: Int, bits: Int = 0, rt: Boolean = false,
                     rs: Dir = Dir.NONE, ls: Dir = Dir.NONE,
                     lsFrame: Frame = Frame.BODY) =
        Step(ms, rs = rs, ls = ls, buttons = bits, rt = rt, gapMs = Timing.NEUTRAL,
            lsFrame = lsFrame, key = "hold")

    /** A direction for the LS only: the player's movement, commanded by the macro. */
    private fun run(ls: Dir, ms: Int = 220) =
        Step(ms, ls = ls, gapMs = Timing.NEUTRAL, key = "run")

    /**
     * A 360-degree rotation: eight segments of [leg] plus a ninth that returns
     * to the start, which is what makes the last edge as visible as the first.
     * [clockwise] runs the other way round the ring.
     */
    private fun spin(clockwise: Boolean): List<Step> {
        val ccw = listOf(
            Dir.RIGHT, Dir.UP_RIGHT, Dir.UP, Dir.UP_LEFT,
            Dir.LEFT, Dir.DOWN_LEFT, Dir.DOWN, Dir.DOWN_RIGHT, Dir.RIGHT,
        )
        return (if (clockwise) ccw.reversed() else ccw).map { leg(it) }
    }

    // ---- the catalogue -------------------------------------------------------

    private val SKILLS: List<Skill> = listOf(

        // 1. Basic dribbling and ball control.

        Skill(
            "close-control", "CLOSE CONTROL", "CLOSE", "Dribbling",
            listOf(hold(Timing.HOLD + 240, rt = true, ls = Dir.UP)),
            note = "hold RT and steer with the LS; the macro holds RT with the ball at the feet",
        ),
        Skill(
            "sprint-dribble", "SPRINT DRIBBLE", "SPRINT", "Dribbling",
            listOf(hold(Timing.HOLD + 240, bits = Bits.RB, ls = Dir.UP)),
            note = "hold RB and steer with the LS",
        ),
        Skill(
            "speed-burst", "SPEED BURST", "BURST", "Dribbling",
            listOf(
                tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.UP),
            ),
            // Same RB x2 as the Nutmeg on purpose: one double-tap, and the LS
            // direction the player gives chooses the burst. Both ids stay.
            note = "double-tap RB while the LS points where the burst should go",
        ),
        Skill(
            "knock-forward", "KNOCK BALL FORWARD", "KNOCK", "Dribbling",
            // The 2017 manual's Knock-on is RT, then the LS -- one step, not the
            // three this entry used to hold (a flick of the RS that the game does
            // not list here, then a second RT+LS hold). docs/skill-moves.md,
            // row 51.
            listOf(
                hold(Timing.HOLD, rt = true),
                run(Dir.UP),
            ),
            note = "hold RT, then push the LS where the knock should go; stationary, for the next touch",
        ),
        Skill(
            "stop-face-goal", "STOP BALL (FACE GOAL)", "STOP-G", "Dribbling",
            listOf(tap(Bits.RB)),
            note = "release the LS and tap RB",
        ),
        Skill(
            "stop-face-opponent", "STOP BALL (FACE OPPONENT)", "STOP-O", "Dribbling",
            listOf(hold(Timing.TAP, rt = true)),
            note = "release the LS and tap RT",
        ),
        Skill(
            "let-ball-run", "LET BALL RUN", "RUN-ON", "Dribbling",
            listOf(hold(Timing.HOLD + 200, bits = Bits.RB)),
            note = "hold RB with the LS neutral before the pass arrives",
        ),
        Skill(
            "nutmeg", "NUTMEG / RUN AROUND", "NUTMEG", "Dribbling",
            listOf(tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.UP)),
            // The same RB x2 as the Speed Burst above, deliberately: the title
            // reads one double-tap and the player's LS direction picks the move
            // (FEINT_KIND_NUTMEG versus FEINT_KIND_BURST), so both ids stay and
            // compile to the same frames (docs/skill-moves.md, rows 46 and 53).
            note = "double-tap RB with the LS toward the opponent",
        ),
        Skill(
            "fake-shot", "FAKE SHOT / FAKE PASS", "FAKE", "Dribbling",
            listOf(tap(Bits.X), tap(Bits.A), run(Dir.UP)),
            note = "X (or B), then A with the LS in the direction to fake",
        ),

        // 2. Flicks and receiving skills.

        Skill(
            "rainbow-flick", "RAINBOW FLICK", "RBNB", "Flicks",
            listOf(
                Step(Timing.TAP, buttons = Bits.R3, gapMs = Timing.DOUBLE_GAP),
                Step(Timing.TAP, buttons = Bits.R3, gapMs = Timing.NEUTRAL),
            ),
            note = "two clicks of R3",
        ),
        Skill(
            "sombrero", "SOMBRERO", "SOMB", "Flicks",
            // The left stick is toward the opponent's goal, not against the body:
            // the same input whoever the player is facing, and the one entry here
            // that is resolved from the team's attacking side (Frame.PITCH).
            listOf(hold(Timing.HOLD, bits = Bits.R3, ls = Dir.RIGHT, lsFrame = Frame.PITCH)),
            ability = "Sombrero",
            note = "hold R3 with the LS toward the opponent's goal, stationary or receiving",
        ),
        // A flick and a release, and nothing after it: the sheet asks for no
        // left-stick exit on either body feint, so the macro must not add one.
        Skill(
            "body-feint-up", "BODY FEINT UP", "FEINT-U", "Flicks",
            listOf(flick(Dir.UP)),
            note = "flick the RS up and release; no left-stick exit",
        ),
        Skill(
            "body-feint-down", "BODY FEINT DOWN", "FEINT-D", "Flicks",
            listOf(flick(Dir.DOWN)),
            note = "flick the RS down and release; no left-stick exit",
        ),
        Skill(
            "double-touch-up", "DOUBLE TOUCH UP", "DBL-U", "Flicks",
            listOf(flick(Dir.UP), exit(Dir.RIGHT)),
        ),
        Skill(
            "double-touch-down", "DOUBLE TOUCH DOWN", "DBL-D", "Flicks",
            listOf(flick(Dir.DOWN), exit(Dir.RIGHT)),
        ),
        Skill(
            "inside-double-touch-up", "INSIDE DOUBLE TOUCH UP", "INSD-U", "Flicks",
            listOf(flick(Dir.DOWN), exit(Dir.UP)),
        ),
        Skill(
            "inside-double-touch-down", "INSIDE DOUBLE TOUCH DOWN", "INSD-D", "Flicks",
            listOf(flick(Dir.UP), exit(Dir.DOWN)),
        ),

        // 3. Step overs.

        // One unbroken quarter circle: the sweep has no neutral inside it, so
        // the title sees a rotation rather than two flicks one after the other.
        Skill(
            "step-over-up", "STEP OVER UP", "STEP-U", "Step overs",
            sweep(Dir.RIGHT, Dir.UP_RIGHT, Dir.UP) + exit(Dir.UP_RIGHT),
            note = "a quarter circle from right to up, then the diagonal exit",
        ),
        Skill(
            "step-over-down", "STEP OVER DOWN", "STEP-D", "Step overs",
            sweep(Dir.RIGHT, Dir.DOWN_RIGHT, Dir.DOWN) + exit(Dir.DOWN_RIGHT),
            note = "a quarter circle from right to down, then the diagonal exit",
        ),
        Skill(
            "reverse-step-over-up", "REVERSE STEP OVER UP", "RSTEP-U", "Step overs",
            sweep(Dir.UP, Dir.UP_RIGHT, Dir.RIGHT) + exit(Dir.UP_RIGHT),
            note = "a quarter circle from up to right",
        ),
        Skill(
            "reverse-step-over-down", "REVERSE STEP OVER DOWN", "RSTEP-D", "Step overs",
            sweep(Dir.DOWN, Dir.DOWN_RIGHT, Dir.RIGHT) + exit(Dir.DOWN_RIGHT),
            note = "a quarter circle from down to right",
        ),
        Skill(
            "multiple-step-overs", "MULTIPLE STEP OVERS", "MSTEP", "Step overs",
            // Right to down, then the half circle down to right to up: one sweep
            // with no neutral inside it, which is what makes it "multiple".
            sweep(
                Dir.RIGHT, Dir.DOWN_RIGHT, Dir.DOWN, Dir.DOWN_RIGHT, Dir.RIGHT, Dir.UP_RIGHT, Dir.UP,
            ) + exit(Dir.UP_RIGHT),
            note = "two step-over cycles, then the diagonal exit",
        ),

        // 4. Roulette and spin skills.

        Skill(
            "roulette-up", "ROULETTE UP", "ROUL-U", "Spins",
            spin(clockwise = false) + exit(Dir.RIGHT),
            note = "360 counter-clockwise, then the LS right or up-right",
        ),
        Skill(
            "roulette-down", "ROULETTE DOWN", "ROUL-D", "Spins",
            spin(clockwise = true) + exit(Dir.RIGHT),
            note = "360 clockwise, then the LS right or down-right",
        ),
        Skill(
            "half-roulette-up", "HALF ROULETTE UP", "HROUL-U", "Spins",
            // A half circle is one gesture too: continuous through the diagonals,
            // then the exit. A neutral between the legs would be two flicks.
            sweep(Dir.LEFT, Dir.UP_LEFT, Dir.UP, Dir.UP_RIGHT, Dir.RIGHT) + exit(Dir.RIGHT),
            // Unresolved: the 2017 command list has no half roulette, and the
            // executable has no half-turn feint kind this was checked against.
            // The entry is kept because a saved layout stores its index; it plays
            // the half circle this app has always played, which is not claimed
            // to be the title's own command (docs/skill-moves.md).
            note = "half a circle through the top, then the LS right; not established as a 2017 command",
        ),
        Skill(
            "half-roulette-down", "HALF ROULETTE DOWN", "HROUL-D", "Spins",
            sweep(Dir.LEFT, Dir.DOWN_LEFT, Dir.DOWN, Dir.DOWN_RIGHT, Dir.RIGHT) + exit(Dir.RIGHT),
            // Unresolved, exactly as the Up entry above: kept for saved layouts.
            note = "half a circle through the bottom, then the LS right; not established as a 2017 command",
        ),
        Skill(
            "mcgeady-up", "McGEADY SPIN UP", "MCG-U", "Spins",
            spin(clockwise = false) + exit(Dir.UP),
            ability = "Marseille Turn",
            note = "the spin's RS sequence, then the LS up",
        ),
        Skill(
            "mcgeady-down", "McGEADY SPIN DOWN", "MCG-D", "Spins",
            spin(clockwise = true) + exit(Dir.DOWN),
            ability = "Marseille Turn",
            note = "the spin's RS sequence, then the LS down",
        ),

        // 5. Directional skills.

        Skill(
            "ronaldo-chop-up", "RONALDO CHOP UP", "CHOP-U", "Directional",
            listOf(flick(Dir.RIGHT), exit(Dir.UP)),
        ),
        Skill(
            "ronaldo-chop-down", "RONALDO CHOP DOWN", "CHOP-D", "Directional",
            listOf(flick(Dir.RIGHT), exit(Dir.DOWN)),
        ),
        Skill(
            "elastico", "ELASTICO", "ELAS", "Directional",
            listOf(flick(Dir.DOWN_RIGHT), exit(Dir.UP_RIGHT)),
            ability = "Flip Flap",
        ),
        Skill(
            "reverse-elastico", "REVERSE ELASTICO", "R.ELAS", "Directional",
            listOf(flick(Dir.UP_RIGHT), exit(Dir.DOWN_RIGHT)),
            ability = "Flip Flap",
        ),
        Skill(
            "hocus-pocus", "HOCUS POCUS", "HOCUS", "Directional",
            listOf(flick(Dir.UP_LEFT), exit(Dir.DOWN_RIGHT)),
            ability = "Flip Flap",
            note = "the title gates this on the Flip Flap ability (verify per squad)",
        ),
        Skill(
            "drag-back-up", "DRAG BACK UP", "DRAG-U", "Directional",
            listOf(flick(Dir.DOWN), exit(Dir.LEFT)),
        ),
        Skill(
            "drag-back-down", "DRAG BACK DOWN", "DRAG-D", "Directional",
            listOf(flick(Dir.UP), exit(Dir.LEFT)),
        ),
        // The Scotch Move / Draw and Close family is the one place the sheet's
        // left column is not a plain mirror: run the other way and the two swap
        // their vertical exit (Scotch Move throws the LS up, Draw and Close
        // down). Both are written out rather than flipped, so the entries carry
        // the sheet's own left-facing rows even if the two are split apart later.
        Skill(
            "l-feint-up", "DRAW & OPEN / L-FEINT UP", "LFEINT-U", "Directional",
            listOf(both(Dir.LEFT, Dir.UP)),
            // No ability: RS ← then LS ↑ is Draw and Close on every player, and
            // only its LS ↓ neighbour is the Scotch Move (row 11), so claiming
            // one here gated Draw and Close behind a skill it does not need
            // (docs/skill-moves.md, row 9).
            note = "flick the RS across the body, then the LS up out of it",
            leftSteps = listOf(both(Dir.RIGHT, Dir.UP)),
        ),
        Skill(
            "l-feint-down", "DRAW & OPEN / L-FEINT DOWN", "LFEINT-D", "Directional",
            listOf(both(Dir.LEFT, Dir.DOWN)),
            ability = "Scotch Move",
            note = "flick the RS across the body, then the LS out of it",
            leftSteps = listOf(both(Dir.RIGHT, Dir.DOWN)),
        ),
        Skill(
            "cruyff-up", "CRUYFF TURN UP", "CRUYFF-U", "Directional",
            // X then A, then the LS on the diagonal away from the opponent;
            // the title gates it on Cut Behind & Turn (docs/skill-moves.md,
            // row 43), which this entry used to leave off.
            listOf(tap(Bits.X), tap(Bits.A), run(Dir.UP_LEFT)),
            ability = "Cut Behind & Turn",
        ),
        Skill(
            "cruyff-down", "CRUYFF TURN DOWN", "CRUYFF-D", "Directional",
            listOf(tap(Bits.X), tap(Bits.A), run(Dir.DOWN_LEFT)),
            ability = "Cut Behind & Turn",
        ),

        // 6. Skill combinations.

        Skill(
            "double-touch-burst-up", "DOUBLE TOUCH UP -> BURST", "DBL-BRST", "Combos",
            listOf(flick(Dir.UP), exit(Dir.RIGHT), tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.UP_RIGHT)),
        ),
        Skill(
            "double-touch-burst-down", "DOUBLE TOUCH DOWN -> BURST", "DBL-BR-D", "Combos",
            listOf(flick(Dir.DOWN), exit(Dir.RIGHT), tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.DOWN_RIGHT)),
        ),
        Skill(
            "step-over-combo-up", "STEP OVER COMBO UP", "STEP-C-U", "Combos",
            sweep(Dir.RIGHT, Dir.UP_RIGHT, Dir.UP) + beat() +
                sweep(Dir.RIGHT, Dir.UP_RIGHT, Dir.UP) + exit(Dir.UP_RIGHT),
            note = "two quarter circles, each one unbroken",
        ),
        Skill(
            "step-over-combo-down", "STEP OVER COMBO DOWN", "STEP-C-D", "Combos",
            sweep(Dir.RIGHT, Dir.DOWN_RIGHT, Dir.DOWN) + beat() +
                sweep(Dir.RIGHT, Dir.DOWN_RIGHT, Dir.DOWN) + exit(Dir.DOWN_RIGHT),
            note = "two quarter circles, each one unbroken",
        ),
        Skill(
            "fake-chop-up", "FAKE SHOT -> CHOP UP", "FKE-CH-U", "Combos",
            listOf(tap(Bits.X), tap(Bits.A), flick(Dir.RIGHT), exit(Dir.UP)),
        ),
        Skill(
            "fake-chop-down", "FAKE SHOT -> CHOP DOWN", "FKE-CH-D", "Combos",
            listOf(tap(Bits.X), tap(Bits.A), flick(Dir.RIGHT), exit(Dir.DOWN)),
        ),
        Skill(
            "shield-drag-turn-up", "SHIELD -> DRAG BACK -> TURN UP", "SHIELD-U", "Combos",
            listOf(
                hold(Timing.HOLD, rt = true, ls = Dir.UP),
                flick(Dir.DOWN), exit(Dir.LEFT), run(Dir.UP_RIGHT),
            ),
        ),
        Skill(
            "shield-drag-turn-down", "SHIELD -> DRAG BACK -> TURN DOWN", "SHIELD-D", "Combos",
            listOf(
                hold(Timing.HOLD, rt = true, ls = Dir.DOWN),
                flick(Dir.UP), exit(Dir.LEFT), run(Dir.DOWN_RIGHT),
            ),
        ),
        Skill(
            "roulette-burst-up", "ROULETTE UP -> BURST", "ROL-BR-U", "Combos",
            spin(clockwise = false) + listOf(exit(Dir.RIGHT), tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.UP)),
        ),
        Skill(
            "roulette-burst-down", "ROULETTE DOWN -> BURST", "ROL-BR-D", "Combos",
            spin(clockwise = true) + listOf(exit(Dir.RIGHT), tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.DOWN)),
        ),
        Skill(
            "knock-nutmeg-burst", "KNOCK FORWARD -> NUTMEG", "KNK-NUT", "Combos",
            listOf(
                hold(Timing.FLICK + 40, rt = true),
                flick(Dir.RIGHT),
                tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.UP),
            ),
            note = "the burst goes through the gap the knock opened",
        ),
    )

    /**
     * The short name a skill button, a list row and the guide show.
     *
     * A label is a name and nothing else: no button combination, no direction
     * and no timing. Those belong to [describe] and to docs/skill-moves.md, and
     * putting them in a label is what made the rows wider than the screen and
     * the four-sector ring unreadable. The full `name` stays the catalogue's
     * own (it carries the family a shared mapping belongs to); this is the part
     * that has to fit in a button.
     */
    private val LABELS: Map<String, String> = linkedMapOf(
        // 1. Dribbling and ball control.
        "close-control" to "Close Control",
        "sprint-dribble" to "Sprint Dribble",
        "speed-burst" to "Speed Burst",
        "knock-forward" to "Knock Forward",
        "stop-face-goal" to "Stop Ball Goal",
        "stop-face-opponent" to "Stop Ball Opp",
        "let-ball-run" to "Let Ball Run",
        "nutmeg" to "Nutmeg",
        "fake-shot" to "Fake Shot",
        // 2. Flicks.
        "rainbow-flick" to "Rainbow Flick",
        "sombrero" to "Sombrero",
        "body-feint-up" to "Body Feint Up",
        "body-feint-down" to "Body Feint Down",
        "double-touch-up" to "Double Touch Up",
        "double-touch-down" to "Double Touch Down",
        "inside-double-touch-up" to "Inside Touch Up",
        "inside-double-touch-down" to "Inside Touch Down",
        // 3. Step overs.
        "step-over-up" to "Step Over Up",
        "step-over-down" to "Step Over Down",
        "reverse-step-over-up" to "Reverse Step Up",
        "reverse-step-over-down" to "Reverse Step Down",
        "multiple-step-overs" to "Multiple Steps",
        // 4. Spins.
        "roulette-up" to "Roulette Up",
        "roulette-down" to "Roulette Down",
        "half-roulette-up" to "Half Roulette Up",
        "half-roulette-down" to "Half Roulette Down",
        "mcgeady-up" to "McGeady Up",
        "mcgeady-down" to "McGeady Down",
        // 5. Directional skills.
        "ronaldo-chop-up" to "Ronaldo Chop Up",
        "ronaldo-chop-down" to "Ronaldo Chop Down",
        "elastico" to "Elastico",
        "reverse-elastico" to "Reverse Elastico",
        "hocus-pocus" to "Hocus Pocus",
        "drag-back-up" to "Drag Back Up",
        "drag-back-down" to "Drag Back Down",
        "l-feint-up" to "L-Feint Up",
        "l-feint-down" to "L-Feint Down",
        "cruyff-up" to "Cruyff Turn Up",
        "cruyff-down" to "Cruyff Turn Down",
        // 6. Combinations.
        "double-touch-burst-up" to "Touch → Burst Up",
        "double-touch-burst-down" to "Touch → Burst Down",
        "step-over-combo-up" to "Step Over Combo Up",
        "step-over-combo-down" to "Step Over Combo Down",
        "fake-chop-up" to "Fake Shot → Chop Up",
        "fake-chop-down" to "Fake Shot → Chop Down",
        "shield-drag-turn-up" to "Shield → Drag Up",
        "shield-drag-turn-down" to "Shield → Drag Down",
        "roulette-burst-up" to "Roulette → Burst Up",
        "roulette-burst-down" to "Roulette → Burst Down",
        "knock-nutmeg-burst" to "Knock → Nutmeg",
    )

    /** The catalogue, in the order a saved layout stores. */
    val all: List<Skill> get() = SKILLS

    val COUNT: Int get() = SKILLS.size

    fun valid(index: Int): Boolean = index in SKILLS.indices

    fun at(index: Int): Skill? = SKILLS.getOrNull(index)

    fun name(index: Int): String = at(index)?.name ?: "—"

    fun short(index: Int): String = at(index)?.short ?: ""

    /** The compact name a button or a list row shows: no instructions in it. */
    fun label(index: Int): String {
        val skill = at(index) ?: return "—"
        return LABELS[skill.id] ?: skill.name
    }

    /**
     * The name a wheel sector shows: the same one the skill picker lists, so a
     * thumb on the ring can read the move before it lifts. The sector wraps it
     * with [WheelLabel]; nothing here abbreviates it to a code or a number.
     */
    fun wheelName(index: Int): String = label(index)

    fun hint(index: Int): String = at(index)?.note ?: ""

    fun ability(index: Int): String = at(index)?.ability ?: ""

    fun group(index: Int): String = at(index)?.group ?: ""

    /** The index of a skill id, or -1. Used by the migration and the tests. */
    fun indexOfId(id: String): Int = SKILLS.indexOfFirst { it.id == id }

    /** Every group name, in catalogue order, for the editor's headings. */
    fun groups(): List<String> = SKILLS.map { it.group }.distinct()

    /** The skills of one group, as indices. */
    fun inGroup(group: String): List<Int> =
        SKILLS.indices.filter { SKILLS[it].group == group }

    /**
     * The whole mapping behind one entry, for the editor's details page.
     *
     * This is what the short label leaves out and what checking a move needs:
     * the catalogue's own name, the ability the title gates the move on, what
     * the player supplies, and every step of the macro with its length. The
     * steps are the compiled macro's own data, so nothing here can drift from
     * what [SkillMacro] plays. English like the notes and the move names, not
     * translated prose, for the same reason.
     */
    fun describe(index: Int): String {
        val skill = at(index) ?: return ""
        val lines = ArrayList<String>(16)
        lines += label(index)
        lines += "Full name: ${skill.name}"
        lines += "Group: ${skill.group}"
        if (skill.ability.isNotEmpty()) lines += "Ability: ${skill.ability}"
        if (skill.note.isNotEmpty()) lines += skill.note
        if (skill.leftSteps != null) {
            lines += "Left-facing: its own sequence, not a mirror of this one."
        }
        lines += ""
        lines += "Sequence:"
        skill.steps.forEachIndexed { number, step ->
            val parts = ArrayList<String>(5)
            if (step.rs != Dir.NONE) parts += "RS " + direction(step.rs)
            if (step.ls != Dir.NONE) parts += "LS " + direction(step.ls)
            val bits = buttons(step.buttons)
            if (bits.isNotEmpty()) parts += bits
            if (step.rt) parts += "RT"
            if (parts.isEmpty()) parts += "neutral"
            val gap = if (step.gapMs > 0) ", then ${step.gapMs} ms neutral" else ""
            lines += "${number + 1}. ${parts.joinToString(" + ")} — ${step.ms} ms$gap"
        }
        return lines.joinToString("\n")
    }

    /** A direction in words, for [describe]. */
    private fun direction(dir: Dir): String = when (dir) {
        Dir.RIGHT -> "right"
        Dir.UP_RIGHT -> "up-right"
        Dir.UP -> "up"
        Dir.UP_LEFT -> "up-left"
        Dir.LEFT -> "left"
        Dir.DOWN_LEFT -> "down-left"
        Dir.DOWN -> "down"
        Dir.DOWN_RIGHT -> "down-right"
        Dir.NONE -> "neutral"
    }

    /** The pad bits a step holds, as the pad names them, for [describe]. */
    private fun buttons(bits: Int): String {
        if (bits == 0) return ""
        val names = ArrayList<String>(5)
        if (bits and Bits.R3 != 0) names += "R3"
        if (bits and Bits.RB != 0) names += "RB"
        if (bits and Bits.A != 0) names += "A"
        if (bits and Bits.B != 0) names += "B"
        if (bits and Bits.X != 0) names += "X"
        return names.joinToString(" + ")
    }

    /**
     * The old native table's indices (runtime/skill_moves.h) as this catalogue's,
     * so a layout saved before the macros moved into the app keeps its moves.
     * The old table played only the RS half; the major exit is the one the sheet
     * names first for that family.
     */
    fun fromNativeIndex(index: Int): Int = when (index) {
        0 -> indexOfId("double-touch-up")
        1 -> indexOfId("roulette-up")
        2 -> indexOfId("rainbow-flick")
        3 -> indexOfId("drag-back-up")
        4 -> indexOfId("body-feint-up")
        5 -> indexOfId("step-over-up")
        6 -> indexOfId("ronaldo-chop-up")
        7 -> indexOfId("elastico")
        8 -> indexOfId("l-feint-up")
        9 -> indexOfId("hocus-pocus")
        10 -> indexOfId("reverse-elastico")
        11 -> indexOfId("reverse-step-over-up")
        12 -> indexOfId("multiple-step-overs")
        13 -> indexOfId("sombrero")
        14 -> indexOfId("nutmeg")
        else -> -1
    }

    /**
     * The sectors the two shipped skill buttons start with: four per button,
     * indexed right, up, left, down. They are spread across the groups so both
     * buttons are useful without opening the editor.
     */
    val DEFAULT_WHEEL: IntArray = intArrayOf(
        indexOfId("roulette-up"),
        indexOfId("step-over-up"),
        indexOfId("drag-back-up"),
        indexOfId("body-feint-down"),
    )

    val DEFAULT_WHEEL_TWO: IntArray = intArrayOf(
        indexOfId("rainbow-flick"),
        indexOfId("sombrero"),
        indexOfId("elastico"),
        indexOfId("nutmeg"),
    )
}
