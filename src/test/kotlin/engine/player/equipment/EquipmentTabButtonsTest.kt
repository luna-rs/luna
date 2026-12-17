package engine.player.equipment

import api.bot.script.InventoryProductionFixtures
import api.combat.death.DeathHookHandler
import api.predef.*
import engine.ButtonScripts
import engine.ButtonScripts.click
import engine.combat.prayer.CombatPrayer
import game.player.QuestJournalInterface
import io.luna.Luna
import io.luna.LunaSettings
import io.luna.game.model.def.WidgetDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.item.economy.ItemPriceData
import io.luna.game.model.item.economy.WorldEconomy
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerRights
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.SkullIcon
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.MockedStatic
import org.mockito.Mockito.*

/**
 * Checks the equipment tab's "Items kept on death" and "Guide prices" screens and the virtual buttons that open them.
 *
 * @author cbartram
 */
class EquipmentTabButtonsTest {
    companion object {
        private const val RUNE_PLATEBODY = 1127
        private const val RUNE_FULL_HELM = 1163
        private const val RUNE_SCIMITAR = 1333
        private const val DRAGON_DAGGER = 1215
        private const val LOBSTER = 379
        private const val COINS = 995
        private const val GHOSTSPEAK_AMULET = 552
        private const val SMALL_POUCH = 5509
        private const val TOY = 4177
        private const val JOURNAL = 8134
        private val PRICES = mapOf(RUNE_PLATEBODY to 38_400L, RUNE_FULL_HELM to 20_000L, DRAGON_DAGGER to 17_000L,
                                   RUNE_SCIMITAR to 15_000L, LOBSTER to 150L, COINS to 1L)

        @JvmStatic @BeforeAll fun definitions() {
            InventoryProductionFixtures.initializeCombat()
            // the journal both screens open; fixtures only register the bank's widgets
            if (WidgetDefinition.ALL.get(JOURNAL).isEmpty) {
                val definition = mock(WidgetDefinition::class.java)
                `when`(definition.id()).thenReturn(JOURNAL)
                WidgetDefinition.ALL.storeDefinition(definition)
            }
        }
    }

    private val fixtureWorld = world
    private val originalEconomy = fixtureWorld.economy
    private val economy = mock(WorldEconomy::class.java)
    private lateinit var bot: Bot
    private lateinit var equipment: Equipment

    @BeforeEach fun player() {
        `when`(fixtureWorld.economy).thenReturn(economy)
        `when`(economy.getPrice(anyInt())).thenAnswer { PRICES[it.getArgument<Int>(0)] ?: 0L }
        `when`(economy.getTotalPrice(any(Item::class.java))).thenAnswer {
            val item = it.getArgument<Item>(0)
            (PRICES[item.id] ?: 0L) * item.amount
        }
        bot = InventoryProductionFixtures.bot()
        `when`(bot.rights).thenReturn(PlayerRights.PLAYER)
        equipment = Equipment(bot)
        `when`(bot.equipment).thenReturn(equipment)
    }

    @AfterEach fun restoreEconomy() {
        `when`(fixtureWorld.economy).thenReturn(originalEconomy)
    }

    private fun wear(vararg ids: Int) = ids.forEach { Item(it).let { item -> equipment.set(item.equipDef.index, item) } }

    private fun carry(vararg items: Item) = InventoryProductionFixtures.inventory(bot, *items)

    private fun preview(betaMode: Boolean = false) = ItemsKeptOnDeath.preview(bot, betaMode)

    private fun lines(preview: ItemsKeptOnDeath.Preview) =
        ItemsKeptOnDeath.lines(preview, "a Player") { (PRICES[it.id] ?: 0L) * it.amount }

    @Test fun anUnskulledPlayerKeepsTheThreeMostValuableOfEverythingCarriedAndWorn() {
        carry(Item(LOBSTER), Item(DRAGON_DAGGER), Item(LOBSTER))
        wear(RUNE_PLATEBODY, RUNE_FULL_HELM, RUNE_SCIMITAR)
        val preview = preview()
        assertEquals(3, preview.keepCount)
        assertEquals(listOf(RUNE_PLATEBODY, RUNE_FULL_HELM, DRAGON_DAGGER), preview.kept.map { it.id })
        assertEquals(listOf(RUNE_SCIMITAR, LOBSTER, LOBSTER), preview.lost.map { it.id })
        val lines = lines(preview)
        assertEquals(listOf("You keep your 3 most valuable items.", "Pray Protect Item to keep 1 more."),
                     lines.take(2))
        assertTrue("Rune scimitar: 15,000 gp" in lines, lines.toString())
        assertEquals("Value at risk: 15,300 gp", lines.last())
    }

    @Test fun aSkulledPlayerKeepsNothing() {
        `when`(bot.skullIcon).thenReturn(SkullIcon.WHITE)
        carry(Item(DRAGON_DAGGER))
        wear(RUNE_PLATEBODY)
        val preview = preview()
        assertTrue(preview.kept.isEmpty())
        assertEquals(listOf(RUNE_PLATEBODY, DRAGON_DAGGER), preview.lost.map { it.id })
        val lines = lines(preview)
        assertEquals("You are skulled, so you keep no items.", lines.first())
        assertEquals("Nothing", lines[lines.indexOf("@dbl@Kept") + 1])
    }

    @Test fun protectItemKeepsOneMoreAndOneWhileSkulled() {
        `when`(bot.combat.prayers.isActive(CombatPrayer.PROTECT_ITEM)).thenReturn(true)
        carry(Item(LOBSTER), Item(DRAGON_DAGGER))
        wear(RUNE_PLATEBODY, RUNE_FULL_HELM, RUNE_SCIMITAR)
        val unskulled = preview()
        assertEquals(listOf(RUNE_PLATEBODY, RUNE_FULL_HELM, DRAGON_DAGGER, RUNE_SCIMITAR), unskulled.kept.map { it.id })
        assertEquals(listOf(LOBSTER), unskulled.lost.map { it.id })
        assertEquals("That is 3, plus 1 for Protect Item.", lines(unskulled)[1])

        `when`(bot.skullIcon).thenReturn(SkullIcon.WHITE)
        val skulled = preview()
        assertEquals(listOf(RUNE_PLATEBODY), skulled.kept.map { it.id })
        assertEquals(listOf("You keep your most valuable item.", "You are skulled, but Protect Item saves 1."),
                     lines(skulled).take(2))
    }

    @Test fun aStackIsSplitByTheUnitsKept() {
        carry(Item(COINS, 10_000), Item(LOBSTER))
        val preview = preview()
        assertEquals(listOf(Item(LOBSTER), Item(COINS, 2)), preview.kept)
        assertEquals(listOf(Item(COINS, 9_998)), preview.lost)
        val lines = lines(preview)
        assertTrue("Coins x2" in lines, lines.toString())
        assertTrue("Coins x9,998: 9,998 gp" in lines, lines.toString())
    }

    @Test fun untradeablesStayWhilePouchesAndToysAreDestroyed() {
        carry(Item(SMALL_POUCH), Item(TOY), Item(LOBSTER))
        wear(GHOSTSPEAK_AMULET)
        val preview = preview()
        assertEquals(listOf(Item(LOBSTER)), preview.kept)
        assertEquals(listOf(Item(GHOSTSPEAK_AMULET)), preview.untradeable)
        assertEquals(listOf(Item(SMALL_POUCH), Item(TOY)), preview.destroyed)
        assertTrue(preview.lost.isEmpty())
        val lines = lines(preview)
        assertEquals("Ghostspeak amulet", lines[lines.indexOf("@dbl@Always kept (untradeable)") + 1])
        assertEquals(listOf("Small pouch", "Luna's toy"), lines.drop(lines.indexOf("@dre@Destroyed") + 1))
    }

    @Test fun administratorsKeepEverythingOutsideBetaMode() {
        `when`(bot.rights).thenReturn(PlayerRights.ADMINISTRATOR)
        carry(Item(LOBSTER), Item(SMALL_POUCH))
        wear(RUNE_PLATEBODY)
        val production = preview(betaMode = false)
        assertTrue(production.keepsEverything)
        assertEquals(listOf(Item(LOBSTER), Item(SMALL_POUCH), Item(RUNE_PLATEBODY)), production.untradeable)
        assertEquals(listOf("As an Administrator, you keep every item when you die."),
                     ItemsKeptOnDeath.lines(production, "an Administrator") { 0L })

        val beta = preview(betaMode = true)
        assertFalse(beta.keepsEverything)
        assertEquals(listOf(RUNE_PLATEBODY, LOBSTER), beta.kept.map { it.id })
        assertEquals(listOf(Item(SMALL_POUCH)), beta.destroyed)
    }

    @Test fun guidePricesAddUpStacksAndMatchTheEconomy() {
        carry(Item(LOBSTER), Item(COINS, 1_250), Item(RUNE_SCIMITAR), Item(LOBSTER), Item(GHOSTSPEAK_AMULET))
        val valuation = PriceChecker.value(bot.inventory, { economy.getPrice(it) }, { economy.getTotalPrice(it) })
        assertEquals(listOf(PriceChecker.Entry(Item(LOBSTER, 2), 150, 300), PriceChecker.Entry(Item(COINS, 1_250), 1, 1_250),
                            PriceChecker.Entry(Item(RUNE_SCIMITAR), 15_000, 15_000)), valuation.entries)
        assertEquals(listOf(Item(GHOSTSPEAK_AMULET)), valuation.untradeable)
        assertEquals(16_550, valuation.total)
        assertEquals(listOf("Your inventory is worth 16,550 gp.", "", "Lobster x2: 300 gp (150 each)",
                            "Coins x1,250: 1,250 gp (1 each)", "Rune scimitar: 15,000 gp", "",
                            "@dbl@No guide price (untradeable)", "Ghostspeak amulet"), PriceChecker.lines(valuation))
    }

    @Test fun anEmptyInventoryHasNoPrices() {
        val valuation = PriceChecker.value(bot.inventory, { economy.getPrice(it) }, { economy.getTotalPrice(it) })
        assertEquals(0, valuation.total)
        assertEquals(listOf("Your inventory is empty."), PriceChecker.lines(valuation))
    }

    /** Runs [block] with `Luna.settings()` answering, which the buttons and initial prices read. */
    private fun withSettings(block: () -> Unit) {
        val settings = mock(LunaSettings::class.java, RETURNS_DEEP_STUBS)
        val luna: MockedStatic<Luna> = mockStatic(Luna::class.java)
        try {
            luna.`when`<LunaSettings> { Luna.settings() }.thenReturn(settings)
            block()
        } finally {
            luna.close()
        }
    }

    /** The title and lines of a journal, which it keeps private. */
    private fun read(journal: QuestJournalInterface): Pair<String, List<Any>> {
        fun field(name: String) = QuestJournalInterface::class.java.getDeclaredField(name).apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return field("title").get(journal) as String to field("lines").get(journal) as List<Any>
    }

    @Test fun eachVirtualButtonOpensItsOwnScreen() = withSettings {
        // built before stubbing, since a price snapshot reads the mocked settings
        val prices = PRICES.mapValues { (id, price) -> ItemPriceData(id, price.toDouble(), price.toDouble(), 1, 0) }
        `when`(economy.prices).thenReturn(prices)
        val buttons = ButtonScripts.load("engine.player.equipment.EquipmentTabButtons", ItemsKeptOnDeath.BUTTON,
                                         PriceChecker.BUTTON)
        carry(Item(LOBSTER), Item(LOBSTER), Item(RUNE_SCIMITAR))
        val journals = ArgumentCaptor.forClass(QuestJournalInterface::class.java)
        buttons.click(bot, ItemsKeptOnDeath.BUTTON)
        buttons.click(bot, PriceChecker.BUTTON)
        verify(bot.overlays, times(2)).open(journals.capture())
        val (keptTitle, keptLines) = read(journals.allValues[0])
        assertEquals("Items kept on death", keptTitle)
        assertEquals("You keep your 3 most valuable items.", keptLines.first())
        val (pricesTitle, pricesLines) = read(journals.allValues[1])
        assertEquals("Guide prices", pricesTitle)
        assertEquals(listOf("Your inventory is worth 15,300 gp.", "", "Lobster x2: 300 gp (150 each)",
                            "Rune scimitar: 15,000 gp"), pricesLines)
        verify(economy, never()).getTotalPrice(any(Item::class.java))
        verify(economy, never()).resolvePriceData(anyInt())
    }

    @Test fun guidePricesNeverCreateAPriceRecord() = withSettings {
        val lobster = ItemPriceData(LOBSTER, 150.6, 150.6, 1, 0)
        `when`(economy.prices).thenReturn(mapOf(LOBSTER to lobster))
        assertEquals(150, PriceChecker.price(LOBSTER))
        assertEquals(451, PriceChecker.totalPrice(Item(LOBSTER, 3)))
        assertEquals(1, PriceChecker.price(COINS))
        val unpriced = ItemPriceData.computeInitialPrice(RUNE_SCIMITAR).toLong()
        assertEquals(unpriced * 2, PriceChecker.totalPrice(Item(RUNE_SCIMITAR, 2)))
        verify(economy, never()).resolvePriceData(anyInt())
    }

    @Test fun anAreaWithItsOwnDeathHookIsNamed() = withSettings {
        val arena = mock(TestArenaController::class.java)
        DeathHookHandler.addPlayerHook(TestArenaController::class.java) { }
        carry(Item(LOBSTER))
        assertFalse(preview().controllerRules)
        `when`(bot.controllers.primary).thenReturn(arena)
        val preview = preview()
        assertTrue(preview.controllerRules)
        assertEquals(listOf("@dre@This area has its own death rules.", "@dre@What follows applies elsewhere.", "",
                            "You keep your 3 most valuable items."), lines(preview).take(4))
    }

    /** A controller with its own death hook, as minigames have. */
    private class TestArenaController(player: Player) : PlayerController(player)
}
