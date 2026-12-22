package engine.bank

import io.luna.game.model.def.GameObjectDefinition
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.util.parser.impl.ImportedNpcs

/**
 * Holds utility functions related to banking.
 */
object Banking {

    /**
     * ID of the default banker npc.
     */
    const val DEFAULT_BANKER = 494

    /**
     * The virtual button the client sends before the X option of a "Withdraw <n>" or "Store <n>" row, so the X option
     * takes the amount last entered for X instead of asking.
     */
    const val LAST_X_BUTTON = 20010

    /**
     * The virtual button the client sends before the X option of a "Withdraw All but 1" or "Store All but 1" row.
     */
    const val ALL_BUT_ONE_BUTTON = 20011

    /**
     * The virtual button of the client drawn "1" quantity button on the bank. The "5", "10", "X" and "All" buttons
     * follow it, up to 20016, in the order of [BankAmounts.Quantity].
     */
    const val QUANTITY_BUTTON = 20012

    /**
     * The virtual button of the "Set custom quantity" option of the client drawn "X" quantity button.
     */
    const val SET_CUSTOM_QUANTITY_BUTTON = 20017

    /**
     * The bank's "Swap" and "Insert" rearrange mode buttons. The client switches varp 304 itself and the server keeps
     * the choice in [io.luna.game.model.mob.varp.PersistentVarp.BANK_INSERT_MODE].
     */
    const val SWAP_MODE_BUTTON = 8130
    const val INSERT_MODE_BUTTON = 8131

    /**
     * The virtual button of the client drawn "Deposit inventory" button on the bank.
     */
    const val DEPOSIT_INVENTORY_BUTTON = 20020

    /**
     * The virtual button of the client drawn "Deposit worn items" button on the bank.
     */
    const val DEPOSIT_EQUIPMENT_BUTTON = 20021

    /**
     * The virtual button of the client drawn main bank tab. Tabs 1 to 9 follow it, up to 20040.
     */
    const val VIEW_TAB_BUTTON = 20031

    /**
     * The virtual button of the client drawn "Release placeholders" option.
     */
    const val RELEASE_PLACEHOLDERS_BUTTON = 20041

    /**
     * The virtual button of the client drawn placeholder switch.
     */
    const val TOGGLE_PLACEHOLDERS_BUTTON = 20042

    /**
     * The virtual button of the placeholder button's "Add 1 bank filler" row. "Add 5", "Add 10" and "Add X" follow
     * it, in the order of [FILL_AMOUNTS] and then X.
     */
    const val FILL_BUTTON = 20043

    /**
     * How many bank fillers the rows before "Add X" add.
     */
    val FILL_AMOUNTS = listOf(1, 5, 10)

    /**
     * The virtual button of the placeholder button's "Clear bank fillers" row.
     */
    const val CLEAR_FILLERS_BUTTON = 20047

    /**
     * The virtual button a client sends once after login when it draws bank tabs, so the server sends it the layout.
     */
    const val BANK_LAYOUT_CLIENT_BUTTON = 20049

    /**
     * ID of the Shantay Pass bank chest.
     */
    const val SHANTAY_CHEST = 2693

    /**
     * The two-tile bank-teller approach range used by the 377 bank scripts. Registered bankers can serve customers
     * over a counter; walking to that range still uses ordinary collision, and other NPC interactions keep their
     * own reach policies.
     */
    val BANKER_POLICY = InteractionPolicy(InteractionType.DISTANCE, 2)

    /**
     * The mutable set of banking objects.
     */
    private val loadObjects = mutableSetOf<Int>()

    /**
     * The immutable set of banking objects.
     */
    val bankingObjects: Set<Int> = loadObjects

    /**
     * Mutable set of banking npc ids.
     */
    private val loadBankingNpcs = mutableSetOf<Int>()

    /**
     * Immutable set of banker npc ids.
     */
    val bankingNpcs: Set<Int> = loadBankingNpcs

    /**
     * Bankers whose options are handled by their own scripts, so they don't get the generic banker dialogue.
     */
    val scriptedBankers = setOf(2619) // TzHaar-Ket-Zuh.

    /**
     * Loads all banking objects based on definitions from the cache.
     */
    fun loadBankingObjects() {
        for (definition in GameObjectDefinition.ALL) {
            if (bankingDefinition(definition.id()) != null) {
                loadObjects += definition.id()
            }
        }
    }

    /**
     * The definition that makes object [id] a bank: its own, or for an object the client swaps by varbit (such as
     * a booth repaired in a quest), the bank booth it turns into. Clicks on those arrive under the original id.
     */
    fun bankingDefinition(id: Int): GameObjectDefinition? {
        val definition = GameObjectDefinition.ALL.get(id).orElse(null) ?: return null
        val children = definition.varpDef?.childIdList.orEmpty()
            .filter { it != -1 }
            .mapNotNull { GameObjectDefinition.ALL.get(it).orElse(null) }
        return (listOf(definition) + children).firstOrNull { isBankObject(it) }
    }

    /**
     * Whether [definition] is a bank booth or bank chest that can be used.
     */
    private fun isBankObject(definition: GameObjectDefinition): Boolean {
        val name = definition.name
        val actions = definition.actions
        return (name.equals("Bank booth", ignoreCase = true) || isBankChest(definition)) &&
            (actions.contains("Open") || actions.contains("Use") || actions.contains("Use-quickly"))
    }

    /**
     * Whether the definition represents a bank chest, including the Shantay Pass chest.
     */
    fun isBankChest(definition: GameObjectDefinition): Boolean =
        definition.name.equals("Bank chest", ignoreCase = true) || definition.id() == SHANTAY_CHEST

    /**
     * Loads all banking npcs based on definitions from the cache.
     */
    fun loadBankingNpcs() {
        NpcDefinition.ALL
            .filter { npcDefinition -> npcDefinition?.name?.contains("Banker", ignoreCase = true) ?: false }
            .forEach { npcDefinition -> loadBankingNpcs.add(npcDefinition.id()) }
        loadBankingNpcs += 2271 // Emerald benedict.
        loadBankingNpcs += ImportedNpcs.npc(7994) // Yusuf of Corsair Cove.
        loadBankingNpcs += scriptedBankers
    }
}
