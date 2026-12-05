package com.pes2017.recomp

/**
 * How the wheel decides which way the player faces before it compiles a macro.
 *
 * Three modes, one setting, and it is independent of the MATCH/MENU stick switch
 * ([Prefs.stickAuto]): the switch chooses what the pad's stick *does* in the
 * title's menus, this chooses which column of the sheet [SkillCatalog] the wheel
 * plays. One is not the other, and neither overwrites the other.
 *
 * - [AUTO] follows the title's own body heading,
 *   `nativePitchSignals()[7]` (`PlayerPitchSignals`), and falls back to the
 *   team's attacking side ([PlayerOrientation.assumed]) only when the engine has
 *   no heading to give. The fallback is logged once and never presented as
 *   detection.
 * - [FACE_RIGHT] always plays the sheet's right-facing column
 *   ([SkillCatalog.Facing.RIGHT]), whatever the title reports. It is the column
 *   the catalogue is written in, and it is what a player picks when the heading
 *   is unreadable on their build and the fallback side is wrong.
 * - [FACE_LEFT] always plays the sheet's left-facing column
 *   ([SkillCatalog.Facing.LEFT]), the explicit one (`SkillCatalog.Skill.leftSteps`)
 *   where a family has it and the mirrored one everywhere else.
 *
 * A manual mode never reads the engine: it answers the same way on a build with
 * no heading at all, so manual Face Right and Face Left work on every install.
 * Auto alone depends on the heading, and it is the default because it is the
 * only mode that can follow a player who turns during open play.
 *
 * Pure Kotlin: no Android type is reached from here, so
 * `SkillOrientationSettingTest` covers all three modes on the host.
 */
object SkillOrientation {

    /** Follow the title's body heading, falling back to the team's attacking side. */
    const val AUTO = 0

    /** Always play the sheet's right-facing column. */
    const val FACE_RIGHT = 1

    /** Always play the sheet's left-facing column. */
    const val FACE_LEFT = 2

    /** The modes in the order the setting steps through them. */
    val MODES = intArrayOf(AUTO, FACE_RIGHT, FACE_LEFT)

    /** The shipped choice: follow the player, which is what the wheel did before. */
    const val DEFAULT = AUTO

    /** [mode] when it is one of [MODES], and otherwise the shipped [DEFAULT]. */
    fun normalize(mode: Int): Int = if (mode in MODES) mode else DEFAULT

    /** Whether [mode] reads the title's heading. False for both manual modes. */
    fun followsHeading(mode: Int): Boolean = normalize(mode) == AUTO

    /** The one setting's position, `0..2`, for the page's slider. */
    fun indexOf(mode: Int): Int = MODES.indexOf(normalize(mode))
}
