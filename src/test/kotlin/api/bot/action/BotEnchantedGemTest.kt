package api.bot.action

import api.bot.action.trading.BotTradeIntentions
import api.bot.script.InventoryProductionFixtures
import game.skill.slayer.ActiveSlayerTask
import game.skill.slayer.EnchantedGem
import game.skill.slayer.Slayer.activeSlayerTask
import game.skill.slayer.SlayerMaster
import game.skill.slayer.SlayerTaskType
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify

/**
 * Checks when Slayer bots buy, want and use an enchanted gem, without a running server.
 *
 * @author cbartram
 */
class BotEnchantedGemTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initialize()
    }

    @Test fun anOwnedGemIsNeitherBoughtNorWanted() = runBlocking<Unit> {
        val bot = InventoryProductionFixtures.bot()
        InventoryProductionFixtures.bank(bot, Item(EnchantedGem.ID))
        assertTrue(BotEnchantedGem.buy(bot, mock(Npc::class.java)) { true })
        assertEquals(0, BotTradeIntentions.literalSupplyTarget(bot, EnchantedGem.ID))
    }

    @Test fun aBotWithoutCoinsWantsAGemForLater() = runBlocking<Unit> {
        val bot = InventoryProductionFixtures.bot()
        assertFalse(BotEnchantedGem.buy(bot, mock(Npc::class.java)) { true })
        assertEquals(1, BotTradeIntentions.literalSupplyTarget(bot, EnchantedGem.ID))
    }

    @Test fun onlyABotWithoutAGemWantsOne() {
        val owner = InventoryProductionFixtures.bot()
        InventoryProductionFixtures.inventory(owner, Item(EnchantedGem.ID))
        BotEnchantedGem.want(owner)
        assertEquals(0, BotTradeIntentions.literalSupplyTarget(owner, EnchantedGem.ID))

        val other = InventoryProductionFixtures.bot()
        BotEnchantedGem.want(other)
        assertEquals(1, BotTradeIntentions.literalSupplyTarget(other, EnchantedGem.ID))
    }

    @Test fun aBankedGemIsNotActivated() = runBlocking<Unit> {
        val bot = InventoryProductionFixtures.bot()
        InventoryProductionFixtures.bank(bot, Item(EnchantedGem.ID))
        bot.activeSlayerTask = ActiveSlayerTask(SlayerTaskType.COW, SlayerMaster.TURAEL, 10)
        assertFalse(BotEnchantedGem.checkProgress(bot) { true })
        verify(bot.actionHandler.inventory, never()).clickItem(anyInt(), anyInt(), anyInt())
    }

    @Test fun aGemIsNotActivatedWithoutATask() = runBlocking<Unit> {
        val bot = InventoryProductionFixtures.bot()
        InventoryProductionFixtures.inventory(bot, Item(EnchantedGem.ID))
        assertFalse(BotEnchantedGem.checkProgress(bot) { true })
        verify(bot.actionHandler.inventory, never()).clickItem(anyInt(), anyInt(), anyInt())
    }

    @Test fun checksAreMinutesApart() {
        repeat(100) {
            val wait = BotEnchantedGem.nextCheck(1_000L) - 1_000L
            assertTrue(wait in 300L..1000L, "wait was $wait ticks")
        }
    }
}
