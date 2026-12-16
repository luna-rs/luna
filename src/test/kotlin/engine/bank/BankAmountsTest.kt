package engine.bank

import api.bot.script.InventoryProductionFixtures
import engine.ButtonScripts
import engine.ButtonScripts.click
import io.luna.game.event.impl.WidgetItemClickEvent.WidgetItemFifthClickEvent
import io.luna.game.event.impl.WidgetItemClickEvent.WidgetItemFirstClickEvent
import io.luna.game.model.def.VarpDefinition
import io.luna.game.model.item.Bank
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.overlay.AbstractOverlay
import io.luna.game.model.mob.overlay.NumberInput
import io.luna.game.model.mob.overlay.OverlayState
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.varp.PersistentVarpManager
import io.luna.game.model.mob.varp.Varp
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

/**
 * Checks the bank's remembered X amount and "All but 1", which the client offers as menu rows that send the virtual
 * buttons 20010 and 20011 before the item's X option, and that the noted toggle and the rearrange mode are kept.
 *
 * @author cbartram
 */
class BankAmountsTest {
    companion object {
        private const val LAST_X = 20010
        private const val ALL_BUT_ONE = 20011
        private const val SWAP = 8130
        private const val INSERT = 8131
        private const val NOTE = 5386
        private const val QUANTITY_ONE = 20012
        private const val QUANTITY_FIVE = 20013
        private const val QUANTITY_X = 20015
        private const val QUANTITY_ALL = 20016
        private const val SET_CUSTOM_QUANTITY = 20017
        private const val BANK_ITEMS = 5382
        private const val INVENTORY_ITEMS = 5064
        private const val COINS = 995
        private const val LOBSTER = 379
        private const val TINDERBOX = 590
        private lateinit var script: ButtonScripts.LoadedScript

        @JvmStatic @BeforeAll fun loadScript() {
            InventoryProductionFixtures.initializeCombat()
            for (varp in listOf(PersistentVarp.WITHDRAW_AS_NOTE, PersistentVarp.BANK_INSERT_MODE,
                                PersistentVarp.BANK_LAST_X, PersistentVarp.BANK_QUANTITY)) {
                if (VarpDefinition.ALL.get(varp.clientId).isEmpty) {
                    VarpDefinition.ALL.storeDefinition(VarpDefinition(varp.clientId, 0))
                }
            }
            script = ButtonScripts.loadScript("engine.bank.BankInput", LAST_X, ALL_BUT_ONE, SWAP, INSERT, NOTE,
                                              *(QUANTITY_ONE..QUANTITY_ALL).toList().toIntArray(), SET_CUSTOM_QUANTITY)
        }
    }

    private lateinit var bot: Bot
    private lateinit var varps: PersistentVarpManager

    /** Every varp the client was sent, in order. */
    private val sent = mutableListOf<Varp>()

    /** Every amount prompt opened, in order. */
    private val prompts = mutableListOf<NumberInput>()

    @BeforeEach fun bot() {
        bot = InventoryProductionFixtures.bot()
        varps = PersistentVarpManager(bot)
        `when`(bot.varpManager).thenReturn(varps)
        `when`(bot.cachedVarps).thenReturn(HashMap())
        doAnswer { sent += it.getArgument<Varp>(0); null }.`when`(bot).sendVarp(any(Varp::class.java))
        val overlays = bot.overlays
        doAnswer {
            val overlay = it.getArgument<AbstractOverlay>(0)
            if (overlay is NumberInput) prompts += overlay
            null
        }.`when`(overlays).open(any())
        setOpen(bot.bank, true)
    }

    @AfterEach fun resetTheTick() {
        tick(0)
    }

    /** Marks the bank open or closed: its real opening goes through the overlay set, which the fixture bot mocks. */
    private fun setOpen(bank: Bank, open: Boolean) {
        val bankInterface = Bank::class.java.getDeclaredField("bankInterface").apply { isAccessible = true }.get(bank)
        AbstractOverlay::class.java.getDeclaredField("state").apply { isAccessible = true }
            .set(bankInterface, if (open) OverlayState.OPEN else OverlayState.CLOSED)
        check(bank.isOpen == open)
    }

    private fun tick(tick: Long) {
        val world = bot.world
        `when`(world.currentTick).thenReturn(tick)
    }

    private fun withdrawX(id: Int) =
        script.post(WidgetItemFifthClickEvent(bot, bot.bank.computeIndexForId(id), BANK_ITEMS, id))

    private fun storeX(id: Int) =
        script.post(WidgetItemFifthClickEvent(bot, bot.inventory.computeIndexForId(id), INVENTORY_ITEMS, id))

    /** Answers the amount prompt the last X click opened. */
    private fun enter(amount: Int) {
        assertEquals(1, prompts.size, "an X click without a picked amount asks for one")
        prompts.removeLast().input(bot, amount)
    }

    private fun banked(id: Int) = bot.bank.computeAmountForId(id)
    private fun carried(id: Int) = bot.inventory.computeAmountForId(id)

    @Test fun anEnteredXAmountIsRememberedAndShown() {
        InventoryProductionFixtures.bank(bot, Item(LOBSTER, 40))
        withdrawX(LOBSTER)
        enter(27)

        assertEquals(27, carried(LOBSTER))
        assertEquals(27, BankAmounts.lastX(bot))
        assertEquals(PersistentVarp.BANK_LAST_X.clientId to 27, sent.last().let { it.id to it.value },
                     "the client is sent the amount, which it offers as a menu row")

        storeX(LOBSTER)
        enter(-3)
        assertEquals(27, BankAmounts.lastX(bot), "an amount below 1 is not remembered")
    }

    @Test fun theLastXRowMovesTheRememberedAmountWithoutAPrompt() {
        varps.setValue(PersistentVarp.BANK_LAST_X, 27)
        InventoryProductionFixtures.bank(bot, Item(COINS, 1_000), Item(LOBSTER, 40))

        script.buttons.click(bot, LAST_X)
        withdrawX(COINS)
        assertEquals(27, carried(COINS))
        assertEquals(973, banked(COINS))

        script.buttons.click(bot, LAST_X)
        storeX(COINS)
        assertEquals(0, carried(COINS))

        script.buttons.click(bot, LAST_X)
        withdrawX(LOBSTER)
        assertEquals(27, carried(LOBSTER), "every slot of an item that does not stack is filled")
        assertTrue(prompts.isEmpty())
    }

    @Test fun withoutARememberedAmountTheLastXRowAsks() {
        InventoryProductionFixtures.bank(bot, Item(COINS, 1_000))
        script.buttons.click(bot, LAST_X)
        withdrawX(COINS)
        assertEquals(0, carried(COINS))
        enter(5)
        assertEquals(5, carried(COINS))
    }

    @Test fun allButOneLeavesExactlyOneInTheBank() {
        InventoryProductionFixtures.bank(bot, Item(COINS, 1_000), Item(LOBSTER, 10))
        script.buttons.click(bot, ALL_BUT_ONE)
        withdrawX(COINS)
        assertEquals(999, carried(COINS))
        assertEquals(1, banked(COINS))

        script.buttons.click(bot, ALL_BUT_ONE)
        withdrawX(LOBSTER)
        assertEquals(9, carried(LOBSTER))
        assertEquals(1, banked(LOBSTER))
        assertTrue(prompts.isEmpty())
    }

    @Test fun allButOneLeavesExactlyOneInTheInventory() {
        InventoryProductionFixtures.inventory(bot, Item(COINS, 100), Item(TINDERBOX), Item(TINDERBOX), Item(TINDERBOX))
        script.buttons.click(bot, ALL_BUT_ONE)
        storeX(COINS)
        assertEquals(1, carried(COINS))
        assertEquals(99, banked(COINS))

        script.buttons.click(bot, ALL_BUT_ONE)
        storeX(TINDERBOX)
        assertEquals(1, carried(TINDERBOX), "the item is counted over every slot")
        assertEquals(2, banked(TINDERBOX))
        assertTrue(prompts.isEmpty())
    }

    @Test fun allButOneOfASingleItemMovesNothing() {
        InventoryProductionFixtures.bank(bot, Item(LOBSTER))
        InventoryProductionFixtures.inventory(bot, Item(TINDERBOX))
        script.buttons.click(bot, ALL_BUT_ONE)
        withdrawX(LOBSTER)
        script.buttons.click(bot, ALL_BUT_ONE)
        storeX(TINDERBOX)
        assertEquals(1, banked(LOBSTER))
        assertEquals(1, carried(TINDERBOX))
        assertTrue(prompts.isEmpty(), "nothing asks for an amount either")
    }

    @Test fun aPickIsTakenOnlyInTheTickOfItsButton() {
        InventoryProductionFixtures.bank(bot, Item(COINS, 1_000))
        tick(10)
        script.buttons.click(bot, ALL_BUT_ONE)
        withdrawX(COINS)
        assertEquals(999, carried(COINS))

        bot.bank.deposit(bot.inventory.computeIndexForId(COINS), 999)
        script.buttons.click(bot, ALL_BUT_ONE)
        tick(11)
        withdrawX(COINS)
        assertEquals(0, carried(COINS), "a pick from an earlier tick is stale, as when its own X click was dropped")
        assertEquals(1, prompts.size, "and the X option asks instead")
    }

    @Test fun aStoreClickDropsThePickToo() {
        InventoryProductionFixtures.inventory(bot, Item(COINS, 100))
        script.buttons.click(bot, ALL_BUT_ONE)
        script.post(WidgetItemFirstClickEvent(bot, bot.inventory.computeIndexForId(COINS), INVENTORY_ITEMS, COINS))
        assertEquals(1, banked(COINS))

        storeX(COINS)
        assertEquals(99, carried(COINS))
        assertEquals(1, prompts.size)
    }

    @Test fun anotherBankClickDropsThePick() {
        InventoryProductionFixtures.bank(bot, Item(COINS, 1_000))
        script.buttons.click(bot, ALL_BUT_ONE)
        script.post(WidgetItemFirstClickEvent(bot, bot.bank.computeIndexForId(COINS), BANK_ITEMS, COINS))
        assertEquals(1, carried(COINS))

        withdrawX(COINS)
        assertEquals(1, carried(COINS))
        assertEquals(1, prompts.size)
    }

    @Test fun theButtonsDoNothingWhileTheBankIsClosed() {
        InventoryProductionFixtures.bank(bot, Item(COINS, 1_000))
        setOpen(bot.bank, false)
        script.buttons.click(bot, ALL_BUT_ONE)
        script.buttons.click(bot, INSERT)
        setOpen(bot.bank, true)

        withdrawX(COINS)
        assertEquals(0, carried(COINS))
        assertEquals(1, prompts.size)
        assertEquals(0, varps.getValue(PersistentVarp.BANK_INSERT_MODE))
    }

    @Test fun theRearrangeModeIsKept() {
        script.buttons.click(bot, INSERT)
        assertEquals(1, varps.getValue(PersistentVarp.BANK_INSERT_MODE))
        script.buttons.click(bot, SWAP)
        assertEquals(0, varps.getValue(PersistentVarp.BANK_INSERT_MODE))
        assertTrue(PersistentVarp.ALL.containsKey(304), "it is saved with the player and sent at login")
    }

    @Test fun aPlayerKeepsTheNotedChoiceWhenTheBankOpensAgain() {
        script.buttons.click(bot, NOTE)
        assertEquals(1, varps.getValue(PersistentVarp.WITHDRAW_AS_NOTE))

        setOpen(bot.bank, false)
        bot.bank.open()
        assertEquals(1, varps.getValue(PersistentVarp.WITHDRAW_AS_NOTE))
    }

    @Test fun botsAndAutomatedPlayersStartEveryBankSessionWithdrawingItems() {
        varps.setValue(PersistentVarp.WITHDRAW_AS_NOTE, 1)
        `when`(bot.isBot).thenReturn(true)
        setOpen(bot.bank, false)
        bot.bank.open()
        assertEquals(0, varps.getValue(PersistentVarp.WITHDRAW_AS_NOTE))

        varps.setValue(PersistentVarp.WITHDRAW_AS_NOTE, 1)
        `when`(bot.isBot).thenReturn(false)
        `when`(bot.isAutomationActive).thenReturn(true)
        bot.bank.open()
        assertEquals(0, varps.getValue(PersistentVarp.WITHDRAW_AS_NOTE))
    }

    private fun quantity() = varps.getValue(PersistentVarp.BANK_QUANTITY)

    @Test fun theQuantityButtonsChooseTheLeftClickAmount() {
        script.buttons.click(bot, QUANTITY_FIVE)
        assertEquals(BankAmounts.Quantity.FIVE, BankAmounts.quantity(bot))
        assertEquals(PersistentVarp.BANK_QUANTITY.clientId to 1, sent.last().let { it.id to it.value },
                     "the client is sent the choice, which it reads to order each item's menu")

        script.buttons.click(bot, QUANTITY_ALL)
        assertEquals(BankAmounts.Quantity.ALL, BankAmounts.quantity(bot))
        script.buttons.click(bot, QUANTITY_ONE)
        assertEquals(0, quantity())
        assertTrue(prompts.isEmpty())
        assertTrue(PersistentVarp.ALL.containsKey(718), "it is saved with the player and sent at login")
    }

    @Test fun choosingXBeforeAnyAmountAsksForOne() {
        script.buttons.click(bot, QUANTITY_X)
        assertEquals(0, quantity(), "nothing is chosen until an amount is entered")
        assertEquals(PersistentVarp.BANK_QUANTITY.clientId to 0, sent.last().let { it.id to it.value },
                     "the old choice is sent back to the client")
        enter(14)
        assertEquals(14, BankAmounts.lastX(bot))
        assertEquals(BankAmounts.Quantity.X, BankAmounts.quantity(bot))
    }

    @Test fun choosingXWithARememberedAmountDoesNotAsk() {
        varps.setValue(PersistentVarp.BANK_LAST_X, 27)
        script.buttons.click(bot, QUANTITY_X)
        assertEquals(BankAmounts.Quantity.X, BankAmounts.quantity(bot))
        assertTrue(prompts.isEmpty())
    }

    @Test fun setCustomQuantityAsksEvenWithARememberedAmount() {
        varps.setValue(PersistentVarp.BANK_LAST_X, 27)
        script.buttons.click(bot, SET_CUSTOM_QUANTITY)
        enter(300)
        assertEquals(300, BankAmounts.lastX(bot))
        assertEquals(BankAmounts.Quantity.X, BankAmounts.quantity(bot))

        script.buttons.click(bot, QUANTITY_ONE)
        script.buttons.click(bot, SET_CUSTOM_QUANTITY)
        enter(0)
        assertEquals(300, BankAmounts.lastX(bot), "an amount below 1 changes nothing")
        assertEquals(BankAmounts.Quantity.ONE, BankAmounts.quantity(bot))
    }

    @Test fun theQuantityButtonsDoNothingWhileTheBankIsClosed() {
        setOpen(bot.bank, false)
        script.buttons.click(bot, QUANTITY_ALL)
        script.buttons.click(bot, SET_CUSTOM_QUANTITY)
        assertEquals(0, quantity())
        assertTrue(prompts.isEmpty())
        assertEquals(PersistentVarp.BANK_QUANTITY.clientId to 0, sent.last().let { it.id to it.value },
                     "a client that switched its buttons early is put right")
    }

    @Test fun aSavedQuantityTheClientCouldNotHaveSentReadsAsOne() {
        varps.setValue(PersistentVarp.BANK_QUANTITY, 9)
        assertEquals(BankAmounts.Quantity.ONE, BankAmounts.quantity(bot))
    }
}
