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
        DOWN_RIGHT(0.7071f, -0.7071f),
    }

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
    )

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
    )

    // ---- step builders -------------------------------------------------------

    /** One RS flick, then a neutral gap. */
    private fun flick(dir: Dir) = Step(Timing.FLICK, rs = dir, gapMs = Timing.NEUTRAL)

    /** One leg of a multi-part RS gesture: no gap, so it reads as one sweep. */
    private fun leg(dir: Dir) = Step(Timing.COMBO, rs = dir)

    /** An RS leg that is also a separation: the gap makes the next flick an edge. */
    private fun legGap(dir: Dir) = Step(Timing.COMBO, rs = dir, gapMs = Timing.NEUTRAL)

    /** The LS half the player would otherwise supply: full throw, then a gap. */
    private fun exit(dir: Dir) = Step(Timing.EXIT, ls = dir, gapMs = Timing.NEUTRAL)

    /** RS and LS held at the same time. */
    private fun both(rs: Dir, ls: Dir) = Step(Timing.BOTH, rs = rs, ls = ls, gapMs = Timing.NEUTRAL)

    /** A button tap. */
    private fun tap(bits: Int) = Step(Timing.TAP, buttons = bits, gapMs = Timing.NEUTRAL)

    /** A button tap that starts a pair: the gap is the double-tap window. */
    private fun tapPair(bits: Int) = Step(Timing.TAP, buttons = bits, gapMs = Timing.DOUBLE_GAP)

    /** A button held for [ms], optionally with a stick direction. */
    private fun hold(ms: Int, bits: Int = 0, rt: Boolean = false,
                     rs: Dir = Dir.NONE, ls: Dir = Dir.NONE) =
        Step(ms, rs = rs, ls = ls, buttons = bits, rt = rt, gapMs = Timing.NEUTRAL)

    /** A direction for the LS only: the player's movement, commanded by the macro. */
    private fun run(ls: Dir, ms: Int = 220) = Step(ms, ls = ls, gapMs = Timing.NEUTRAL)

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
            note = "double-tap RB while the LS points where the burst should go",
        ),
        Skill(
            "knock-forward", "KNOCK BALL FORWARD", "KNOCK", "Dribbling",
            listOf(
                hold(Timing.FLICK + 40, rt = true),
                flick(Dir.RIGHT),
                hold(Timing.EXIT, rt = true, ls = Dir.UP),
            ),
            note = "hold RT and flick the RS right; the LS carries the touch",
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
            listOf(hold(Timing.HOLD, bits = Bits.R3, ls = Dir.UP)),
            ability = "Sombrero",
            note = "hold R3 with the LS toward the opponent, stationary or receiving",
        ),
        Skill(
            "body-feint-up", "BODY FEINT UP", "FEINT-U", "Flicks",
            listOf(flick(Dir.UP), exit(Dir.UP_RIGHT)),
        ),
        Skill(
            "body-feint-down", "BODY FEINT DOWN", "FEINT-D", "Flicks",
            listOf(flick(Dir.DOWN), exit(Dir.DOWN_RIGHT)),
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

        Skill(
            "step-over-up", "STEP OVER UP", "STEP-U", "Step overs",
            listOf(legGap(Dir.RIGHT), legGap(Dir.UP), exit(Dir.UP_RIGHT)),
        ),
        Skill(
            "step-over-down", "STEP OVER DOWN", "STEP-D", "Step overs",
            listOf(legGap(Dir.RIGHT), legGap(Dir.DOWN), exit(Dir.DOWN_RIGHT)),
        ),
        Skill(
            "reverse-step-over-up", "REVERSE STEP OVER UP", "RSTEP-U", "Step overs",
            listOf(legGap(Dir.UP), legGap(Dir.RIGHT), exit(Dir.UP_RIGHT)),
        ),
        Skill(
            "reverse-step-over-down", "REVERSE STEP OVER DOWN", "RSTEP-D", "Step overs",
            listOf(legGap(Dir.DOWN), legGap(Dir.RIGHT), exit(Dir.DOWN_RIGHT)),
        ),
        Skill(
            "multiple-step-overs", "MULTIPLE STEP OVERS", "MSTEP", "Step overs",
            listOf(
                legGap(Dir.RIGHT), leg(Dir.UP), leg(Dir.RIGHT), legGap(Dir.UP),
                exit(Dir.UP_RIGHT),
            ),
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
            listOf(legGap(Dir.LEFT), legGap(Dir.UP), legGap(Dir.RIGHT), exit(Dir.RIGHT)),
        ),
        Skill(
            "half-roulette-down", "HALF ROULETTE DOWN", "HROUL-D", "Spins",
            listOf(legGap(Dir.LEFT), legGap(Dir.DOWN), legGap(Dir.RIGHT), exit(Dir.RIGHT)),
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
        Skill(
            "l-feint-up", "DRAW & OPEN / L-FEINT UP", "LFEINT-U", "Directional",
            listOf(both(Dir.LEFT, Dir.UP)),
            ability = "Scotch Move",
        ),
        Skill(
            "l-feint-down", "DRAW & OPEN / L-FEINT DOWN", "LFEINT-D", "Directional",
            listOf(both(Dir.LEFT, Dir.DOWN)),
            ability = "Scotch Move",
        ),
        Skill(
            "cruyff-up", "CRUYFF TURN UP", "CRUYFF-U", "Directional",
            listOf(tap(Bits.X), tap(Bits.A), run(Dir.UP_LEFT)),
        ),
        Skill(
            "cruyff-down", "CRUYFF TURN DOWN", "CRUYFF-D", "Directional",
            listOf(tap(Bits.X), tap(Bits.A), run(Dir.DOWN_LEFT)),
        ),

        // 6. Skill combinations.

        Skill(
            "double-touch-burst-up", "DOUBLE TOUCH UP -> BURST", "DBL-BURST", "Combos",
            listOf(flick(Dir.UP), exit(Dir.RIGHT), tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.UP_RIGHT)),
        ),
        Skill(
            "double-touch-burst-down", "DOUBLE TOUCH DOWN -> BURST", "DBL-BURST-D", "Combos",
            listOf(flick(Dir.DOWN), exit(Dir.RIGHT), tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.DOWN_RIGHT)),
        ),
        Skill(
            "step-over-combo-up", "STEP OVER COMBO UP", "STEPCOMBO-U", "Combos",
            listOf(
                legGap(Dir.RIGHT), leg(Dir.UP), leg(Dir.UP), legGap(Dir.RIGHT),
                exit(Dir.UP_RIGHT),
            ),
        ),
        Skill(
            "step-over-combo-down", "STEP OVER COMBO DOWN", "STEPCOMBO-D", "Combos",
            listOf(
                legGap(Dir.RIGHT), leg(Dir.DOWN), leg(Dir.DOWN), legGap(Dir.RIGHT),
                exit(Dir.DOWN_RIGHT),
            ),
        ),
        Skill(
            "fake-chop-up", "FAKE SHOT -> CHOP UP", "FAKE-CHOP-U", "Combos",
            listOf(tap(Bits.X), tap(Bits.A), flick(Dir.RIGHT), exit(Dir.UP)),
        ),
        Skill(
            "fake-chop-down", "FAKE SHOT -> CHOP DOWN", "FAKE-CHOP-D", "Combos",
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
            "roulette-burst-up", "ROULETTE UP -> BURST", "ROUL-BURST", "Combos",
            spin(clockwise = false) + listOf(exit(Dir.RIGHT), tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.UP)),
        ),
        Skill(
            "roulette-burst-down", "ROULETTE DOWN -> BURST", "ROUL-BURST-D", "Combos",
            spin(clockwise = true) + listOf(exit(Dir.RIGHT), tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.DOWN)),
        ),
        Skill(
            "knock-nutmeg-burst", "KNOCK FORWARD -> NUTMEG", "KNOCK-NUT", "Combos",
            listOf(
                hold(Timing.FLICK + 40, rt = true),
                flick(Dir.RIGHT),
                tapPair(Bits.RB), tapPair(Bits.RB), run(Dir.UP),
            ),
            note = "the burst goes through the gap the knock opened",
        ),
    )

    /** The catalogue, in the order a saved layout stores. */
    val all: List<Skill> get() = SKILLS

    val COUNT: Int get() = SKILLS.size

    fun valid(index: Int): Boolean = index in SKILLS.indices

    fun at(index: Int): Skill? = SKILLS.getOrNull(index)

    fun name(index: Int): String = at(index)?.name ?: "—"

    fun short(index: Int): String = at(index)?.short ?: ""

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
