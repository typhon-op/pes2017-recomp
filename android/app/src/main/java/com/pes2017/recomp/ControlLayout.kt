package com.pes2017.recomp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** The retuned pad: the default for fresh installs. */
const val PROFILE_MODERN = "modern"

/** The spacing before the 64 dp retune, kept for players who liked it. */
const val PROFILE_CLASSIC = "classic"

/** What a control does when it is touched. */
enum class ControlKind {
    /** A round button that holds one of the pad's bits while it is down. */
    BUTTON,

    /** A round button that holds a trigger down (0..255). */
    TRIGGER,

    /** The left stick: a base with a knob that follows the finger. */
    STICK,

    /** The look area: a region where dragging turns the view. */
    LOOK,

    /**
     * Four directions from one socket, as a cross: the arm nearest the thumb is
     * held while it stays there. The menus are navigated with it, and the stick
     * stands in for it in a match, so this is off the pitch by default.
     */
    DPAD,

    /**
     * A flick in one of four directions, read when the finger lifts. It holds no
     * bit of its own, so a swipe sends exactly one command -- putting the
     * gesture on an action button would send that button's bit for the whole
     * travel as well.
     */
    SWIPE,

    /**
     * A set-piece wheel: five directions, held open, one command on the lift
     * (`SetPieceWheel`). Like TRICK it holds no bit while the thumb is down.
     */
    SET_PIECE,

    /**
     * The switch that shows the two set-piece wheels for a bounded window. It
     * sends nothing: no runtime signal names a free kick or a corner, so the
     * player asks for the wheels instead.
     */
    SET_PIECE_SHOW,

    /**
     * One tap, one skill: pressing it plays the timed macro its `value` names
     * (an index into [SkillCatalog]), so a feint that needs a two-part stick
     * gesture and a left-stick exit is a thumb on a button. It holds no bit of
     * its own and fires once, on the press; the macro player owns the pad until
     * the move's last frame, so a second thumb cannot interrupt it.
     */
    SKILL,

    /**
     * A skill button: hold it and the four sectors of a ring appear, each one a
     * whole timed macro from [SkillCatalog]; slide to a sector and lift to play
     * it. A quick tap does nothing -- the ring only opens after
     * [TrickWheel.HOLD_MS] -- so a thumb resting near it cannot set off a feint.
     * It holds no bit of its own. Two of them ship (`trick`, `trick2`), each with
     * its own geometry, opacity, switch and four-sector mapping, and both use
     * the same exclusive playback and input lock ([SkillPlayback]).
     */
    TRICK,

    /**
     * The two-stage switch: one tap flips the movement stick between its normal
     * throw and the two-stage one (TouchMath.StickStage). It holds no bit and
     * sends nothing -- it changes how the left stick reads from the next sample
     * on -- and it is always on screen, because it is the player's switch and a
     * control that vanishes with a phase cannot be reached when it is wanted.
     */
    STICK_MODE,

    /**
     * A team mentality button: one tap sends two presses of the d-pad arm in
     * `value` -- up raises the mentality, down lowers it -- a beat apart, which
     * is how the title reads the change. Nothing is held, so a thumb cannot
     * leave a direction down, and a hold sends nothing until it lifts.
     */
    MENTALITY,

    /**
     * A spare button (c1..c10) with no bit of its own until the player gives it
     * one: its centre tap and its four swipes are bound in the editor. Ten of
     * them ship hidden, so a pad can grow a command the title has but the
     * default pad does not, without the editor having to invent a control.
     *
     * It behaves like a plain button for swipes -- the bits are sent when the
     * finger lifts -- but because the button itself may hold nothing, a thumb
     * resting on an unbound one sends nothing at all.
     */
    CUSTOM,

    /**
     * A latching toggle (tg1..tg6): one tap engages the game action assigned to
     * it and holds it down until a second tap lets go, so a player who has to
     * hold two things at once has one thumb free. Unassigned until the editor
     * gives it an action; a toggle with nothing assigned latches nothing at all.
     */
    LATCH,

    /**
     * A five-way tactical button (sw1, sw2): four swipes and a centre tap, with
     * nothing held in between. It is the same gesture the swipe patch has, sized
     * and named for a thumb, and the directions carry the title's quick tactical
     * commands -- preset tactics, the attack/defence level, the advanced
     * instructions under LT.
     */
    TACTICAL,
}

    /** When a control belongs on screen. */
enum class PhaseMask {
    ALWAYS,
    /** The title's menus, including while it loads. */
    MENUS,
    /** Over the pitch: a match, or a phase the tracker has not read yet. */
    MATCH,
    /** A match, with the attacking pad chosen (gamepad and touch alike). */
    ATTACK,
    /** A match, with the defending pad chosen. */
    DEFEND,
}

/**
 * Which of the player's two match pads is out, the attacking one or the
 * defending one. The title does not tell the app who has the ball, so this is
 * the player's own switch -- in Settings and in the pause menu -- and every
 * control can be arranged for one of them.
 */
enum class PadStance {
    ATTACK,
    DEFEND,
}

/**
 * What an action button does, independent of the words printed on it. A player
 * may rename `SHOOT` to anything; the fake shot must still know which button
 * fires the shot, so behaviour reads this rather than the caption.
 */
enum class ControlRole {
    NONE,
    PASS,
    SHOOT,
    CROSS,
    THROUGH,

    /**
     * The jockey button: it holds the left trigger, which is how the title's
     * contain/jockey stance is kept, and it latches so the thumb that would be
     * holding it can tackle instead.
     */
    JOCKEY,
    ;

    companion object {
        /** The role that belongs to a pad bit, by the title's default binding. */
        fun of(bit: Int): ControlRole = when (bit) {
            NativeBridge.A -> PASS
            NativeBridge.B -> CROSS
            NativeBridge.X -> SHOOT
            NativeBridge.Y -> THROUGH
            else -> NONE
        }
    }
}

/**
 * What the title is doing, as the runtime reports it. [STARTING] and [UNKNOWN]
 * keep the menus' controls: a build that cannot tell says nothing, and hiding a
 * d-pad because of a guess would be worse than leaving it where the player put
 * it.
 */
enum class GamePhase {
    UNKNOWN,
    MENUS,
    MATCH,
    ;

    /**
     * Whether a control marked [mask] is on screen in this phase, stance and
     * match state.
     *
     * [matchState] is the engine's own answer (runtime/match_state.h), pushed
     * the moment the title enters a flow: `Match/MatchSetup` and the rest of
     * `Match/...` are a match that is loading or in play, anything else is a
     * menu. It outranks [GamePhase], which answers a different question --
     * what the title named *last*, sampled twice a second -- so the pre-match
     * screens could read as a menu for a moment after a match began and the
     * pad's match controls disappeared and came back. A state the engine has
     * not named yet ([MatchState.UNKNOWN]) keeps the phase rule exactly as it
     * was, because hiding a control on a guess cannot be undone by a thumb.
     */
    fun shows(
        mask: PhaseMask,
        stance: PadStance = PadStance.ATTACK,
        matchState: MatchState = MatchState.UNKNOWN,
    ): Boolean {
        val inMatchFlow = matchState == MatchState.LOADING || matchState == MatchState.IN_PLAY
        val menusVisible = this != GamePhase.MATCH
        // In the match flow the match controls stay; in a menu the engine names
        // they go, even if the coarser phase has not caught up yet.
        val matchVisible = inMatchFlow || (matchState != MatchState.MENUS && this != GamePhase.MENUS)
        return when (mask) {
            PhaseMask.ALWAYS -> true
            PhaseMask.MENUS -> menusVisible
            // A match control is one that has no place in the title's menus. An
            // unknown phase or state keeps it: the mentality pair vanishing over
            // the pitch because the tracker went quiet is the worse mistake, and
            // a control that is hidden on a guess cannot be pressed at all.
            PhaseMask.MATCH -> matchVisible
            // An attacking or defending control is a match control that only one
            // of the two pads carries.
            PhaseMask.ATTACK -> matchVisible && stance == PadStance.ATTACK
            PhaseMask.DEFEND -> matchVisible && stance == PadStance.DEFEND
        }
    }
}

/**
 * What the match is doing, as the engine can tell it (runtime/match_state.h):
 * the title's own flow names, and the app's pause of the title.
 *
 * [LOADING] is `Match/MatchSetup` -- the teams come out and the match loads --
 * and [IN_PLAY] is the rest of the match flow. Possession, half-time and the
 * final whistle are not in the flow name and so are not here: the engine says
 * nothing rather than guessing.
 */
enum class MatchState {
    UNKNOWN,
    MENUS,
    LOADING,
    IN_PLAY,
}

/** Why [NativeListener.onMatchState] was called. */
enum class MatchEvent {
    NONE,
    ENTERED_MENUS,
    LEFT_MATCH,
    ENTERED_LOADING,
    ENTERED_IN_PLAY,
    PAUSED,
    RESUMED,
}

/**
 * One thing on screen. Positions are fractions of the window so a layout
 * made on one phone still makes sense on another, and sizes are in
 * density-independent pixels so a button is the same size in millimetres on
 * every screen.
 */
data class ControlElement(
    val id: String,
    val kind: ControlKind,
    /** The pad bit (BUTTON), or which trigger (TRIGGER: 0 left, 1 right). */
    var value: Int,
    var label: String,
    var xFrac: Float,
    var yFrac: Float,
    var sizeDp: Float,
    var alpha: Float = 0.45f,
    var visible: Boolean = true,
    /** Tap to hold, tap again to let go. */
    var toggle: Boolean = false,
    /** What it does on the ball (or, for a stick, a short name), drawn on the control. */
    var sub: String = "",
    /** What it does without the ball -- defending -- drawn smaller beneath. */
    var sub2: String = "",
    /** What the control does, for behaviour that must survive a renamed label. */
    var role: ControlRole = ControlRole.NONE,
    // Geometry for the defending pad, when the player wants the same control
    // somewhere else (or a different size) with the ball at their feet. Null
    // means "the same as attacking", so a layout made before this keeps the
    // single position it always had.
    var defendX: Float? = null,
    var defendY: Float? = null,
    var defendSize: Float? = null,
    var defendAlpha: Float? = null,
    var defendVisible: Boolean? = null,
    /** Which of the title's screens it belongs to. */
    var shownWhen: PhaseMask = PhaseMask.ALWAYS,
    // What a SWIPE sends for each direction. 0 is "nothing", which is how a
    // fresh pad starts: a swipe that fired something unasked would be a
    // surprise, and every bit is one tap away in the editor.
    var swipeUp: Int = 0,
    var swipeDown: Int = 0,
    var swipeLeft: Int = 0,
    var swipeRight: Int = 0,
    /** What a touch on it sends when it was not a swipe at all. */
    var swipeTap: Int = 0,
    // What each direction also holds or repeats. The bits above stay the primary
    // button, which is what a layout file written before this carried and what a
    // plain binding still uses; these add PES's held-modifier combinations
    // (LB + pass) and the title's double taps (the low cross).
    var swipeUpMod: SwipeModifier = SwipeModifier.NONE,
    var swipeDownMod: SwipeModifier = SwipeModifier.NONE,
    var swipeLeftMod: SwipeModifier = SwipeModifier.NONE,
    var swipeRightMod: SwipeModifier = SwipeModifier.NONE,
    var swipeUpDouble: Boolean = false,
    var swipeDownDouble: Boolean = false,
    var swipeLeftDouble: Boolean = false,
    var swipeRightDouble: Boolean = false,
    /** A stick throw a direction sends instead of a button, or [SwipeFlick.NONE]. */
    var swipeUpFlick: SwipeFlick = SwipeFlick.NONE,
    var swipeDownFlick: SwipeFlick = SwipeFlick.NONE,
    var swipeLeftFlick: SwipeFlick = SwipeFlick.NONE,
    var swipeRightFlick: SwipeFlick = SwipeFlick.NONE,
    /**
     * A direction whose modifier is a real hold for the life of the gesture
     * rather than a scheduled pulse (SwipeAction.holdThrough). Kept beside the
     * modifier it applies to, and written as `"h": true` so a saved pad keeps
     * the binding: without it a restart would turn the hold back into a tap.
     */
    var swipeUpHoldThrough: Boolean = false,
    var swipeDownHoldThrough: Boolean = false,
    var swipeLeftHoldThrough: Boolean = false,
    var swipeRightHoldThrough: Boolean = false,
    /**
     * A direction bound to the fake shot, written as `"fs": true`. The stick
     * direction is not part of the binding: it is read from the movement stick
     * at the moment the swipe happens, so a saved pad cannot pin one.
     */
    var swipeUpFakeShot: Boolean = false,
    var swipeDownFakeShot: Boolean = false,
    var swipeLeftFakeShot: Boolean = false,
    var swipeRightFakeShot: Boolean = false,
    /**
     * What a skill button plays in each sector, as an index into [SkillCatalog],
     * or -1 for a sector with no move. The order is the wheel's: 0 right, then
     * anticlockwise (up, left, down). Every skill button has its own array, so
     * the two buttons are mapped independently and may share moves. Changing
     * this array in place keeps the element's identity, which the overlay uses
     * to find the control under a finger.
     */
    var trickMoves: IntArray = IntArray(TrickWheel.SECTORS) { -1 },
    /**
     * The saved layout this latch switches to when it is engaged, as a
     * [LayoutStore] slot id, or "" for a plain toggle. Layouts written before
     * the toggle presets existed may still carry one.
     */
    var toggleProfile: String = "",
    /**
     * The game action a custom toggle (TG1..TG6) keeps held while it is on.
     * [ToggleAction.NOTHING] for everything that is not a custom toggle, and for
     * a toggle the player has not assigned yet.
     */
    var toggleAction: ToggleAction = ToggleAction.NOTHING,
    /**
     * A shipped custom control that is not on the pad until the player adds it
     * from Add a Control. A stowed control keeps every setting it carries -- a
     * saved layout that held one before the pad stopped shipping all sixteen
     * gets its binding, name, position and action back when it is added again --
     * but it is not drawn, hit-tested, or counted against the custom limit.
     */
    var stowed: Boolean = false,
) {
    /**
     * The sectors a skill button has: the four places on its ring. The array is
     * exactly one entry per sector, so a sector off the wheel cannot read back
     * as a move.
     */
    private val sectorCount: Int get() = min(trickMoves.size, TrickWheel.SECTORS)

    /** The move a wheel sector plays, or -1 for none and for a sector off the wheel. */
    fun trickMove(sector: Int): Int {
        if (sector < 0 || sector >= sectorCount) return -1
        return trickMoves[sector]
    }

    /** Binds one sector of the wheel; -1 leaves it empty. */
    fun setTrickMove(sector: Int, move: Int) {
        if (sector < 0 || sector >= sectorCount) return
        trickMoves[sector] = if (SkillCatalog.valid(move)) move else -1
    }
    /**
     * Whether it is on screen at all: the player's switch, the phase and the pad.
     *
     * The skill wheel ([ControlKind.TRICK]) is the one exception, on purpose:
     * it ignores the phase and the engine's match state. It is the player's own
     * control -- a hold, a sector, a move -- and it shipped attached to
     * `PhaseMask.MATCH`, so every time the engine named a menu (the in-match
     * pause sheet, a substitution screen, the walk-out) the button vanished
     * under the thumb and came back a moment later. The wheel now stays put in
     * every phase; the player's own visibility switch still applies, and the
     * loads of layouts saved while it was a MATCH control keep working because
     * the mask is ignored rather than merely changed.
     */
    fun shownIn(
        phase: GamePhase,
        stance: PadStance = PadStance.ATTACK,
        matchState: MatchState = MatchState.UNKNOWN,
    ): Boolean = visibleIn(stance) &&
        (kind == ControlKind.TRICK || phase.shows(shownWhen, stance, matchState))

    // ---- per-stance geometry ------------------------------------------------

    /** The horizontal position on [stance]'s pad. */
    fun xFracOn(stance: PadStance): Float =
        if (stance == PadStance.DEFEND) defendX ?: xFrac else xFrac

    /** The vertical position on [stance]'s pad. */
    fun yFracOn(stance: PadStance): Float =
        if (stance == PadStance.DEFEND) defendY ?: yFrac else yFrac

    /** The size on [stance]'s pad. */
    fun sizeOn(stance: PadStance): Float =
        if (stance == PadStance.DEFEND) defendSize ?: sizeDp else sizeDp

    /** The opacity on [stance]'s pad. */
    fun alphaOn(stance: PadStance): Float =
        if (stance == PadStance.DEFEND) defendAlpha ?: alpha else alpha

    /** Whether the player shows it on [stance]'s pad. */
    fun visibleIn(stance: PadStance): Boolean {
        if (stowed) return false
        return if (stance == PadStance.DEFEND) defendVisible ?: visible else visible
    }

    /** Whether this control has its own defending-pad geometry at all. */
    fun hasDefendOverride(): Boolean =
        defendX != null || defendY != null || defendSize != null ||
            defendAlpha != null || defendVisible != null

    // The editor writes through these, so a change made while the defending
    // pad is out lands on the defending copy rather than moving both.
    // One canonical map: a control has one place, one size, one opacity and one
    // switch, and a defending-pad copy is kept in step with it rather than being
    // moved on its own. Two independent copies were the source of the overlap
    // bugs, where moving a control with the ball at the player's feet left its
    // attacking twin under the pass button.
    fun setX(x: Float, stance: PadStance) {
        xFrac = x
        if (defendX != null) defendX = x
    }

    fun setY(y: Float, stance: PadStance) {
        yFrac = y
        if (defendY != null) defendY = y
    }

    fun setSize(size: Float, stance: PadStance) {
        sizeDp = size
        if (defendSize != null) defendSize = size
    }

    fun setAlpha(value: Float, stance: PadStance) {
        alpha = value
        if (defendAlpha != null) defendAlpha = value
    }

    fun setVisible(value: Boolean, stance: PadStance) {
        visible = value
        if (defendVisible != null) defendVisible = value
    }

    /** Starts a distinct defending-pad copy at today's attacking values. */
    fun splitStance() {
        if (hasDefendOverride()) return
        defendX = xFrac
        defendY = yFrac
        defendSize = sizeDp
        defendAlpha = alpha
        defendVisible = true
    }

    /** Drops the defending-pad copy, so both pads share the attacking values again. */
    fun mergeStance() {
        defendX = null
        defendY = null
        defendSize = null
        defendAlpha = null
        defendVisible = null
    }

    /**
     * What one swipe direction sends on this control: its own pad bit, or 0 for
     * a direction the player has not bound. Each of the four is independent, so
     * the same call answers for an action button and for the swipe patch.
     */
    internal fun swipeBit(direction: Swipe): Int = when (direction) {
        Swipe.UP -> swipeUp
        Swipe.DOWN -> swipeDown
        Swipe.LEFT -> swipeLeft
        Swipe.RIGHT -> swipeRight
        // A touch that was not a swipe; unbound unless the player asked for it.
        Swipe.NONE -> swipeTap
    }

    /** Everything one swipe direction sends: its bit, its modifier, its tap count. */
    internal fun swipeAction(direction: Swipe): SwipeAction = when (direction) {
        Swipe.UP -> SwipeAction(swipeUp, swipeUpMod, swipeUpDouble, swipeUpFlick,
            holdThrough = swipeUpHoldThrough, fakeShot = swipeUpFakeShot)
        Swipe.DOWN -> SwipeAction(swipeDown, swipeDownMod, swipeDownDouble, swipeDownFlick,
            holdThrough = swipeDownHoldThrough, fakeShot = swipeDownFakeShot)
        Swipe.LEFT -> SwipeAction(swipeLeft, swipeLeftMod, swipeLeftDouble, swipeLeftFlick,
            holdThrough = swipeLeftHoldThrough, fakeShot = swipeLeftFakeShot)
        Swipe.RIGHT -> SwipeAction(swipeRight, swipeRightMod, swipeRightDouble, swipeRightFlick,
            holdThrough = swipeRightHoldThrough, fakeShot = swipeRightFakeShot)
        Swipe.NONE -> SwipeAction(swipeTap)
    }

    /** Replaces one direction whole: bit, modifier and double tap together. */
    internal fun setSwipeAction(direction: Swipe, action: SwipeAction) {
        when (direction) {
            Swipe.UP -> {
                swipeUp = action.bit; swipeUpMod = action.modifier
                swipeUpDouble = action.doubleTap; swipeUpFlick = action.flick
                swipeUpHoldThrough = action.holdThrough; swipeUpFakeShot = action.fakeShot
            }
            Swipe.DOWN -> {
                swipeDown = action.bit; swipeDownMod = action.modifier
                swipeDownDouble = action.doubleTap; swipeDownFlick = action.flick
                swipeDownHoldThrough = action.holdThrough; swipeDownFakeShot = action.fakeShot
            }
            Swipe.LEFT -> {
                swipeLeft = action.bit; swipeLeftMod = action.modifier
                swipeLeftDouble = action.doubleTap; swipeLeftFlick = action.flick
                swipeLeftHoldThrough = action.holdThrough; swipeLeftFakeShot = action.fakeShot
            }
            Swipe.RIGHT -> {
                swipeRight = action.bit; swipeRightMod = action.modifier
                swipeRightDouble = action.doubleTap; swipeRightFlick = action.flick
                swipeRightHoldThrough = action.holdThrough
            }
            Swipe.NONE -> swipeTap = action.bit
        }
    }
}

/**
 * The whole on-screen pad: what it is, where it came from, and how it is
 * kept. Saved as json in the app's own folder, so a layout survives an
 * update, and one bad file never stops the game starting -- it falls back to
 * the defaults instead.
 */
class ControlLayout private constructor(
    val elements: MutableList<ControlElement>,
    /** The window the defaults were laid out for, so a reset puts things back there. */
    val widthDp: Float,
    val heightDp: Float,
    /** Which factory pad a reset restores: [PROFILE_MODERN] or [PROFILE_CLASSIC]. */
    var profile: String = PROFILE_MODERN,
) {

    /** Ids the player took off the pad, so a reload does not put them back. */
    private val removed = LinkedHashSet<String>()

    /**
     * The bit each id ships with, so a rebound control can be written without
     * every other control paying for a field it does not use.
     */
    private val factoryBits: Map<String, Int> by lazy {
        defaults(widthDp, heightDp, profile).elements.associate { it.id to it.value }
    }

    fun find(id: String): ControlElement? = elements.firstOrNull { it.id == id }

    /** Puts a control back on the pad; a second copy of one id is refused. */
    fun add(element: ControlElement): Boolean {
        if (find(element.id) != null) return false
        removed.remove(element.id)
        elements.add(element)
        return true
    }

    /**
     * Takes a control off the pad, remembering it so a reload honours the
     * choice. The movement stick is the one control that cannot go: a pad with
     * no stick cannot play, and the same file is the one the next start reads.
     * The look region is removable -- a player who turns the view with a pad or
     * does not want a camera band can take it off.
     */
    fun remove(id: String): Boolean {
        if (id == "stick") return false
        // A custom control is stowed rather than thrown away: taking it off the
        // pad frees its slot, and Add a Control brings the same control back
        // with the binding, name, position and action it had.
        if (CustomFamily.of(id) != null) {
            val element = find(id) ?: return false
            element.stowed = true
            element.visible = false
            removed.add(id)
            return true
        }
        val had = elements.removeAll { it.id == id }
        if (had) removed.add(id)
        return had
    }

    fun resetAll() {
        val fresh = starterLayout(widthDp, heightDp, profile)
        elements.clear()
        elements.addAll(fresh.elements)
        removed.clear()
    }

    fun reset(id: String) {
        val fresh = starterLayout(widthDp, heightDp, profile).find(id) ?: return
        // Resetting a custom control resets what it holds, not whether the
        // player asked for it: it stays on the pad after the reset.
        if (CustomFamily.of(id) != null) {
            fresh.stowed = false
            fresh.visible = true
        }
        val index = elements.indexOfFirst { it.id == id }
        if (index >= 0) elements[index] = fresh else elements.add(fresh)
        removed.remove(id)
    }

    /** Copies another pad over this one, for undo, profiles and backup restore. */
    fun replaceWith(other: ControlLayout) {
        elements.clear()
        elements.addAll(other.elements)
        removed.clear()
        removed.addAll(other.removed)
        profile = other.profile
    }

    /** Restores a snapshot written by [toJson]; false if it cannot be read. */
    fun restoreFrom(json: String): Boolean {
        val parsed = parse(json, widthDp, heightDp) ?: return false
        replaceWith(parsed)
        return true
    }

    /**
     * The custom controls: six latching toggles (TG1..TG6) and ten swipe
     * buttons (C1..C10). The pad no longer ships them in view; Add a Control
     * puts the next free one back, and each family has its own hard limit.
     */
    enum class CustomFamily(val prefix: String, val limit: Int, val kind: ControlKind) {
        TOGGLE("tg", 6, ControlKind.LATCH),
        SWIPE("c", 10, ControlKind.CUSTOM);

        /** Every id this family may use, in the order Add a Control fills them. */
        fun ids(): List<String> = (1..limit).map { "$prefix$it" }

        fun owns(id: String): Boolean =
            id.startsWith(prefix) && id.removePrefix(prefix).toIntOrNull() in 1..limit

        companion object {
            fun of(id: String): CustomFamily? = values().firstOrNull { it.owns(id) }
        }
    }

    /** How many of [family] are on the pad; stowed controls do not count. */
    fun customCount(family: CustomFamily): Int =
        elements.count { !it.stowed && family.owns(it.id) }

    /** Whether one more [family] control fits under its limit. */
    fun canAddCustom(family: CustomFamily): Boolean = customCount(family) < family.limit

    /**
     * Puts the next free custom control of [family] on the pad and returns it,
     * or null when the family is already at its limit. A control the pad already
     * carries is reused, not recreated, so a saved binding survives the round
     * trip through stowing and Add a Control.
     */
    fun addCustom(family: CustomFamily): ControlElement? {
        if (!canAddCustom(family)) return null
        val id = family.ids().firstOrNull { find(it)?.stowed != false } ?: return null
        val element = find(id) ?: defaults(widthDp, heightDp, profile).find(id)?.also {
            elements.add(it)
        } ?: return null
        element.stowed = false
        element.visible = true
        removed.remove(id)
        return element
    }

    /** The controls a fresh pad has that this one does not: the add palette. */
    fun missingControls(): List<ControlElement> =
        defaults(widthDp, heightDp, profile).elements.filter {
            find(it.id) == null && CustomFamily.of(it.id) == null
        }

    fun toJson(): String {
        val array = JSONArray()
        for (element in elements) {
            val item = JSONObject()
            item.put("id", element.id)
            item.put("x", element.xFrac.toDouble())
            item.put("y", element.yFrac.toDouble())
            item.put("size", element.sizeDp.toDouble())
            item.put("alpha", element.alpha.toDouble())
            item.put("visible", element.visible)
            // Written even when false: a control the player has added must not
            // come back stowed after a restart just because the field is absent.
            item.put("stowed", element.stowed)
            item.put("toggle", element.toggle)
            item.put("when", element.shownWhen.name)
            item.put("role", element.role.name)
            item.put("label", element.label)
            // What the control is bound to, when the editor has rebound it. A
            // value is otherwise implied by the control's id, so only a changed
            // one is written and a pad that was never rebound stays the file it
            // always was. Without this a rebound toggle or button came back
            // holding the factory bit after a restart.
            if (element.value != factoryBits[element.id]) item.put("value", element.value)
            if (element.sub.isNotEmpty()) item.put("sub", element.sub)
            if (element.sub2.isNotEmpty()) item.put("sub2", element.sub2)
            // Only a control the player has given a separate defending pad
            // writes the object; every other control stays one set of numbers.
            if (element.hasDefendOverride()) {
                val defend = JSONObject()
                element.defendX?.let { defend.put("x", it.toDouble()) }
                element.defendY?.let { defend.put("y", it.toDouble()) }
                element.defendSize?.let { defend.put("size", it.toDouble()) }
                element.defendAlpha?.let { defend.put("alpha", it.toDouble()) }
                element.defendVisible?.let { defend.put("visible", it) }
                item.put("defend", defend)
            }
            if (element.swipeUp != 0 || element.swipeDown != 0 ||
                element.swipeLeft != 0 || element.swipeRight != 0 || element.swipeTap != 0 ||
                element.swipeUpFlick != SwipeFlick.NONE || element.swipeDownFlick != SwipeFlick.NONE ||
                element.swipeLeftFlick != SwipeFlick.NONE || element.swipeRightFlick != SwipeFlick.NONE
            ) {
                item.put("swipes", JSONArray(listOf(element.swipeUp, element.swipeDown,
                    element.swipeLeft, element.swipeRight, element.swipeTap)))
            }
            // The compound half is written only when it is used, so a layout
            // of plain bits stays the file it always was. An older build reads
            // the `swipes` array above and ignores this; this build reads both.
            if (element.swipeUpMod != SwipeModifier.NONE ||
                element.swipeDownMod != SwipeModifier.NONE ||
                element.swipeLeftMod != SwipeModifier.NONE ||
                element.swipeRightMod != SwipeModifier.NONE ||
                element.swipeUpDouble || element.swipeDownDouble ||
                element.swipeLeftDouble || element.swipeRightDouble ||
                element.swipeUpFlick != SwipeFlick.NONE || element.swipeDownFlick != SwipeFlick.NONE ||
                element.swipeLeftFlick != SwipeFlick.NONE || element.swipeRightFlick != SwipeFlick.NONE ||
                element.swipeUpHoldThrough || element.swipeDownHoldThrough ||
                element.swipeLeftHoldThrough || element.swipeRightHoldThrough
            ) {
                val actions = JSONArray()
                for (direction in DIRECTIONS) {
                    val action = element.swipeAction(direction)
                    val entry = JSONObject()
                    entry.put("b", action.bit)
                    if (action.modifier != SwipeModifier.NONE) entry.put("m", action.modifier.name)
                    if (action.doubleTap) entry.put("d", true)
                    if (action.flick != SwipeFlick.NONE) entry.put("s", action.flick.name)
                    if (action.holdThrough) entry.put("h", true)
                    if (action.fakeShot) entry.put("fs", true)
                    actions.put(entry)
                }
                item.put("swipeActions", actions)
            }
            // The wheel's sectors, written only for a wheel that uses one: a
            // layout from before the wheel keeps the defaults it starts from.
            if (element.kind == ControlKind.TRICK) {
                item.put("trick", JSONArray(element.trickMoves.toList()))
            }
            // A custom toggle's mapping, written only when it has one, so an
            // ordinary pad stays the file it always was.
            if (element.toggleProfile.isNotEmpty()) item.put("profile", element.toggleProfile)
            // The game action a TG1..TG6 keeps held, written only when one is
            // assigned: an unassigned toggle stays the file it always was.
            if (element.toggleAction != ToggleAction.NOTHING) {
                item.put("toggleAction", element.toggleAction.name)
            }
            array.put(item)
        }
        val root = JSONObject()
        root.put("version", FORMAT_VERSION)
        root.put("w", widthDp.toDouble())
        root.put("h", heightDp.toDouble())
        root.put("profile", profile)
        root.put("elements", array)
        if (removed.isNotEmpty()) root.put("removed", JSONArray(removed.toList()))
        return root.toString(2)
    }

    fun save(context: Context) {
        try {
            val file = File(context.filesDir, FILE_NAME)
            // The file being replaced becomes the one-generation backup, so a
            // reset or a bad edit can always be walked back once.
            if (file.exists()) {
                try {
                    file.copyTo(File(context.filesDir, BACKUP_NAME), overwrite = true)
                } catch (_: Throwable) {
                }
            }
            // Written beside and moved into place: a layout being saved as
            // the process is killed must not leave a half-written file that
            // the next start cannot read.
            LayoutStore.writeAtomically(file, toJson())
        } catch (_: Throwable) {
            // A layout that cannot be saved is a small loss; crashing over
            // it would be a large one.
        }
    }

    /** Restores the previous saved pad; false when there is no backup. */
    fun restoreBackup(context: Context): Boolean {
        val text = try {
            File(context.filesDir, BACKUP_NAME).readText()
        } catch (_: Throwable) {
            return false
        }
        if (!restoreFrom(text)) return false
        save(context)
        return true
    }

    companion object {
        private const val FILE_NAME = "controls.json"
        private const val BACKUP_NAME = "controls.backup.json"
        private const val BROKEN_NAME = "controls.broken.json"

        /**
         * The layout file's version. 8 folds the separate defending-pad copies
         * back onto the one canonical map (see [foldDefendOverrides]), so a
         * layout written by an older build cannot leave two controls in the
         * same place. 9 adds the stick throws a swipe can send; a file from
         * before it simply has none, which is what its plain bits meant.
         *
         * 10 moves the skill buttons from one eight-sector ring storing indices
         * into the runtime's table to two four-sector rings storing indices into
         * [SkillCatalog]. The migration in [applyJson] folds the old ring's
         * pairs of sectors into the four cardinals and renames each move as it
         * goes, so a saved assignment survives the reshape.
         */
        private const val FORMAT_VERSION = 10

        /** The four directions, in the order the file and the editor list them. */
        private val DIRECTIONS = arrayOf(Swipe.UP, Swipe.DOWN, Swipe.LEFT, Swipe.RIGHT)

        fun load(context: Context): ControlLayout {
            // The whole screen (the match is full screen, into the cutout), in
            // landscape whichever way the phone was held when asked.
            val metrics = context.resources.displayMetrics
            var widthPx = metrics.widthPixels
            var heightPx = metrics.heightPixels
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                try {
                    val bounds = context.getSystemService(android.view.WindowManager::class.java)
                        .maximumWindowMetrics.bounds
                    widthPx = bounds.width()
                    heightPx = bounds.height()
                } catch (_: Throwable) {
                }
            }
            val widthDp = max(widthPx, heightPx) / metrics.density
            val heightDp = min(widthPx, heightPx) / metrics.density
            val fallback = starterLayout(widthDp, heightDp)
            val file = File(context.filesDir, FILE_NAME)
            if (!file.exists()) return fallback
            val text = try {
                file.readText()
            } catch (_: Throwable) {
                return fallback
            }
            val parsed = parse(text, widthDp, heightDp)
            if (parsed == null) {
                // Kept, not deleted: the file may come from a newer build, and
                // destroying a player's pad to recover from it is worse than
                // starting this session on the factory one.
                try {
                    file.copyTo(File(context.filesDir, BROKEN_NAME), overwrite = true)
                } catch (_: Throwable) {
                }
                return fallback
            }
            return parsed
        }

        /**
         * Reads a pad written by [toJson]. Every version is migrated onto the
         * current defaults rather than discarded: an element this build does
         * not know is left out, and one it has gained keeps its default. A null
         * means the text is not a layout at all (or comes from a newer build).
         */
        fun parse(text: String, fallbackWidthDp: Float = 800f, fallbackHeightDp: Float = 360f): ControlLayout? {
            return try {
                val root = JSONObject(text)
                val version = root.optInt("version", 1)
                if (version > FORMAT_VERSION) return null
                val widthDp = root.optDouble("w", fallbackWidthDp.toDouble())
                    .toFloat().coerceIn(320f, 2400f)
                val heightDp = root.optDouble("h", fallbackHeightDp.toDouble())
                    .toFloat().coerceIn(240f, 1600f)
                val profile = root.optString("profile", PROFILE_MODERN)
                val layout = defaults(widthDp, heightDp, profile)
                applyJson(root, layout, version)
                if (version < 8) foldDefendOverrides(layout)
                sanitize(layout)
                layout
            } catch (_: Throwable) {
                null
            }
        }

        private fun applyJson(root: JSONObject, layout: ControlLayout, version: Int) {
            val array = root.optJSONArray("elements") ?: return
            // Before 10 a skill was an index into runtime/skill_moves.h and a
            // wheel had eight sectors. Both are renamed onto the app's own
            // catalogue below rather than discarded.
            val legacySkills = version < 10
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                // The RS d-pad was removed. A pad saved while it existed names
                // it `rs_dpad`, or marks any d-pad with "axes": true; both are
                // dropped here rather than loaded as a second four-way d-pad,
                // which would put a control on screen that the player never
                // asked for and nothing can switch off.
                if (item.optString("id") == "rs_dpad" || item.optBoolean("axes", false)) continue
                // Only what the app still knows about: an element dropped in a
                // later version is ignored rather than resurrected, and a new
                // one keeps its default.
                val element = layout.find(item.optString("id")) ?: continue
                element.xFrac = item.optDouble("x", element.xFrac.toDouble())
                    .toFloat().coerceIn(0.02f, 0.98f)
                element.yFrac = item.optDouble("y", element.yFrac.toDouble())
                    .toFloat().coerceIn(0.02f, 0.98f)
                element.sizeDp = item.optDouble("size", element.sizeDp.toDouble())
                    .toFloat().coerceIn(32f, 900f)
                element.alpha = item.optDouble("alpha", element.alpha.toDouble())
                    .toFloat().coerceIn(0.05f, 1f)
                element.visible = item.optBoolean("visible", element.visible)
                // A file from before the pad stopped shipping the sixteen custom
                // controls has no `stowed`: the factory state (stowed) keeps
                // them out of the layout and Add a Control brings one back with
                // everything it was configured with.
                element.stowed = item.optBoolean("stowed", element.stowed)
                element.toggle = item.optBoolean("toggle", element.toggle)
                // Read before the role: a rebound button's role is the title's
                // binding for the bit it now holds, and a file with no role
                // derives one from this value.
                if (item.has("value")) element.value = item.optInt("value", element.value)
                if (item.has("label")) element.label = item.optString("label", element.label).take(8)
                if (item.has("sub")) element.sub = item.optString("sub", element.sub).take(8)
                if (item.has("sub2")) element.sub2 = item.optString("sub2", element.sub2).take(8)
                element.role = if (item.has("role")) {
                    runCatching {
                        ControlRole.valueOf(item.optString("role", element.role.name))
                    }.getOrDefault(ControlRole.of(element.value))
                } else {
                    // Files from before roles: the title's default binding.
                    ControlRole.of(element.value)
                }
                // Optional: a layout written before phases existed leaves the
                // element where it always was, and the version stays put so
                // nobody loses their pad over one new field.
                element.shownWhen = runCatching {
                    PhaseMask.valueOf(item.optString("when", element.shownWhen.name))
                }.getOrDefault(element.shownWhen)
                // The defending-pad copy, when the player made one.
                item.optJSONObject("defend")?.let { defend ->
                    if (defend.has("x")) element.defendX = defend.optDouble("x", element.xFrac.toDouble())
                        .toFloat().coerceIn(0.02f, 0.98f)
                    if (defend.has("y")) element.defendY = defend.optDouble("y", element.yFrac.toDouble())
                        .toFloat().coerceIn(0.02f, 0.98f)
                    if (defend.has("size")) element.defendSize = defend.optDouble("size", element.sizeDp.toDouble())
                        .toFloat().coerceIn(32f, 900f)
                    if (defend.has("alpha")) element.defendAlpha = defend.optDouble("alpha", element.alpha.toDouble())
                        .toFloat().coerceIn(0.05f, 1f)
                    if (defend.has("visible")) element.defendVisible = defend.optBoolean("visible", element.visible)
                }
                item.optJSONArray("swipes")?.let { swipes ->
                    element.swipeUp = swipes.optInt(0, element.swipeUp)
                    element.swipeDown = swipes.optInt(1, element.swipeDown)
                    element.swipeLeft = swipes.optInt(2, element.swipeLeft)
                    element.swipeRight = swipes.optInt(3, element.swipeRight)
                    element.swipeTap = swipes.optInt(4, element.swipeTap)
                    // A file written before compound bindings held plain bits
                    // only: the defaults' modifiers and double taps must not
                    // attach themselves to the player's bits. A file with
                    // `swipeActions` re-applies them below.
                    element.swipeUpMod = SwipeModifier.NONE
                    element.swipeDownMod = SwipeModifier.NONE
                    element.swipeLeftMod = SwipeModifier.NONE
                    element.swipeRightMod = SwipeModifier.NONE
                    element.swipeUpDouble = false
                    element.swipeDownDouble = false
                    element.swipeLeftDouble = false
                    element.swipeRightDouble = false
                    element.swipeUpFlick = SwipeFlick.NONE
                    element.swipeDownFlick = SwipeFlick.NONE
                    element.swipeLeftFlick = SwipeFlick.NONE
                    element.swipeRightFlick = SwipeFlick.NONE
                    // A hold is compound too: a file with plain bits only gets
                    // no hold, so a pad saved before the feature does not
                    // silently keep R2 down for a whole gesture.
                    element.swipeUpHoldThrough = false
                    element.swipeDownHoldThrough = false
                    element.swipeLeftHoldThrough = false
                    element.swipeRightHoldThrough = false
                }
                // Optional and additive: a player's saved layout keeps its
                // plain bits, and the compound half is read over the top when
                // this build wrote it.
                item.optJSONArray("trick")?.let { moves ->
                    if (legacySkills) {
                        // Eight sectors, 45 degrees apart, into four, 90 apart.
                        // Each new cardinal takes the old sector on its own axis
                        // (right, up, left, down = 0, 2, 4, 6); a cardinal the
                        // player had left empty borrows the nearest diagonal
                        // that is still unused, so one old binding can never
                        // appear on two new sectors.
                        val old = IntArray(8) { moves.optInt(it, -1) }
                        val chosen = IntArray(TrickWheel.SECTORS) { -1 }
                        val used = BooleanArray(8)
                        for (sector in 0 until min(element.trickMoves.size, TrickWheel.SECTORS)) {
                            val cardinal = sector * 2
                            if (old[cardinal] < 0) continue
                            chosen[sector] = old[cardinal]
                            used[cardinal] = true
                        }
                        for (sector in 0 until min(element.trickMoves.size, TrickWheel.SECTORS)) {
                            if (chosen[sector] >= 0) continue
                            for (candidate in intArrayOf((sector * 2 + 7) % 8, (sector * 2 + 1) % 8)) {
                                if (old[candidate] < 0 || used[candidate]) continue
                                chosen[sector] = old[candidate]
                                used[candidate] = true
                                break
                            }
                        }
                        for (sector in chosen.indices) {
                            element.setTrickMove(sector, SkillCatalog.fromNativeIndex(chosen[sector]))
                        }
                    } else {
                        for (sector in 0 until min(element.trickMoves.size, moves.length())) {
                            element.setTrickMove(sector, moves.optInt(sector, element.trickMoves[sector]))
                        }
                    }
                }
                // A one-tap palette button stored its move the same way: an
                // index into the runtime's table. Only the elements that are
                // still skill buttons are touched, so a rebound spare is safe.
                if (legacySkills && element.kind == ControlKind.SKILL) {
                    val moved = SkillCatalog.fromNativeIndex(element.value)
                    if (moved >= 0) element.value = moved
                }
                // A custom toggle's target layout. A slot that has since been
                // deleted leaves the id in place: the player can point the
                // toggle somewhere else, and the toggle itself still works.
                if (item.has("profile")) {
                    element.toggleProfile = item.optString("profile", "").trim()
                }
                // A custom toggle's assigned game action. A file from before the
                // presets, or one naming an action this build dropped, starts
                // unassigned rather than holding a guess.
                if (item.has("toggleAction")) {
                    element.toggleAction = ToggleAction.of(item.optString("toggleAction", ""))
                }
                item.optJSONArray("swipeActions")?.let { actions ->
                    for (index in 0 until min(DIRECTIONS.size, actions.length())) {
                        val entry = actions.optJSONObject(index) ?: continue
                        val modifier = runCatching {
                            SwipeModifier.valueOf(entry.optString("m", SwipeModifier.NONE.name))
                        }.getOrDefault(SwipeModifier.NONE)
                        val flick = runCatching {
                            SwipeFlick.valueOf(entry.optString("s", SwipeFlick.NONE.name))
                        }.getOrDefault(SwipeFlick.NONE)
                        element.setSwipeAction(
                            DIRECTIONS[index],
                            SwipeAction(entry.optInt("b", element.swipeBit(DIRECTIONS[index])),
                                modifier, entry.optBoolean("d", false), flick,
                                holdThrough = entry.optBoolean("h", false),
                                fakeShot = entry.optBoolean("fs", false)),
                        )
                    }
                }
            }
            // Controls the player removed stay removed; an id the file has no
            // element for was never on the pad to begin with.
            root.optJSONArray("removed")?.let { gone ->
                for (i in 0 until gone.length()) {
                    val id = gone.optString(i, "")
                    if (id.isNotEmpty()) layout.remove(id)
                }
            }
        }

        /**
         * Repairs a layout that could not be read cleanly: the movement stick is
         * not optional, and a pad with almost nothing left on it is
         * indistinguishable from a broken file, so it starts over.
         */
        /**
         * The v8 migration: a layout from before the canonical map carried a
         * second geometry for some controls, and moving one copy left the other
         * where it was. Folding takes the defending values the player last set
         * as the one place the control has, then drops the copies, so the two
         * pads can never disagree again.
         */
        private fun foldDefendOverrides(layout: ControlLayout) {
            for (element in layout.elements) {
                if (!element.hasDefendOverride()) continue
                element.defendX?.let { element.xFrac = it }
                element.defendY?.let { element.yFrac = it }
                element.defendSize?.let { element.sizeDp = it }
                element.defendAlpha?.let { element.alpha = it }
                element.defendVisible?.let { element.visible = it }
                element.mergeStance()
            }
        }

        private fun sanitize(layout: ControlLayout) {
            if (layout.find("stick") == null) {
                defaults(layout.widthDp, layout.heightDp, layout.profile).find("stick")
                    ?.let { layout.elements.add(it) }
            }
            // Only an empty pad is certainly broken: a player may deliberately
            // hide all but one control, and wiping that would be a bug.
            if (layout.elements.isEmpty()) layout.resetAll()
            for (element in layout.elements) {
                // L1 belongs to the pad, not to one stance or one screen. It
                // shipped as an attacking control, so every menu the engine named
                // -- the pause sheet, a substitution screen, the walk-out -- and
                // the whole defending pad took it off the screen and put it back
                // a moment later. A pad saved while it was conditional (the
                // reference export included) is levelled here, which is the one
                // place every saved pad passes, and its second defending-pad
                // switch is dropped so the player's own visibility switch is the
                // only thing that can hide it.
                if (element.id == "lb") {
                    element.shownWhen = PhaseMask.ALWAYS
                    element.defendVisible = null
                }
                // SW2 is the advanced-instructions button, and its factory word
                // is ADV now. A pad saved under the old word keeps that word as
                // if the player had typed it, so the rename would never show.
                if (element.id == "sw2" && element.label == "SW2") element.label = "ADV"
                // The shoulders are modifiers, not swipe targets (see offersSwipes
                // in the editor). A layout saved before that rule can still carry
                // directions on L1/R1, and the pad would fire them; they are
                // dropped on load, which is the one place every saved pad passes.
                if (element.kind == ControlKind.BUTTON &&
                    (element.value == NativeBridge.LB || element.value == NativeBridge.RB)
                ) {
                    element.swipeUp = 0
                    element.swipeDown = 0
                    element.swipeLeft = 0
                    element.swipeRight = 0
                    element.swipeTap = 0
                    element.swipeUpMod = SwipeModifier.NONE
                    element.swipeDownMod = SwipeModifier.NONE
                    element.swipeLeftMod = SwipeModifier.NONE
                    element.swipeRightMod = SwipeModifier.NONE
                    element.swipeUpDouble = false
                    element.swipeDownDouble = false
                    element.swipeLeftDouble = false
                    element.swipeRightDouble = false
                    element.swipeUpFlick = SwipeFlick.NONE
                    element.swipeDownFlick = SwipeFlick.NONE
                    element.swipeLeftFlick = SwipeFlick.NONE
                    element.swipeRightFlick = SwipeFlick.NONE
                    // A dropped direction drops its hold with it: a shoulder
                    // whose swipes were removed must not keep holding R2.
                    element.swipeUpHoldThrough = false
                    element.swipeDownHoldThrough = false
                    element.swipeLeftHoldThrough = false
                    element.swipeRightHoldThrough = false
                }
            }
        }

        // ---- saved layouts (slots) ------------------------------------------

        private fun store(context: Context) = LayoutStore(context.filesDir)

        /** The name a layout file carries, or "" for one that has none. */
        private fun nameIn(text: String): String =
            runCatching { JSONObject(text).optString("name", "") }.getOrDefault("")

        /** The same layout text with its display name set. */
        private fun withName(text: String, name: String): String = try {
            val root = JSONObject(text)
            root.put("name", name.trim().take(40))
            root.toString(2)
        } catch (_: Throwable) {
            text
        }

        /**
         * Every saved pad, numbered slots first.
         *
         * The old named profiles are folded in first: their file names held the
         * name, so it is recovered into the file before the file stops being a
         * profile. A player who saved "Away pad" on the old build finds
         * "Away Pad" in the list rather than `away_pad`.
         */
        fun listSlots(context: Context): List<LayoutSlot> {
            val store = store(context)
            store.migrateLegacy { id, text -> withName(text, LayoutStore.prettyId(id)) }
            return store.list { _, text -> nameIn(text) }
        }

        /**
         * Saves the pad into [id], under [name]; false when it could not be
         * written. The id is the file, and the name lives inside it, so a save
         * never renames the slot a TG1/TG2 mapping points at.
         */
        fun saveSlot(context: Context, layout: ControlLayout, id: String, name: String): Boolean =
            store(context).write(id, withName(layout.toJson(), name.ifBlank { LayoutStore.prettyId(id) }))

        /** Renames a saved pad without touching its controls. */
        fun renameSlot(context: Context, id: String, name: String): Boolean {
            val store = store(context)
            val text = store.read(id) ?: return false
            return store.write(id, withName(text, name.ifBlank { LayoutStore.prettyId(id) }))
        }

        /** Copies one saved pad into another place, under a name of its own. */
        fun duplicateSlot(context: Context, fromId: String, toId: String, name: String): Boolean {
            val store = store(context)
            val text = store.read(fromId) ?: return false
            return store.write(toId, withName(text, name.ifBlank { LayoutStore.prettyId(toId) }))
        }

        /** The first numbered slot with nothing in it, or null when all five are used. */
        fun freeSlot(context: Context): String? = store(context).freeNumberedId()

        /**
         * The five numbered places the "Save Layout" picker offers, with the
         * name of the layout in each taken one, so the player can see what an
         * overwrite would replace before answering the prompt.
         */
        fun saveSlots(context: Context): List<SaveSlotChoice> =
            store(context).saveChoices { _, text -> nameIn(text) }

        fun loadSlot(context: Context, id: String): ControlLayout? {
            val text = store(context).read(id) ?: return null
            return parse(text)
        }

        fun deleteSlot(context: Context, id: String): Boolean = store(context).delete(id)

        /**
         * The old profile entry points, kept so a caller written before slots
         * still works: a profile is a named slot, sanitised the same way.
         */
        fun saveProfile(context: Context, layout: ControlLayout, name: String): Boolean =
            saveSlot(context, layout, LayoutStore.sanitize(name), name)

        fun listProfiles(context: Context): List<String> =
            listSlots(context).filter { !it.numbered }.map { it.id }

        fun loadProfile(context: Context, name: String): ControlLayout? =
            loadSlot(context, LayoutStore.sanitize(name))

        fun deleteProfile(context: Context, name: String): Boolean =
            deleteSlot(context, LayoutStore.sanitize(name))

        fun hasBackup(context: Context): Boolean = File(context.filesDir, BACKUP_NAME).exists()

        /**
         * The pad a fresh install starts from, and the one a reset puts back:
         * the layout this build ships ([BuiltinLayout]) for the modern profile,
         * and the factory pad for any other. A user-saved slot is never read
         * here -- [load] only falls back to this when there is no file yet.
         */
        fun starterLayout(
            widthDp: Float = 800f,
            heightDp: Float = 360f,
            profile: String = PROFILE_MODERN,
        ): ControlLayout =
            if (profile == PROFILE_MODERN) {
                parse(BuiltinLayout.JSON, widthDp, heightDp) ?: defaults(widthDp, heightDp, profile)
            } else {
                defaults(widthDp, heightDp, profile)
            }

        /**
         * Where everything starts: a football pad laid out for thumbs, the way
         * PES is played on a phone. The left thumb has only the move stick. The
         * right thumb has everything else in an arc around the four actions:
         *
         *  - Cross / A (pass) at the bottom, where the thumb rests, with
         *    Square / X (lob, cross) beside it: close enough to roll between,
         *    with a gap a thumb does not bridge by accident.
         *  - R1 / RB (sprint, "run") bigger and left of the actions, so the
         *    thumb can hold it and slide onto pass or shoot.
         *  - L1 / LB (change player) above the actions, the next thing the thumb
         *    reaches for when defending.
         *  - The skill stick above the sprint button; L2 / R2 small, under the
         *    HUD and the MENU button at the top; start and select top centre.
         *
         * Positions are in dp from the nearest edge, so the thumb distances are
         * the same on every phone and a wider screen only opens up the middle.
         * Nothing touches (with the touch slack) from a 592 x 336 dp window up.
         *
         * The game's default binding, for reference: Cross pass, Circle shoot,
         * Square lob / cross, Triangle through pass, R1 sprint, L1 change player.
         */
        fun defaults(
            widthDp: Float = 800f,
            heightDp: Float = 360f,
            profile: String = PROFILE_MODERN,
        ): ControlLayout {
            val w = max(widthDp, 320f)
            val h = max(heightDp, 240f)

            /** A control at x, y dp: positive from the left / top, negative from the right / bottom. */
            fun place(
                id: String, kind: ControlKind, value: Int, label: String,
                x: Float, y: Float, size: Float, alpha: Float = 0.45f, visible: Boolean = true,
                shownWhen: PhaseMask = PhaseMask.ALWAYS, sub: String = "", sub2: String = "",
                toggle: Boolean = false, role: ControlRole = ControlRole.of(value),
                // The sixteen custom controls start stowed: present in the model
                // so a saved binding has somewhere to live, absent from the pad
                // until Add a Control puts one back.
                stowed: Boolean = CustomFamily.of(id) != null,
            ) = ControlElement(
                id, kind, value, label,
                (if (x >= 0f) x else w + x) / w, (if (y >= 0f) y else h + y) / h,
                size, alpha, visible, toggle, shownWhen = shownWhen, sub = sub, sub2 = sub2,
                role = role, stowed = stowed,
            )

            val centre = w / 2f
            val pad = ControlLayout(
                mutableListOf(
                    // Left thumb: movement.
                    place("stick", ControlKind.STICK, 0, "LS", 95f, -95f, 150f, 0.40f),

                    // The two-stage switch, above the socket: a 150 dp stick is
                    // 75 dp of radius around a centre 95 dp up, so its rim is at
                    // 170 dp and the switch's own half-height clears it by a
                    // thumb's width. 64 dp across because its two halves say
                    // MATCH and MENU now, and words need more room than digits.
                    // Always on screen: the player's own switch, reachable in a
                    // match, in a menu and before kick-off alike. It holds no
                    // bit: the ring is travel, not a sprint.
                    place("stick_mode", ControlKind.STICK_MODE, 0, "MODE", 95f, -200f, 64f, 0.55f),

                    // Right thumb: the four actions as the pad's diamond. `sub`
                    // is what the control does on the ball; the fake shot and
                    // the editor read it, so the words matter.
                    // The second line is what the same button does without the
                    // ball. The title already decides that from possession; the
                    // pad only has to say so (`sub2` is drawn in the defending
                    // stance).
                    // 64 dp across: the diamond's diagonals now clear by 7.5 dp
                    // with both touch slacks counted, instead of the old 68 dp
                    // pad's 2 dp. Pass sits a little higher so the gap to B and
                    // X is the same in both directions.
                    place("a", ControlKind.BUTTON, NativeBridge.A, "A", -110f, -54f, 64f, sub = "PASS", sub2 = "PRESS"),
                    place("b", ControlKind.BUTTON, NativeBridge.B, "B", -48f, -110f, 64f, sub = "CROSS", sub2 = "TEAM"),
                    place("x", ControlKind.BUTTON, NativeBridge.X, "X", -172f, -110f, 64f, sub = "SHOOT", sub2 = "SLIDE"),
                    place("y", ControlKind.BUTTON, NativeBridge.Y, "Y", -110f, -172f, 64f, sub = "THROUGH", sub2 = "GK"),

                    // The shoulders where a pad has them: L2 / L1 along the top left,
                    // R1 / R2 along the top right, triggers outermost. L1 is on the
                    // pad in every phase and on both pads: it is the change-player
                    // key with or without the ball, and a control that came and went
                    // with the stance or with a menu was pressed a moment after it
                    // had gone. The switch below is the near-thumb copy.
                    place("lt", ControlKind.TRIGGER, 0, "LT", 44f, 76f, 56f),
                    place("lb", ControlKind.BUTTON, NativeBridge.LB, "LB", 110f, 76f, 56f),

                    // The defending player switch, one thumb slide left of pass
                    // and clear of it and of the slide tackle: the top-left LB is
                    // across the screen from the right thumb. Same LB bit, so no
                    // binding changes; shown only on the defending pad.
                    place("switch", ControlKind.BUTTON, NativeBridge.LB, "LB", -212f, -45f, 56f,
                        shownWhen = PhaseMask.DEFEND, sub2 = "SWITCH"),

                    place("rb", ControlKind.BUTTON, NativeBridge.RB, "RB", -110f, 76f, 56f),
                    place("rt", ControlKind.TRIGGER, 1, "RT", -44f, 76f, 56f),

                    // The skill stick, left of the actions.
                    place("right_stick", ControlKind.STICK, 1, "RS", -250f, -170f, 100f, 0.40f),

                    // The skill palette: one button per move, played as a whole
                    // macro. Hidden until the player turns it on, as the swipe
                    // pad is, and shown only over the pitch, where a move means
                    // anything. `value` is an index into [SkillCatalog], so the
                    // order there is the order here and must not be shuffled.
                    // 60 dp apart so no two of their touch areas meet: a button
                    // 48 dp across is a 24 dp circle plus 6 dp of slack, so
                    // anything closer is a thumb that means one and gets the
                    // other. The column stops 40 dp above the bottom edge, clear
                    // of the gesture bar.
                    // The two skill buttons: hold one and a ring of four moves
                    // opens under the thumb; slide and lift to play the whole
                    // macro. Nothing happens on a quick tap. They are
                    // independent -- own position, size, opacity, switch and
                    // four sectors each -- and the second ships beside the
                    // first so the feature is there without an edit.
                    // Always on screen: the buttons are the player's own
                    // controls and `shownIn` ignores the phase mask for them,
                    // so the engine naming a menu can never take them away. It
                    // is still marked ALWAYS here so a newly written layout says
                    // the same thing the code does.
                    place("trick", ControlKind.TRICK, 0, "SKILL", -240f, -268f, 64f, 0.45f, shownWhen = PhaseMask.ALWAYS),
                    place("trick2", ControlKind.TRICK, 0, "SKILL 2", -132f, -268f, 64f, 0.45f, shownWhen = PhaseMask.ALWAYS),

                    // The two set-piece wheels and the switch that shows them.
                    // Five sectors each (SetPieceWheel): the free kick's five
                    // commands, and the corner's four directions plus one the
                    // owner has not assigned. The switch arms a twelve-second
                    // window -- no runtime signal says a set piece is happening,
                    // so the player asks for the wheels instead of the pad
                    // guessing. Match only; the editor still draws all three.
                    // They ship off, like the swipe patch: a new control that
                    // appears on a pad nobody edited is a control in the way.
                    // The editor's ball list has them, dimmed, and one tap puts
                    // them on the pad.
                    place(SetPieceWheel.TOGGLE, ControlKind.SET_PIECE_SHOW, 0, "SET PIECE",
                        -352f, -268f, 64f, 0.55f, visible = false),
                    place(SetPieceWheel.FREE_KICK, ControlKind.SET_PIECE, 0, "FREE KICK",
                        -240f, -342f, 64f, 0.45f, visible = false, shownWhen = PhaseMask.MATCH),
                    place(SetPieceWheel.CORNER, ControlKind.SET_PIECE, 0, "CORNER",
                        -132f, -342f, 64f, 0.45f, visible = false, shownWhen = PhaseMask.MATCH),

                    // Four-way swipes, hidden until the player binds a direction:
                    // an unbound swipe stays out of the way rather than
                    // duplicating an action button. The four action buttons take
                    // their own swipes as well; this patch is for a gesture the
                    // player wants off the buttons altogether.
                    place("swipe", ControlKind.SWIPE, 0, "SWIPE", -215f, -52f, 96f, 0.40f, visible = false),

                    // The camera: a region, not a control, so it is invisible in
                    // play and only outlined in the editor. It lies under
                    // everything (the overlay looks for it last), so it turns the
                    // view on an empty stretch of screen without ever taking a
                    // touch from a button or the stick. It sits in the free band
                    // between the left stick and the skill stick, clear of every
                    // control that is on screen by default; the editor can move
                    // it, resize it, or turn it off.
                    place("look", ControlKind.LOOK, 0, "LOOK", 330f, 200f, 300f, 0f,
                        shownWhen = PhaseMask.MATCH),

                    // The d-pad: tactics and mentality in a match, navigation in
                    // the menus. It sits above the left thumb and clear of the
                    // movement stick's socket, the shoulders and the look band's
                    // controls; over the pitch it fades out after four idle
                    // seconds (DpadAutoHide), so it does not sit on the pitch
                    // for a whole match. In the menus it never fades.
                    place("dpad", ControlKind.DPAD, 0, "D-PAD", 200f, -240f, 110f, 0.40f,
                        shownWhen = PhaseMask.ALWAYS),

                    // Stick clicks: kept for the editor, hidden until wanted. R3
                    // sits out of the skill palette's column, which it used to
                    // share: two controls on one spot is a thumb that means one
                    // and gets the other.
                    place("l3", ControlKind.BUTTON, NativeBridge.L3, "L3", 200f, -40f, 52f, visible = false),
                    place("r3", ControlKind.BUTTON, NativeBridge.R3, "R3", -430f, -45f, 52f, visible = false),

                    // Menus have to be found at a glance in a football game.
                    place("start", ControlKind.BUTTON, NativeBridge.START, "START", centre + 60f, 37f, 54f, 0.75f),
                    place("back", ControlKind.BUTTON, NativeBridge.BACK, "SELECT", centre - 40f, 37f, 54f, 0.75f),

                    // Ten spare buttons, hidden until the player binds one. Each
                    // takes a centre tap plus four swipes (its `swipeTap` and
                    // `swipeUp/Down/Left/Right`), so a command the title has but
                    // the default pad does not is one edit away. Hidden means
                    // hidden: an unbound spare on screen would be a dead circle
                    // under the thumb.
                    place("c1", ControlKind.CUSTOM, 0, "C1", 60f, 60f, 48f, 0.40f, visible = false),
                    place("c2", ControlKind.CUSTOM, 0, "C2", 116f, 60f, 48f, 0.40f, visible = false),
                    place("c3", ControlKind.CUSTOM, 0, "C3", 172f, 60f, 48f, 0.40f, visible = false),
                    place("c4", ControlKind.CUSTOM, 0, "C4", 228f, 60f, 48f, 0.40f, visible = false),
                    place("c5", ControlKind.CUSTOM, 0, "C5", 284f, 60f, 48f, 0.40f, visible = false),
                    place("c6", ControlKind.CUSTOM, 0, "C6", 340f, 60f, 48f, 0.40f, visible = false),
                    place("c7", ControlKind.CUSTOM, 0, "C7", 396f, 60f, 48f, 0.40f, visible = false),
                    place("c8", ControlKind.CUSTOM, 0, "C8", 452f, 60f, 48f, 0.40f, visible = false),
                    place("c9", ControlKind.CUSTOM, 0, "C9", 508f, 60f, 48f, 0.40f, visible = false),
                    place("c10", ControlKind.CUSTOM, 0, "C10", 564f, 60f, 48f, 0.40f, visible = false),

                    // The jockey button: the left trigger, latched. Holding LT
                    // with a thumb is how a defender contains a runner, and a
                    // thumb that is holding it cannot tackle; tapping it on
                    // leaves both thumbs for the tackle and the player switch.
                    // A trigger, so it draws and reads exactly like LT does.
                    place("jockey", ControlKind.TRIGGER, 0, "JCK", 176f, 76f, 56f, 0.45f,
                        visible = false, toggle = true, role = ControlRole.JOCKEY),

                    // The close-control toggle: the right trigger, latched. R2 is
                    // held for as long as the toggle is on, so the thumb that
                    // would be holding close control can press something else
                    // instead. A trigger, so it draws and reads exactly like R2
                    // does. It sits in the free band below the d-pad, clear of
                    // every default control and of sw1/sw2's swipe corridors.
                    place("controll", ControlKind.TRIGGER, 1, "Controll", 245f, 205f, 56f,
                        toggle = true, shownWhen = PhaseMask.MATCH),

                    // Six custom toggles, hidden and unassigned: a latch the
                    // player assigns to whatever the pad is missing, one game
                    // action each, held for as long as the toggle is on.
                    place("tg1", ControlKind.LATCH, 0, "TG1", 60f, 150f, 52f, 0.40f, visible = false),
                    place("tg2", ControlKind.LATCH, 0, "TG2", 120f, 150f, 52f, 0.40f, visible = false),
                    place("tg3", ControlKind.LATCH, 0, "TG3", 180f, 150f, 52f, 0.40f, visible = false),
                    place("tg4", ControlKind.LATCH, 0, "TG4", 240f, 150f, 52f, 0.40f, visible = false),
                    place("tg5", ControlKind.LATCH, 0, "TG5", 300f, 150f, 52f, 0.40f, visible = false),
                    place("tg6", ControlKind.LATCH, 0, "TG6", 360f, 150f, 52f, 0.40f, visible = false),

                    // Two tactical five-way buttons, hidden until the player
                    // wants them. sw1 carries the quick tactics and the
                    // attack/defence level, sw2 the advanced instructions under
                    // LT; both take a custom command on the centre tap.
                    // They are parked on the empty stretch the camera band
                    // covers -- the one place a 88 dp control's four corridors
                    // reach nothing -- and move wherever the player wants them
                    // once they are on.
                    place("sw1", ControlKind.TACTICAL, 0, "SW1", 230f, 300f, 88f, 0.40f, visible = false),
                    place("sw2", ControlKind.TACTICAL, 0, "ADV", 340f, 300f, 88f, 0.40f, visible = false),

                    // Stick 2: the movement socket again, without the sprint.
                    // Same throw, same grab, same shaping -- but no rim latch and
                    // no two-stage ring, so its outer circle is still full pace
                    // rather than a run. For the menus, where a run is a scroll,
                    // and for dribbling that has to stay at a walking pace. Its
                    // own element and its own thumb; hidden until the player
                    // adds it, like the spares.
                    place("stick2", ControlKind.STICK, 0, "LS2", 330f, 100f, 150f, 0.40f,
                        visible = false, shownWhen = PhaseMask.MATCH),

                    // The team mentality pair, stacked one above the other: the
                    // upper button raises the mentality and the lower one lowers
                    // it, each by sending the title's own double press of the
                    // d-pad. Nothing is held, so no thumb can leave a direction
                    // down. Parked in the band between the d-pad and the action
                    // diamond, clear of both and of every swipe corridor.
                    // Always on screen: the mentality pair is part of the pad,
                    // not a match-only extra. It used to be hidden whenever the
                    // engine named a menu, which left the touch layout without
                    // its ATTACK and DEFENSE buttons in exactly the screens the
                    // player was looking at them from.
                    // The word under the arrow is the button's own name. It
                    // read "ATTACKING", which is a description of the stance,
                    // not the label the pad shows anywhere else.
                    place("mentality_atk", ControlKind.MENTALITY, NativeBridge.UP, "ATTACK",
                        410f, 222f, 132f, 0.55f, sub = "ATTACK"),
                    place("mentality_def", ControlKind.MENTALITY, NativeBridge.DOWN, "DEFENSE",
                        410f, 150f, 132f, 0.55f, sub = "DEFENSE"),
                ),
                widthDp, heightDp, profile,
            )
            if (profile == PROFILE_CLASSIC) applyClassicSpacing(pad, w, h)
            applyDefaultSwipes(pad)
            applyDefaultTrick(pad)
            applyDefaultTactics(pad)
            return pad
        }

        /**
         * The pad as it was before the retune: 68 dp actions, the old diamond
         * and the old switch spot. Offered as a profile so an update does not
         * move a thumb that had learned where things were.
         */
        private fun applyClassicSpacing(pad: ControlLayout, w: Float, h: Float) {
            fun place(id: String, x: Float, y: Float, size: Float) {
                val element = pad.find(id) ?: return
                element.xFrac = (if (x >= 0f) x else w + x) / w
                element.yFrac = (if (y >= 0f) y else h + y) / h
                element.sizeDp = size
            }
            place("a", -110f, -52f, 68f)
            place("b", -52f, -110f, 68f)
            place("x", -168f, -110f, 68f)
            place("y", -110f, -168f, 68f)
            place("switch", -205f, -45f, 56f)
        }

        /**
         * The sixteen starting swipes.
         *
         * PES 2017 plays each command as a base button plus a held modifier:
         * L1 (LB) is the lobbed or early variant, L2 (LT) the manual one, R1
         * (RB) the driven one and R2 (RT) the controlled or finesse one. The
         * cross's low ball is the title's own double tap. Shoot's right swipe
         * (RB + shoot) points at pass, which is also the fake-shot drag; the
         * fake shot wins that gesture (see SwipePriority), so the swipe fires
         * only when the drag is not towards pass.
         */
        private fun applyDefaultSwipes(pad: ControlLayout) {
            fun bind(id: String, up: SwipeAction, down: SwipeAction, left: SwipeAction, right: SwipeAction) {
                val element = pad.find(id) ?: return
                element.setSwipeAction(Swipe.UP, up)
                element.setSwipeAction(Swipe.DOWN, down)
                element.setSwipeAction(Swipe.LEFT, left)
                element.setSwipeAction(Swipe.RIGHT, right)
            }

            // Pass: one-two on the up swipe, the player switch on the down
            // swipe (LB alone: the pass the thumb pressed is never sent with
            // it), a real R2 hold on the left swipe, driven ground on the
            // right. The one-two is still on the double tap of the button.
            //
            // The left swipe is R2 and only R2: the trigger stays down for as
            // long as the thumb keeps the gesture, and the pass the button
            // would otherwise send is suppressed for that whole gesture (see
            // HoldSwipe in TouchOverlayView). A quick pass tap is untouched.
            bind(
                "a",
                SwipeAction.held(SwipeModifier.LB, NativeBridge.A),
                SwipeAction.switchPlayer(),
                SwipeAction.hold(SwipeModifier.RT),
                SwipeAction.held(SwipeModifier.RT, NativeBridge.A),
            )
            // Through pass: chipped, manual, lofted, controlled.
            bind(
                "y",
                SwipeAction.held(SwipeModifier.LB, NativeBridge.Y),
                SwipeAction.held(SwipeModifier.LT, NativeBridge.Y),
                SwipeAction.held(SwipeModifier.RB, NativeBridge.Y),
                SwipeAction.held(SwipeModifier.RT, NativeBridge.Y),
            )
            // Cross: early/deep, the title's own low cross on the down swipe,
            // manual, controlled curl.
            //
            // The down swipe is the low cross again, exactly as the v0.2.4
            // release bound it: the title reads two quick presses of cross as
            // the low ball, so this is a double tap of B. A real R2 hold is
            // still one editor press away (SwipeCatalogue.holds).
            bind(
                "b",
                SwipeAction.held(SwipeModifier.LB, NativeBridge.B),
                SwipeAction.double(NativeBridge.B),
                SwipeAction.held(SwipeModifier.LT, NativeBridge.B),
                SwipeAction.held(SwipeModifier.RT, NativeBridge.B),
            )
            // Shoot: chip, finesse, the manual one, driven.
            //
            // The left swipe is L2 + shoot again, exactly as the v0.2.4
            // release bound it: X with the manual modifier held for the
            // sequence's own dwell. The fake shot is still one editor press
            // away (SwipeCatalogue), and a quick X tap still shoots.
            bind(
                "x",
                SwipeAction.held(SwipeModifier.LB, NativeBridge.X),
                SwipeAction.held(SwipeModifier.RT, NativeBridge.X),
                SwipeAction.held(SwipeModifier.LT, NativeBridge.X),
                SwipeAction.held(SwipeModifier.RB, NativeBridge.X),
            )
        }

        /**
         * The two tactical five-way buttons' starting commands.
         *
         * The title's tactics live on the d-pad, and its advanced instructions
         * are the same arms under LT (docs/touch-controls.md). So sw1 is the
         * d-pad's tactical half -- up and down cycle the preset tactics, and the
         * left and right arms are the double taps that lower and raise the
         * attack/defence level -- and sw2 is the four instructions LT + d-pad
         * arms. The centre tap of each is left unbound: it is the custom slot,
         * and a command nobody asked for is worse than one more binding.
         *
         * Quick tactics has no key of its own in the title's pad, so it rides
         * the nearest thing that does: LB + d-pad down, the modifier family the
         * rest of the pad already uses for the same arm. It is one tap in the
         * editor to move it.
         */
        private fun applyDefaultTactics(pad: ControlLayout) {
            fun bind(id: String, up: SwipeAction, down: SwipeAction, left: SwipeAction, right: SwipeAction) {
                val element = pad.find(id) ?: return
                element.setSwipeAction(Swipe.UP, up)
                element.setSwipeAction(Swipe.DOWN, down)
                element.setSwipeAction(Swipe.LEFT, left)
                element.setSwipeAction(Swipe.RIGHT, right)
            }
            bind(
                "sw1",
                SwipeAction.of(NativeBridge.UP),
                SwipeAction.held(SwipeModifier.LB, NativeBridge.DOWN),
                SwipeAction.double(NativeBridge.DOWN),
                SwipeAction.double(NativeBridge.UP),
            )
            bind(
                "sw2",
                SwipeAction.held(SwipeModifier.LT, NativeBridge.UP),
                SwipeAction.held(SwipeModifier.LT, NativeBridge.DOWN),
                SwipeAction.held(SwipeModifier.LT, NativeBridge.LEFT),
                SwipeAction.held(SwipeModifier.LT, NativeBridge.RIGHT),
            )
        }

        /**
         * The two skill buttons' four starting moves each, in the wheel's own
         * order: right, up, left, down. No two sectors of one button share a
         * move, both buttons are useful without an edit, and the rest of the
         * catalogue is one binding away in the editor.
         */
        private fun applyDefaultTrick(pad: ControlLayout) {
            pad.find("trick")?.let { element ->
                for (sector in SkillCatalog.DEFAULT_WHEEL.indices) {
                    element.setTrickMove(sector, SkillCatalog.DEFAULT_WHEEL[sector])
                }
            }
            pad.find("trick2")?.let { element ->
                for (sector in SkillCatalog.DEFAULT_WHEEL_TWO.indices) {
                    element.setTrickMove(sector, SkillCatalog.DEFAULT_WHEEL_TWO[sector])
                }
            }
        }

        /**
         * The name printed on a control: its Xbox name, or the PlayStation one --
         * unless the player has renamed it, in which case the player's own word
         * wins on both.
         *
         * The console names are for the controls that ship with one, which is
         * why they are looked up by id at all. Applying them unconditionally is
         * what made a rename invisible on exactly the controls people rename: a
         * spare typed "SW1" or "SW2" went back to the factory word as soon as it
         * was drawn.
         */
        fun labelFor(element: ControlElement, playStation: Boolean): String {
            if (element.label != factoryLabel(element.id)) return element.label
            if (!playStation) return element.label
            return when (element.id) {
                // The pass button, not B: in PlayStation glyphs it sits where
                // the cross is, and the short name for that button is "X".
                "a" -> "X"
                "b" -> "CIRCLE"
                "x" -> "SQUARE"
                "y" -> "TRIANGLE"
                "lb" -> "L1"
                "rb" -> "R1"
                "lt" -> "L2"
                "rt" -> "R2"
                "stick" -> "L"
                "right_stick" -> "R"
                "trick" -> "SKILL"
                "trick2" -> "SKILL 2"
                "jockey" -> "JCK"
                "tg1" -> "TG1"
                "tg2" -> "TG2"
                "tg3" -> "TG3"
                "tg4" -> "TG4"
                "tg5" -> "TG5"
                "tg6" -> "TG6"
                "sw1" -> "SW1"
                "sw2" -> "ADV"
                "start" -> "START"
                "back" -> "SELECT"
                else -> element.label
            }
        }

        /**
         * The label an id ships with, so a rename can be told from it: every
         * control starts as its id in capitals, apart from the handful the pads
         * have always called something else.
         */
        private fun factoryLabel(id: String): String = when (id) {
            "stick" -> "LS"
            "right_stick" -> "RS"
            "stick2" -> "LS2"
            "trick" -> "SKILL"
            "trick2" -> "SKILL 2"
            "jockey" -> "JCK"
            "start" -> "START"
            "back" -> "SELECT"
            "sw1" -> "SW1"
            "sw2" -> "ADV"
            else -> id.uppercase()
        }
    }
}
