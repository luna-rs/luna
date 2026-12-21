package io.luna.net.client

import api.bot.script.InventoryProductionFixtures
import com.google.common.collect.ImmutableList
import engine.bank.BankAmounts
import engine.bank.Banking
import engine.combat.prayer.QuickPrayers
import engine.player.equipment.ItemsKeptOnDeath
import engine.player.equipment.PriceChecker
import io.luna.game.event.impl.ArrangeItemEvent
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.event.impl.WidgetItemClickEvent.WidgetItemFirstClickEvent
import io.luna.game.model.def.WidgetDefinition
import io.luna.game.model.def.WidgetDefinition.WidgetType
import io.luna.game.model.item.Bank
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

/**
 * Checks that the packet validator accepts what the fork's client draws and sends itself, and only while it is shown.
 *
 * @author cbartram
 */
class DrawnClientControlsTest {
    companion object {
        private const val BANK = 5292
        private const val BANK_ITEMS = 5382
        private const val BANK_INVENTORY = 5063
        private const val EQUIPMENT_TAB = 1644
        /** The emotes tab, which holds the run and auto retaliate buttons in the 377 cache. */
        private const val EMOTES_TAB = 147
        private const val RUN_OFF = 152
        private const val RUN_ON = 153
        private const val AUTO_RETALIATE = 151
        private const val COINS = 995
        private const val LOBSTER = 379
        private const val TINDERBOX = 590

        /** The first id the client uses for buttons that the cache does not have. */
        private const val FIRST_VIRTUAL = 20000

        @JvmStatic @BeforeAll fun definitions() {
            InventoryProductionFixtures.initializeCombat()
            define(BANK, WidgetType.CONTAINER, children = listOf(BANK_ITEMS))
            define(BANK_ITEMS, WidgetType.ITEM_GRID,
                options = listOf("Withdraw 1", "Withdraw 5", "Withdraw 10", "Withdraw All", "Withdraw X"))
            define(EMOTES_TAB, WidgetType.CONTAINER, children = listOf(RUN_OFF, RUN_ON, AUTO_RETALIATE))
            for (id in listOf(RUN_OFF, RUN_ON, AUTO_RETALIATE)) define(id, WidgetType.TEXT, action = 5)
        }

        /** Describes a widget of the 377 cache. Other test classes may have registered an empty mock of it already. */
        private fun define(id: Int, type: WidgetType, action: Int = 0, children: List<Int> = emptyList(),
                           options: List<String> = emptyList()) {
            if (WidgetDefinition.ALL.get(id).isEmpty) {
                val created = mock(WidgetDefinition::class.java)
                `when`(created.id()).thenReturn(id)
                WidgetDefinition.ALL.storeDefinition(created)
            }
            val definition = WidgetDefinition.ALL.retrieve(id)
            if (!mockingDetails(definition).isMock) return
            `when`(definition.type).thenReturn(type)
            `when`(definition.actionType).thenReturn(action)
            `when`(definition.children).thenReturn(ImmutableList.copyOf(children))
            `when`(definition.options).thenReturn(ImmutableList.copyOf(options))
        }

        /** Every virtual button constant of [owner], by name. */
        private fun buttons(owner: Any): Map<String, Int> = owner.javaClass.fields.filter {
            it.type == Int::class.javaPrimitiveType && it.name.endsWith("BUTTON")
        }.associate { it.name to it.getInt(null) }.filterValues { it >= FIRST_VIRTUAL }
    }

    private lateinit var bot: Bot
    private val state = ClientInterfaceState()

    @BeforeEach fun bot() {
        bot = InventoryProductionFixtures.bot()
        state.setTab(TabIndex.EQUIPMENT, EQUIPMENT_TAB)
        state.setTab(TabIndex.EMOTE, EMOTES_TAB)
    }

    private fun allows(button: Int) = ClientPacketValidator.allows(bot, ButtonClickEvent(bot, button), state)

    private fun arranges(from: Int, to: Int) =
        ClientPacketValidator.allows(bot, ArrangeItemEvent(bot, from, to, BANK_ITEMS, 0), state)

    private fun withdraws(slot: Int, item: Int) =
        ClientPacketValidator.allows(bot, WidgetItemFirstClickEvent(bot, slot, BANK_ITEMS, item), state)

    private fun openBank() = state.openWindow(BANK, BANK_INVENTORY, false)

    @Test fun bankButtonsWorkOnlyWhileTheBankIsOpen() {
        val ids = buttons(Banking).filterKeys { it != "BANK_LAYOUT_CLIENT_BUTTON" }.values +
            BankAmounts.Quantity.ALL_QUANTITIES.map { Banking.QUANTITY_BUTTON + it.ordinal } +
            (0..Bank.MAX_TABS).map { Banking.VIEW_TAB_BUTTON + it } +
            (0..Banking.FILL_AMOUNTS.size).map { Banking.FILL_BUTTON + it }
        assertTrue(ids.size > 25)
        assertEquals(emptyList<Int>(), ids.filter(::allows))
        openBank()
        assertEquals(emptyList<Int>(), ids.filterNot(::allows))
        state.openWindow(BANK + 1, BANK_INVENTORY, false)
        assertEquals(emptyList<Int>(), ids.filter(::allows))
    }

    @Test fun theBankTabAnnouncementAfterLoginIsAlwaysRead() {
        assertTrue(ClientPacketValidator.allows(bot, ButtonClickEvent(bot, Banking.BANK_LAYOUT_CLIENT_BUTTON),
            ClientInterfaceState()))
    }

    @Test fun equipmentButtonsNeedTheEquipmentTab() {
        val ids = buttons(ItemsKeptOnDeath).values + buttons(PriceChecker).values
        assertEquals(2, ids.size)
        assertEquals(emptyList<Int>(), ids.filterNot(::allows))
        openBank()
        assertEquals(emptyList<Int>(), ids.filter(::allows))
        state.closeWindows()
        state.setTab(TabIndex.EQUIPMENT, -1)
        assertEquals(emptyList<Int>(), ids.filter(::allows))
    }

    @Test fun orbsKeepWorkingWhileTheBankCoversTheTabs() {
        val prayers = buttons(QuickPrayers).values
        assertEquals(3, prayers.size)
        for (open in listOf(false, true)) {
            if (open) openBank()
            assertEquals(emptyList<Int>(), (prayers + RUN_OFF + RUN_ON).filterNot(::allows))
        }
        assertFalse(allows(AUTO_RETALIATE), "the emotes tab itself is covered")
        state.openWindow(BANK, -1, true)
        assertEquals(emptyList<Int>(), (prayers + RUN_OFF + RUN_ON).filter(::allows))
    }

    @Test fun unknownVirtualButtonsStayRejected() {
        openBank()
        assertEquals(emptyList<Int>(), listOf(20000, 20004, 20018, 20019, 20022, 20030, 20048, 20052).filter(::allows))
    }

    @Test fun bankDragsReachTabsAndPlaceholders() {
        assertFalse(arranges(0, 1))
        openBank()
        val last = Bank.TAB_TARGET + Bank.RELEASE_TARGET
        assertTrue(arranges(0, 1))
        assertTrue(arranges(0, Bank.TAB_TARGET))
        assertTrue(arranges(0, Bank.TAB_TARGET + Bank.NEW_TAB))
        assertTrue(arranges(0, last), "a placeholder's Release option")
        assertTrue(arranges(Bank.TAB_TARGET + 1, Bank.TAB_TARGET), "collapsing a tab")
        assertFalse(arranges(0, last + 1))
        assertFalse(arranges(0, bot.bank.capacity()))
        assertFalse(arranges(-1, 0))
    }

    @Test fun aWithdrawalStillFindsAStackThatMovedUp() {
        InventoryProductionFixtures.bank(bot, Item(COINS, 5), Item(LOBSTER, 5))
        val slot = bot.bank.computeIndexForId(LOBSTER)
        assertFalse(withdraws(slot, LOBSTER))
        openBank()
        assertTrue(withdraws(slot, LOBSTER))
        assertTrue(withdraws(slot + 1, LOBSTER), "clicked before the bank closed the gap in front of it")
        assertFalse(withdraws(slot, TINDERBOX))
        assertFalse(withdraws(bot.bank.capacity(), LOBSTER))
    }
}
