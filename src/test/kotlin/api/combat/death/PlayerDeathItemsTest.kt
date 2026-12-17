package api.combat.death

import api.bot.script.InventoryProductionFixtures
import api.predef.*
import engine.combat.prayer.CombatPrayer
import io.luna.game.model.item.Item
import io.luna.game.model.item.economy.WorldEconomy
import io.luna.game.model.mob.PlayerRights
import io.luna.game.model.mob.SkullIcon
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

/**
 * Checks the death hook's keep count and its split of carried items into kept and lost.
 *
 * @author cbartram
 */
class PlayerDeathItemsTest {
    companion object {
        private const val RUNE_PLATEBODY = 1127
        private const val RUNE_FULL_HELM = 1163
        private const val RUNE_SCIMITAR = 1333
        private const val DRAGON_DAGGER = 1215
        private const val LOBSTER = 379
        private const val COINS = 995
        private const val GHOSTSPEAK_AMULET = 552
        private val PRICES = mapOf(RUNE_PLATEBODY to 38_400L, RUNE_FULL_HELM to 20_000L, DRAGON_DAGGER to 17_000L,
                                   RUNE_SCIMITAR to 15_000L, LOBSTER to 150L, COINS to 1L)

        @JvmStatic @BeforeAll fun definitions() = InventoryProductionFixtures.initializeCombat()
    }

    private val fixtureWorld = world
    private val originalEconomy = fixtureWorld.economy
    private val economy = mock(WorldEconomy::class.java)
    private lateinit var bot: Bot

    @BeforeEach fun prices() {
        `when`(fixtureWorld.economy).thenReturn(economy)
        `when`(economy.getPrice(anyInt())).thenAnswer { PRICES[it.getArgument<Int>(0)] ?: 0L }
        bot = InventoryProductionFixtures.bot()
        `when`(bot.rights).thenReturn(PlayerRights.PLAYER)
    }

    @AfterEach fun restoreEconomy() {
        `when`(fixtureWorld.economy).thenReturn(originalEconomy)
    }

    private fun skulled() = `when`(bot.skullIcon).thenReturn(SkullIcon.WHITE)

    private fun protectItem() = `when`(bot.combat.prayers.isActive(CombatPrayer.PROTECT_ITEM)).thenReturn(true)

    private fun carried() = listOf(Item(LOBSTER), Item(RUNE_SCIMITAR), Item(RUNE_PLATEBODY), Item(DRAGON_DAGGER),
                                   Item(RUNE_FULL_HELM))

    @Test fun keepCountFollowsTheSkullAndProtectItem() {
        assertEquals(3, PlayerDeathItems.keepCount(bot))
        protectItem()
        assertEquals(4, PlayerDeathItems.keepCount(bot))
        skulled()
        assertEquals(1, PlayerDeathItems.keepCount(bot))
        `when`(bot.combat.prayers.isActive(CombatPrayer.PROTECT_ITEM)).thenReturn(false)
        assertEquals(0, PlayerDeathItems.keepCount(bot))
    }

    @Test fun anUnskulledPlayerKeepsTheThreeMostValuableItems() {
        val selection = PlayerDeathItems.select(carried(), PlayerDeathItems.keepCount(bot))
        assertEquals(listOf(RUNE_PLATEBODY, RUNE_FULL_HELM, DRAGON_DAGGER), selection.kept.map { it.id })
        assertEquals(listOf(RUNE_SCIMITAR, LOBSTER), selection.lost.map { it.id })
    }

    @Test fun aSkulledPlayerKeepsNothing() {
        skulled()
        val selection = PlayerDeathItems.select(carried(), PlayerDeathItems.keepCount(bot))
        assertTrue(selection.kept.isEmpty())
        assertEquals(listOf(RUNE_PLATEBODY, RUNE_FULL_HELM, DRAGON_DAGGER, RUNE_SCIMITAR, LOBSTER),
                     selection.lost.map { it.id })
    }

    @Test fun protectItemKeepsOneMore() {
        protectItem()
        val selection = PlayerDeathItems.select(carried(), PlayerDeathItems.keepCount(bot))
        assertEquals(listOf(RUNE_PLATEBODY, RUNE_FULL_HELM, DRAGON_DAGGER, RUNE_SCIMITAR), selection.kept.map { it.id })
        assertEquals(listOf(LOBSTER), selection.lost.map { it.id })
    }

    @Test fun protectionIsSpentOnUnitsOfAStack() {
        val selection = PlayerDeathItems.select(listOf(Item(COINS, 10_000), Item(LOBSTER)), 3)
        assertEquals(listOf(Item(LOBSTER), Item(COINS, 2)), selection.kept)
        assertEquals(listOf(Item(COINS, 9_998)), selection.lost)
    }

    @Test fun untradeableItemsAreNeitherKeptNorLost() {
        val selection = PlayerDeathItems.select(listOf(Item(GHOSTSPEAK_AMULET), Item(LOBSTER)), 0)
        assertTrue(selection.kept.isEmpty())
        assertEquals(listOf(Item(LOBSTER)), selection.lost)
    }

    @Test fun onlyAdministratorsAndDevelopersKeepEverythingOutsideBetaMode() {
        for (rights in PlayerRights.values()) {
            `when`(bot.rights).thenReturn(rights)
            assertEquals(rights < PlayerRights.ADMINISTRATOR, PlayerDeathItems.losesItems(bot, false), rights.name)
            assertTrue(PlayerDeathItems.losesItems(bot, true), rights.name)
        }
    }
}
