package game.player.command

import api.bot.script.InventoryProductionFixtures
import game.skill.magic.teleportSpells.TeleportAction
import io.luna.LunaContext
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.event.impl.CommandEvent
import io.luna.game.event.impl.ObjectClickEvent.ObjectFirstClickEvent
import io.luna.game.event.impl.UseItemEvent.ItemOnItemEvent
import io.luna.game.event.impl.WalkingEvent
import io.luna.game.event.impl.WalkingEvent.WalkingOrigin
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerCredentials
import io.luna.game.model.`object`.GameObject
import io.luna.net.client.GameClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.util.ArrayDeque

/**
 * Checks what a jailed player can and cannot do.
 *
 * @author cbartram
 */
class JailControllerTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun initialize() {
            InventoryProductionFixtures.initializeCombat()
        }
    }

    private val player: Player = run {
        val context = mock(LunaContext::class.java, RETURNS_DEEP_STUBS)
        `when`(context.game.thread).thenReturn(Thread.currentThread())
        Player(context, PlayerCredentials("prisoner", "fixture")).also {
            it.setClient(mock(GameClient::class.java, RETURNS_DEEP_STUBS))
        }
    }

    private val controller = JailController(player)

    @Test
    fun blocksWalkingAndWorldInteraction() {
        assertFalse(controller.event(WalkingEvent(player, ArrayDeque<Position>(), WalkingOrigin.MAIN_SCREEN, false)))
        assertFalse(controller.event(ObjectFirstClickEvent(player, mock(GameObject::class.java))))
    }

    @Test
    fun allowsButtonsAndItemOnItem() {
        assertTrue(controller.event(ButtonClickEvent(player, 2458)))
        assertTrue(controller.event(ItemOnItemEvent(player, 1755, 1623, 0, 1, 3214, 3214)))
    }

    @Test
    fun blocksOnlyTheHomeCommands() {
        assertFalse(controller.event(CommandEvent(player, "home", "home")))
        assertFalse(controller.event(CommandEvent(player, "stuck", "stuck")))
        assertTrue(controller.event(CommandEvent(player, "xp", "xp")))
    }

    @Test
    fun blocksTeleportsAndCombat() {
        assertFalse(controller.teleport(mock(TeleportAction::class.java)))
        assertFalse(controller.combat(mock(Npc::class.java)))
    }

    @Test
    fun savesThePlayerInTheCell() {
        assertEquals(Jail.CELL, controller.persistencePosition)
    }

    @Test
    fun aNewPlayerIsNotJailed() {
        assertFalse(Jail.isJailed(player))
        assertNull(Jail.releaseTime(player))
    }
}
