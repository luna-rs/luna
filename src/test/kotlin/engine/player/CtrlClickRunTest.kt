package engine.player

import api.bot.script.InventoryProductionFixtures
import api.predef.scriptListeners
import io.luna.LunaContext
import io.luna.game.event.EventListener
import io.luna.game.event.impl.WalkingEvent
import io.luna.game.event.impl.WalkingEvent.WalkingOrigin
import io.luna.game.model.Direction
import io.luna.game.model.EntityType
import io.luna.game.model.Position
import io.luna.game.model.def.VarpDefinition
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerCredentials
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.path.route.RouteStrategy
import io.luna.net.client.GameClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.util.ArrayDeque

/**
 * Checks that a Ctrl click inverts the run mode for that path only: a walking player runs it and a running player
 * walks it, the saved run setting (varp 173) never changes, and the inversion ends with the path.
 *
 * @author cbartram
 */
class CtrlClickRunTest {

    companion object {
        private val START = Position(3200, 3200)

        @JvmStatic
        @BeforeAll
        fun initialize() {
            InventoryProductionFixtures.initializeCombat()
            val running = PersistentVarp.RUNNING.clientId
            if (VarpDefinition.ALL.get(running).isEmpty) {
                VarpDefinition.ALL.storeDefinition(VarpDefinition(running, 0))
            }
        }
    }

    /** A player at [START] on open ground, with the given run energy and saved run setting. */
    private fun player(runEnergy: Double = 100.0, running: Boolean = false): Player {
        val context = mock(LunaContext::class.java, RETURNS_DEEP_STUBS)
        `when`(context.game.thread).thenReturn(Thread.currentThread())
        `when`(context.world.collisionManager.traversable(any<Position>(), any<EntityType>(), any<Direction>(),
            anyInt(), any<RouteStrategy>())).thenReturn(true)
        return Player(context, PlayerCredentials("runner", "fixture")).also {
            it.setClient(mock(GameClient::class.java, RETURNS_DEEP_STUBS))
            it.position = START
            it.setRunEnergy(runEnergy, false)
            it.walking.isRunning = running
            it.varpManager.setValue(PersistentVarp.RUNNING, if (running) 1 else 0)
        }
    }

    /** A path of [tiles] tiles east of [START]. */
    private fun east(tiles: Int) = ArrayDeque(listOf(START.translate(tiles, 0)))

    private fun Player.tilesEast() = position.x - START.x

    private fun Player.savedRunning() = varpManager.getValue(PersistentVarp.RUNNING) == 1

    @Test
    fun ctrlClickRunsAWalkingPlayer() {
        val player = player()
        player.walking.replacePath(east(10))
        player.walking.isInvertRun = true

        player.walking.process()
        assertEquals(2, player.tilesEast(), "two tiles in the first tick")
        assertTrue(player.runEnergy < 100.0, "running drains energy")
        player.walking.process()
        assertEquals(4, player.tilesEast(), "two tiles in the second tick")

        assertFalse(player.walking.isRunning, "the running mode stays off")
        assertFalse(player.savedRunning(), "the saved run setting stays off")
    }

    @Test
    fun ctrlClickWalksARunningPlayer() {
        val player = player(running = true)
        player.walking.replacePath(east(10))
        player.walking.isInvertRun = true

        player.walking.process()
        assertEquals(1, player.tilesEast(), "one tile in the first tick")
        player.walking.process()
        assertEquals(2, player.tilesEast(), "one tile in the second tick")
        assertEquals(100.0, player.runEnergy, "walking spends no energy")

        assertTrue(player.walking.isRunning, "the running mode stays on")
        assertTrue(player.savedRunning(), "the saved run setting stays on")
    }

    @Test
    fun plainClicksAreUnchanged() {
        val walker = player()
        walker.walking.replacePath(east(10))
        walker.walking.process()
        assertEquals(1, walker.tilesEast(), "a walking player walks")

        val runner = player(running = true)
        runner.walking.replacePath(east(10))
        runner.walking.process()
        assertEquals(2, runner.tilesEast(), "a running player runs")
    }

    @Test
    fun inversionEndsWithThePath() {
        val player = player()
        player.walking.replacePath(east(3))
        player.walking.isInvertRun = true
        player.walking.process()
        assertTrue(player.walking.isInvertRun, "the inversion lasts while the path has steps")
        player.walking.process()
        assertEquals(3, player.tilesEast())
        assertFalse(player.walking.isInvertRun, "a finished path ends the inversion")

        player.walking.replacePath(east(10))
        player.walking.isInvertRun = true
        player.walking.replacePath(east(8))
        assertFalse(player.walking.isInvertRun, "another path ends the inversion")

        player.walking.isInvertRun = true
        player.walking.replaceForcedPath(east(8))
        assertFalse(player.walking.isInvertRun, "a scripted path ends the inversion")

        player.walking.isInvertRun = true
        player.walking.addStep(Direction.EAST)
        assertFalse(player.walking.isInvertRun, "a single queued step ends the inversion")

        player.walking.isInvertRun = true
        player.walking.clear()
        assertFalse(player.walking.isInvertRun, "clearing the queue ends the inversion")

        player.walking.isInvertRun = true
        assertFalse(player.walking.isInvertRun, "an empty queue has nothing to invert")
    }

    @Test
    fun runningOutOfEnergyWalksTheRestOfTheClick() {
        // one running tick drains 0.67 at 0 kg
        val player = player(runEnergy = 1.0)
        player.walking.replacePath(east(10))
        player.walking.isInvertRun = true

        player.walking.process()
        assertEquals(2, player.tilesEast(), "the first tick runs")
        player.walking.process()
        assertEquals(3, player.tilesEast(), "the energy runs out, so the second tick walks")
        assertFalse(player.walking.isInvertRun, "the rest of the path is walked")
        player.walking.process()
        assertEquals(4, player.tilesEast(), "and later ticks walk too")

        assertFalse(player.walking.isRunning, "the running mode stays off")
        assertFalse(player.savedRunning(), "the saved run setting stays off")
    }

    @Test
    fun turningRunOnDuringACtrlClickKeepsRunning() {
        val player = player()
        player.walking.replacePath(east(10))
        player.walking.isInvertRun = true
        player.walking.process()
        assertEquals(2, player.tilesEast())

        player.isRunning = true
        assertFalse(player.walking.isInvertRun, "the run setting takes over the rest of the path")
        player.walking.process()
        assertEquals(4, player.tilesEast(), "and the player keeps running")
        assertTrue(player.savedRunning())
    }

    @Test
    fun turningRunOffDuringACtrlClickKeepsWalking() {
        val player = player(running = true)
        player.walking.replacePath(east(10))
        player.walking.isInvertRun = true
        player.walking.process()
        assertEquals(1, player.tilesEast())

        player.isRunning = false
        assertFalse(player.walking.isInvertRun, "the run setting takes over the rest of the path")
        player.walking.process()
        assertEquals(2, player.tilesEast(), "and the player keeps walking")
        assertFalse(player.savedRunning())
    }

    @Test
    fun walkingScriptInvertsPlannedClicks() {
        val listener = walkingListener()
        val player = player()

        // a click the packet reader prepared, the way every real click arrives
        listener.apply(plannedClick(player, forced = false, ctrlHeld = true))
        assertTrue(player.walking.isInvertRun, "a planned Ctrl click inverts")
        player.walking.process()
        assertEquals(2, player.tilesEast(), "and the walking player runs")

        listener.apply(plannedClick(player, forced = false, ctrlHeld = false))
        assertFalse(player.walking.isInvertRun, "a planned plain click does not")

        listener.apply(plannedClick(player, forced = true, ctrlHeld = true))
        assertTrue(player.walking.isEmpty, "a forced route without noclip is refused")
        assertFalse(player.walking.isInvertRun, "so there is nothing to invert")

        val stale = plannedClick(player, forced = false, ctrlHeld = true)
        player.position = player.position.translate(0, 1)
        listener.apply(stale)
        assertTrue(player.walking.isEmpty, "a route planned from another tile is dropped")
        assertFalse(player.walking.isInvertRun, "so there is nothing to invert")
        assertFalse(player.savedRunning(), "the saved run setting stays off")
    }

    /** A click 5 tiles east of the player with its route already planned, as the packet reader prepares it. */
    private fun plannedClick(player: Player, forced: Boolean, ctrlHeld: Boolean): WalkingEvent {
        val target = player.position.translate(5, 0)
        val event = WalkingEvent(player, ArrayDeque(listOf(target)), WalkingOrigin.MAIN_SCREEN, ctrlHeld)
        event.plannedPath = player.walking.planPath(ArrayDeque(listOf(target)), forced, 100) { _, _ -> true }.get()
        return event
    }

    @Test
    fun walkingScriptInvertsForCtrlClicksOnly() {
        val listener = walkingListener()
        val player = player()

        // events without a planned route take the script's other branch
        listener.apply(WalkingEvent(player, east(10), WalkingOrigin.MAIN_SCREEN, true))
        assertTrue(player.walking.isInvertRun, "a Ctrl click inverts")
        player.walking.process()
        assertEquals(2, player.tilesEast(), "and the walking player runs")

        listener.apply(WalkingEvent(player, east(10), WalkingOrigin.MINIMAP, false))
        assertFalse(player.walking.isInvertRun, "a plain click after it does not")

        listener.apply(WalkingEvent(player, east(10), WalkingOrigin.INTERACTION, true))
        assertTrue(player.walking.isInvertRun, "walking to an NPC or object inverts too")
        assertFalse(player.savedRunning(), "the saved run setting stays off")
    }

    /** The listener of `walking.kts`, loaded without leaving it registered. */
    private fun walkingListener(): EventListener<WalkingEvent> {
        val first = scriptListeners.size
        Class.forName("engine.player.Walking").getConstructor(Array<String>::class.java)
            .newInstance(emptyArray<String>() as Any)
        @Suppress("UNCHECKED_CAST")
        val listener = scriptListeners.drop(first).single() as EventListener<WalkingEvent>
        scriptListeners.subList(first, scriptListeners.size).clear()
        return listener
    }
}
