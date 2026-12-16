package engine.bank

import api.bot.script.InventoryProductionFixtures
import engine.ButtonScripts
import engine.ButtonScripts.click
import io.luna.game.event.EventMatcherListener
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Bank
import io.luna.game.model.item.IndexedItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.attr.Attribute
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.overlay.AbstractOverlay
import io.luna.game.model.mob.overlay.OverlayState
import io.luna.game.persistence.PlayerData
import io.luna.net.msg.GameMessageWriter
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.item.ItemContainerListener
import io.luna.net.msg.out.WidgetIndexedItemsMessageWriter
import io.luna.net.msg.out.WidgetItemsMessageWriter
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.*

/**
 * Checks bank placeholders and tabs: placeholders keep a withdrawn item's slot, are refilled by a deposit, count towards
 * capacity and never count as items; tabs are runs of entries that items are dragged into, and both survive a save.
 *
 * @author cbartram
 */
class BankTabsAndPlaceholdersTest {
    companion object {
        private const val COINS = 995
        private const val TINDERBOX = 590
        private const val BRONZE_AXE = 1351
        private const val LOBSTER = 379
        private const val SHRIMPS = 315
        private const val RUNE_PLATEBODY = 1127
        private const val VIEW_TAB = 20031
        private const val RELEASE = 20041
        private const val TOGGLE = 20042
        private const val LAYOUT_CLIENT = 20049
        private const val FILL = 20043
        private const val CLEAR_FILLERS = 20047
        private lateinit var buttons: Map<Int, EventMatcherListener<ButtonClickEvent>>

        @JvmStatic @BeforeAll fun loadScript() {
            InventoryProductionFixtures.initializeCombat()
            buttons = ButtonScripts.load("engine.bank.BankInput", VIEW_TAB, VIEW_TAB + 1, VIEW_TAB + 2, RELEASE,
                                         TOGGLE, LAYOUT_CLIENT, FILL, FILL + 1, FILL + 2, CLEAR_FILLERS)
        }
    }

    private lateinit var bot: Bot
    private lateinit var bank: Bank

    @BeforeEach fun bot() {
        bot = InventoryProductionFixtures.bot()
        bank = bot.bank
        open(bank)
    }

    /** Marks the bank open: its real opening goes through the overlay set, which the fixture bot mocks. */
    private fun open(bank: Bank) {
        val bankInterface = Bank::class.java.getDeclaredField("bankInterface").apply { isAccessible = true }.get(bank)
        AbstractOverlay::class.java.getDeclaredField("state").apply { isAccessible = true }
            .set(bankInterface, OverlayState.OPEN)
        check(bank.isOpen)
    }

    private fun fill(vararg items: Item) = InventoryProductionFixtures.bank(bot, *items)

    private fun ids() = (0 until bank.capacity()).mapNotNull { bank[it]?.id ?: bank.placeholderId(it).takeIf { id -> id != -1 } }

    @Test fun aWholeWithdrawalLeavesAPlaceholderThatIsNoItem() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX))
        buttons.click(bot, TOGGLE)
        assertTrue(bank.isPlaceholdersEnabled)

        assertTrue(bank.withdraw(1, 3))
        assertTrue(bank.isPlaceholder(1))
        assertEquals(LOBSTER, bank.placeholderId(1))
        assertEquals(TINDERBOX, bank[2].id, "the entries after the placeholder stay where they were")
        assertFalse(bank.contains(LOBSTER), "a placeholder is not an item")
        assertEquals(0, bank.computeAmountForId(LOBSTER))
        assertEquals(-1, bank.computeIndexForId(LOBSTER))
        assertEquals(2, bank.size())
        assertEquals(1, bank.placeholderCount())
        assertEquals(3, bot.inventory.computeAmountForId(LOBSTER))

        assertTrue(bank.withdraw(0, 40))
        assertFalse(bank.isPlaceholder(0), "a partial withdrawal leaves the stack")
        assertEquals(60, bank.computeAmountForId(COINS))
    }

    @Test fun aDepositRefillsItsPlaceholder() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX))
        buttons.click(bot, TOGGLE)
        bank.withdraw(1, 3)
        InventoryProductionFixtures.inventory(bot, Item(SHRIMPS))
        bank.deposit(bot.inventory.computeIndexForId(LOBSTER), 2)
        assertEquals(LOBSTER, bank[1].id, "the lobsters go back into their placeholder")
        assertEquals(2, bank[1].amount)
        assertEquals(0, bank.placeholderCount())
        bank.deposit(bot.inventory.computeIndexForId(SHRIMPS), 1)
        assertEquals(listOf(COINS, LOBSTER, TINDERBOX, SHRIMPS), ids(), "a new item goes to the end")
    }

    @Test fun withoutPlaceholdersAWithdrawalClosesTheGap() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX))
        assertFalse(bank.isPlaceholdersEnabled)
        assertTrue(bank.withdraw(1, 3))
        assertEquals(listOf(COINS, TINDERBOX), ids())
        assertNull(bank[2])
        assertEquals(0, bank.placeholderCount())
    }

    @Test fun placeholdersCountTowardsCapacity() {
        val kept = setOf(COINS, TINDERBOX, LOBSTER, SHRIMPS)
        val filler = ItemDefinition.ALL.lookupAll { !it.isNoted && it.id() !in kept }
            .take(bank.capacity() - 2).map { Item(it.id()) }
        fill(Item(LOBSTER, 3), *filler.toTypedArray())
        buttons.click(bot, TOGGLE)
        bank.withdraw(0, 3)
        assertEquals(1, bank.computeRemainingSize(), "the placeholder takes a slot")
        assertTrue(bank.add(Item(TINDERBOX)))
        assertEquals(0, bank.computeRemainingSize())
        assertFalse(bank.hasSpaceFor(Item(SHRIMPS)), "a full bank with a placeholder has no room for a new item")
        assertTrue(bank.hasSpaceFor(Item(LOBSTER)), "but the placeholder's item still fits")
        assertTrue(bank.add(Item(LOBSTER, 2)))
        assertEquals(LOBSTER, bank[0].id)
        assertFalse(bank.add(Item(SHRIMPS)))
    }

    @Test fun placeholdersAreReleasedOneAtATimeOrAllAtOnce() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX), Item(SHRIMPS, 2))
        buttons.click(bot, TOGGLE)
        bank.withdraw(1, 3)
        bank.withdraw(3, 2)
        assertEquals(2, bank.placeholderCount())

        assertFalse(bank.withdraw(1, 1), "a withdrawal from a placeholder takes nothing")
        assertTrue(bank.isPlaceholder(1), "and leaves it, since a late click must not release it")
        assertTrue(bank.arrange(1, Bank.TAB_TARGET + Bank.RELEASE_TARGET, false))
        assertEquals(listOf(COINS, TINDERBOX, SHRIMPS), ids(), "Release removes it, closing its gap")
        assertTrue(bank.isPlaceholder(2))
        assertFalse(bank.arrange(0, Bank.TAB_TARGET + Bank.RELEASE_TARGET, false), "an item is no placeholder")

        buttons.click(bot, RELEASE)
        assertEquals(listOf(COINS, TINDERBOX), ids())
        assertEquals(0, bank.placeholderCount())
        verify(bot).sendMessage("You release 1 placeholder.")
    }

    @Test fun turningPlaceholdersOffKeepsTheOnesThere() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX))
        buttons.click(bot, TOGGLE)
        bank.withdraw(1, 3)
        buttons.click(bot, TOGGLE)
        assertFalse(bank.isPlaceholdersEnabled)
        assertTrue(bank.isPlaceholder(1))
        bank.withdraw(2, 1)
        assertEquals(listOf(COINS, LOBSTER), ids(), "a withdrawal with placeholders off leaves none")
    }

    @Test fun itemsDraggedOntoTheNewTabMakeTabsThatComeFirst() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX), Item(SHRIMPS, 2), Item(BRONZE_AXE))
        assertTrue(bank.arrange(3, Bank.TAB_TARGET + Bank.NEW_TAB, false))
        assertEquals(1, bank.tabCount())
        assertEquals(listOf(SHRIMPS, COINS, LOBSTER, TINDERBOX, BRONZE_AXE), ids())
        assertEquals(1, bank.tabOf(0))
        assertEquals(0, bank.tabOf(1))

        assertTrue(bank.arrange(2, Bank.TAB_TARGET + 1, false), "an item dropped on tab 1 joins its end")
        assertEquals(listOf(SHRIMPS, LOBSTER, COINS, TINDERBOX, BRONZE_AXE), ids())
        assertEquals(2, bank.tabSize(1))

        assertTrue(bank.arrange(4, Bank.TAB_TARGET + Bank.NEW_TAB, false))
        assertEquals(listOf(SHRIMPS, LOBSTER, BRONZE_AXE, COINS, TINDERBOX), ids())
        assertEquals(2, bank.tabCount())
        assertEquals(1, bank.tabSize(2))
        assertFalse(bank.arrange(4, Bank.TAB_TARGET + 5, false), "a tab that does not exist takes nothing")

        assertTrue(bank.arrange(0, Bank.TAB_TARGET, false), "an item dropped on the main tab leaves its tab")
        assertEquals(listOf(LOBSTER, BRONZE_AXE, COINS, TINDERBOX, SHRIMPS), ids())
        assertEquals(1, bank.tabSize(1))
    }

    @Test fun anEmptiedTabClosesAndTheTabsAfterItMoveDown() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX), Item(SHRIMPS, 2))
        bank.arrange(1, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        bank.arrange(2, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        bank.arrange(3, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        assertEquals(listOf(LOBSTER, TINDERBOX, SHRIMPS, COINS), ids())
        assertEquals(3, bank.tabCount())

        assertTrue(bank.withdraw(0, 3))
        assertEquals(2, bank.tabCount(), "withdrawing tab 1's only item closes it")
        assertEquals(listOf(TINDERBOX, SHRIMPS, COINS), ids())
        assertEquals(1, bank.tabOf(0))
        assertEquals(2, bank.tabOf(1))

        assertTrue(bank.arrange(Bank.TAB_TARGET + 1, Bank.TAB_TARGET, false), "a tab collapses into the main tab")
        assertEquals(1, bank.tabCount())
        assertEquals(listOf(SHRIMPS, TINDERBOX, COINS), ids())
    }

    @Test fun aPlaceholderKeepsItsTab() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX))
        buttons.click(bot, TOGGLE)
        bank.arrange(1, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        bank.withdraw(0, 3)
        assertTrue(bank.isPlaceholder(0))
        assertEquals(1, bank.tabCount(), "a tab holding only a placeholder stays")
        bank.deposit(bot.inventory.computeIndexForId(LOBSTER), 3)
        assertEquals(LOBSTER, bank[0].id)
        assertEquals(1, bank.tabOf(0))
    }

    @Test fun newItemsGoToTheViewedTab() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX))
        bank.arrange(1, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        buttons.click(bot, VIEW_TAB + 1)
        assertEquals(1, bank.viewTab)
        assertTrue(bank.add(Item(SHRIMPS)))
        assertEquals(listOf(LOBSTER, SHRIMPS, COINS, TINDERBOX), ids())
        assertEquals(2, bank.tabSize(1))

        buttons.click(bot, VIEW_TAB + 2)
        assertEquals(0, bank.viewTab, "a tab that does not exist shows the main tab")
        assertTrue(bank.add(Item(BRONZE_AXE)))
        assertEquals(BRONZE_AXE, ids().last())
    }

    @Test fun insertingAcrossTabsMovesTheItemIntoTheTargetTab() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX), Item(SHRIMPS, 2))
        bank.arrange(0, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        bank.arrange(1, Bank.TAB_TARGET + 1, false)
        assertEquals(listOf(COINS, LOBSTER, TINDERBOX, SHRIMPS), ids())
        assertEquals(2, bank.tabSize(1))

        assertTrue(bank.arrange(3, 1, true), "shrimps inserted at the lobsters join tab 1")
        assertEquals(listOf(COINS, SHRIMPS, LOBSTER, TINDERBOX), ids())
        assertEquals(3, bank.tabSize(1))

        assertTrue(bank.arrange(0, 3, true), "coins inserted at the tinderbox leave tab 1")
        assertEquals(listOf(SHRIMPS, LOBSTER, TINDERBOX, COINS), ids())
        assertEquals(2, bank.tabSize(1))

        assertTrue(bank.arrange(0, 3, false), "swapped items take each other's tabs")
        assertEquals(listOf(COINS, LOBSTER, TINDERBOX, SHRIMPS), ids())
        assertEquals(2, bank.tabSize(1))
        assertFalse(bank.arrange(0, 9, false), "a drop on an empty slot moves nothing")
    }

    @Test fun nineTabsAreTheMost() {
        val items = ItemDefinition.ALL.lookupAll { !it.isNoted }.take(11).map { Item(it.id()) }
        fill(*items.toTypedArray())
        repeat(Bank.MAX_TABS) { assertTrue(bank.arrange(bank.size() - 1, Bank.TAB_TARGET + Bank.NEW_TAB, false)) }
        assertEquals(Bank.MAX_TABS, bank.tabCount())
        assertFalse(bank.arrange(bank.size() - 1, Bank.TAB_TARGET + Bank.NEW_TAB, false))
        verify(bot).sendMessage("You cannot have more than 9 bank tabs.")
    }

    @Test fun tabsAndPlaceholdersSurviveASave() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX), Item(SHRIMPS, 2))
        buttons.click(bot, TOGGLE)
        bank.arrange(1, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        bank.arrange(3, Bank.TAB_TARGET + 1, false)
        bank.withdraw(0, 3)
        val before = ids()

        val data = PlayerData("tester")
        data.bank = bank.save()
        data.bankTabs = bank.saveTabs()
        data.bankPlaceholders = bank.savePlaceholders()
        data.bankPlaceholdersEnabled = bank.isPlaceholdersEnabled
        val json = Attribute.getGsonInstance().toJson(data)
        val loaded = Attribute.getGsonInstance().fromJson(json, PlayerData::class.java)

        val restored = InventoryProductionFixtures.bot().bank
        restored.load(loaded.bank)
        restored.loadLayout(loaded.bankTabs, loaded.bankPlaceholders, loaded.bankPlaceholdersEnabled)
        assertEquals(before, (0 until restored.capacity()).mapNotNull {
            restored[it]?.id ?: restored.placeholderId(it).takeIf { id -> id != -1 }
        })
        assertTrue(restored.isPlaceholder(0))
        assertEquals(2, restored.tabSize(1))
        assertTrue(restored.isPlaceholdersEnabled)
    }

    @Test fun anOldSaveLoadsUnchanged() {
        val data = PlayerData("tester")
        data.bank = listOf(IndexedItem(0, COINS, 100), IndexedItem(4, LOBSTER, 3))
        val json = Attribute.getGsonInstance().toJson(data)
        assertFalse(json.contains("bank_tabs") || json.contains("bankTabs"), "a bank without tabs saves no tabs")
        val loaded = Attribute.getGsonInstance().fromJson(json, PlayerData::class.java)
        assertNull(loaded.bankTabs)
        assertNull(loaded.bankPlaceholders)
        assertFalse(loaded.bankPlaceholdersEnabled)

        val restored = InventoryProductionFixtures.bot().bank
        restored.load(loaded.bank)
        restored.loadLayout(loaded.bankTabs, loaded.bankPlaceholders, loaded.bankPlaceholdersEnabled)
        assertEquals(LOBSTER, restored[4].id, "loading keeps every slot where it was")
        assertEquals(0, restored.tabCount())
        restored.clearSpaces()
        assertEquals(LOBSTER, restored[1].id, "opening closes the gaps as before")
    }

    @Test fun theClientSeesPlaceholdersAndTheLayout() {
        val player = InventoryProductionFixtures.bot()
        val shown = Bank(player)
        open(shown)
        shown.add(Item(COINS, 100))
        shown.add(Item(LOBSTER, 3))
        shown.togglePlaceholders()
        shown.setLayoutClient()
        clearInvocations(player)

        shown.withdraw(1, 3)
        val messages = sent(player)
        val slots = messages.filter { widget(it) == 5382 }.flatMap { items(it) }
        assertTrue(slots.any { it.index == 1 && it.id == LOBSTER && it.amount == 0 },
                   "the placeholder is shown as its item with no amount")

        clearInvocations(player)
        shown.moveToTab(0, Bank.NEW_TAB)
        val layout = sent(player).filter { widget(it) == Bank.LAYOUT_WIDGET }.flatMap { items(it) }
        assertEquals(Bank.MAX_TABS + 2, layout.size)
        assertEquals(1, layout.single { it.index == 0 }.amount, "tab 1 holds one entry")
        assertEquals(1, layout.single { it.index == Bank.MAX_TABS }.amount, "placeholders are on")
        assertEquals(0, layout.single { it.index == Bank.MAX_TABS + 1 }.amount, "the main tab is shown")

        clearInvocations(player)
        shown.setViewTab(1)
        assertTrue(shown.moveToTab(0, 0), "tab 1's only item goes to the main tab")
        val viewed = sent(player).filter { widget(it) == Bank.LAYOUT_WIDGET }.map { message ->
            items(message).single { it.index == Bank.MAX_TABS + 1 }.amount
        }
        assertEquals(listOf(1, 0), viewed, "the client follows the viewed tab, and the main tab once that tab closes")
    }

    @Test fun aClientThatDrawsNoTabsGetsNoLayout() {
        val player = InventoryProductionFixtures.bot()
        val shown = Bank(player)
        open(shown)
        shown.add(Item(COINS, 100))
        shown.add(Item(LOBSTER, 3))
        clearInvocations(player)
        shown.moveToTab(1, Bank.NEW_TAB)
        assertTrue(sent(player).none { widget(it) == Bank.LAYOUT_WIDGET })
    }

    @Test fun aClickFindsAStackThatMovedUp() {
        fill(Item(COINS, 100), Item(LOBSTER, 1), Item(TINDERBOX))
        assertEquals(2, bank.slotOf(2, TINDERBOX), "a slot that still shows the item is used as is")
        bank.withdraw(bank.slotOf(1, LOBSTER), 1)
        assertEquals(1, bank.slotOf(2, TINDERBOX), "the second of two quick clicks finds the tinderbox one slot up")
        assertEquals(-1, bank.slotOf(1, LOBSTER), "an item that left the bank is not found")
        buttons.click(bot, TOGGLE)
        bank.withdraw(bank.slotOf(1, TINDERBOX), 1)
        assertEquals(1, bank.slotOf(5, TINDERBOX), "a placeholder is found by its item")
        assertFalse(bank.withdraw(1, 1), "and a late withdrawal on it takes nothing and leaves it")
        assertTrue(bank.isPlaceholder(1))
    }

    @Test fun aDropOnAnEmptySlotIsSentBack() {
        val player = InventoryProductionFixtures.bot()
        val shown = Bank(player)
        open(shown)
        shown.add(Item(COINS, 100))
        shown.add(Item(LOBSTER, 3))
        clearInvocations(player)
        assertFalse(shown.arrange(0, 30, false))
        val slots = sent(player).filter { widget(it) == 5382 }.flatMap { items(it) }
        assertEquals(setOf(0, 30), slots.map { it.index }.toSet(), "the client gets both slots back")
        assertEquals(COINS, slots.single { it.index == 0 }.id)
        assertEquals(-1, slots.single { it.index == 30 }.id)
    }

    @Test fun openingClosesGapsShowsPlaceholdersAndTheMainTab() {
        val player = InventoryProductionFixtures.bot()
        val closed = Bank(player)
        closed.add(Item(COINS, 100))
        closed.add(Item(LOBSTER, 3))
        closed.add(Item(TINDERBOX))
        closed.add(Item(SHRIMPS, 2))
        closed.togglePlaceholders()
        closed.moveToTab(3, Bank.NEW_TAB)
        closed.setViewTab(1)
        closed.withdraw(2, 3)
        closed.set(1, null)
        assertNull(closed[1], "content that clears a slot itself leaves a gap")
        assertEquals(TINDERBOX, closed[3].id)
        clearInvocations(player)

        closed.open()
        assertEquals(0, closed.viewTab, "the bank opens on the main tab")
        val captor = ArgumentCaptor.forClass(io.luna.net.msg.GameMessageWriter::class.java)
        verify(player, atLeast(1)).queue(captor.capture())
        val grid = captor.allValues.filterIsInstance<WidgetItemsMessageWriter>().single {
            WidgetItemsMessageWriter::class.java.getDeclaredField("id").apply { isAccessible = true }.getInt(it) == 5382
        }
        @Suppress("UNCHECKED_CAST")
        val shown = (WidgetItemsMessageWriter::class.java.getDeclaredField("items").apply { isAccessible = true }
            .get(grid) as Collection<Item?>).toList()
        assertEquals(listOf(SHRIMPS, LOBSTER, TINDERBOX), shown.take(3).map { it?.id }, "the gap is closed")
        assertEquals(0, shown[1]!!.amount, "the placeholder is shown with no amount")
        assertNull(shown[3])
        assertEquals(1, closed.tabCount())
    }

    @Test fun depositingTheInventoryFillsPlaceholdersOfAFullBank() {
        val kept = setOf(COINS, TINDERBOX, LOBSTER, SHRIMPS)
        val filler = ItemDefinition.ALL.lookupAll { !it.isNoted && it.id() !in kept }
            .take(bank.capacity() - 1).map { Item(it.id()) }
        fill(Item(LOBSTER, 3), *filler.toTypedArray())
        var full = 0
        bank.addListener(object : ItemContainerListener {
            override fun onCapacityExceeded(items: ItemContainer) {
                full++
            }
        })
        buttons.click(bot, TOGGLE)
        bank.withdraw(0, 3)
        assertEquals(0, bank.computeRemainingSize())
        InventoryProductionFixtures.inventory(bot, Item(TINDERBOX))
        assertTrue(bank.depositInventory())
        assertEquals(3, bank[0].amount, "the lobsters go back into their placeholder")
        assertEquals(listOf(TINDERBOX), bot.inventory.filterNotNull().map { it.id }, "the tinderbox does not fit")
        assertEquals(1, full)
    }

    @Test fun emptyingTheBankDropsPlaceholdersAndTabs() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX))
        buttons.click(bot, TOGGLE)
        bank.arrange(1, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        bank.withdraw(0, 3)
        bank.empty()
        assertEquals(0, bank.size())
        assertEquals(0, bank.placeholderCount())
        assertEquals(0, bank.tabCount())
        assertEquals(bank.capacity(), bank.computeRemainingSize())
    }

    @Test fun aPreparedExchangeKeepsPlaceholdersAndTabs() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX), Item(SHRIMPS, 2))
        buttons.click(bot, TOGGLE)
        bank.arrange(2, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        bank.arrange(3, Bank.TAB_TARGET + 1, false)
        bank.withdraw(bank.computeIndexForId(LOBSTER), 3)
        assertEquals(listOf(TINDERBOX, SHRIMPS, COINS, LOBSTER), ids())
        assertEquals(2, bank.tabSize(1))
        assertTrue(bank.isPlaceholder(3))

        val inventory = bot.inventory.workingCopy()
        val prepared = bank.workingCopy()
        assertTrue(prepared.removeExactly(prepared.computeIndexForId(TINDERBOX), Item(TINDERBOX)))
        assertTrue(prepared.addExactly(Item(BRONZE_AXE)))
        assertTrue(prepared.addExactly(Item(LOBSTER, 2)))
        assertEquals(listOf(TINDERBOX, SHRIMPS, COINS, LOBSTER), ids(), "the bank waits for the exchange")

        bot.inventory.replaceContents(inventory, bank, prepared)
        assertEquals(listOf(SHRIMPS, COINS, LOBSTER, BRONZE_AXE), ids(),
                     "the removal closes its gap, the lobsters fill their placeholder, and the axe goes to the end")
        assertEquals(1, bank.tabCount())
        assertEquals(1, bank.tabSize(1), "the tab keeps the entry the exchange left in it")
        assertEquals(1, bank.tabOf(0))
        assertEquals(0, bank.tabOf(1))
        assertEquals(2, bank[2].amount)
        assertEquals(0, bank.placeholderCount())
        assertEquals(bank.capacity() - 4, bank.computeRemainingSize())
    }

    @Test fun aPreparedCopyOfAFullBankKeepsRoomOnlyForItsPlaceholders() {
        val kept = setOf(COINS, TINDERBOX, LOBSTER, SHRIMPS)
        val filler = ItemDefinition.ALL.lookupAll { !it.isNoted && it.id() !in kept }
            .take(bank.capacity() - 1).map { Item(it.id()) }
        fill(Item(LOBSTER, 3), *filler.toTypedArray())
        buttons.click(bot, TOGGLE)
        bank.withdraw(0, 3)

        val prepared = bank.workingCopy()
        assertEquals(0, prepared.computeRemainingSize(), "the placeholder takes a slot in the copy too")
        assertFalse(prepared.addExactly(Item(SHRIMPS)))
        assertEquals(0, prepared.computeAddableAmount(Item(SHRIMPS)))
        assertEquals(3, prepared.computeAddableAmount(Item(LOBSTER, 3)), "but all of the placeholder's item fits")
        assertTrue(prepared.addExactly(Item(LOBSTER, 3)))
        assertEquals(LOBSTER, prepared[0].id)
    }

    @Test fun fillersJoinTheViewedTabTakeSpaceAndAreNeverFilled() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX))
        bank.arrange(1, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        buttons.click(bot, VIEW_TAB + 1)
        val free = bank.computeRemainingSize()

        buttons.click(bot, FILL + 1)
        assertEquals(listOf(LOBSTER, Bank.FILLER, Bank.FILLER, Bank.FILLER, Bank.FILLER, Bank.FILLER, COINS, TINDERBOX),
                     ids(), "five fillers go to the end of the tab shown")
        assertEquals(6, bank.tabSize(1))
        assertTrue(bank.isFiller(1) && bank.isPlaceholder(1))
        assertEquals(free - 5, bank.computeRemainingSize(), "each filler takes a slot")
        assertEquals(5, bank.placeholderCount())
        assertEquals(3, bank.size(), "fillers are no items")

        assertTrue(bank.add(Item(SHRIMPS)))
        assertEquals(SHRIMPS, bank[6].id, "a new item goes after the fillers rather than into one")
        buttons.click(bot, VIEW_TAB)
        buttons.click(bot, FILL)
        assertEquals(Bank.FILLER, ids().last(), "the main tab's fillers go to the end of the bank")
    }

    @Test fun fillersAreClearedOneByOneOrTogetherAndReleasingPlaceholdersKeepsThem() {
        fill(Item(COINS, 100), Item(LOBSTER, 3), Item(TINDERBOX))
        buttons.click(bot, TOGGLE)
        bank.withdraw(1, 3)
        buttons.click(bot, FILL + 2)
        assertEquals(11, bank.placeholderCount())

        buttons.click(bot, RELEASE)
        verify(bot).sendMessage("You release 1 placeholder.")
        assertEquals(listOf(COINS, TINDERBOX) + List(10) { Bank.FILLER }, ids(), "the fillers stay")

        assertTrue(bank.arrange(2, Bank.TAB_TARGET + Bank.RELEASE_TARGET, false), "Clear removes one filler")
        assertEquals(9, bank.placeholderCount())
        assertTrue(bank.arrange(2, 0, false), "a filler is dragged like any entry")
        assertEquals(listOf(Bank.FILLER, TINDERBOX, COINS), ids().take(3))

        buttons.click(bot, CLEAR_FILLERS)
        verify(bot).sendMessage("You clear 9 bank fillers.")
        assertEquals(listOf(TINDERBOX, COINS), ids())
        assertEquals(bank.capacity() - 2, bank.computeRemainingSize())
        buttons.click(bot, CLEAR_FILLERS)
        verify(bot).sendMessage("You have no bank fillers to clear.")
    }

    @Test fun fillersStopWhenTheBankIsFull() {
        val items = ItemDefinition.ALL.lookupAll { !it.isNoted }.take(bank.capacity() - 3).map { Item(it.id()) }
        fill(*items.toTypedArray())
        buttons.click(bot, FILL + 1)
        verify(bot).sendMessage("Your bank only had room for 3 more bank fillers.")
        assertEquals(0, bank.computeRemainingSize())
        buttons.click(bot, FILL)
        verify(bot).sendMessage("Your bank has no room for a bank filler.")
        assertEquals(3, bank.placeholderCount())
    }

    @Test fun fillersSurviveASave() {
        fill(Item(COINS, 100), Item(LOBSTER, 3))
        bank.arrange(1, Bank.TAB_TARGET + Bank.NEW_TAB, false)
        buttons.click(bot, VIEW_TAB + 1)
        bank.addFillers(2)
        val before = ids()

        val data = PlayerData("tester")
        data.bank = bank.save()
        data.bankTabs = bank.saveTabs()
        data.bankPlaceholders = bank.savePlaceholders()
        val json = Attribute.getGsonInstance().toJson(data)
        val loaded = Attribute.getGsonInstance().fromJson(json, PlayerData::class.java)

        val restored = InventoryProductionFixtures.bot().bank
        restored.load(loaded.bank)
        restored.loadLayout(loaded.bankTabs, loaded.bankPlaceholders, loaded.bankPlaceholdersEnabled)
        assertEquals(before, (0 until restored.capacity()).mapNotNull {
            restored[it]?.id ?: restored.placeholderId(it).takeIf { id -> id != -1 }
        })
        assertEquals(3, restored.tabSize(1))
        assertTrue(restored.isFiller(2))
    }

    @Test fun onlyAClientThatDrawsTabsIsSentFillers() {
        val player = InventoryProductionFixtures.bot()
        val stock = Bank(player)
        open(stock)
        stock.add(Item(COINS, 100))
        clearInvocations(player)
        stock.addFillers(1)
        val plain = sent(player).filter { widget(it) == 5382 }.flatMap { items(it) }.single { it.index == 1 }
        assertEquals(-1, plain.id, "a stock client sees an empty slot, since no item has the filler's id")

        stock.setLayoutClient()
        clearInvocations(player)
        stock.addFillers(1)
        val shown = sent(player).filter { widget(it) == 5382 }.flatMap { items(it) }.single { it.index == 2 }
        assertEquals(Bank.FILLER_DISPLAY_ID, shown.id)
        assertEquals(0, shown.amount)
    }

    @Test fun openingSendsTheFillersAfterTheWholeBank() {
        val player = InventoryProductionFixtures.bot()
        val closed = Bank(player)
        closed.add(Item(COINS, 100))
        closed.addFillers(2)
        closed.add(Item(LOBSTER, 3))
        closed.setLayoutClient()
        clearInvocations(player)

        closed.open()
        val captor = ArgumentCaptor.forClass(GameMessageWriter::class.java)
        verify(player, atLeast(1)).queue(captor.capture())
        val messages = captor.allValues
        val whole = messages.indexOfFirst {
            it is WidgetItemsMessageWriter && WidgetItemsMessageWriter::class.java.getDeclaredField("id")
                .apply { isAccessible = true }.getInt(it) == 5382
        }
        @Suppress("UNCHECKED_CAST")
        val wholeItems = (WidgetItemsMessageWriter::class.java.getDeclaredField("items").apply { isAccessible = true }
            .get(messages[whole]) as Collection<Item?>).toList()
        assertEquals(listOf(COINS, null, null, LOBSTER), wholeItems.take(4).map { it?.id },
                     "the whole bank leaves the fillers empty")
        val fillers = messages.drop(whole + 1).filterIsInstance<WidgetIndexedItemsMessageWriter>()
            .filter { widget(it) == 5382 }.flatMap { items(it) }
        assertEquals(listOf(1, 2), fillers.map { it.index })
        assertTrue(fillers.all { it.id == Bank.FILLER_DISPLAY_ID && it.amount == 0 })
    }

    private fun sent(player: Bot): List<WidgetIndexedItemsMessageWriter> {
        val captor = ArgumentCaptor.forClass(GameMessageWriter::class.java)
        verify(player, atLeast(0)).queue(captor.capture())
        return captor.allValues.filterIsInstance<WidgetIndexedItemsMessageWriter>()
    }

    private fun widget(message: WidgetIndexedItemsMessageWriter) =
        WidgetIndexedItemsMessageWriter::class.java.getDeclaredField("id").apply { isAccessible = true }
            .getInt(message)

    @Suppress("UNCHECKED_CAST")
    private fun items(message: WidgetIndexedItemsMessageWriter) =
        WidgetIndexedItemsMessageWriter::class.java.getDeclaredField("items").apply { isAccessible = true }
            .get(message) as Collection<IndexedItem>
}
