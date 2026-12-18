package api.bot.action.trading

import api.bot.action.trading.BotTradeIntentions.RecordedSupplyPlan
import api.bot.script.InventoryProductionFixtures
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`

/**
 * Tests the read-only copies of a bot's activity supply and tool upgrade plans.
 *
 * @author cbartram
 */
class BotRecordedPlansTest {
    companion object {
        private const val NOW = 1_000_000L
        private const val HALF_HOUR = 30 * 60_000L
        private const val LOGS = 1511
        private const val COAL = 453
        private const val BRONZE_AXE = 1351
        private const val RUNE_AXE = 1359

        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()
    }

    private lateinit var bot: Bot

    @BeforeEach fun setup() {
        bot = InventoryProductionFixtures.bot()
        `when`(bot.username).thenReturn("tester")
    }

    @Test fun newBotHasNoPlans() {
        assertEquals(emptyList<Any>(), BotTradeIntentions.recordedSupplyPlans(bot, NOW))
        assertEquals(emptyList<Any>(), BotTradeIntentions.recordedToolUpgrades(bot, NOW))
    }

    @Test fun supplyPlansTellTheirTargetAndExpiry() {
        BotTradeIntentions.recordStockTarget(bot, LOGS, 40, NOW)
        BotTradeIntentions.recordStockTarget(bot, COAL, 25, NOW)

        val plans = BotTradeIntentions.recordedSupplyPlans(bot, NOW)

        assertEquals(listOf(COAL to 25, LOGS to 40), plans.map { it.itemId to it.target })
        assertTrue(plans.all { it.minimum in 1..it.target && it.expires == NOW + HALF_HOUR }, plans.toString())
    }

    @Test fun supplyPlanCopyDoesNotFollowTheBot() {
        BotTradeIntentions.recordStockTarget(bot, LOGS, 40, NOW)
        val before = BotTradeIntentions.recordedSupplyPlans(bot, NOW)

        BotTradeIntentions.recordStockTarget(bot, LOGS, 90, NOW)
        BotTradeIntentions.recordStockTarget(bot, COAL, 25, NOW)

        assertEquals(listOf(40), before.map { it.target })
        assertEquals(2, BotTradeIntentions.recordedSupplyPlans(bot, NOW).size)
        @Suppress("UNCHECKED_CAST")
        assertThrows(UnsupportedOperationException::class.java) { (before as MutableList<RecordedSupplyPlan>).clear() }
    }

    @Test fun expiredPlansAreLeftOutWithoutBeingRemoved() {
        BotTradeIntentions.recordStockTarget(bot, LOGS, 40, NOW)

        assertEquals(emptyList<Any>(), BotTradeIntentions.recordedSupplyPlans(bot, NOW + HALF_HOUR))
        assertEquals(1, BotTradeIntentions.recordedSupplyPlans(bot, NOW).size)
    }

    @Test fun toolUpgradesTellWhatSatisfiesThem() {
        BotTradeIntentions.recordToolUpgrade(bot, setOf(BRONZE_AXE, RUNE_AXE), BRONZE_AXE, retained = BRONZE_AXE,
            activeForMillis = 60_000L, now = NOW)

        val upgrade = BotTradeIntentions.recordedToolUpgrades(bot, NOW).single()

        assertEquals(BRONZE_AXE, upgrade.itemId)
        assertEquals(BRONZE_AXE, upgrade.satisfying.last())
        assertEquals(BRONZE_AXE, upgrade.fallback)
        assertEquals(NOW + 60_000L, upgrade.expires)
        assertEquals(emptyList<Any>(), BotTradeIntentions.recordedToolUpgrades(bot, NOW + 60_000L))
    }
}
