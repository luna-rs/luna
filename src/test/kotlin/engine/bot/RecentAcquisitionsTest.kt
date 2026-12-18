package engine.bot

import api.bot.script.InventoryProductionFixtures
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.util.logging.LoggingSettings.FileOutputType
import org.apache.logging.log4j.Level
import org.apache.logging.log4j.core.config.Configurator
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`

/**
 * Tests the recent notable gains that [BotItemAcquisitionLog] keeps in memory.
 *
 * @author cbartram
 */
class RecentAcquisitionsTest {
    companion object {
        private const val RUNE_SCIMITAR = 1333
        private const val RUNE_ARROW = 892
        private const val COINS = 995
        private const val LOGS = 1511

        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()
    }

    private val acquisitionLogger = FileOutputType.ITEM_ACQUISITION.logger
    private lateinit var loggerLevel: Level
    private lateinit var bot: Bot

    @BeforeEach fun setup() {
        loggerLevel = acquisitionLogger.level
        Configurator.setLevel(acquisitionLogger, Level.OFF)
        bot = InventoryProductionFixtures.bot()
        `when`(bot.isBot).thenReturn(true)
        `when`(bot.username).thenReturn("tester")
        `when`(bot.position).thenReturn(Position(3222, 3219))
        assertTrue(listOf(RUNE_SCIMITAR, RUNE_ARROW).all { EquipmentDefinition.ALL.get(it).isPresent })
    }

    @AfterEach fun restoreLogger() {
        Configurator.setLevel(acquisitionLogger, loggerLevel)
    }

    @Test fun botThatIsNotObservedHasNone() {
        assertEquals(emptyList<Any>(), BotItemAcquisitionLog.recent(bot))
        BotItemAcquisitionLog.attach(bot)
        assertEquals(emptyList<Any>(), BotItemAcquisitionLog.recent(bot))
    }

    @Test fun notableGainsAreKeptWhileTheAcquisitionFileIsDisabled() {
        val level = FileOutputType.ITEM_ACQUISITION.level
        assertTrue(level == null || !acquisitionLogger.isEnabled(level))
        BotItemAcquisitionLog.attach(bot)

        bot.inventory.add(Item(RUNE_SCIMITAR))
        bot.inventory.add(Item(RUNE_ARROW, 3))

        val recent = BotItemAcquisitionLog.recent(bot)
        assertEquals(listOf(RUNE_SCIMITAR to 1, RUNE_ARROW to 3), recent.map { it.itemId to it.amount })
        assertTrue(recent.all { javaClass.name in it.source }, recent.toString())
    }

    @Test fun coinsAndOrdinaryItemsAreIgnored() {
        BotItemAcquisitionLog.attach(bot)

        bot.inventory.add(Item(COINS, 1_000_000))
        bot.inventory.add(Item(LOGS))

        assertEquals(emptyList<Any>(), BotItemAcquisitionLog.recent(bot))
    }

    @Test fun itemsHeldBeforeLoginAreIgnored() {
        BotItemAcquisitionLog.attach(bot)
        `when`(bot.state).thenReturn(EntityState.NEW)

        bot.inventory.add(Item(RUNE_SCIMITAR))

        assertEquals(emptyList<Any>(), BotItemAcquisitionLog.recent(bot))
    }

    @Test fun onlyTheLastFiftyAreKept() {
        BotItemAcquisitionLog.attach(bot)

        for (amount in 1..80) {
            bot.inventory.add(Item(RUNE_ARROW, amount))
            bot.inventory.remove(Item(RUNE_ARROW, amount))
        }

        assertEquals((31..80).toList(), BotItemAcquisitionLog.recent(bot).map { it.amount })
    }

    @Test fun attachingAgainKeepsOneObserver() {
        BotItemAcquisitionLog.attach(bot)
        bot.inventory.add(Item(RUNE_SCIMITAR))

        BotItemAcquisitionLog.attach(bot)
        bot.inventory.add(Item(RUNE_ARROW, 5))

        assertEquals(listOf(RUNE_SCIMITAR, RUNE_ARROW), BotItemAcquisitionLog.recent(bot).map { it.itemId })
    }
}
