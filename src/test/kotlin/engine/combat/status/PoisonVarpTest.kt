package engine.combat.status

import api.bot.script.InventoryProductionFixtures
import api.predef.ext.*
import engine.combat.status.StatusAction.Companion.statusEffectData
import engine.combat.status.hooks.PoisonStatusEffect
import engine.combat.status.hooks.PoisonStatusEffect.Companion.POISON_VARP
import game.player.item.consume.potion.Potion
import io.luna.game.model.def.VarpDefinition
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.attr.AttributeMap
import io.luna.game.model.mob.varp.Varp
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

/**
 * Checks that a player's client is told through varp 102 whether the player is poisoned, which turns the hitpoints orb
 * green: when poison starts and ends, when antipoison cures it, and when a player logs in with or without saved poison.
 *
 * @author cbartram
 */
class PoisonVarpTest {
    companion object {
        @JvmStatic @BeforeAll fun defineTheVarp() {
            InventoryProductionFixtures.initialize()
            // the cache defines it on a real server; a varp is only valid once defined
            if (VarpDefinition.ALL.get(POISON_VARP).isEmpty) {
                VarpDefinition.ALL.storeDefinition(VarpDefinition(POISON_VARP, 0))
            }
        }
    }

    private val attributes = AttributeMap()
    private lateinit var player: Player
    private lateinit var status: StatusAction

    /** Every poison varp value the client was sent, in order. */
    private val shown = mutableListOf<Int>()
    private val messages = mutableListOf<String>()

    @BeforeEach fun player() {
        player = mock(Player::class.java, RETURNS_DEEP_STUBS)
        `when`(player.attributes()).thenReturn(attributes)
        doAnswer {
            val varp = it.getArgument<Varp>(0)
            if (varp.id == POISON_VARP) shown += varp.value
            null
        }.`when`(player).sendVarp(any(Varp::class.java))
        doAnswer { messages += it.getArgument<Any>(0).toString(); null }.`when`(player).sendMessage(any())
        status = statusOf(player)
    }

    /** A fresh status action that the player's own status checks (such as poison's antipoison check) also see. */
    private fun statusOf(player: Player): StatusAction {
        val action = StatusAction(player)
        `when`(player.status).thenReturn(action)
        return action
    }

    /** Runs the status action for [ticks] game ticks. */
    private fun tick(ticks: Int) = repeat(ticks) { status.run() }

    @Test fun poisonShowsAtOnceAndClearsWhenItWearsOff() {
        assertTrue(status.add(PoisonStatusEffect(player, 2)))
        assertEquals(listOf(1), shown)
        assertEquals(listOf("You have been poisoned!"), messages)

        tick(30)
        assertTrue(status.isPoisoned(), "the first poison hit leaves severity 1")
        assertEquals(listOf(1), shown, "nothing is sent while the poison keeps running")
        tick(30)
        assertFalse(status.isPoisoned())
        assertEquals(listOf(1, 0), shown)
    }

    @Test fun strongerPoisonKeepsTheOrbGreenWithoutSendingAgain() {
        status.add(PoisonStatusEffect(player, 2))
        assertTrue(status.add(PoisonStatusEffect(player, 6)))
        assertEquals(listOf(1), shown)
    }

    @Test fun antipoisonPotionCuresAtOnce() {
        status.add(PoisonStatusEffect(player, 20))
        assertTrue(status.add(PotionStatusEffect(player, StatusEffectType.ANTIPOISON, 150.ticks,
                                                  Potion.ANTIPOISON_POTION)))
        assertFalse(status.isPoisoned(), "the poison does not wait for its next 30 tick run")
        assertEquals(listOf(1, 0), shown)

        assertFalse(status.add(PoisonStatusEffect(player, 20)), "antipoison still protects")
        assertEquals(listOf(1, 0), shown)
    }

    @Test fun strangeFruitCuresAtOnce() {
        status.add(PoisonStatusEffect(player, 20))
        status.add(BasicStatusEffect(player, StatusEffectType.FRUIT_ANTIPOISON, 30.ticks, persistent = true,
                                     refreshable = true))
        assertFalse(status.isPoisoned())
        assertEquals(listOf(1, 0), shown)
    }

    @Test fun removingPoisonClearsTheOrb() {
        status.add(PoisonStatusEffect(player, 20))
        status.remove(StatusEffectType.POISONED)
        assertEquals(listOf(1, 0), shown)
        status.remove(StatusEffectType.POISONED)
        assertEquals(listOf(1, 0), shown, "removing poison that is not there sends nothing")
    }

    @Test fun loginWithSavedPoisonShowsItWithoutTheMessage() {
        status.add(PoisonStatusEffect(player, 20))
        status.save()
        assertTrue(player.statusEffectData.size() > 0)
        shown.clear()
        messages.clear()

        status = statusOf(player)
        status.load()
        assertTrue(status.isPoisoned())
        assertEquals(listOf(1), shown)
        assertTrue(messages.isEmpty())
    }

    @Test fun loginWithoutPoisonClearsAnOrbLeftGreenByAnEarlierLogin() {
        status.load()
        assertFalse(status.isPoisoned())
        assertEquals(listOf(0), shown)
    }
}
