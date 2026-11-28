package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The MATCH/MENU switch's state machine, without a view or a device.
 *
 * Every case drives [StickSwitch] through the same inputs the pad feeds it --
 * the engine's flow and phase, the pause, START and Cross as press edges -- and
 * checks the stage that comes out and the order the stages came in. The point of
 * the sequences is that the mode is a result, not a button callback: a press
 * that changes nothing must return nothing, and a press that resumes must return
 * MATCH on that press.
 */
class StickSwitchTest {

    /** The switch and the stages it asked to be applied, in order. */
    private class Pad(auto: Boolean = true, paused: Boolean = false) {
        val switch = StickSwitch().apply { this.auto = auto }
        val applied = ArrayList<Int>()

        init {
            if (paused) feed(switch.onPaused(true))
        }

        fun feed(next: Int?) {
            if (next != null) applied += next
        }

        /** A match being played, as the engine names it. */
        fun inMatch() {
            feed(switch.onMatchState(MatchState.IN_PLAY))
            feed(switch.onPhase(GamePhase.MATCH))
        }

        /** The title's own menus, as the engine names them. */
        fun inMenus() {
            feed(switch.onMatchState(MatchState.MENUS))
            feed(switch.onPhase(GamePhase.MENUS))
        }

        fun start() = feed(switch.onStart())
        fun cross() = feed(switch.onCross())
        fun navigate() = switch.onNavigate()
        fun sync() = feed(switch.sync())
        fun tap(stage: Int) = switch.onTap(stage)
    }

    private val MENU = Prefs.STAGE_TWO
    private val MATCH = Prefs.STAGE_ONE

    // ---- the required sequences --------------------------------------------

    @Test
    fun matchStartMenu() {
        val pad = Pad()
        pad.inMatch()
        assertEquals(listOf(MATCH), pad.applied)
        pad.start()
        assertEquals(listOf(MATCH, MENU), pad.applied)
        assertEquals(MENU, pad.switch.mode)
        assertTrue(pad.switch.menu)
    }

    @Test
    fun menuStartMatch() {
        val pad = Pad()
        pad.inMatch()
        pad.start()
        pad.start()
        assertEquals(listOf(MATCH, MENU, MATCH), pad.applied)
        assertFalse(pad.switch.menu)
    }

    @Test
    fun menuCrossMatch() {
        val pad = Pad()
        pad.inMatch()
        pad.start()
        pad.cross()
        assertEquals(listOf(MATCH, MENU, MATCH), pad.applied)
        assertEquals(MATCH, pad.switch.mode)
        assertFalse(pad.switch.menu)
    }

    @Test
    fun matchStartMenuStartQuicklyMatch() {
        // The reported bug: both presses land close together, with no engine
        // sample between them. The second press is a valid press, not a repeat:
        // nothing here has a clock to swallow it.
        val pad = Pad()
        pad.inMatch()
        pad.start()
        pad.start()
        assertEquals(listOf(MATCH, MENU, MATCH), pad.applied)
        assertEquals(MATCH, pad.switch.mode)
    }

    @Test
    fun matchStartMenuCrossQuicklyMatch() {
        val pad = Pad()
        pad.inMatch()
        pad.start()
        pad.cross()
        assertEquals(listOf(MATCH, MENU, MATCH), pad.applied)
    }

    @Test
    fun startInsideARealMenuLeavesTheMenuHalfOn() {
        // A title screen that is already a menu: START is the title's own key,
        // it does not open or close the pad's pause sheet, and the switch stays
        // MENU however many times it is pressed.
        val pad = Pad()
        pad.inMenus()
        assertEquals(listOf(MENU), pad.applied)
        pad.start()
        pad.start()
        assertEquals(listOf(MENU), pad.applied)
        assertEquals(MENU, pad.switch.mode)
    }

    @Test
    fun repeatedPressesAreExactlyTheTransitionsThePlayerMade() {
        // START/START/START/Cross twice over: four presses, four transitions,
        // in order, and then silence -- no duplicate and no delayed stage.
        val pad = Pad()
        pad.inMatch()
        pad.start()
        pad.start()
        pad.start()
        pad.cross()
        pad.cross()
        assertEquals(listOf(MATCH, MENU, MATCH, MENU, MATCH), pad.applied)
        pad.sync()
        pad.sync()
        assertEquals("re-syncing an unchanged state changes nothing", 5, pad.applied.size)
    }

    @Test
    fun autoOffLeavesThePlayersSwitchAlone() {
        val pad = Pad(auto = false)
        pad.inMatch()
        pad.inMenus()
        pad.start()
        pad.cross()
        pad.sync()
        assertTrue("nothing is forced with auto off", pad.applied.isEmpty())
        assertNull(pad.switch.mode)
        // The player's own tap stays where it was put: the machine has no say.
        pad.tap(MENU)
        assertNull("a tap is not an automatic transition", pad.switch.mode)
        assertTrue(pad.applied.isEmpty())
        // Turning auto on reads the game and follows it from then on.
        pad.switch.auto = true
        pad.sync()
        assertEquals(listOf(MENU), pad.applied)
    }

    @Test
    fun afterNavigatingTheSheetCrossSelectsARowAndTheSwitchStaysOnMenu() {
        val pad = Pad()
        pad.inMatch()
        pad.start()
        pad.navigate()
        pad.cross()
        assertEquals(listOf(MATCH, MENU), pad.applied)
        assertEquals(MENU, pad.switch.mode)
        assertTrue(pad.switch.menu)
        // The row the player selected is a real menu, and leaving it is the
        // engine's flow change: the match comes back on its own signal.
        pad.inMenus()
        pad.inMatch()
        assertEquals(listOf(MATCH, MENU, MATCH), pad.applied)
        assertFalse("no menu-only state survives the return", pad.switch.menu)
    }

    // ---- the engine's answer ------------------------------------------------

    @Test
    fun theNamedFlowDecidesWhichHalf() {
        val pad = Pad()
        pad.inMenus()
        assertEquals(MENU, pad.switch.mode)
        pad.inMatch()
        assertEquals(MATCH, pad.switch.mode)
        pad.inMatch()
        assertEquals("a repeated answer is not a transition", 2, pad.applied.size)
    }

    @Test
    fun aLoadingMatchIsTheMatchFlow() {
        val pad = Pad()
        pad.feed(pad.switch.onMatchState(MatchState.LOADING))
        assertEquals(MATCH, pad.switch.mode)
        // START before kick-off is the title's skip, not the pause sheet.
        pad.start()
        assertEquals("the pre-match START does not open a sheet", false, pad.switch.menu)
        assertEquals(1, pad.applied.size)
    }

    @Test
    fun aPhaseWithNoNamedFlowStillAnswers() {
        // An engine that has not named a flow yet: menus is a menu, a match is
        // the match, and nothing named at all leaves the switch alone.
        val pad = Pad()
        pad.feed(pad.switch.onPhase(GamePhase.MENUS))
        assertEquals(MENU, pad.switch.mode)
        pad.feed(pad.switch.onPhase(GamePhase.MATCH))
        assertEquals(MATCH, pad.switch.mode)
        val nothing = Pad()
        assertNull(nothing.switch.sync())
        assertTrue(nothing.applied.isEmpty())
    }

    @Test
    fun theAppPauseIsAMenu() {
        val pad = Pad()
        pad.inMatch()
        pad.feed(pad.switch.onPaused(true))
        assertEquals(MENU, pad.switch.mode)
        pad.feed(pad.switch.onPaused(false))
        assertEquals(MATCH, pad.switch.mode)
    }

    @Test
    fun theEngineMenuClosesThePadsSheet() {
        val pad = Pad()
        pad.inMatch()
        pad.start()
        assertTrue(pad.switch.menu)
        // The title entered one of its own screens: the pad's sheet cannot
        // outlive it, and the engine's MENUS is the answer.
        pad.inMenus()
        assertFalse(pad.switch.menu)
        assertEquals(MENU, pad.switch.mode)
        // START in that menu is the title's: no phantom transition.
        pad.start()
        assertEquals(MENU, pad.switch.mode)
    }

    // ---- a tap, and the resume against a stale sample ----------------------

    @Test
    fun aTapStandsUntilTheGameMovesOn() {
        val pad = Pad()
        pad.inMatch()
        pad.tap(MENU)
        assertEquals("the tap is not a transition of the machine's", 1, pad.applied.size)
        pad.sync()
        assertEquals("the tap keeps the player's choice", null, pad.switch.sync())
        assertEquals(1, pad.applied.size)
        // A pause is a different state: auto answers again, and that answer is
        // MENU, which is where the player already was.
        pad.feed(pad.switch.onPaused(true))
        // ...and resuming is a state change too, so auto's MATCH comes back.
        pad.feed(pad.switch.onPaused(false))
        assertEquals(MATCH, pad.switch.mode)
    }

    @Test
    fun aResumeOutranksAStaleSampleUntilTheEngineAgrees() {
        // No named flow, a coarse phase, and a resume: the press must not be
        // undone by a menu the phase is still reporting from before it.
        val pad = Pad()
        pad.feed(pad.switch.onPhase(GamePhase.MATCH))
        pad.start()
        assertEquals(MENU, pad.switch.mode)
        pad.feed(pad.switch.onPhase(GamePhase.MENUS))
        assertEquals("the open sheet is fresher than the sample", MENU, pad.switch.mode)
        pad.cross()
        assertEquals("the resume returns MATCH on the press", MATCH, pad.switch.mode)
        pad.sync()
        assertEquals("and the stale sample cannot undo it", MATCH, pad.switch.mode)
        // The engine agreeing is what ends the exception, without a stage change.
        pad.feed(pad.switch.onPhase(GamePhase.MATCH))
        assertEquals(MATCH, pad.switch.mode)
    }

    // ---- the key ------------------------------------------------------------

    @Test
    fun theKeyTellsEveryStateApart() {
        val playing = Pad().apply { inMatch() }.switch
        val sheet = Pad().apply { inMatch(); start() }.switch
        val paused = Pad(paused = true).switch
        val menus = Pad().apply { inMenus() }.switch
        val keys = setOf(playing.key(), sheet.key(), paused.key(), menus.key())
        assertEquals("the pause, the sheet, the menus and play are four states", 4, keys.size)
        // A tap made in play stops standing once the sheet opens.
        assertNotEquals(playing.key(), sheet.key())
    }
    // ---- what a fresh installation gets --------------------------------------

    /**
     * Manual, not Auto: the switch waits for the pill unless the player has
     * asked for otherwise. Nothing the game does may move it on its own, and
     * the hidden Stick Switch row is not a reason to turn Auto on.
     */
    @Test
    fun aFreshInstallationIsManual() {
        assertFalse("the saved default is Manual", Prefs.DEFAULT_STICK_AUTO)
        assertFalse("the switch starts Manual too", StickSwitch().auto)

        val pad = Pad(auto = Prefs.DEFAULT_STICK_AUTO)
        pad.inMatch()
        pad.inMenus()
        pad.inMatch()
        pad.start()
        pad.cross()
        pad.sync()
        pad.feed(pad.switch.onPaused(true))
        pad.feed(pad.switch.onMatchState(MatchState.IN_PLAY))

        assertTrue("Manual never moves the switch by itself", pad.applied.isEmpty())
        assertNull(pad.switch.mode)
    }

    /** Auto still follows the title, exactly as before, once it is switched on. */
    @Test
    fun autoStillWorksWhenItIsEnabled() {
        val pad = Pad(auto = true)

        pad.inMatch()
        assertEquals(listOf(MATCH), pad.applied)
        pad.inMenus()
        assertEquals(listOf(MATCH, MENU), pad.applied)
        pad.inMatch()
        assertEquals(listOf(MATCH, MENU, MATCH), pad.applied)
    }

    /** A player who turns Auto on later starts following from that moment. */
    @Test
    fun autoCanBeSwitchedOnLater() {
        val pad = Pad(auto = Prefs.DEFAULT_STICK_AUTO)
        pad.inMatch()
        assertTrue(pad.applied.isEmpty())

        pad.switch.auto = true
        pad.sync()
        assertEquals(listOf(MATCH), pad.applied)
        pad.start()
        assertEquals(listOf(MATCH, MENU), pad.applied)
    }

    /**
     * And a tap on the pill still overrides a switch that is on: it is applied
     * by the caller directly, and the next sync in the same game state leaves it
     * alone. With auto off the tap is not an override -- Manual has no auto to
     * override.
     */
    @Test
    fun thePillStillOverridesAuto() {
        val pad = Pad(auto = true)
        pad.inMatch()
        pad.tap(Prefs.STAGE_TWO)
        assertEquals(MENU, pad.switch.mode)
        pad.sync()
        assertEquals("the override holds", MENU, pad.switch.mode)
        assertEquals(listOf(MATCH), pad.applied)

        val manual = Pad(auto = Prefs.DEFAULT_STICK_AUTO)
        manual.inMatch()
        manual.tap(Prefs.STAGE_TWO)
        assertNull("Manual has no auto to override", manual.switch.mode)
    }
}
