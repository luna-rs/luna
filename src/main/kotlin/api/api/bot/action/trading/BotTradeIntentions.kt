package api.bot.action.trading

import api.bot.action.BotCombatActionHandler

import game.bot.scripts.CannonBotSupport
import game.content.dwarfMulticannon.DwarfMulticannon.CANNONBALL

import game.bot.scripts.skills.PrayerBoneStock
import api.bot.action.BotPotionTrip

import api.attr.Attr
import game.bot.scripts.skills.AlchemyBotScript
import api.bot.action.CombatLoadout
import api.bot.script.ProductionPlan
import api.predef.ext.allSuitableFood
import api.predef.ext.canUseWantedItem
import api.predef.ext.totalItemAmount
import api.predef.SKILL_MAGIC
import api.predef.SKILL_RANGED
import api.predef.equipDef
import api.predef.prayer
import game.player.item.consume.food.Food
import game.player.item.consume.potion.Potion
import game.player.item.consume.potion.PotionFamily
import game.skill.smithing.BarType
import game.skill.smithing.Smithing.DRAGON_SQUARE_SHIELD
import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableSet
import engine.bot.gear.BotEquipmentPreferences
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.bot.gear.BotGearSelector
import engine.bot.gear.BotGearPurpose
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.CombatSpellDefinition
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.WantedItemDefinition
import io.luna.game.model.def.WantedItemDefinition.WantedItemPriority
import io.luna.game.model.def.WantedItemDefinition.WantedItemTag
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType
import io.luna.game.model.mob.bot.brain.BotActivityWeights
import io.luna.game.model.item.Equipment

/**
 * Separates ownership preferences from purchases justified by an activity or a usable equipment upgrade.
 * Activity supply plans expire after a personality-dependent horizon; explicit wanted targets follow preferences.
 * A large default wanted target alone never creates an ordinary marketplace shopping intention.
 *
 * @author lare96
 */
object BotTradeIntentions {

    /**
     * A concrete activity's minimum startup quantity and desired stock, expressed as total ownership.
     *
     * @author lare96
     */
    private data class SupplyPlan(val minimum: Int, val target: Int, val expires: Long)

    private val plans = Attr.map<Int, SupplyPlan>()

    private var Bot.productionPlan by Attr.nullableObj(ProductionPlan::class)
    private var Bot.productionOwner by Attr.nullableObj(Any::class)

    /**
     * Hard purchase limits shared by a finite production goal and every shop or native trade filling it.
     * Target means total ordinary ownership, matching the existing wanted-item and trade-target APIs.
     *
     * @author lare96
     */
    data class ProductionPurchaseLimit(val target: Int, val maximumUnitPrice: Long,
                                       val maximumCoins: Long, val expires: Long, val identity: Any)

    /**
     * Publishes the selected goal without expanding it into the broad default wanted-item catalogue.
     */
    fun recordProductionPlan(bot: Bot, plan: ProductionPlan, owner: Any = plan) {
        bot.productionPlan = plan
        bot.productionOwner = owner
    }

    /**
     * Reinstates an interrupted acquisition from the restored head script. Other scripts register their own
     * requests when they initialize, so a queued activity cannot replace the active plan.
     */
    fun restoreActiveAcquisition(bot: Bot) {
        val owner = bot.scriptStack.current() ?: return
        val plan = owner.savedSupplyPlan() ?: return
        val now = System.currentTimeMillis()
        if (owner.trainingComplete() || !plan.allowAcquisition || plan.remainingOperations < 1 ||
            plan.deadline <= now || plan.supplyDeadline <= now) return
        recordProductionPlan(bot, plan, owner)
    }

    /**
     * Releases only the exact owner, so finishing an older paused script cannot clear a newer goal.
     */
    fun clearProductionPlan(bot: Bot, plan: ProductionPlan, owner: Any = plan) {
        if (bot.productionPlan === plan && bot.productionOwner === owner) {
            bot.productionPlan = null
            bot.productionOwner = null
        }
    }

    /**
     * Reads one bounded production limit without rebuilding gear, supply, shop or world indexes.
     */
    fun productionLimit(bot: Bot, id: Int, now: Long = System.currentTimeMillis()): ProductionPurchaseLimit? {
        val plan = activeProductionPlan(bot, now) ?: return null
        val target = productionTarget(plan, id)
        if (target < 1) return null
        return ProductionPurchaseLimit(target, plan.maximumUnitPrices.getValue(id), plan.remainingCoins,
            plan.deadline, bot.productionOwner ?: plan)
    }

    internal fun fundedRunePlan(bot: Bot): ProductionPlan? =
        activeProductionPlan(bot, System.currentTimeMillis())?.takeIf { it.fundedRune }

    /**
     * Debits an actual confirmed GP payment once, keeping all inputs on the same finite allowance.
     */
    fun recordProductionPurchase(bot: Bot, id: Int, coins: Long, identity: Any? = null) {
        require(coins >= 0L)
        val plan = bot.productionPlan ?: return
        if (identity != null && (bot.productionOwner ?: plan) !== identity) return
        if (id in plan.maximumUnitPrices) plan.recordSpending(coins)
    }

    private fun activeProductionPlan(bot: Bot, now: Long): ProductionPlan? {
        val plan = bot.productionPlan ?: return null
        if (plan.deadline <= now || plan.remainingOperations < 1 && !plan.hasNextStage()) {
            bot.productionPlan = null
            bot.productionOwner = null
            return null
        }
        return plan
    }

    private fun productionTarget(plan: ProductionPlan, id: Int): Int = plan.target(id)

    /**
     * Enumerates only concrete bounded activity and tool requests for production's dependency graph.
     * No equipment catalogue, item definitions, bank, players or shops are scanned to find these ids.
     */
    fun supplyDemandIds(bot: Bot, now: Long = System.currentTimeMillis()): Set<Int> = buildSet {
        addAll(livePlans(bot, now).keys)
        addAll(BotTrainingSupplies.stock(bot, now).keys)
        BotFoodDemand.selectedId(bot)?.let { add(it) }
        for (family in BotPotionDemand.requestedPotionFamilies(bot, now))
            add(if (game.skill.herblore.makePotion.FinishedPotion.entries.any { it.id == family.threeDose })
                family.threeDose else family.fourDose)
        addAll(bot.preferences.explicitWantedItemTargets.keys.filter { explicitSupplyPlan(bot, it) != null })
        val upgrades = bot.attributes()[toolUpgrades.attr]
        upgrades.entries.removeIf { it.value.expires <= now }
        addAll(upgrades.keys)
        activeProductionPlan(bot, now)?.let { addAll(it.targets().keys) }
    }

    /**
     * A one-copy upgrade and the already validated tools that make its purchase unnecessary.
     *
     * @author lare96
     */
    private data class ToolUpgradePlan(val expires: Long, val satisfying: List<Int>, val fallback: Int?)

    private val toolUpgrades = Attr.map<Int, ToolUpgradePlan>()

    /**
     * A copy of one activity's supply plan, for code that only observes the bot.
     *
     * @property minimum The least the activity needs to start, as total ownership.
     * @property target The stock the bot wants, as total ownership.
     * @property expires When the bot drops the plan, in milliseconds since the epoch.
     * @author cbartram
     */
    data class RecordedSupplyPlan(val itemId: Int, val minimum: Int, val target: Int, val expires: Long)

    /**
     * A copy of one tool upgrade plan, for code that only observes the bot.
     *
     * @property itemId The tool the bot wants one of.
     * @property satisfying The tools that make the purchase unnecessary, best first and ending with [itemId].
     * @property fallback The owned tool the bot keeps until then, if any.
     * @property expires When the bot drops the plan, in milliseconds since the epoch.
     * @author cbartram
     */
    data class RecordedToolUpgrade(val itemId: Int, val satisfying: List<Int>, val fallback: Int?, val expires: Long)

    /**
     * Copies the bot's unexpired activity supply plans, ordered by item id. Nothing is changed or removed. Game thread
     * only.
     */
    fun recordedSupplyPlans(bot: Bot, now: Long = System.currentTimeMillis()): List<RecordedSupplyPlan> =
        ImmutableList.copyOf(bot.attributes()[plans.attr].entries.filter { it.value.expires > now }
            .map { (id, plan) -> RecordedSupplyPlan(id, plan.minimum, plan.target, plan.expires) }
            .sortedBy { it.itemId })

    /**
     * Copies the bot's unexpired tool upgrade plans, ordered by item id. Nothing is changed or removed. Game thread only.
     */
    fun recordedToolUpgrades(bot: Bot, now: Long = System.currentTimeMillis()): List<RecordedToolUpgrade> =
        ImmutableList.copyOf(bot.attributes()[toolUpgrades.attr].entries.filter { it.value.expires > now }
            .map { (id, plan) -> RecordedToolUpgrade(id, ImmutableList.copyOf(plan.satisfying), plan.fallback, plan.expires) }
            .sortedBy { it.itemId })

    /**
     * Replaces this tool family's upgrade request without removing independent activity supplies.
     * Useful owned tools retain one working copy instead of creating another purchase.
     */
    internal fun recordToolUpgrade(bot: Bot, family: Set<Int>, id: Int?,
                                   satisfying: List<Int> = emptyList(), retained: Int? = null,
                                   activeForMillis: Long = 2 * 60 * 60_000L,
                                   now: Long = System.currentTimeMillis()) {
        val current = bot.attributes()[toolUpgrades.attr]
        current.keys.removeAll(family)
        val key = BotGearDemand.toolKey(family)
        BotGearDemand.clear(bot, key)
        if (id != null && id in family && ItemDefinition.ALL.get(id).map { it.isTradeable }.orElse(false)) {
            val expires = now + activeForMillis.coerceIn(1L, 10 * 60 * 60_000L)
            val ordered = BotGearDemand.toolOrder(family).filter { bot.canUseWantedItem(it) }
            val useful = if (retained == null) ordered else ordered.takeWhile { it != retained }
            val need = if (id != retained) BotGearDemand.record(bot, key, id,
                useful.ifEmpty { listOf(id) }, retained, expires) else null
            val selected = need?.selected ?: id
            if (selected < 0) return
            val accepted = ordered.takeWhile { it != selected } + selected
            current[selected] = ToolUpgradePlan(expires, accepted, retained?.takeIf { it in family })
        }
    }

    /**
     * Records already validated activity inputs. Tools retain one usable copy; consumable reserves grow
     * for patient stockpilers without inheriting unrelated targets from the global wanted-item catalogue.
     */
    fun recordSupplies(bot: Bot, materials: List<Item>, tools: Set<Int> = emptySet(),
                       stockTarget: Int = 112, now: Long = System.currentTimeMillis()) {
        val stockpiler = bot.personality.isDextrous || bot.personality.isIntelligent
        val current = livePlans(bot, now)
        for (item in materials + tools.map { Item(it) }) {
            val definition = ItemDefinition.ALL.get(item.id).orElse(null) ?: continue
            val id = definition.unnotedId.orElse(item.id)
            if (id == 995 || item.amount <= 0 || !definition.isTradeable) continue
            val minimum = if (id in tools && !BotReusableItems.isReusable(id)) 1 else item.amount
            val reserve = if (id in tools) 1 else stockTarget.coerceAtLeast(minimum)
            val target = BotReusableItems.personalTarget(id, minimum, reserve)
            mergeSupplyTarget(current, id, minimum, target, now + supplyHorizon(stockpiler))
        }
        trimSupplyTargets(current)
    }

    /**
     * Records a precise activity stock target with the same expiry as other temporary supplies.
     */
    fun recordStockTarget(bot: Bot, itemId: Int, target: Int, now: Long = System.currentTimeMillis()) {
        val definition = ItemDefinition.ALL.get(itemId).orElse(null) ?: return
        val id = definition.unnotedId.orElse(itemId)
        if (id == 995 || target <= 0 || !definition.isTradeable) return
        val catalogueMinimum = WantedItemDefinition.DEFAULT.get(id).orElse(null)?.min() ?: 1
        val current = livePlans(bot, now)
        val stockpiler = bot.personality.isDextrous || bot.personality.isIntelligent
        mergeSupplyTarget(current, id, minOf(target, catalogueMinimum.coerceAtLeast(1)), target,
            now + supplyHorizon(stockpiler))
        trimSupplyTargets(current)
    }

    private fun supplyHorizon(stockpiler: Boolean): Long = if (stockpiler) 2 * 60 * 60_000L else 30 * 60_000L

    private fun mergeSupplyTarget(current: MutableMap<Int, SupplyPlan>, id: Int, minimum: Int, target: Int, expires: Long) {
        val previous = current[id]
        current[id] = SupplyPlan(maxOf(minimum, previous?.minimum ?: 0), maxOf(target, previous?.target ?: 0),
            maxOf(expires, previous?.expires ?: 0))
    }

    private fun trimSupplyTargets(current: MutableMap<Int, SupplyPlan>) {
        // Keep runtime plans bounded even if an account samples many unrelated activities.
        if (current.size > 64) current.entries.sortedBy { it.value.expires }
            .take(current.size - 64).forEach { current.remove(it.key) }
    }

    /**
     * Records one generated meal reserve with native per-bite limits and varied affordable substitutes.
     */
    fun requestFood(bot: Bot, minimum: Int = 14, minimumHeal: Int = 0,
                    maximumHeal: Int = Int.MAX_VALUE): Food? =
        BotFoodDemand.request(bot, minimum, minimumHeal, maximumHeal)

    /**
     * Requests only potions useful for the combat trip being prepared. A bot favors ordinary boosts
     * and cures, while advanced supplies appear for dangerous trips and experienced accounts.
     */
    fun requestCombatPotions(bot: Bot, purpose: BotGearPurpose, poison: Boolean, dragons: Boolean,
                             dangerous: Boolean, prayer: Boolean) {
        val seed = bot.username.orEmpty().hashCode()
        val boost = when (purpose) {
            BotGearPurpose.MELEE -> {
                val advanced = bot.combatLevel >= 70 && Math.floorMod(mix(seed + 17), 4) != 0
                val options = if (advanced) listOf(Potion.SUPER_STRENGTH to 4,
                    Potion.SUPER_ATTACK to 3, Potion.SUPER_DEFENCE to 2)
                else listOf(Potion.STRENGTH_POTION to 4, Potion.ATTACK_POTION to 3,
                    Potion.DEFENCE_POTION to 2)
                weightedChoice(options, seed + 31)
            }
            BotGearPurpose.RANGED -> Potion.RANGING_POTION
            BotGearPurpose.MAGIC -> Potion.MAGIC_POTION
            else -> null
        }
        if (boost != null) requestPotion(bot, boost)
        val support = when {
            dragons -> Potion.ANTI_FIRE_POTION
            poison -> weightedChoice(listOf(Potion.ANTIPOISON_POTION to 6,
                Potion.SUPER_ANTIPOISON to 4, Potion.ANTIDOTE_PLUS to 2,
                Potion.ANTIDOTE_PLUS_PLUS to 1), seed + 53)
            dangerous && bot.combatLevel >= 90 -> weightedChoice(listOf(
                Potion.SARADOMIN_BREW to 4, Potion.SUPER_RESTORE to 4,
                Potion.ZAMORAK_BREW to if (purpose == BotGearPurpose.MELEE) 1 else 0), seed + 71)
            prayer && bot.prayer.staticLevel >= 30 -> weightedChoice(listOf(
                Potion.PRAYER_POTION to 5, Potion.SUPER_RESTORE to 1), seed + 89)
            else -> null
        }
        if (support != null) requestPotion(bot, support)
    }

    /**
     * Adds a small shopping need for a potion that supports the current skilling or travel activity.
     */
    fun requestSupportPotion(bot: Bot, potion: Potion) = requestPotion(bot, potion)

    private fun requestPotion(bot: Bot, potion: Potion) {
        BotPotionDemand.request(bot, potion)
    }

    fun requestedPotionFamilies(bot: Bot): Set<PotionFamily> = BotPotionDemand.requestedPotionFamilies(bot)

    fun reserveDoses(bot: Bot, family: PotionFamily): Int =
        maxOf(BotPotionDemand.reserveDoses(bot, family), BotPotionTrip.protectedDoses(bot)[family] ?: 0)

    /**
     * Prevents finite resale conversion from consuming personal family reserves or literal personal wishes.
     */
    fun hasPersonalPotionReserve(bot: Bot, family: PotionFamily): Boolean =
        reserveDoses(bot, family) > 0 || family.ids.any { explicitWantedTarget(bot, it) > 0 }

    /**
     * Distinguishes literal activity inputs and wishes from interchangeable activity potion doses.
     */
    fun hasExactSupplyDemand(bot: Bot, id: Int, now: Long = System.currentTimeMillis()): Boolean =
        supplyPlans(bot, now)[id]?.target?.let { it > 0 } == true

    /**
     * Identifies independently literal activity inputs, manual targets and finite production materials.
     * Generated equipment requests may change concrete tier without changing these exact requirements.
     */
    fun hasLiteralSupplyDemand(bot: Bot, id: Int, now: Long = System.currentTimeMillis()): Boolean =
        livePlans(bot, now)[id]?.target?.let { it > 0 } == true || explicitSupplyPlan(bot, id) != null ||
            id in BotTrainingSupplies.stock(bot, now) ||
            activeProductionPlan(bot, now)?.target(id)?.let { it > 0 } == true

    /**
     * Reads exact allocations before generated food can reserve the same physical ingredients.
     */
    fun literalSupplyTarget(bot: Bot, id: Int, now: Long = System.currentTimeMillis()): Int =
        maxOf(bot.attributes()[plans.attr][id]?.takeIf { it.expires > now }?.target ?: 0,
            BotTrainingSupplies.stock(bot, now)[id]?.target() ?: 0,
            explicitSupplyPlan(bot, id)?.target ?: 0,
            activeProductionPlan(bot, now)?.target(id) ?: 0)

    /**
     * Personal exact requirements exclude the current manufacturing plan's own inputs and future proceeds.
     */
    fun hasUnmetPersonalSupplyDemand(bot: Bot, id: Int, now: Long = System.currentTimeMillis()): Boolean =
        maxOf(livePlans(bot, now)[id]?.target ?: 0, explicitSupplyPlan(bot, id)?.target ?: 0,
            BotTrainingSupplies.stock(bot, now)[id]?.target() ?: 0) > bot.totalItemAmount(id)

    /**
     * Personal native acquisition can pursue an unmet aspiration without implying a funded resale buyer.
     */
    fun generatedEquipmentAspirations(bot: Bot): Set<Int> {
        BotEquipmentPreferences.progressionCandidates(bot)
        return BotGearDemand.current(bot).asSequence().map { it.aspiration }
            .filter { BotGearDemand.usableNow(bot, it) && bot.totalItemAmount(it) < 1 }.toSet()
    }

    fun generatedEquipmentTargets(bot: Bot): Set<Int> {
        BotEquipmentPreferences.progressionCandidates(bot)
        return BotGearDemand.targets(bot)
    }

    private fun <T> weightedChoice(options: List<Pair<T, Int>>, seed: Int): T {
        var roll = Math.floorMod(mix(seed), options.sumOf { it.second })
        for ((value, weight) in options) {
            if (roll < weight) return value
            roll -= weight
        }
        return options.last().first
    }

    private fun mix(value: Int): Int {
        var result = value xor (value ushr 16)
        result *= 0x7feb352d
        result = result xor (result ushr 15)
        result *= 0x846ca68b.toInt()
        return result xor (result ushr 16)
    }

    /**
     * Resolves active shopping needs, including funded seasonal collection goals.
     * Equipment candidates respect real requirements.
     */
    fun purchases(bot: Bot, now: Long = System.currentTimeMillis()): List<WantedItemDefinition> {
        val result = LinkedHashMap<Int, WantedItemDefinition>()
        for ((id, plan) in supplyPlans(bot, now)) {
            val owned = bot.totalItemAmount(id)
            if (owned >= plan.target || !bot.canUseWantedItem(id)) continue
            val urgentSmithing = bot.preferences.getWantedItem(id)?.priority == WantedItemPriority.URGENT &&
                (id in BarType.ID_TO_BAR || id in BarType.ORE_TO_BAR.keySet())
            val priority = if (owned < plan.minimum || urgentSmithing) WantedItemPriority.URGENT else WantedItemPriority.STANDARD
            result[id] = definition(id, plan.minimum, plan.target, priority)
        }
        val foodOnly = HashSet<Int>()
        for (quote in BotFoodDemand.purchases(bot, BotTradePrice.EXACT, BotTradePurpose.BUY,
            BotFoodDemand.allowance(bot).toLong())) {
            val wanted = BotFoodDemand.demand(bot, quote.item.id, true) ?: continue
            if (quote.item.id !in result) {
                result[quote.item.id] = if (true) definition(quote.item.id,
                    minOf(wanted.min, bot.totalItemAmount(quote.item.id) + quote.item.amount),
                    bot.totalItemAmount(quote.item.id) + quote.item.amount, wanted.priority) else wanted
                foodOnly += quote.item.id
            }
        }
        val potionCoins = (BotTradeManager.transferableAmount(bot, 995).toDouble() *
            budgetFraction(bot, BotTradePurpose.BUY)).toLong()
        for (quote in BotPotionDemand.purchases(bot, BotTradePrice.EXACT, BotTradePurpose.BUY, potionCoins, now = now)) {
            val id = quote.item.id
            if (id in result) continue
            val wanted = BotPotionDemand.demand(bot, id, now = now) ?: continue
            result[id] = definition(id, minOf(wanted.min, bot.totalItemAmount(id) + quote.item.amount),
                bot.totalItemAmount(id) + quote.item.amount, wanted.priority)
        }
        for (wanted in BotSeasonalItems.purchases(bot)) result.putIfAbsent(wanted.id, wanted)
        val completion = BotEquipmentPreferences.completionCandidates(bot)
        val progression = BotEquipmentPreferences.progressionCandidates(bot)
        val progressionSlots = progression.mapTo(hashSetOf()) { equipDef(it).index }
        val gear = progression + completion.filter { equipDef(it).index !in progressionSlots } + if (discretionaryShopper(bot.username.orEmpty()) || bot.preferences.isMerchant)
            BotEquipmentPreferences.fashionCandidates(bot) else emptyList()
        for (id in gear) {
            if (bot.totalItemAmount(id) > 0 || !bot.canUseWantedItem(id)) continue
            if (BotTradeBuyingPolicy.satisfiedEquipment(bot, id)) continue
            val cosmetic = BotEquipmentPreferences.isCosmetic(id)
            val urgentUpgrade = id in progression &&
                (bot.preferences.getWantedItem(id)?.priority == WantedItemPriority.URGENT ||
                    equipDef(id).index == Equipment.WEAPON && BotGearDemand.forItem(bot, id)?.fallback == null)
            result.putIfAbsent(id, definition(id, -1, 1,
                if (urgentUpgrade) WantedItemPriority.URGENT
                else if (id in completion && id !in progression) WantedItemPriority.STANDARD
                else if (id !in progression && cosmetic) WantedItemPriority.LOW else WantedItemPriority.HIGH))
        }
        addCombatSupplies(bot, progression, result)
        result.entries.removeIf { (id, _) ->
            val need = BotGearDemand.forItem(bot, id)
            need != null && !hasLiteralSupplyDemand(bot, id, now) &&
                (need.selected != id || BotGearDemand.deficit(bot, id) < 1)
        }
        return result.values.sortedByDescending { it.priority().level }
    }

    /**
     * A stable 1.5 percent of ordinary accounts may actively shop outside useful progression for a favourite look.
     * Every account can still value cosmetics encountered in another trade.
     */
    internal fun discretionaryShopper(username: String): Boolean =
        Math.floorMod(username.lowercase(java.util.Locale.ROOT).replace('_', ' ').trim().hashCode(), 1_000) < 15

    /**
     * Makes rune and arrow shopping follow the actual combat style, compatible weapon and unlocked spell tier.
     * The small ready stock is a near-term use case; gathering-skill levels never imply advanced material demand.
     */
    private fun addCombatSupplies(bot: Bot, progression: List<Int>, result: MutableMap<Int, WantedItemDefinition>,
                                 includeSatisfied: Boolean = false) {
        if (bot.preferences.isSkiller) return
        val purpose = BotEquipmentPreferences.planningPurpose(bot)
        if (purpose == BotGearPurpose.MELEE &&
            !BotCombatActionHandler.wantsToTrain(bot, SKILL_RANGED)) return
        if (purpose == BotGearPurpose.MELEE) {
            val ammunition = CombatLoadout.find(bot, BotGearPurpose.RANGED, trainingSkill = SKILL_RANGED)?.rangedAmmunition
                ?: CombatLoadout.missingAmmunition(bot, SKILL_RANGED) ?: return
            val target = 300
            if (includeSatisfied || bot.totalItemAmount(ammunition) < target)
                result.putIfAbsent(ammunition, definition(ammunition, 50, target, WantedItemPriority.HIGH))
            return
        }
        val ownedWeapons = BotGearSelector.ALL_GEAR.value[Equipment.WEAPON].filter {
            ItemDefinition.ALL.get(it.id).isPresent && bot.totalItemAmount(it.id) > 0 && bot.canUseWantedItem(it.id) &&
                BotEquipmentPreferences.supports(it, setOf(purpose))
        }
        val weapon = BotEquipmentPreferences.select(bot, ownedWeapons, setOf(purpose))?.id ?: progression.firstOrNull {
            BotGearSelector.ALL_GEAR_IDS.value[it]?.index == Equipment.WEAPON
        } ?: return
        fun add(id: Int, perUse: Int) {
            val target = (perUse.toLong() * 100).coerceIn(100, 1_000).toInt()
            if (!includeSatisfied && bot.totalItemAmount(id) >= target) return
            result.putIfAbsent(id, definition(id, minOf(target, perUse * 10), target, WantedItemPriority.HIGH))
        }
        if (purpose == BotGearPurpose.RANGED) {
            val ammo = CombatLoadout.ammunition(bot, weapon)
                ?: CombatLoadout.missingAmmunition(bot, SKILL_RANGED)
            if (ammo != null) add(ammo, 1)
        } else if (purpose == BotGearPurpose.MAGIC) {
            val spell = CombatSpellDefinition.getSpells().values.filter {
                it.level <= bot.skill(SKILL_MAGIC).staticLevel && it.spellbook == bot.spellbook &&
                    it.spell.name.substringBefore('_') in setOf("WIND", "WATER", "EARTH", "FIRE") &&
                    it.spell.name.substringAfterLast('_') in setOf("STRIKE", "BOLT", "BLAST", "WAVE")
            }.maxByOrNull { it.maxHit } ?: return
            CombatLoadout.runeCosts(spell, weapon).forEach { (id, cost) -> add(id, cost) }
        }
    }

    /**
     * Keeps a working reserve for sensible accounts; foolish or greedy accounts may spend nearly everything.
     * The fraction is stable for a quote preparation and applies to both coins and barter payment stock.
     */
    fun budgetFraction(bot: Bot, purpose: BotTradePurpose): Double {
        val intelligence = bot.personality.intelligence.coerceIn(0.0, 1.0)
        val greedy = bot.emotions.isFeeling(EmotionType.GREEDY)
        return spendingFraction(intelligence, greedy,
            purpose == BotTradePurpose.MERCHANT_BUY || bot.preferences.isMerchant)
    }

    internal fun spendingFraction(intelligence: Double, greedy: Boolean, merchant: Boolean): Double {
        val caution = intelligence.coerceIn(0.0, 1.0)
        val normal = if (merchant) 0.95 - caution * 0.20 else 0.80 - caution * 0.45
        return (normal + if (greedy) 0.20 * (1.0 - caution) else 0.0).coerceIn(0.20, 0.98)
    }

    /**
     * Predicts the existing one-copy equipment reserve before a genuine new output or drop becomes owned.
     * This is an ownership projection, not resale cash or a reason to invent a personal purchase target.
     */
    fun wouldRetainFirstEquipment(bot: Bot, id: Int): Boolean {
        if (bot.totalItemAmount(id) > 0 || !bot.canUseWantedItem(id)) return false
        val candidate = BotGearSelector.ALL_GEAR_IDS.value[id] ?: return false
        if (BotEquipmentPreferences.prefers(bot, id)) return true
        return listOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC).any { purpose ->
            if (!BotEquipmentPreferences.supports(candidate, setOf(purpose))) return@any false
            val best = BotGearSelector.ALL_GEAR.value[candidate.index].asSequence().filter {
                ItemDefinition.ALL.get(it.id).isPresent && bot.totalItemAmount(it.id) > 0 &&
                    bot.canUseWantedItem(it.id) && BotEquipmentPreferences.supports(it, setOf(purpose))
            }.maxOfOrNull { BotEquipmentPreferences.score(bot, it, purpose) }
            best == null || BotEquipmentPreferences.score(bot, candidate, purpose) >= best
        }
    }

    /**
     * Protects concrete supplies, personal fashion copies and the strongest owned usable item in each slot.
     * Merchant resale can sell other acquired stock even when a broad default wanted entry exists.
     */
    @JvmOverloads
    fun retainedStock(bot: Bot, consumingOwner: Any? = null, consumingPlan: ProductionPlan? = null): Map<Int, Int> {
        val ownPlan = consumingPlan?.takeIf { bot.productionPlan === it && bot.productionOwner === consumingOwner }
        val retained = supplyPlans(bot, System.currentTimeMillis(), ownPlan).mapValuesTo(HashMap()) { it.value.target }
        BotSeasonalItems.reserveOwned(bot, retained)
        retained[DRAGON_SQUARE_SHIELD] = maxOf(retained[DRAGON_SQUARE_SHIELD] ?: 0, dragonShieldReserve(bot))
        retained.merge(CANNONBALL, CannonBotSupport.retainedAmmo(bot), ::maxOf)
        for ((id, amount) in PrayerBoneStock.reserves(bot)) retained[id] = maxOf(retained[id] ?: 0, amount)
        for ((id, amount) in BotGearDemand.retained(bot)) retained[id] = maxOf(retained[id] ?: 0, amount)
        for ((id, amount) in BotPotionDemand.retainedStock(bot)) retained[id] = maxOf(retained[id] ?: 0, amount)
        for ((id, amount) in BotFoodDemand.retainedStock(bot)) retained[id] = maxOf(retained[id] ?: 0, amount)
        for (id in BotReusableItems.itemIds()) retained[id] = maxOf(retained[id] ?: 0, reusableReserve(bot, id))
        val combatSupplies = HashMap<Int, WantedItemDefinition>()
        addCombatSupplies(bot, BotEquipmentPreferences.progressionCandidates(bot), combatSupplies, includeSatisfied = true)
        for ((id, supply) in combatSupplies) retained[id] = maxOf(retained[id] ?: 0, supply.target())
        val owned = BotGearSelector.ALL_GEAR.value.values().filter {
            ItemDefinition.ALL.get(it.id).isPresent && bot.totalItemAmount(it.id) > 0 && bot.canUseWantedItem(it.id)
        }
        for (item in owned) {
            if (BotEquipmentPreferences.prefers(bot, item.id)) retained.putIfAbsent(item.id, 1)
        }
        for (purpose in listOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC)) {
            for (items in owned.filter { BotEquipmentPreferences.supports(it, setOf(purpose)) }.groupBy { it.index }.values) {
                val best = items.maxByOrNull { BotEquipmentPreferences.score(bot, it, purpose) } ?: continue
                retained.putIfAbsent(best.id, 1)
                if (bot.itemTracker.count(best.id) == 0) {
                    // A noted replacement satisfies demand while the physical fallback still serves this role.
                    items.filter { bot.itemTracker.count(it.id) > 0 }
                        .maxByOrNull { BotEquipmentPreferences.score(bot, it, purpose) }
                        ?.let { retained.putIfAbsent(it.id, 1) }
                }
            }
        }
        for (script in bot.scriptStack.scripts.filterIsInstance<AlchemyBotScript>()) {
            if (script === consumingOwner || script.isFinished() || script.isTerminated()) continue
            val batch = script.allocatedStock() ?: continue
            val amount = (retained[batch.id]?.toLong() ?: 0L) + batch.amount
            retained[batch.id] = amount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return retained
    }

    fun retained(bot: Bot, id: Int): Int = retainedStock(bot)[id] ?: 0

    /**
     * Keeps one working dragon square shield. Prepared non-merchants with enough coins may bank a replacement.
     */
    private fun dragonShieldReserve(bot: Bot): Int =
        if (!bot.preferences.isMerchant && (bot.personality.isDextrous || bot.personality.isIntelligent) &&
            bot.canUseWantedItem(DRAGON_SQUARE_SHIELD) && !BotActivityWeights.needsStarterCoins(bot)) 2 else 1

    /**
     * Reads only the quantity an activity explicitly requested, independently of larger catalogue targets.
     */
    fun explicitWantedTarget(bot: Bot, id: Int): Int {
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        return bot.preferences.explicitWantedItemTargets[base] ?: 0
    }

    /**
     * Keeps an owned reusable copy and any larger explicit personal quantity, independently of temporary plans.
     */
    fun reusableReserve(bot: Bot, id: Int): Int {
        if (!BotReusableItems.isReusable(id)) return 0
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        val wanted = bot.preferences.getDynamicWantedItem(base)
        val requested = maxOf(wanted?.min() ?: 0, wanted?.target() ?: 0)
        return maxOf(1, requested)
    }

    /**
     * Rechecks newly requested supplies during a suspended sale without rebuilding every equipment layout.
     */
    fun supplyTarget(bot: Bot, id: Int): Int = maxOf(supplyPlans(bot, System.currentTimeMillis())[id]?.target ?: 0,
        BotPotionDemand.retainedStock(bot)[id] ?: 0, BotFoodDemand.retained(bot, id), PrayerBoneStock.reserve(bot, id))

    /**
     * Reads one live sale reserve without copying or pruning the entire activity-supply map.
     * Tool upgrades preserve the same owned replacement and fallback as ordinary supply planning; only the small
     * tool-family map is inspected, and unrelated families require no ownership lookups. Selection and trade-stage
     * checks use this read to notice new working requirements even when no item container has changed.
     */
    internal fun saleSupplyTarget(bot: Bot, id: Int, now: Long = System.currentTimeMillis()): Int {
        val attributes = bot.attributes()
        val plan = attributes[plans.attr][id]
        var target = maxOf(BotGearDemand.retained(bot)[id] ?: 0, reusableReserve(bot, id), if (plan != null && plan.expires > now) plan.target else 0,
            BotTrainingSupplies.stock(bot, now)[id]?.target() ?: 0,
            BotSeasonalItems.reserve(bot, id),
            BotPotionDemand.retainedStock(bot)[id] ?: 0, BotFoodDemand.retained(bot, id),
            activeProductionPlan(bot, now)?.let { productionTarget(it, id) } ?: 0,
            explicitSupplyPlan(bot, id)?.target ?: 0, PrayerBoneStock.reserve(bot, id))
        if (id == DRAGON_SQUARE_SHIELD) target = maxOf(target, dragonShieldReserve(bot))
        if (id == CANNONBALL) target = maxOf(target, CannonBotSupport.retainedAmmo(bot))
        val allocated = bot.scriptStack.findActive(AlchemyBotScript::class.java)
            .orElse(null)?.allocatedStock()?.takeIf { it.id == id }?.amount ?: 0
        target = (target.toLong() + allocated).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val upgrades = attributes[toolUpgrades.attr]
        if (upgrades.isEmpty()) return target
        for ((requested, upgrade) in upgrades) {
            if (upgrade.expires <= now ||
                id != requested && id !in upgrade.satisfying && id != upgrade.fallback) continue
            val owned = upgrade.satisfying.firstOrNull { BotGearDemand.usableNow(bot, it) && bot.itemTracker.count(it) > 0 }
            if (id == (owned ?: requested) ||
                owned == null && id == upgrade.fallback && bot.totalItemAmount(id) > 0) target = maxOf(target, 1)
        }
        return target
    }

    /**
     * Resolves one explicitly recorded activity input without rebuilding the equipment shopping catalogue.
     * Player-sale admission uses this alongside broader default wishes, preserving temporary concrete needs.
     */
    fun supplyDemand(bot: Bot, id: Int, now: Long = System.currentTimeMillis()): WantedItemDefinition? {
        val plan = bot.attributes()[plans.attr][id]?.takeIf { it.expires > now }
        val future = BotTrainingSupplies.stock(bot, now)[id]
        var minimum = maxOf(plan?.minimum ?: 0, future?.minimum() ?: 0)
        var target = maxOf(plan?.target ?: 0, future?.target() ?: 0)
        explicitSupplyPlan(bot, id)?.let { explicit ->
            minimum = maxOf(minimum, explicit.minimum)
            target = maxOf(target, explicit.target)
        }
        activeProductionPlan(bot, now)?.let { production ->
            val productionTarget = productionTarget(production, id)
            if (productionTarget > 0) {
                minimum = maxOf(minimum, production.recipe.materials[id] ?: 1)
                target = maxOf(target, productionTarget)
            }
        }
        val upgrade = bot.attributes()[toolUpgrades.attr][id]
        if (upgrade != null && upgrade.expires > now && upgrade.satisfying.none { bot.totalItemAmount(it) > 0 }) {
            minimum = maxOf(minimum, 1)
            target = maxOf(target, 1)
        }
        val owned = bot.totalItemAmount(id)
        val food = BotFoodDemand.demand(bot, id, false)
        if (food != null) {
            minimum = maxOf(minimum, food.min)
            target = maxOf(target, food.target)
        }
        val potion = BotPotionDemand.demand(bot, id, false, now)
        if (potion != null) {
            minimum = maxOf(minimum, potion.min)
            target = maxOf(target, potion.target)
        }
        if (target <= owned || !bot.canUseWantedItem(id)) return null
        return definition(id, minimum, target,
            if (owned < minimum) WantedItemPriority.URGENT else WantedItemPriority.STANDARD)
    }

    /**
     * Combines independent supply sources without reducing either source's minimum or stock target.
     */
    private fun supplyPlans(bot: Bot, now: Long, consumingPlan: ProductionPlan? = null): Map<Int, SupplyPlan> {
        val result = HashMap(livePlans(bot, now))
        for ((id, stock) in BotTrainingSupplies.stock(bot, now)) {
            val existing = result[id]
            result[id] = SupplyPlan(maxOf(stock.minimum(), existing?.minimum ?: 0),
                maxOf(stock.target(), existing?.target ?: 0), Long.MAX_VALUE)
        }
        for (id in bot.preferences.explicitWantedItemTargets.keys) {
            val explicit = explicitSupplyPlan(bot, id) ?: continue
            val existing = result[id]
            result[id] = SupplyPlan(maxOf(explicit.minimum, existing?.minimum ?: 0),
                maxOf(explicit.target, existing?.target ?: 0), Long.MAX_VALUE)
        }
        activeProductionPlan(bot, now)?.takeUnless { it === consumingPlan }?.let { plan ->
            for ((id, target) in plan.targets()) {
                val existing = result[id]
                result[id] = SupplyPlan(maxOf(plan.recipe.materials[id] ?: 1, existing?.minimum ?: 0),
                    maxOf(target, existing?.target ?: 0), maxOf(plan.deadline, existing?.expires ?: 0L))
            }
        }
        val upgrades = bot.attributes()[toolUpgrades.attr]
        upgrades.entries.removeIf { it.value.expires <= now }
        fun add(id: Int, upgrade: ToolUpgradePlan) {
            val existing = result[id]
            result[id] = if (existing == null) SupplyPlan(1, 1, upgrade.expires) else SupplyPlan(
                maxOf(existing.minimum, 1), maxOf(existing.target, 1),
                maxOf(existing.expires, upgrade.expires))
        }
        for ((id, upgrade) in upgrades.toMap()) {
            val owned = upgrade.satisfying.firstOrNull { BotGearDemand.usableNow(bot, it) && bot.itemTracker.count(it) > 0 }
            val desired = owned ?: id
            if (desired != id) {
                upgrades.remove(id)
                upgrades[desired] = upgrade
            }
            add(desired, upgrade)
            if (owned == null) upgrade.fallback?.takeIf { bot.totalItemAmount(it) > 0 }?.let { add(it, upgrade) }
        }
        return result
    }

    /**
     * Resolves only the quantity explicitly requested, preserving definition eligibility without inheriting
     * a larger default target. Currency and untradeable loot goals never become shopping requests.
     */
    private fun explicitSupplyPlan(bot: Bot, id: Int): SupplyPlan? {
        val wanted = bot.preferences.getExplicitWantedItem(id) ?: return null
        val target = wanted.target()
        if (id == 995 || target <= 0 || !ItemDefinition.ALL.get(id).map { it.isTradeable }.orElse(false) ||
            !bot.canUseWantedItem(id)) return null
        val level = if (wanted.skill() == -1) bot.combatLevel else bot.skills.getSkill(wanted.skill()).staticLevel
        if (wanted.maxLevel() != -1 && level > wanted.maxLevel()) return null
        return SupplyPlan(minOf(target, wanted.min().coerceAtLeast(1)), target, Long.MAX_VALUE)
    }

    /**
     * Reads supplies already committed to specific work before adding reserves for later use.
     */
    internal fun committedSupplyMinimums(bot: Bot, now: Long): Map<Int, Int> =
        livePlans(bot, now).mapValues { (_, plan) -> plan.minimum }

    private fun livePlans(bot: Bot, now: Long): HashMap<Int, SupplyPlan> {
        val current = bot.attributes()[plans.attr]
        current.entries.removeIf { it.value.expires <= now }
        return current
    }

    private fun definition(id: Int, minimum: Int, target: Int,
                           priority: WantedItemPriority): WantedItemDefinition {
        val tags = if (BotEquipmentPreferences.isCosmetic(id)) ImmutableSet.of(WantedItemTag.COSMETIC_EQUIPMENT)
            else WantedItemDefinition.DEFAULT.get(id).map { it.tags() }.orElse(WantedItemDefinition.DEFAULT_TAGS)
        return WantedItemDefinition(id, minimum, target, -1, -1, priority, tags)
    }
}
