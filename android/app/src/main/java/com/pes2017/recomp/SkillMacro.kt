package com.pes2017.recomp

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * One whole pad state, in the shape the runtime's input takes. The macro player
 * sends these directly to [NativeBridge.nativeTouchState], so nothing in the
 * pad's own arithmetic (deadzones, curves, smoothing) shapes a macro: its
 * directions are already the deflections the title's command list describes.
 */
class PadFrame(
    val buttons: Int = 0,
    val lt: Int = 0,
    val rt: Int = 0,
    val lx: Float = 0f,
    val ly: Float = 0f,
    val rx: Float = 0f,
    val ry: Float = 0f,
) {
    companion object {
        val NEUTRAL = PadFrame()
        val NOTHING = NEUTRAL
    }
}

/**
 * Turns a [SkillCatalog.Skill] into a list of guest frames.
 *
 * The catalogue stores milliseconds, because that is how the sheet and the
 * tuning ranges are written. The title samples the pad once per guest frame,
 * and its frame rate is the run's own (30, 35, 40, 45, 50, 55 or 60 through
 * PES17_FPS_LIMIT), so each step is rounded to the nearest whole number of
 * frames at that rate. Two consequences, both wanted:
 *
 *   * a direction never disappears between two polls, because every step is at
 *     least one frame wide;
 *   * a move keeps its real duration at every rate instead of running faster on
 *     a faster run, which is what a fixed frame count would do.
 *
 * Free of Android types so [SkillMacroTest] can compile every skill at every
 * rate the app offers.
 */
object SkillMacro {

    /** The RS deflection a macro sends: 0.85, the same throw the flick path uses. */
    const val RS_MAGNITUDE = 0.85f

    /** The LS deflection: a full throw, because the LS half is the exit itself. */
    const val LS_MAGNITUDE = 1.0f

    /** How many guest frames [ms] is at [fps], never fewer than one for a step. */
    fun framesFor(ms: Int, fps: Int): Int {
        if (ms <= 0) return 0
        val rate = fps.coerceAtLeast(1)
        return max(1, (ms * rate / 1000.0).roundToInt())
    }

    /** The frames a skill takes at [fps], including its release tail. */
    fun durationFrames(
        skill: SkillCatalog.Skill,
        fps: Int,
        orientation: PlayerOrientation = PlayerOrientation.CANONICAL,
        tuning: SkillTuning.Values = SkillTuning.DEFAULTS,
    ): Int = compile(skill, fps, orientation, tuning).size

    /** The sheet's two-column view, for the tests and the editor. */
    fun durationFrames(skill: SkillCatalog.Skill, fps: Int, facing: SkillCatalog.Facing): Int =
        durationFrames(skill, fps, PlayerOrientation.of(facing))

    /** The frames a skill takes at [fps], in milliseconds. */
    fun durationMs(
        skill: SkillCatalog.Skill,
        fps: Int,
        orientation: PlayerOrientation = PlayerOrientation.CANONICAL,
        tuning: SkillTuning.Values = SkillTuning.DEFAULTS,
    ): Int = durationFrames(skill, fps, orientation, tuning) * 1000 / fps.coerceAtLeast(1)

    /**
     * The whole macro as pad states, one per guest frame. Every step is held
     * for its own frames and followed by its neutral gap, and the macro ends
     * with a short neutral tail so the release edge is as clean as the press
     * that started it -- a thumb waiting on the glass cannot take the pad on the
     * same frame the move finished.
     *
     * [orientation] is why the transform belongs here and not in the catalogue:
     * every macro is authored facing right, and the player's actual facing decides
     * how its sticks are given. The choice is made once, from the orientation
     * [SkillPlayback] was started with, so a macro can never be half transformed
     * and the picker keeps one entry per skill.
     */
    fun compile(
        skill: SkillCatalog.Skill,
        fps: Int,
        orientation: PlayerOrientation = PlayerOrientation.CANONICAL,
        tuning: SkillTuning.Values = SkillTuning.DEFAULTS,
    ): List<PadFrame> {
        val rate = fps.coerceAtLeast(1)
        val frames = ArrayList<PadFrame>(64)
        // Frames are counted against the time the macro *should* have spent so
        // far, not one step at a time: a 45 ms gap is one frame at 30 fps and
        // three at 60, and rounding each step on its own would let the error
        // pile up until a two-second combo was a fifth of a second short. The
        // carry below keeps the total within a frame of the milliseconds.
        var emitted = 0
        var wantedMs = 0.0
        fun take(ms: Int, atLeast: Int): Int {
            if (ms <= 0 && atLeast <= 0) return 0
            wantedMs += ms
            val wanted = (wantedMs * rate / 1000.0).roundToInt()
            var count = wanted - emitted
            if (count < atLeast) count = atLeast
            emitted += count
            return count
        }

        for (step in skill.stepsFor(orientation)) {
            // The tuning file may move this step, its gap and the two throws;
            // the step's own values are the built-in answer when it says
            // nothing (SkillTuning.Values). The direction offset is applied
            // after the facing transform, so the two can be reasoned about
            // separately: the file turns both sticks, the orientation mirrors
            // them.
            val ms = tuning.msFor(skill.id, step.key, step.ms)
            val gapMs = tuning.gapFor(step.gapMs)
            val rs = tuning.direction(step.rs)
            val ls = tuning.direction(step.ls)
            val rsX = rs.x * tuning.rsThrow()
            val rsY = rs.y * tuning.rsThrow()
            val lsX = ls.x * tuning.lsThrow()
            val lsY = ls.y * tuning.lsThrow()
            val hold = PadFrame(
                buttons = step.buttons,
                rt = if (step.rt) 255 else 0,
                lx = lsX, ly = lsY, rx = rsX, ry = rsY,
            )
            // A hold that has any milliseconds at all is at least one frame: a
            // direction that exists for less than a poll is a lost edge.
            repeat(take(ms, if (ms > 0) 1 else 0)) { frames.add(hold) }
            repeat(take(gapMs, 0)) { frames.add(PadFrame.NEUTRAL) }
        }
        repeat(take(tuning.gapFor(SkillCatalog.Timing.NEUTRAL), 0)) { frames.add(PadFrame.NEUTRAL) }
        return frames
    }

    /** The sheet's two-column view, kept for callers written before the heading. */
    fun compile(skill: SkillCatalog.Skill, fps: Int, facing: SkillCatalog.Facing): List<PadFrame> =
        compile(skill, fps, PlayerOrientation.of(facing))
}

/**
 * The one macro that may be playing, and the input lock around it.
 *
 * While [active], the overlay sends these frames instead of the thumb's state
 * and the physical pad is muted, so nothing a player does can land inside a
 * move's RS or LS sequence. A second skill cannot start: [start] refuses until
 * this one has finished or [stop] has released it, which is the "safely
 * cancelled" rule -- a macro is never replaced half way, it is ended.
 *
 * The player and the overlay both live on the UI thread; [active] is volatile
 * because the gamepad callback and the macro ticker read it from their own
 * callbacks, which the platform may deliver on the same thread but at different
 * times.
 */
object SkillPlayback {

    private var frames: List<PadFrame> = emptyList()
    private var index = 0

    /** The skill being played, for the editor and the log. */
    @Volatile
    var skill: SkillCatalog.Skill? = null
        private set

    /** The rate the macro was compiled at, for the editor's label. */
    @Volatile
    var fps: Int = 60
        private set

    /**
     * The last pad state the macro emitted, for the debug HUD (and the log):
     * the exact (RS, LS) the macro is giving the title right now. It is kept
     * after the macro finishes -- the final frame is neutral, which is what a
     * clean handoff hands back -- and cleared by [stop].
     */
    @Volatile
    var lastFrame: PadFrame? = null
        private set

    /**
     * The facing the macro was compiled for, latched when it started. It is never
     * re-read while the sequence plays, so the player turning mid-animation cannot
     * change the rest of the move.
     */
    @Volatile
    var orientation: PlayerOrientation = PlayerOrientation.CANONICAL
        private set

    /** Whether a macro owns the pad right now. */
    val active: Boolean
        @Synchronized get() = index < frames.size

    /** How many guest frames are left, including the release tail. */
    val remaining: Int
        @Synchronized get() = (frames.size - index).coerceAtLeast(0)

    /**
     * Starts [next] at [rate] guest frames a second, compiled for [orientation].
     * False when a macro is already running (the caller's press is dropped, not
     * queued) or when the skill has no steps.
     */
    @Synchronized
    fun start(
        next: SkillCatalog.Skill,
        rate: Int,
        orientation: PlayerOrientation = PlayerOrientation.CANONICAL,
        tuning: SkillTuning.Values = SkillTuning.DEFAULTS,
    ): Boolean {
        if (index < frames.size) return false
        val compiled = SkillMacro.compile(next, rate, orientation, tuning)
        if (compiled.isEmpty()) return false
        frames = compiled
        index = 0
        skill = next
        fps = rate.coerceAtLeast(1)
        this.orientation = orientation
        return true
    }

    /** The sheet's two-column view, kept for callers written before the heading. */
    @Synchronized
    fun start(next: SkillCatalog.Skill, rate: Int, facing: SkillCatalog.Facing): Boolean =
        start(next, rate, PlayerOrientation.of(facing))

    /**
     * The state for the next guest frame, advancing the macro. Null once the
     * macro has been fully played; the caller must then push a neutral state so
     * every held input is let go.
     */
    @Synchronized
    fun nextFrame(): PadFrame? {
        if (index >= frames.size) return null
        val frame = frames[index++]
        lastFrame = frame
        if (index >= frames.size) {
            frames = emptyList()
            index = 0
        }
        return frame
    }

    /**
     * Ends the macro now and lets go of everything. The next frame the overlay
     * sends is the thumb's own state again, so a pause, a cancel or a detach
     * cannot leave a stick or a button held.
     */
    @Synchronized
    fun stop() {
        frames = emptyList()
        index = 0
        skill = null
        lastFrame = null
    }
}
