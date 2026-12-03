package com.pes2017.recomp

/**
 * The ten families of PES 2017 dribbling skill, as the catalogue covers them.
 *
 * The families are the sheet's rows (docs/skill-moves.md, "Verification
 * table"): one family is one right-stick gesture whose left-stick exit (or
 * ability, or player) picks the animation. Every id below is a
 * [SkillCatalog] id, and the note is why a family has fewer entries than the
 * names it answers for -- never an invented macro for a name the title does
 * not list.
 *
 * Pure Kotlin: no Android type is reached from here, so [SkillFamilyTest] can
 * read every family on the host.
 */
object SkillFamilies {

    /** One family: its own id, the name it answers for, its catalogue entries. */
    class Family(
        val id: String,
        val name: String,
        val ids: List<String>,
        /** Why it has these entries, for the editor and the tests. */
        val note: String = "",
    ) {
        /** The catalogue indices, in catalogue order. */
        val indices: List<Int> get() = ids.map { SkillCatalog.indexOfId(it) }

        /** The skills, resolved; a missing id is a failing test, not a silent skip. */
        fun skills(): List<SkillCatalog.Skill> = ids.map { entry ->
            val index = SkillCatalog.indexOfId(entry)
            require(index >= 0) { "$id names $entry, which the catalogue does not have" }
            SkillCatalog.at(index)!!
        }
    }

    val ALL: List<Family> = listOf(

        // 1. Body feints. The sheet asks for no left-stick exit on either
        // one: a flick up or down is the whole move.
        Family(
            "body-feint", "Body Feint / Gambetta",
            listOf("body-feint-up", "body-feint-down"),
            note = "RS up or down, released; the player steers as normal",
        ),

        // 2. Double touch, inside double touch and behind. The same pair of
        // flicks; the player's LS picks double touch (right), inside (up) or
        // behind (up-left), which is why they share these two entries.
        Family(
            "double-touch", "Double Touch / Inside Double Touch / Behind",
            listOf(
                "double-touch-up", "double-touch-down",
                "inside-double-touch-up", "inside-double-touch-down",
            ),
            note = "RS up/down, then the player's LS: right, up (inside) or up-left (behind)",
        ),

        // 3. Ronaldo chop. One RS right, held a moment (the sheet is explicit
        // that the second arrow is not in the game), then the LS picks up or
        // down.
        Family(
            "ronaldo-chop", "Ronaldo Chop",
            listOf("ronaldo-chop-up", "ronaldo-chop-down"),
            note = "one RS right, then the player's LS up or down",
        ),

        // 4. Scotch Move / Draw and Close / Inside Bounce. One RS left, then
        // the LS picks the animation; this is the one family the sheet's left
        // column doesn't leave to a mirror, so both columns are written out.
        Family(
            "scotch", "Scotch Move / Inside Bounce / Draw & Close",
            listOf("l-feint-up", "l-feint-down"),
            note = "RS left, then the player's LS: down (Scotch), right (bounce), up (close)",
        ),

        // 5. Elastico / Flip Flap / Reverse / Hocus Pocus. Three distinct
        // right-stick halves; "In and Out" and "Out and In" share the first
        // two, and only the player's LS tells them apart.
        Family(
            "elastico", "Elastico / Flip Flap / Reverse / Hocus Pocus",
            listOf("elastico", "reverse-elastico", "hocus-pocus"),
            note = "three RS halves; In and Out / Out and In share the first two",
        ),

        // 6. Step overs, including the reverse and the multiple. The RS is one
        // unbroken quarter or half circle; the step over and the reverse ones
        // take a diagonal exit, the multiple does not.
        Family(
            "step-over", "Step Over Feints",
            listOf(
                "step-over-up", "step-over-down",
                "reverse-step-over-up", "reverse-step-over-down",
                "multiple-step-overs",
            ),
            note = "one unbroken sweep; the reader's direction is down-right for the quarter circles",
        ),

        // 7. Marseille Turn / Spin / McGeady Spin, and their halves. All of
        // them are the same 360 or half circle; the LS exit picks the name
        // and the ability gates the Marseille ones.
        Family(
            "spin", "Marseille Turn / Spin / McGeady Spin",
            listOf(
                "roulette-up", "roulette-down",
                "half-roulette-up", "half-roulette-down",
                "mcgeady-up", "mcgeady-down",
            ),
            note = "the 360 and the half circle, then the player's LS; McGeady needs Marseille Turn",
        ),

        // 8. Sombrero / Bergkamp Flick. The sheet gives the two the same
        // input (hold R3, then the LS toward the opponent), so this is one
        // entry, and that LS is the one input written against the pitch
        // rather than the body.
        Family(
            "sombrero", "Sombrero / Bergkamp Flick",
            listOf("sombrero"),
            note = "hold R3, LS toward the opponent's goal; stationary, needs Sombrero",
        ),

        // 9. Pre-receive flick / Dummy. The dummy is the catalogue's "let the
        // ball run": hold RB with the LS centred, before the pass arrives.
        // The pre-receive *flick* (hold R3 as the ball comes) is the player's
        // own R3 control, and the sheet marks it as no macro -- that is why
        // there is no entry for it here, rather than an invented one.
        Family(
            "pre-receive", "Pre-receive Flick / Dummy",
            listOf("let-ball-run"),
            note = "the dummy is RB held with the LS centred; the R3 pre-receive flick is the player's",
        ),

        // 10. Kick feint / Cruyff Turn / Fake Rabona. X then A; the LS after
        // it picks the animation, and the ability gates the Cruyff and the
        // Rabona. The sheet gives the kick feint and the Rabona the same
        // input as the Fancy Fake Shot.
        Family(
            "kick-feint", "Kick Feint / Cruyff Turn / Fake Rabona",
            listOf("cruyff-up", "cruyff-down", "fake-shot"),
            note = "X then A, then the LS; needs Cut Behind (Cruyff) or Rabona (fake rabona)",
        ),
    )

    /** The family with this id, or null. */
    fun at(id: String): Family? = ALL.firstOrNull { it.id == id }

    /** The family a catalogue id belongs to, or null. */
    fun of(skillId: String): Family? = ALL.firstOrNull { skillId in it.ids }

    /** Every catalogue entry the ten families name, with duplicates removed. */
    val covered: List<String> get() = ALL.flatMap { it.ids }.distinct()
}
