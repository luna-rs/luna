package engine.bot.gear

import api.predef.*
import api.bot.action.trading.BotTradeIntentions
import api.predef.ext.canUseWantedItem
import api.predef.ext.totalItemAmount
import com.google.common.collect.ArrayListMultimap
import com.google.common.collect.HashMultimap
import engine.bot.gear.BotGearSelector.ALL_GEAR
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment.*
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.Weapon
import java.util.*

/**
 * Resolves bot equipment layouts from known gear definitions and the items currently owned by a bot.
 *
 * This object is the decision layer of the bot gear system. It does not withdraw, move, or equip items directly.
 * Instead, it builds a desired equipment layout from:
 * - The bot's tracked owned items.
 * - Equipment requirements.
 * - Full gear sets.
 * - Slot-specific gear groups.
 * - Requested gear purposes.
 * - Simple per-slot usefulness scoring.
 *
 * Selection methods return a [BotGearSelectorFill] so scripts can further refine the selected layout before building a
 * [BotGearLocator]. The locator is responsible for physically locating and equipping the selected items.
 *
 * @author lare96
 */
object BotGearSelector {

    /**
     * All known bot gear candidates, indexed by equipment slot.
     *
     * This registry is built once and reused by gear selection. It combines full gear set items and slot-specific gear
     * groups into one lookup table where each equipment slot maps to the known candidate items for that slot.
     *
     * Full set items are included so set pieces can participate in generic purpose-based selection. Slot-specific groups
     * are then added for amulets, boots, capes, gloves, headgear, rings, shields, and weapons. Repeated item IDs retain
     * the union of their purposes and the highest declared priority, including the generic melee and PK fallback.
     */
    val ALL_GEAR = lazyVal {
        val map = ArrayListMultimap.create<Int, BotGearItem>()
        EquipmentDefinition.ALL.forEach {
            map.put(it.index, BotGearItem(it.index, it.id(), setOf(BotGearPurpose.MELEE, BotGearPurpose.PKING), 0))
        }
        for (set in BotGearSet.entries) {
            set.equipment.forEach {
                val index = equipDef(it).index
                map.put(index, BotGearItem(index, it, set.purposes, set.priority()))
            }
        }
        // Worn Karil armour retains its native combat bonuses until it breaks. Keep each wearable stage
        // eligible for existing slot selection without treating the broken forms as alternative outfits.
        for (id in (4928..4931) + (4940..4943) + (4946..4949)) {
            val definition = EquipmentDefinition.ALL.get(id).orElse(null) ?: continue
            map.put(definition.index, BotGearItem(definition.index, id, BotGearSet.KARILS.purposes,
                BotGearSet.KARILS.priority()))
        }
        AmuletBotGear.entries.forEach { map.putAll(AMULET, it.items()) }
        BootsBotGear.entries.forEach { map.putAll(BOOTS, it.items()) }
        CapeBotGear.entries.forEach { map.putAll(CAPE, it.items()) }
        GlovesBotGear.entries.forEach { map.putAll(HANDS, it.items()) }
        HeadBotGear.entries.forEach { map.putAll(HEAD, it.items()) }
        RingBotGear.entries.forEach { map.putAll(RING, it.items()) }
        ShieldBotGear.entries.forEach { map.putAll(SHIELD, it.items()) }
        WeaponBotGear.entries.forEach { map.putAll(WEAPON, it.items()) }
        // Repeated IDs describe additional purposes, rather than replacing the item's earlier metadata.
        val combined = HashMultimap.create<Int, BotGearItem>()
        map.asMap().forEach { (index, items) ->
            items.groupBy { it.id }.forEach { (id, definitions) ->
                combined.put(index, BotGearItem(index, id, definitions.flatMap { it.purposes }.toSet(),
                    definitions.maxOf { it.priority }))
            }
        }
        combined
    }

    /**
     * All known bot gear candidates, indexed by item id.
     *
     * This is a convenience lookup for systems that already know the item id and need the matching [BotGearItem] metadata
     * without scanning [ALL_GEAR]. It is derived from [ALL_GEAR], so it contains the same candidate items in a flattened
     * item-id lookup table.
     */
    val ALL_GEAR_IDS = lazyVal {
        val map = HashMap<Int, BotGearItem>()
        ALL_GEAR.value.values().forEach { map[it.id] = it }
        map
    }

    /**
     * A mutable builder for refining a resolved equipment layout.
     *
     * Selection methods return this builder instead of a locator directly so scripts can start with a generic selection,
     * specific gear set, or exact requested layout, then apply extra fallback or replacement rules before equipping.
     *
     * Purpose-based filling only affects empty slots. This preserves gear that was already selected by a set, exact item
     * request, or previous fill call.
     *
     * @param bot The bot whose ownership and equipment requirements are being checked.
     * @param equipment The desired equipment layout, indexed by equipment slot.
     */
    class BotGearSelectorFill @JvmOverloads constructor(
        val bot: Bot,
        val equipment: Array<Int?>,
        private val purposes: Set<BotGearPurpose> = emptySet()
    ) {

        /**
         * Attempts to fill every empty equipment slot with gear matching the supplied purposes.
         *
         * Each slot is passed to [fill]. Existing slot values are preserved, so this method is safe to call after
         * selecting a gear set, exact requested layout, or generic purpose-based layout.
         *
         * @param purposes The purposes each fallback gear item must satisfy.
         * @param excluding A predicate used to reject specific gear candidates.
         *
         * @return This builder.
         */
        fun fillAll(
            purposes: Set<BotGearPurpose>,
            excluding: (BotGearItem) -> Boolean = { false }
        ): BotGearSelectorFill {
            equipment.indices.forEach { fill(it, purposes, excluding) }
            return this
        }

        /**
         * Attempts to fill one empty equipment slot with the best gear matching the supplied purposes.
         *
         * This method does nothing if the slot already has a selected item. Otherwise, candidates are pulled from
         * [ALL_GEAR] for the requested slot. A candidate is accepted only when:
         *
         * - The bot owns the item.
         * - The bot meets the item's equipment requirements.
         * - The item's real equipment slot matches [index].
         * - The candidate satisfies all requested [purposes].
         * - The candidate is not rejected by [excluding].
         *
         * All accepted candidates are scored, sorted from highest to lowest score, and the highest-scoring item is placed
         * into [equipment] at [index].
         *
         * @param index The equipment slot to fill.
         * @param purposes The purposes the selected fallback item must satisfy.
         * @param excluding A predicate used to reject specific gear candidates.
         * @return This builder.
         */
        fun fill(
            index: Int,
            purposes: Set<BotGearPurpose>,
            excluding: (BotGearItem) -> Boolean = { false }
        ): BotGearSelectorFill {
            if (equipment[index] == null) {
                val selected = ArrayList<BotGearItem>()
                val indexGear = ALL_GEAR.value[index]

                for (item in indexGear) {
                    if (valid(bot, index, item.id) && BotEquipmentPreferences.supports(item, purposes) && !excluding(item)) {
                        selected += item
                    }
                }

                equipment[index] = BotEquipmentPreferences.select(bot, selected, purposes)?.id
            }
            return this
        }

        /**
         * Fills one equipment slot with a specific item if the slot is currently empty.
         *
         * The item is accepted only if the bot owns it, meets its equipment requirements, and the item belongs to the
         * requested equipment slot.
         *
         * @param index The equipment slot to fill.
         * @param id The item id to place in the slot.
         * @return This builder.
         */
        fun fill(index: Int, id: Int): BotGearSelectorFill {
            if (equipment[index] == null && valid(bot, index, id)) {
                equipment[index] = id
            }
            return this
        }

        /**
         * Replaces one equipment slot with a specific item.
         *
         * Unlike [fill], this method can overwrite an existing selected item. The replacement is accepted only if the
         * bot owns it, meets its equipment requirements, and the item belongs to the requested equipment slot.
         *
         * @param index The equipment slot to replace.
         * @param id The item id to place in the slot.
         * @return This builder.
         */
        fun replace(index: Int, id: Int): BotGearSelectorFill {
            if (valid(bot, index, id)) {
                equipment[index] = id
            }
            return this
        }

        /**
         * Fills an empty ammunition slot with valid ammo if possible, and if a ranged weapon is equipped.
         */
        private fun fillAmmo() {
            val weapon = equipment[WEAPON]
            if (equipment[AMMUNITION] == null && weapon != null && weapon !in AmmoDefinition.NO_AMMO_WEAPONS &&
                WeaponDefinition.ALL.get(weapon)
                    .filter { it.type == Weapon.SHORTBOW || it.type == Weapon.LONGBOW || it.type == Weapon.CROSSBOW }.isPresent
            ) {
                class AmmoSelection(val id: Int, val strength: Int)

                val selected = ArrayList<AmmoSelection>()
                for (ammoType in AmmoDefinition.ALL.values) {
                    if (ammoType.weapons.contains(weapon)) {
                        for (id in ammoType.ammo) {
                            if (valid(bot, AMMUNITION, id)) {
                                selected += AmmoSelection(id, ammoType.strength)
                            }
                        }
                    }
                }
                selected.sortByDescending { it.strength }
                equipment[AMMUNITION] = selected.firstOrNull()?.id
                if (equipment[AMMUNITION] == null) {
                    val wanted = AmmoDefinition.ALL.values.filter { weapon in it.weapons }
                        .sortedByDescending { it.strength }.flatMap { it.ammo }
                        .firstOrNull { bot.canUseWantedItem(it) }
                    if (wanted != null) {
                        BotTradeIntentions.recordSupplies(bot, listOf(Item(wanted)), stockTarget = 100)
                    }
                    // An unfunded ranged loadout must use a real owned melee weapon until ammo is acquired normally.
                    equipment[WEAPON] = null
                    fill(WEAPON, setOf(BotGearPurpose.MELEE))
                }
            }
        }

        /**
         * Removes the selected shield if the weapon is two-handed.
         */
        private fun check2hWeapon() {
            val weapon = equipment[WEAPON]
            if (weapon != null && equipDef(weapon).isTwoHanded) {
                equipment[SHIELD] = null
            }
        }

        /**
         * Builds a locator for the current desired equipment layout.
         *
         * @return A locator that can locate and equip the selected gear.
         */
        fun buildLocator(): BotGearLocator {
            fillAmmo()
            check2hWeapon()
            return BotGearLocator(bot, equipment, purposes)
        }
    }

    /**
     * Finds the best owned equipment matching the supplied purposes.
     *
     * This first gives intelligent bots a chance to prefer coordinated gear sets. A set is considered usable when it
     * satisfies every requested purpose and the bot owns enough valid pieces to wear at least half of the set. The best
     * usable set is selected by priority, with a bonus when the full set is available, and every valid piece from that set
     * is placed into the equipment layout.
     *
     * The purpose-based selector then checks every slot against valid owned gear. Personal family tastes can influence
     * the result within a performance gap determined by sociability and intelligence, so a coordinated set cannot bypass
     * progression or real equipment requirements.
     *
     * Show-off layouts then give the head slot to the bot's first owned [HeadBotGear] rare, unless it holds a piece of
     * a complete set that is still worn in full.
     *
     * The returned builder can still be refined before equipping. For example, a script can replace a weapon, fill missing
     * slots with a secondary purpose, or request a specific utility item before calling [BotGearSelectorFill.buildLocator].
     *
     * @param bot The bot selecting gear.
     * @param purposes The purposes each selected gear item must satisfy.
     * @param excluding A predicate used to reject specific gear candidates.
     * @return A mutable fill builder containing the selected equipment layout.
     * @throws IllegalArgumentException If [purposes] is empty.
     */
    fun find(
        bot: Bot,
        purposes: Set<BotGearPurpose>,
        scoreOverride: ((BotGearItem) -> Int)? = null,
        excluding: (BotGearItem) -> Boolean = { false }
    ): BotGearSelectorFill {
        require(purposes.isNotEmpty()) { "Must have at least one purpose." }

        // More intelligent bots tend to use gear sets.
        val equipment = arrayOfNulls<Int>(14)
        var completeSet = emptySet<Int>()
        if (bot.personality.isIntelligent || rand(bot.personality.intelligence)) {
            // Determine which gear sets we can use. Must have at least size / 2 pieces of the set.
            val gearSelection = EnumMap<BotGearSet, Int>(BotGearSet::class.java)
            for (set in BotGearSet.entries) {
                if (!set.purposes.containsAll(purposes)) {
                    continue
                }
                var count = 0
                for (id in set.equipment) {
                    val item = ALL_GEAR_IDS.value[id]!!
                    if (!excluding(item) && valid(bot, item.index, item.id)) {
                        count++
                    }
                }
                val size = set.equipment.size
                if (count >= size / 2) {
                    gearSelection[set] = count
                }
            }

            // If we found equipable gearsets, find the best one and set all possible pieces.
            if (gearSelection.isNotEmpty()) {
                // Best one = highest priority + amount of pieces of the set we have.
                val selected = gearSelection.entries.maxBy {
                    var score = it.key.priority() + it.value // Default score based on priority and owned pieces.
                    if (it.value == it.key.equipment.size) {
                        // We have the entire set, give a bonus to the score.
                        score += it.value * 2
                    }
                    if (it.key.equipment.any { id -> BotEquipmentPreferences.prefers(bot, id) }) score += 4
                    score
                }

                // Set all possible pieces.
                for (id in selected.key.equipment) {
                    val item = ALL_GEAR_IDS.value[id]!!
                    if (excluding(item) || !valid(bot, item.index, item.id)) {
                        continue
                    }
                    equipment[item.index] = item.id
                }
                if (selected.key.equipment.size == selected.value) {
                    completeSet = selected.key.equipment
                }

            }
        }

        // Default selection mode, determine all valid equipable items.
        val selection = ArrayListMultimap.create<Int, BotGearItem>()
        for (entry in ALL_GEAR.value.entries()) {
            val item = entry.value
            if (!valid(bot, entry.key, item.id) || !BotEquipmentPreferences.supports(item, purposes) || excluding(item)) {
                continue
            }
            selection.put(entry.key, item)
        }

        // Set the best item for each missing slot.
        for (index in equipment.indices) {
            val items = selection[index]
            // A coordinated outfit cannot bypass the same progression checks used for individual favourites.
            equipment[index] = BotEquipmentPreferences.select(bot, items, purposes, equipment[index], scoreOverride)?.id
        }
        val keepSetHead = equipment[HEAD] in completeSet && completeSet.all { it in equipment }
        if (BotGearPurpose.SHOW_OFF in purposes && !keepSetHead) {
            val owned = selection[HEAD].map { it.id }
            val hats = HeadBotGear.entries.flatMap { it.ids }.filter { it in owned }
            val favourite = hats.firstOrNull { BotEquipmentPreferences.prefers(bot, it) }
            if (favourite != null) equipment[HEAD] = favourite
            else if (equipment[HEAD]?.let { BotEquipmentPreferences.prefers(bot, it) } != true) {
                hats.firstOrNull()?.let { equipment[HEAD] = it }
            }
        }
        return BotGearSelectorFill(bot, equipment, purposes)
    }

    /**
     * Finds the owned and equippable pieces of a specific gear set.
     *
     * Missing items, unowned items, and items the bot does not meet the requirements for are skipped. The returned
     * builder can then be used to fill missing slots with purpose-based fallback gear.
     *
     * @param bot The bot selecting gear.
     * @param set The gear set to select from.
     *
     * @return A mutable fill builder containing the valid owned pieces of [set].
     */
    fun find(bot: Bot, set: BotGearSet): BotGearSelectorFill {
        val equipment = arrayOfNulls<Int>(14)

        for (item in set.equipment) {
            val def = equipDef(item)
            if (valid(bot, def.index, item)) {
                equipment[def.index] = item
            }
        }

        return BotGearSelectorFill(bot, equipment, set.purposes)
    }

    /**
     * Finds the valid owned items from a requested equipment layout.
     *
     * This is used when a script wants to request exact item ids for one or more slots. Each non-null requested item is
     * accepted only if the bot owns it, meets its requirements, and the item belongs to the requested slot.
     *
     * @param bot The bot selecting gear.
     * @param requested The requested item ids, indexed by equipment slot.
     *
     * @return A mutable fill builder containing the valid owned items from [requested].
     */
    fun find(bot: Bot, requested: Array<Int?>): BotGearSelectorFill {
        val equipment = arrayOfNulls<Int>(14)

        requested.forEachIndexed { index, value ->
            if (value != null && valid(bot, index, value)) {
                equipment[index] = value
            }
        }

        return BotGearSelectorFill(bot, equipment)
    }

    /**
     * Returns usable outfit upgrades and missing pieces of the bot's favourite cosmetic families.
     */
    fun computeWantedEquipment(bot: Bot): Set<Int> = BotEquipmentPreferences.purchaseCandidates(bot).toSet()

    /**
     * Returns whether the bot can select an item for the requested equipment slot.
     *
     * An item is valid only when:
     *
     * - The bot owns the item or its note, which the locator converts through normal banking.
     * - The bot meets all equipment requirements.
     * - The item's real equipment slot matches the requested [index].
     *
     * @param bot The bot being checked.
     * @param index The requested equipment slot.
     * @param id The item id to check.
     *
     * @return `true` if the item can be selected for [index], otherwise `false`.
     */
    private fun valid(bot: Bot, index: Int, id: Int): Boolean {
        val def = equipDef(id)
        return bot.totalItemAmount(id) > 0 && def.meetsAllRequirements(bot) && index == def.index
    }
}
