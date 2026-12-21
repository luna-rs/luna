package engine.bot.dashboard

import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableMap
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Bank
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.IndexedItem
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.item.ItemContainer.StackPolicy
import io.luna.game.model.item.economy.WorldEconomy
import io.luna.game.model.mob.bot.Bot
import io.luna.game.persistence.PlayerData

/**
 * Everything one bot owned at one moment. Immutable, so any thread may read it.
 *
 * As JSON, where a property that is `null` is left out:
 * ```
 * {"inventory": {"items": [{"slot": 0, "id": 380, "name": "Lobster", "amount": 20, "noted": true, "price": 150,
 *                           "value": 3000}], "value": 3000},
 *  "equipment": {"items": {"WEAPON": {"slot": 3, "id": 1333, "name": "Rune scimitar", "amount": 1, "noted": false,
 *                                     "price": 25000, "value": 25000}}, "value": 25000},
 *  "bank": {"tabs": [2], "value": 900,
 *           "entries": [{"slot": 0, "tab": 1, "kind": "ITEM", "id": 995, "name": "Coins", "amount": 900, "price": 1,
 *                        "value": 900},
 *                       {"slot": 1, "tab": 1, "kind": "PLACEHOLDER", "id": 379, "name": "Lobster", "amount": 0,
 *                        "value": 0},
 *                       {"slot": 2, "tab": 0, "kind": "FILLER", "amount": 0, "value": 0}]},
 *  "wealth": 28900}
 * ```
 *
 * @property wealth The value of the three containers together, coins included.
 * @author cbartram
 */
data class BotItemsSnapshot(val inventory: InventorySnapshot,
                            val equipment: EquipmentSnapshot,
                            val bank: BankSnapshot,
                            val wealth: Long) {
    companion object {

        /**
         * Copies what [bot] owns and prices it by the world's economy, which is not changed. Game thread only.
         */
        fun of(bot: Bot): BotItemsSnapshot {
            val economy = bot.world.economy
            val inventory = InventorySnapshot.of(bot.inventory, economy)
            val equipment = EquipmentSnapshot.of(bot.equipment, economy)
            val bank = BankSnapshot.of(bot.bank, economy)
            return of(inventory, equipment, bank)
        }

        /**
         * Copies what a bot owned when it was saved and prices it by the economy as it is now. Safe to call from any
         * thread.
         */
        internal fun of(data: PlayerData, economy: WorldEconomy): BotItemsSnapshot {
            fun container(capacity: Int, items: List<IndexedItem>?) =
                ItemContainer(capacity, StackPolicy.STANDARD, -1).also { it.load(items ?: emptyList()) }
            return of(InventorySnapshot.of(container(28, data.inventory), economy),
                EquipmentSnapshot.of(container(14, data.equipment), economy), BankSnapshot.of(data, economy))
        }

        private fun of(inventory: InventorySnapshot, equipment: EquipmentSnapshot, bank: BankSnapshot) =
            BotItemsSnapshot(inventory, equipment, bank, inventory.value + equipment.value + bank.value)
    }
}

/**
 * One stack a bot carries or wears.
 *
 * @property slot The container slot that holds it.
 * @property noted Whether it is a bank note. The [id] is then the note's, and the [price] that of the item itself.
 * @property price What the economy says one is worth now.
 * @property value The [price] of the whole stack.
 * @author cbartram
 */
data class ItemSnapshot(val slot: Int,
                        val id: Int,
                        val name: String,
                        val amount: Int,
                        val noted: Boolean,
                        val price: Long,
                        val value: Long) {
    companion object {
        internal fun of(slot: Int, item: Item, economy: WorldEconomy): ItemSnapshot {
            val definition = item.itemDef
            val price = economy.peekPrice(item.id)
            return ItemSnapshot(slot, item.id, definition.name, item.amount, definition.isNoted, price,
                price * item.amount)
        }
    }
}

/**
 * What a bot carries.
 *
 * @property items The filled slots in order.
 * @property value The value of every stack together.
 * @author cbartram
 */
data class InventorySnapshot(val items: List<ItemSnapshot>, val value: Long) {
    companion object {
        internal fun of(inventory: ItemContainer, economy: WorldEconomy): InventorySnapshot {
            val items = ImmutableList.copyOf((0 until inventory.capacity()).mapNotNull { slot ->
                inventory[slot]?.let { ItemSnapshot.of(slot, it, economy) }
            })
            return InventorySnapshot(items, items.sumOf { it.value })
        }
    }
}

/**
 * What a bot wears.
 *
 * @property items The filled slots by name: `HEAD`, `CAPE`, `AMULET`, `WEAPON`, `CHEST`, `SHIELD`, `LEGS`, `HANDS`,
 * `BOOTS`, `RING` and `AMMUNITION`.
 * @property value The value of every stack together.
 * @author cbartram
 */
data class EquipmentSnapshot(val items: Map<String, ItemSnapshot>, val value: Long) {
    companion object {
        private val SLOTS = ImmutableMap.builder<String, Int>()
            .put("HEAD", Equipment.HEAD)
            .put("CAPE", Equipment.CAPE)
            .put("AMULET", Equipment.AMULET)
            .put("WEAPON", Equipment.WEAPON)
            .put("CHEST", Equipment.CHEST)
            .put("SHIELD", Equipment.SHIELD)
            .put("LEGS", Equipment.LEGS)
            .put("HANDS", Equipment.HANDS)
            .put("BOOTS", Equipment.BOOTS)
            .put("RING", Equipment.RING)
            .put("AMMUNITION", Equipment.AMMUNITION)
            .build()

        internal fun of(equipment: ItemContainer, economy: WorldEconomy): EquipmentSnapshot {
            val items = ImmutableMap.builder<String, ItemSnapshot>()
            for ((name, slot) in SLOTS) {
                equipment[slot]?.let { items.put(name, ItemSnapshot.of(slot, it, economy)) }
            }
            return items.build().let { worn -> EquipmentSnapshot(worn, worn.values.sumOf { it.value }) }
        }
    }
}

/**
 * A bot's bank as its owner sees it, with tabs, placeholders and fillers.
 *
 * @property tabs How many entries each tab holds, starting with tab 1. The tabs follow each other from the first slot
 * on, and the entries after the last one are in no tab. Empty for a bank without tabs.
 * @property entries The filled slots in order. A placeholder or a filler fills its slot.
 * @property value The value of every stack together.
 * @author cbartram
 */
data class BankSnapshot(val tabs: List<Int>, val entries: List<BankEntrySnapshot>, val value: Long) {
    companion object {
        internal fun of(bank: Bank, economy: WorldEconomy): BankSnapshot {
            val tabs = ImmutableList.copyOf((1..bank.tabCount()).map { bank.tabSize(it) })
            val entries = ImmutableList.copyOf((0 until bank.capacity()).mapNotNull { entry(bank, it, economy) })
            return BankSnapshot(tabs, entries, entries.sumOf { it.value })
        }

        /**
         * Copies the bank of a save, whose entries have no gaps between them.
         */
        internal fun of(data: PlayerData, economy: WorldEconomy): BankSnapshot {
            val tabs = ImmutableList.copyOf((data.bankTabs ?: IntArray(0)).filter { it > 0 })
            val ends = tabs.runningReduce(Int::plus)
            fun tabOf(slot: Int) = ends.indexOfFirst { slot < it } + 1
            val items = (data.bank ?: emptyList()).map { item(it.index, tabOf(it.index), it.toItem(), economy) }
            val taken = items.mapTo(HashSet()) { it.slot }
            val kept = (data.bankPlaceholders ?: emptyArray()).filter { it[0] !in taken }.map { (slot, id) ->
                if (id == Bank.FILLER) BankEntrySnapshot(slot, tabOf(slot), BankEntryKind.FILLER)
                else placeholder(slot, tabOf(slot), id)
            }
            return BankSnapshot(tabs, ImmutableList.copyOf((items + kept).sortedBy { it.slot }), items.sumOf { it.value })
        }

        private fun item(slot: Int, tab: Int, item: Item, economy: WorldEconomy) =
            ItemSnapshot.of(slot, item, economy).let {
                BankEntrySnapshot(slot, tab, BankEntryKind.ITEM, it.id, it.name, it.amount, it.price, it.value)
            }

        private fun placeholder(slot: Int, tab: Int, id: Int) =
            BankEntrySnapshot(slot, tab, BankEntryKind.PLACEHOLDER, id, ItemDefinition.ALL.retrieve(id).name)

        private fun entry(bank: Bank, slot: Int, economy: WorldEconomy): BankEntrySnapshot? {
            val tab = bank.tabOf(slot)
            val item = bank[slot]
            return when {
                item != null -> item(slot, tab, item, economy)
                bank.isFiller(slot) -> BankEntrySnapshot(slot, tab, BankEntryKind.FILLER)
                bank.isPlaceholder(slot) -> placeholder(slot, tab, bank.placeholderId(slot))
                else -> null
            }
        }
    }
}

/**
 * One filled slot of a [BankSnapshot].
 *
 * @property tab The tab it is in, from 1, or 0 for none.
 * @property id The item, or the item a placeholder keeps the slot for. `null` for a filler.
 * @property name The name of [id].
 * @property amount How many there are, 0 for a placeholder or a filler.
 * @property price What the economy says one is worth now. `null` for a placeholder or a filler.
 * @property value The [price] of the whole stack, 0 for a placeholder or a filler.
 * @author cbartram
 */
data class BankEntrySnapshot(val slot: Int,
                             val tab: Int,
                             val kind: BankEntryKind,
                             val id: Int? = null,
                             val name: String? = null,
                             val amount: Int = 0,
                             val price: Long? = null,
                             val value: Long = 0)

/**
 * What fills a bank slot.
 *
 * @author cbartram
 */
enum class BankEntryKind {

    /**
     * A stack of items.
     */
    ITEM,

    /**
     * The kept slot of an item that was withdrawn. It is not an item and is worth nothing.
     */
    PLACEHOLDER,

    /**
     * A slot that is taken on purpose and stands for no item.
     */
    FILLER
}
