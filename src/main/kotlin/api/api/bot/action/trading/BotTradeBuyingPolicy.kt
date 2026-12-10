package api.bot.action.trading

import game.content.dwarfMulticannon.DwarfMulticannon.CANNONBALL

import api.bot.action.BotPotionTrip
import api.attr.Attr
import api.predef.ext.canUseWantedItem
import api.predef.ext.totalItemAmount
import engine.bot.gear.BotEquipmentPreferences
import engine.bot.gear.BotGearItem
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import engine.bot.gear.BotItemTracker.Companion.itemOwnershipRevision
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.skill.mining.Pickaxe
import game.skill.woodcutting.cutTree.Axe
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.WantedItemDefinition
import io.luna.game.model.def.WantedItemDefinition.WantedItemTag
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.bot.Bot
import java.util.Locale
import game.player.item.consume.food.Food
import game.player.item.consume.potion.PotionFamily

/**
 * Quotes opportunistic player purchases separately from proactive shopping and personal sale reserves.
 *
 * Supply purchases use configured ownership targets, raised only by explicit active activity requirements.
 * Supply checks use indexed wanted-item and ownership lookups. Equipment goals are rebuilt at most once every
 * five seconds after an equipment offer; owned-slot indexes are invalidated by native container revisions.
 *
 * @author lare96
 */
object BotTradeBuyingPolicy {

    /**
     * One personal slot need and the interchangeable equipment that may satisfy it.
     *
     * @author lare96
     */
    private data class Goal(val id: Int, val slot: Int, val family: String?, val alternatives: Set<Int>,
                            val cosmetic: Boolean)

    /**
     * Lazy equipment-only state. Supply advertisements do not allocate or refresh this cache.
     *
     * @author lare96
     */
    private class EquipmentCache {
        var expires = Long.MIN_VALUE
        var style: BotGearPurpose? = null
        var goals = emptyList<Goal>()
        var revision = Long.MIN_VALUE
        var ownedStyle: BotGearPurpose? = null
        var ownedExpires = Long.MIN_VALUE
        var owned = emptyMap<Int, List<BotGearItem>>()
    }

    private val equipment = Attr.obj { EquipmentCache() }
    private val metalNames = listOf("bronze", "iron", "steel", "black", "white", "mithril", "adamant", "rune", "dragon")
    private val equipmentFamilies = HashMap<Int, String?>()
    private val familyMembers by lazy(LazyThreadSafetyMode.NONE) {
        BotGearSelector.ALL_GEAR_IDS.value.values.asSequence().filter { it.index != Equipment.AMMUNITION }
            .mapNotNull { gear -> family(gear.id)?.let { (gear.index to it) to gear.id } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    }

    /**
     * Resolves a currently eligible offered commodity and its total buying ceiling, not an additional quantity.
     * The trade owner separately caps the deficit by its actual carried cash and receiving capacity.
     */
    fun demand(bot: Bot, id: Int): WantedItemDefinition? {
        val definition = ItemDefinition.ALL.get(id).orElse(null) ?: return null
        val base = definition.unnotedId.orElse(id)
        if (base == 995 || !definition.isTradeable || satisfiedEquipment(bot, base)) return null
        val active = BotTradeIntentions.supplyDemand(bot, base)
        if (base == CANNONBALL && active == null) return null
        if (BotTradeIntentions.hasLiteralSupplyDemand(bot, base))
            return active?.takeIf { bot.totalItemAmount(base) < it.target }
        if (base in Food.ID_TO_FOOD) return BotFoodDemand.demand(bot, base)
        BotGearDemand.refreshEquipment(bot, base)
        val generated = BotGearDemand.forItem(bot, base)
        if (generated != null) {
            if (!BotGearDemand.usableNow(bot, base) || BotGearDemand.deficit(bot, base) < 1) return null
            val tags = bot.preferences.getWantedItem(base)?.tags ?: com.google.common.collect.ImmutableSet.of()
            return WantedItemDefinition(base, 1, 1, -1, -1,
                io.luna.game.model.def.WantedItemDefinition.WantedItemPriority.HIGH, tags)
        }
        val potion = PotionFamily.forId(base)
        if (potion != null && BotTradeIntentions.hasExactSupplyDemand(bot, base))
            return active?.takeIf { bot.totalItemAmount(base) < it.target }
        if (potion != null && BotPotionDemand.reserveDoses(bot, potion) > 0 &&
            !BotTradeIntentions.hasExactSupplyDemand(bot, base)) {
            return BotPotionDemand.demand(bot, base)
        }
        if (potion != null && (BotPotionDemand.isEnergy(potion) || BotPotionTrip.manages(bot, potion))) return null
        if (BotReusableItems.isReusable(base) && active == null &&
            BotTradeIntentions.explicitWantedTarget(bot, base) < 1) return null
        val wanted = bot.preferences.getWantedItem(base)?.takeIf { it.target > 0 && eligible(bot, it) }
            ?: active ?: return null
        if (!bot.canUseWantedItem(base)) return null
        val gear = BotGearSelector.ALL_GEAR_IDS.value[base]
        if (gear != null && gear.index != Equipment.AMMUNITION && WantedItemTag.TOOL !in wanted.tags) {
            if (!gear.def.value.meetsAllRequirements(bot)) return null
            val goal = goals(bot).firstOrNull { base in it.alternatives } ?: return null
            if (fulfilled(bot, goal, gear)) return null
            return copy(wanted, 1)
        }
        val target = if (BotReusableItems.isReusable(base)) BotUtilityPurchases.target(bot, base)
            else maxOf(wanted.target, active?.target ?: 0)
        if (bot.totalItemAmount(base) >= target) return null
        if (target == wanted.target) return wanted
        return copy(wanted, target)
    }

    /**
     * Returns only currently acceptable replacements for the same personal equipment need.
     * A purchased equivalent immediately satisfies the entire group, even within the same game tick.
     */
    fun alternatives(bot: Bot, id: Int): Set<Int> {
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        if (BotTradeIntentions.hasLiteralSupplyDemand(bot, base)) return emptySet()
        if (BotFoodDemand.handles(bot, base)) return BotFoodDemand.alternatives(bot)
        if (!BotTradeIntentions.hasLiteralSupplyDemand(bot, base)) BotGearDemand.forItem(bot, base)?.let { need ->
            return need.alternatives.filterTo(linkedSetOf()) { BotGearDemand.usableNow(bot, it) &&
                BotGearDemand.deficit(bot, it) > 0 }
        }
        if (!groupedEquipment(bot, base)) return emptySet()
        val goal = goals(bot).firstOrNull { base in it.alternatives } ?: return emptySet()
        return goal.alternatives.filterTo(linkedSetOf()) { alternative ->
            val wanted = bot.preferences.getWantedItem(alternative)
            val gear = BotGearSelector.ALL_GEAR_IDS.value[alternative]
            wanted != null && wanted.target > 0 && gear != null && eligible(bot, wanted) &&
                gear.def.value.meetsAllRequirements(bot) && !fulfilled(bot, goal, gear)
        }
    }

    /**
     * Describes a real set of accepted equipment alternatives; other purchases retain their exact item wording.
     */
    fun buyingAdvertisement(bot: Bot, id: Int): String? {
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        if (BotTradeIntentions.hasLiteralSupplyDemand(bot, base)) return null
        if (BotFoodDemand.handles(bot, base)) return "Buying food!"
        if (!groupedEquipment(bot, base)) return null
        val goal = goals(bot).firstOrNull { base in it.alternatives } ?: return null
        val family = goal.family ?: return null
        if (alternatives(bot, base).size < 2) return null
        val category = if (goal.slot == Equipment.WEAPON) "weapons" else "armour upgrades"
        return "Buying $family $category!"
    }

    /**
     * Shares one equipment quantity across alternative ids in an offered basket. Supplies and tools have no group.
     */
    fun groupKey(bot: Bot, id: Int): Int? {
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        if (BotTradeIntentions.hasLiteralSupplyDemand(bot, base)) return null
        if (BotFoodDemand.handles(bot, base)) return Int.MIN_VALUE + 7
        if (!BotTradeIntentions.hasLiteralSupplyDemand(bot, base)) BotGearDemand.forItem(bot, base)?.let {
            return it.key.hashCode()
        }
        val potion = PotionFamily.forId(base)
        if (potion != null && BotPotionDemand.reserveDoses(bot, potion) > 0 &&
            !BotTradeIntentions.hasExactSupplyDemand(bot, base)) return -BotPotionDemand.reserveKey(potion).fourDose - 1
        if (!groupedEquipment(bot, base)) return null
        return goals(bot).firstOrNull { base in it.alternatives }?.slot
    }

    /**
     * Keeps ordinary proactive ads satisfied by the same owned tier that satisfies reactive alternatives.
     * This uses only the ownership index, so resolving equipment goals cannot recursively rebuild itself.
     */
    fun satisfiedEquipment(bot: Bot, id: Int): Boolean {
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        if (BotTradeIntentions.hasLiteralSupplyDemand(bot, base)) return false
        val candidate = BotGearSelector.ALL_GEAR_IDS.value[base] ?: return false
        if (!groupedEquipment(bot, base) || !candidate.def.value.meetsAllRequirements(bot) ||
            definitionIsStackable(base)) return false
        if (bot.totalItemAmount(base) > 0) return true
        if (BotEquipmentPreferences.isCosmetic(base)) return false
        val style = BotEquipmentPreferences.planningPurpose(bot)
        if (!BotEquipmentPreferences.supports(candidate, setOf(style))) return false
        val score = BotEquipmentPreferences.score(bot, candidate, style)
        fun satisfies(gear: BotGearItem) = gear.index == candidate.index &&
            !definitionIsStackable(gear.id) && !BotEquipmentPreferences.isCosmetic(gear.id) &&
            BotEquipmentPreferences.supports(gear, setOf(style)) && gear.def.value.meetsAllRequirements(bot) &&
            BotEquipmentPreferences.score(bot, gear, style) >= score
        return ownedSlots(bot)[candidate.index].orEmpty().any(::satisfies)
    }

    /**
     * Blocks duplicate optional equipment at the transaction boundary, including alternate forms.
     */
    fun allowsEquipmentPurchase(bot: Bot, id: Int, quantity: Int): Boolean {
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        if (!groupedEquipment(bot, base) || definitionIsStackable(base) ||
            BotTradeIntentions.hasLiteralSupplyDemand(bot, base)) return true
        return quantity == 1 && !satisfiedEquipment(bot, base)
    }

    private fun definitionIsStackable(id: Int): Boolean =
        ItemDefinition.ALL.get(id).map { it.isStackable }.orElse(false)

    /**
     * Identifies cosmetic purchases and upgrades the bot can defer while it has working equipment.
     */
    internal fun hasWorkingEquipmentAlternative(bot: Bot, id: Int): Boolean {
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        val definition = ItemDefinition.ALL.get(base).orElse(null) ?: return false
        if (definition.isStackable) return false
        if (Axe.entries.any { it.id == base }) {
            return Axe.entries.any { bot.itemTracker.count(it.id) > 0 && BotGearDemand.usableNow(bot, it.id) }
        }
        if (base in Pickaxe.ID_TO_PICKAXE) {
            return Pickaxe.ID_TO_PICKAXE.keys.any { bot.itemTracker.count(it) > 0 && BotGearDemand.usableNow(bot, it) }
        }
        if (!groupedEquipment(bot, base)) return false
        if (BotEquipmentPreferences.isCosmetic(base)) return true
        val candidate = BotGearSelector.ALL_GEAR_IDS.value[base] ?: return false
        val style = BotEquipmentPreferences.planningPurpose(bot)
        if (candidate.index == Equipment.WEAPON && style != BotGearPurpose.MELEE) return false
        return BotEquipmentPreferences.supports(candidate, setOf(style)) &&
            ownedSlots(bot)[candidate.index].orEmpty().any {
                bot.itemTracker.count(it.id) > 0 && !ItemDefinition.ALL.retrieve(it.id).isStackable
            }
    }

    /**
     * Clears equipment decisions when a caller deliberately changes the bot's shopping policy.
     * Container changes independently invalidate the owned-slot index through [itemOwnershipRevision].
     */
    fun invalidate(bot: Bot) {
        bot.attributes()[equipment.attr] = EquipmentCache()
    }

    private fun eligible(bot: Bot, wanted: WantedItemDefinition): Boolean {
        val level = if (wanted.skill == -1) bot.combatLevel else bot.skill(wanted.skill).staticLevel
        if (wanted.maxLevel != -1 && level > wanted.maxLevel) return false
        val skilling = WantedItemTag.SKILLING_CONSUMABLE in wanted.tags || WantedItemTag.TOOL in wanted.tags
        val combat = WantedItemTag.COMBAT_CONSUMABLE in wanted.tags || WantedItemTag.WEAPON in wanted.tags ||
                WantedItemTag.COMBAT_EQUIPMENT in wanted.tags
        if (bot.preferences.isSkiller && combat && !skilling) return false
        return true
    }

    private fun goals(bot: Bot): List<Goal> {
        val cache = bot.attributes()[equipment.attr]
        val style = BotEquipmentPreferences.planningPurpose(bot)
        val now = System.nanoTime()
        if (cache.expires > now && cache.style == style) return cache.goals
        cache.style = style
        cache.expires = now + 5_000_000_000L
        cache.goals = BotTradeIntentions.purchases(bot).mapNotNull { wanted ->
            val gear = BotGearSelector.ALL_GEAR_IDS.value[wanted.id] ?: return@mapNotNull null
            if (gear.index == Equipment.AMMUNITION || !gear.def.value.meetsAllRequirements(bot)) return@mapNotNull null
            val cosmetic = BotEquipmentPreferences.isCosmetic(gear.id)
            val family = if (cosmetic) null else family(gear.id)
            val choices = if (family == null || BotTradeIntentions.hasLiteralSupplyDemand(bot, gear.id)) setOf(gear.id) else
                familyMembers[gear.index to family].orEmpty().filterTo(linkedSetOf()) { alternative ->
                    val candidate = BotGearSelector.ALL_GEAR_IDS.value[alternative] ?: return@filterTo false
                    candidate.def.value.highestRequirement == gear.def.value.highestRequirement &&
                        BotEquipmentPreferences.supports(candidate, setOf(style)) &&
                        ItemDefinition.ALL.get(alternative).map { it.isTradeable }.orElse(false) &&
                        candidate.def.value.meetsAllRequirements(bot)
                }
            Goal(gear.id, gear.index, family, choices + gear.id, cosmetic)
        }
        return cache.goals
    }

    private fun fulfilled(bot: Bot, goal: Goal, candidate: BotGearItem): Boolean {
        if (bot.totalItemAmount(candidate.id) > 0) return true
        if (goal.cosmetic) return false
        val style = BotEquipmentPreferences.planningPurpose(bot)
        return ownedSlots(bot)[goal.slot].orEmpty().any { owned ->
            BotEquipmentPreferences.score(bot, owned, style) >= BotEquipmentPreferences.score(bot, candidate, style)
        }
    }

    private fun ownedSlots(bot: Bot): Map<Int, List<BotGearItem>> {
        val cache = bot.attributes()[equipment.attr]
        val style = BotEquipmentPreferences.planningPurpose(bot)
        val revision = bot.itemOwnershipRevision
        val now = System.nanoTime()
        if (cache.revision == revision && cache.ownedStyle == style && cache.ownedExpires > now) return cache.owned
        cache.revision = revision
        cache.ownedStyle = style
        cache.ownedExpires = now + 5_000_000_000L
        cache.owned = bot.itemTracker.elementSet().asSequence().mapNotNull { id ->
            val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
            BotGearSelector.ALL_GEAR_IDS.value[base]
        }.distinctBy { it.id }.filter { gear ->
            gear.index != Equipment.AMMUNITION && BotEquipmentPreferences.supports(gear, setOf(style)) &&
                gear.def.value.meetsAllRequirements(bot)
        }.groupBy { it.index }
        return cache.owned
    }

    private fun family(id: Int): String? {
        if (equipmentFamilies.containsKey(id)) return equipmentFamilies[id]
        val name = ItemDefinition.ALL.get(id).map { it.name.lowercase(Locale.ROOT) }.orElse("")
        return metalNames.firstOrNull { name.startsWith("$it ") }.also { equipmentFamilies[id] = it }
    }

    internal fun isGroupedEquipment(bot: Bot, id: Int): Boolean = groupedEquipment(bot, id)

    private fun groupedEquipment(bot: Bot, id: Int): Boolean =
        BotGearSelector.ALL_GEAR_IDS.value[id]?.index?.let { it != Equipment.AMMUNITION } == true &&
            bot.preferences.getWantedItem(id)?.tags?.contains(WantedItemTag.TOOL) != true &&
            WantedItemDefinition.DEFAULT.get(id).map { WantedItemTag.TOOL !in it.tags }.orElse(true)

    private fun copy(wanted: WantedItemDefinition, target: Int): WantedItemDefinition =
        WantedItemDefinition(wanted.id, wanted.min, target, wanted.skill, wanted.maxLevel, wanted.priority, wanted.tags)
}
