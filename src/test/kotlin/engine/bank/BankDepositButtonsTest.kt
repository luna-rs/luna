package engine.bank

import api.bot.script.InventoryProductionFixtures
import engine.ButtonScripts
import engine.ButtonScripts.click
import io.luna.game.event.EventMatcherListener
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Bank
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.item.ItemContainerListener
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.overlay.AbstractOverlay
import io.luna.game.model.mob.overlay.OverlayState
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

/**
 * Checks the bank's "Deposit inventory" and "Deposit worn items" buttons, which the client draws and sends as the
 * virtual buttons 20020 and 20021.
 *
 * @author cbartram
 */
class BankDepositButtonsTest {
    companion object {
        private const val DEPOSIT_INVENTORY = 20020
        private const val DEPOSIT_EQUIPMENT = 20021
        private const val COINS = 995
        private const val TINDERBOX = 590
        private const val BRONZE_AXE = 1351
        private const val LOBSTER = 379
        private const val RUNE_PLATEBODY = 1127
        private const val RUNE_FULL_HELM = 1163
        private const val BRONZE_ARROWS = 882
        private lateinit var buttons: Map<Int, EventMatcherListener<ButtonClickEvent>>

        @JvmStatic @BeforeAll fun loadScript() {
            InventoryProductionFixtures.initializeCombat()
            buttons = ButtonScripts.load("engine.bank.BankInput", DEPOSIT_INVENTORY, DEPOSIT_EQUIPMENT)
        }
    }

    private lateinit var bot: Bot
    private lateinit var equipment: Equipment
    private var fullMessages = 0

    @BeforeEach fun bot() {
        bot = InventoryProductionFixtures.bot()
        equipment = Equipment(bot)
        `when`(bot.equipment).thenReturn(equipment)
        fullMessages = 0
        bot.bank.addListener(object : ItemContainerListener {
            override fun onCapacityExceeded(items: ItemContainer) {
                fullMessages++
            }
        })
        open(bot.bank)
    }

    /** Marks the bank open: its real opening goes through the overlay set, which the fixture bot mocks. */
    private fun open(bank: Bank) {
        val bankInterface = Bank::class.java.getDeclaredField("bankInterface").apply { isAccessible = true }.get(bank)
        AbstractOverlay::class.java.getDeclaredField("state").apply { isAccessible = true }
            .set(bankInterface, OverlayState.OPEN)
        check(bank.isOpen)
    }

    private fun wear(vararg items: Item) = items.forEach { equipment.set(it.equipDef.index, it) }

    @Test fun depositInventoryBanksEveryItemIncludingStacks() {
        InventoryProductionFixtures.inventory(bot, Item(COINS, 1_250), Item(TINDERBOX), Item(BRONZE_AXE),
                                              Item(BRONZE_AXE), Item(LOBSTER), Item(LOBSTER))
        InventoryProductionFixtures.bank(bot, Item(COINS, 50), Item(LOBSTER, 3))
        buttons.click(bot, DEPOSIT_INVENTORY)

        assertEquals(0, bot.inventory.size())
        assertEquals(1_300, bot.bank.computeAmountForId(COINS))
        assertEquals(1, bot.bank.computeAmountForId(TINDERBOX))
        assertEquals(2, bot.bank.computeAmountForId(BRONZE_AXE))
        assertEquals(5, bot.bank.computeAmountForId(LOBSTER))
        assertEquals(0, fullMessages)
    }

    @Test fun depositWornItemsBanksEverySlotAndClearsTheEquipment() {
        wear(Item(RUNE_PLATEBODY), Item(RUNE_FULL_HELM), Item(BRONZE_ARROWS, 300))
        InventoryProductionFixtures.inventory(bot, Item(TINDERBOX))
        buttons.click(bot, DEPOSIT_EQUIPMENT)

        assertEquals(0, equipment.size())
        assertEquals(1, bot.bank.computeAmountForId(RUNE_PLATEBODY))
        assertEquals(1, bot.bank.computeAmountForId(RUNE_FULL_HELM))
        assertEquals(300, bot.bank.computeAmountForId(BRONZE_ARROWS))
        assertEquals(1, bot.inventory.computeAmountForId(TINDERBOX), "the inventory is left alone")
        assertEquals(0, fullMessages)
    }

    @Test fun itemsThatDoNotFitStayAndTheBankSpaceMessageIsSentOnce() {
        val kept = setOf(COINS, TINDERBOX, BRONZE_AXE, LOBSTER, RUNE_PLATEBODY, RUNE_FULL_HELM)
        val filler = ItemDefinition.ALL.lookupAll { !it.isNoted && it.id() !in kept }
            .take(bot.bank.capacity() - 2).map { Item(it.id()) }
        InventoryProductionFixtures.bank(bot, Item(COINS, 10), *filler.toTypedArray())
        assertEquals(1, bot.bank.computeRemainingSize())

        InventoryProductionFixtures.inventory(bot, Item(COINS, 5), Item(TINDERBOX), Item(BRONZE_AXE), Item(LOBSTER))
        buttons.click(bot, DEPOSIT_INVENTORY)
        assertEquals(15, bot.bank.computeAmountForId(COINS), "a stack the bank already holds always fits")
        assertEquals(1, bot.bank.computeAmountForId(TINDERBOX))
        assertEquals(listOf(BRONZE_AXE, LOBSTER), bot.inventory.filterNotNull().map { it.id })
        assertEquals(1, fullMessages)

        wear(Item(RUNE_PLATEBODY), Item(RUNE_FULL_HELM))
        buttons.click(bot, DEPOSIT_EQUIPMENT)
        assertNotNull(equipment.get(Equipment.CHEST))
        assertNotNull(equipment.get(Equipment.HEAD))
        assertEquals(2, fullMessages)
    }

    @Test fun theButtonsDoNothingWhileTheBankIsClosed() {
        val closed = InventoryProductionFixtures.bot()
        val closedEquipment = Equipment(closed)
        `when`(closed.equipment).thenReturn(closedEquipment)
        InventoryProductionFixtures.inventory(closed, Item(TINDERBOX))
        closed.equipment.set(Equipment.CHEST, Item(RUNE_PLATEBODY))
        buttons.click(closed, DEPOSIT_INVENTORY)
        buttons.click(closed, DEPOSIT_EQUIPMENT)
        assertEquals(1, closed.inventory.computeAmountForId(TINDERBOX))
        assertNotNull(closed.equipment.get(Equipment.CHEST))
        assertEquals(0, closed.bank.size())
    }

    @Test fun anItemDepositStillReportsAFullBankEveryTime() {
        val filler = ItemDefinition.ALL.lookupAll { !it.isNoted && it.id() != TINDERBOX }
            .take(bot.bank.capacity()).map { Item(it.id()) }
        InventoryProductionFixtures.bank(bot, *filler.toTypedArray())
        InventoryProductionFixtures.inventory(bot, Item(TINDERBOX), Item(TINDERBOX))
        assertFalse(bot.bank.deposit(0, 1))
        assertFalse(bot.bank.deposit(1, 1))
        assertEquals(2, fullMessages)
    }
}
