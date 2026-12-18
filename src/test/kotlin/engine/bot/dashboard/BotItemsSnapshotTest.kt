package engine.bot.dashboard

import api.bot.script.InventoryProductionFixtures
import io.luna.game.model.World
import io.luna.game.model.def.NoteDefinition
import io.luna.game.model.item.Bank
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.item.economy.ItemPriceData
import io.luna.game.model.item.economy.WorldEconomy
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * Tests the snapshot of a bot's inventory, equipment and bank against what the bot holds.
 *
 * @author cbartram
 */
class BotItemsSnapshotTest {
    companion object {
        private const val COINS = 995
        private const val TINDERBOX = 590
        private const val LOBSTER = 379
        private const val LOBSTER_NOTE = 380
        private const val RUNE_SCIMITAR = 1333
        private const val RUNE_ARROW = 892

        private lateinit var note: NoteDefinition

        @JvmStatic @BeforeAll fun fixtures() {
            InventoryProductionFixtures.initializeCombat()
            note = NoteDefinition(LOBSTER_NOTE, LOBSTER)
        }

        @JvmStatic @AfterAll fun removeNote() = note.close()
    }

    private lateinit var bot: Bot
    private lateinit var bank: Bank
    private lateinit var equipment: Equipment
    private lateinit var economy: WorldEconomy

    @BeforeEach fun setup() {
        val world = mock(World::class.java, RETURNS_DEEP_STUBS)
        economy = WorldEconomy(world)
        price(LOBSTER, 150.9)
        price(TINDERBOX, 30.0)
        price(RUNE_SCIMITAR, 25_000.0)
        price(RUNE_ARROW, 90.0)
        `when`(world.economy).thenReturn(economy)
        bot = InventoryProductionFixtures.bot()
        `when`(bot.world).thenReturn(world)
        equipment = Equipment(bot).also { it.stopEvents() }
        `when`(bot.equipment).thenReturn(equipment)
        bank = bot.bank
    }

    @Suppress("UNCHECKED_CAST")
    private fun price(id: Int, price: Double) {
        val prices = WorldEconomy::class.java.getDeclaredField("prices").apply { isAccessible = true }
        (prices.get(economy) as MutableMap<Int, ItemPriceData>)[id] = ItemPriceData(id, price, price, 0, 0)
    }

    private fun snapshot() = BotItemsSnapshot.of(bot)

    @Test fun botWithoutItemsOwnsNothing() {
        assertEquals(BotItemsSnapshot(InventorySnapshot(emptyList(), 0), EquipmentSnapshot(emptyMap(), 0),
            BankSnapshot(emptyList(), emptyList(), 0), 0), snapshot())
    }

    @Test fun inventoryKeepsItsSlots() {
        bot.inventory[0] = Item(COINS, 900)
        bot.inventory[2] = Item(LOBSTER)
        bot.inventory[27] = Item(LOBSTER)

        assertEquals(InventorySnapshot(listOf(
            ItemSnapshot(0, COINS, "Coins", 900, false, 1, 900),
            ItemSnapshot(2, LOBSTER, "Lobster", 1, false, 150, 150),
            ItemSnapshot(27, LOBSTER, "Lobster", 1, false, 150, 150)), 1_200), snapshot().inventory)
    }

    @Test fun notedItemsHaveThePriceOfTheItemItself() {
        bot.inventory[5] = Item(LOBSTER_NOTE, 20)

        assertEquals(ItemSnapshot(5, LOBSTER_NOTE, "Lobster", 20, true, 150, 3_000), snapshot().inventory.items.single())
    }

    @Test fun equipmentGoesByTheNameOfItsSlot() {
        equipment[Equipment.WEAPON] = Item(RUNE_SCIMITAR)
        equipment[Equipment.AMMUNITION] = Item(RUNE_ARROW, 100)

        assertEquals(EquipmentSnapshot(mapOf(
            "WEAPON" to ItemSnapshot(3, RUNE_SCIMITAR, "Rune scimitar", 1, false, 25_000, 25_000),
            "AMMUNITION" to ItemSnapshot(13, RUNE_ARROW, "Rune arrow", 100, false, 90, 9_000)), 34_000),
            snapshot().equipment)
    }

    @Test fun everyEquipmentSlotIsNamed() {
        val slots = listOf(Equipment.HEAD, Equipment.CAPE, Equipment.AMULET, Equipment.WEAPON, Equipment.CHEST,
            Equipment.SHIELD, Equipment.LEGS, Equipment.HANDS, Equipment.BOOTS, Equipment.RING, Equipment.AMMUNITION)
        slots.forEach { equipment[it] = Item(TINDERBOX) }

        assertEquals(slots, snapshot().equipment.items.values.map { it.slot })
    }

    @Test fun bankKeepsTabsPlaceholdersAndFillers() {
        InventoryProductionFixtures.bank(bot, Item(COINS, 5_000), Item(LOBSTER, 4), Item(TINDERBOX, 2), Item(RUNE_ARROW, 7))
        assertTrue(bank.moveToTab(bank.computeIndexForId(LOBSTER), Bank.NEW_TAB))
        assertTrue(bank.moveToTab(bank.computeIndexForId(TINDERBOX), 1))
        assertTrue(bank.moveToTab(bank.computeIndexForId(RUNE_ARROW), Bank.NEW_TAB))
        assertEquals(1, bank.addFillers(1))
        bank.togglePlaceholders()
        assertTrue(bank.withdraw(bank.computeIndexForId(LOBSTER), 4))

        val snapshot = snapshot().bank

        assertEquals(listOf(2, 1), snapshot.tabs)
        assertEquals(listOf(
            BankEntrySnapshot(0, 1, BankEntryKind.PLACEHOLDER, LOBSTER, "Lobster"),
            BankEntrySnapshot(1, 1, BankEntryKind.ITEM, TINDERBOX, "Tinderbox", 2, 30, 60),
            BankEntrySnapshot(2, 2, BankEntryKind.ITEM, RUNE_ARROW, "Rune arrow", 7, 90, 630),
            BankEntrySnapshot(3, 0, BankEntryKind.ITEM, COINS, "Coins", 5_000, 1, 5_000),
            BankEntrySnapshot(4, 0, BankEntryKind.FILLER)), snapshot.entries)
        assertEquals(5_690, snapshot.value)
    }

    @Test fun bankWithoutTabsHasNone() {
        InventoryProductionFixtures.bank(bot, Item(COINS, 10), Item(TINDERBOX))

        assertEquals(emptyList<Int>(), snapshot().bank.tabs)
        assertEquals(listOf(0 to 0, 1 to 0), snapshot().bank.entries.map { it.slot to it.tab })
    }

    @Test fun wealthAddsUpEveryContainer() {
        bot.inventory[0] = Item(COINS, 900)
        equipment[Equipment.WEAPON] = Item(RUNE_SCIMITAR)
        InventoryProductionFixtures.bank(bot, Item(COINS, 3_000_000), Item(LOBSTER, 1_000))

        assertEquals(3_175_900, snapshot().wealth)
    }

    @Test fun hugeStacksDoNotOverflow() {
        InventoryProductionFixtures.bank(bot, Item(RUNE_SCIMITAR, Int.MAX_VALUE), Item(COINS, Int.MAX_VALUE))

        assertEquals(25_001L * Int.MAX_VALUE, snapshot().wealth)
    }

    @Test fun pricesFollowTheEconomyWithoutChangingIt() {
        bot.inventory[0] = Item(LOBSTER)
        bot.inventory[1] = Item(1351)
        val priced = economy.prices.keys.toSet()
        assertEquals(150, snapshot().inventory.items[0].price)

        price(LOBSTER, 210.0)

        assertEquals(210, snapshot().inventory.items[0].price)
        assertEquals(priced, economy.prices.keys.toSet(), "Looking at an item put it on the market.")
    }

    @Test fun snapshotDoesNotFollowTheBot() {
        bot.inventory[0] = Item(LOBSTER)
        equipment[Equipment.WEAPON] = Item(RUNE_SCIMITAR)
        InventoryProductionFixtures.bank(bot, Item(COINS, 10))
        val before = snapshot()
        val text = before.toString()

        bot.inventory.clear()
        equipment.clear()
        InventoryProductionFixtures.bank(bot, Item(COINS, 10), Item(TINDERBOX))
        bank.moveToTab(1, Bank.NEW_TAB)

        assertEquals(text, before.toString())
        assertNotEquals(text, snapshot().toString())
        assertThrows(UnsupportedOperationException::class.java) { (before.inventory.items as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (before.equipment.items as MutableMap).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (before.bank.entries as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (before.bank.tabs as MutableList).clear() }
    }
}
