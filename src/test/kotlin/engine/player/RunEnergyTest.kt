package engine.player

import api.bot.script.InventoryProductionFixtures
import io.luna.LunaContext
import io.luna.game.model.Direction
import io.luna.game.model.EntityType
import io.luna.game.model.Position
import io.luna.game.model.def.VarpDefinition
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerCredentials
import io.luna.game.model.mob.PlayerRights
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.path.route.RouteStrategy
import io.luna.net.client.GameClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.util.ArrayDeque

/**
 * Checks who pays run energy for running: players and moderators do, administrators and developers do not.
 *
 * @author cbartram
 */
class RunEnergyTest {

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

    /** A running player at [START] on open ground, on the way to a tile 10 tiles east. */
    private fun runner(rights: PlayerRights, runEnergy: Double): Player {
        val context = mock(LunaContext::class.java, RETURNS_DEEP_STUBS)
        `when`(context.game.thread).thenReturn(Thread.currentThread())
        `when`(context.world.collisionManager.traversable(any<Position>(), any<EntityType>(), any<Direction>(),
            anyInt(), any<RouteStrategy>())).thenReturn(true)
        return Player(context, PlayerCredentials("runner", "fixture")).also {
            it.setClient(mock(GameClient::class.java, RETURNS_DEEP_STUBS))
            it.rights = rights
            it.position = START
            it.setRunEnergy(runEnergy, false)
            it.isRunning = true
            it.walking.replacePath(ArrayDeque(listOf(START.translate(10, 0))))
        }
    }

    private fun Player.tilesEast() = position.x - START.x

    @ParameterizedTest
    @EnumSource(names = ["ADMINISTRATOR", "DEVELOPER"])
    fun staffRunForFree(rights: PlayerRights) {
        val player = runner(rights, 100.0)
        repeat(5) { player.walking.process() }
        assertEquals(10, player.tilesEast(), "every tick runs")
        assertEquals(100.0, player.runEnergy)
    }

    @ParameterizedTest
    @EnumSource(names = ["ADMINISTRATOR", "DEVELOPER"])
    fun staffRunWithoutAnyEnergyLeft(rights: PlayerRights) {
        val player = runner(rights, 0.0)
        player.walking.process()
        assertEquals(2, player.tilesEast(), "the first tick runs")
        assertTrue(player.isRunning && player.walking.isRunning, "the running mode stays on")
        assertEquals(100.0, player.runEnergy, "and the energy is full")
    }

    @ParameterizedTest
    @EnumSource(names = ["PLAYER", "MODERATOR"])
    fun everyoneElsePaysAndRunsOut(rights: PlayerRights) {
        // one running tick drains 0.59 at 0 kg and Agility 1
        val player = runner(rights, 1.0)
        player.walking.process()
        assertEquals(2, player.tilesEast(), "the first tick runs")
        assertEquals(0.41, player.runEnergy, 1e-9)
        player.walking.process()
        assertEquals(3, player.tilesEast(), "the energy runs out, so the second tick walks")
        assertFalse(player.isRunning || player.walking.isRunning, "the running mode turns off")
    }
}
