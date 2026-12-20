package engine.bot.coordinator

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotSupplyPurchase
import api.bot.action.BotSupplySources
import api.bot.action.CombatLoadout
import api.bot.action.trading.BotCashBudget
import api.bot.action.trading.BotGearDemand
import api.bot.action.trading.BotTrainingSupplies
import api.bot.script.BotScript
import api.bot.script.DynamicBotScript
import api.predef.SKILL_RANGED
import api.predef.ext.totalItemAmount
import engine.bot.gear.BotCombatGearScore
import engine.bot.gear.BotEquipmentPreferences
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import engine.bot.gear.RangedEquipmentUpkeep
import engine.bot.gear.WeaponBotGear
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.item.degradable.DegradableEquipmentHandler
import game.item.degradable.DegradableEquipmentHandler.charges
import game.item.degradable.combat.BarrowsRepair
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.DynamicItem
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.AmmoType
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Holds a normal combat visit and its matching weapon and ammunition until the bot can field it.
 *
 * @author lare96
 */
internal object RangedTrainingPlan {
    private var Bot.plannedRangedVisit by Attr.string().persist("bot_planned_ranged_visit")
    private val purpose = BotGearPurpose.RANGED

    /**
     * A usable weapon and supplies for its planned visit.
     *
     * @author lare96
     */
    data class Kit(val weapon: Int, val ammunition: Int?, val duration: Duration, val rounds: Int,
                   val backup: Kit? = null) {
        val targets: Map<Int, Int> get() {
            val primary = if (ammunition == weapon) mapOf(weapon to rounds)
                else if (ammunition == null) mapOf(weapon to 1)
                else mapOf(weapon to 1, ammunition to rounds)
            return primary + backup?.targets.orEmpty()
        }

        fun loadout(bot: Bot): CombatLoadout? {
            if (targets.any { (id, amount) -> bot.itemTracker.count(id) < amount }) return null
            if (ammunition == null && crystalCharges(bot, weapon) < rounds) return null
            return CombatLoadout.find(bot, purpose, trainingSkill = SKILL_RANGED,
                allowedWeapons = setOf(weapon), requiredAmmo = ammunition?.takeUnless { it == weapon })
        }
    }

    /**
     * Counts every possible shot at the fastest permitted native interval, without assuming recovered ammunition.
     */
    internal fun rounds(duration: Duration, speed: Int): Int {
        if (duration <= Duration.ZERO || speed <= 0) return 0
        val interval = speed.toLong() * 600L
        val millis = duration.inWholeMilliseconds
        return (millis / interval + if (millis % interval > 0L) 1 else 0)
            .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Recovers nearby projectiles or extra ammunition once less than a quarter of the trip stock remains.
     */
    internal fun recoverRounds(carried: Int, planned: Int, nearby: Boolean): Boolean =
        nearby || planned > 0 && carried.toLong() * 4L < planned

    private fun candidates(bot: Bot, duration: Duration, weaponId: Int? = null,
                           allowCrystal: Boolean = true): Sequence<Kit> =
        BotGearSelector.ALL_GEAR.value[Equipment.WEAPON].asSequence().filter {
            (weaponId == null || it.id == weaponId) && BotEquipmentPreferences.supports(it, setOf(purpose)) &&
                it.def.value.meetsAllRequirements(bot)
        }.flatMap { gear ->
            val weapon = WeaponDefinition.ALL.get(gear.id).orElse(null) ?: return@flatMap emptySequence()
            if (gear.id in WeaponBotGear.KARILS_CROSSBOW.ids && gear.id != 4734 &&
                (bot.inventory.asSequence() + bot.equipment.asSequence() + bot.bank.asSequence())
                    .filterNotNull().none { item -> item.id == gear.id &&
                        BarrowsRepair.repairOf(item)?.let { !RangedEquipmentUpkeep.needsRepair(it.wear, duration) } == true })
                return@flatMap emptySequence()
            val speed = BotCombatActionHandler.allowedStyles(bot, weapon.typeDef.styles)
                .filter { SKILL_RANGED in it.exp && it.speed > 0 }.minOfOrNull { it.speed }
                ?: return@flatMap emptySequence()
            val quantity = rounds(duration, speed)
            val self = AmmoDefinition.NO_AMMO_WEAPONS[gear.id]
            if (self != null) {
                if (ItemDefinition.ALL.get(gear.id).orElse(null)?.isStackable == true)
                    return@flatMap sequenceOf(Kit(gear.id, gear.id, duration, quantity))
                if (self.type != AmmoType.CRYSTAL_ARROW || !allowCrystal) return@flatMap emptySequence()
                val charges = crystalCharges(bot, gear.id)
                if (charges <= 0) return@flatMap emptySequence()
                if (charges >= quantity) return@flatMap sequenceOf(Kit(gear.id, null, duration, quantity))
                // The first projectile can fire immediately. Reserve a banked alternative from the earliest depletion.
                val remaining = (duration.inWholeMilliseconds - (charges - 1L) * speed * 600L).milliseconds
                return@flatMap candidates(bot, remaining, allowCrystal = false).map { backup ->
                    Kit(gear.id, null, duration, charges, backup)
                }
            }
            AmmoDefinition.ALL.values.asSequence().filter { gear.id in it.weapons }.flatMap { it.ammo.asSequence() }
                .filter { EquipmentDefinition.ALL.get(it).orElse(null)?.meetsAllRequirements(bot) == true }
                .map { Kit(gear.id, it, duration, quantity) }
        }.filter { kit ->
            kit.rounds > 0 && kit.targets.all { (id, amount) ->
                bot.totalItemAmount(id) >= amount || ItemDefinition.ALL.get(id).orElse(null)?.isTradeable == true
            }
        }

    private fun crystalCharges(bot: Bot, id: Int): Int {
        val item = (bot.inventory.asSequence() + bot.equipment.asSequence() + bot.bank.asSequence())
            .filterNotNull().firstOrNull { it.id == id } ?: return 0
        val stages = when (id) {
            4212, 4214 -> 10
            in 4215..4223 -> 4224 - id
            else -> return 0
        }
        return (stages - 1) * DegradableEquipmentHandler.CRYSTAL_ITEMS_CHARGES +
            if (item is DynamicItem) item.charges else DegradableEquipmentHandler.CRYSTAL_ITEMS_CHARGES
    }

    private fun saved(bot: Bot): Kit? {
        val values = bot.plannedRangedVisit.split(',').mapNotNull(String::toLongOrNull)
        if (values.size !in setOf(3, 5) || values[0] !in 1L..65535L || values[1] !in -1L..65535L ||
            values[2] <= 0L) return null
        val ammo = values[1].toInt().takeIf { it >= 0 }
        val backupWeapon = values.getOrNull(3)?.toInt()
        val backupAmmo = values.getOrNull(4)?.toInt()?.takeIf { it >= 0 }
        return candidates(bot, values[2].milliseconds, values[0].toInt()).firstOrNull {
            it.ammunition == ammo && it.backup?.weapon == backupWeapon && it.backup?.ammunition == backupAmmo
        }
    }

    private fun missing(bot: Bot, kit: Kit, pending: Map<Int, Long>): Map<Int, Int> =
        kit.targets.mapValues { (id, amount) ->
            (amount.toLong() - bot.totalItemAmount(id) - (pending[id] ?: 0L)).coerceAtLeast(0L).toInt()
        }.filterValues { it > 0 }

    private data class Quote(val price: Long, val coins: Long)

    private fun quote(bot: Bot, id: Int, amount: Int): Quote? {
        val purchase = BotSupplyPurchase(bot, bot.actionHandler)
        val native = purchase.shopQuote(id, amount)?.let { Quote(it.unitPrice, it.coins) }
        val market = purchase.directQuote(id, amount)?.let {
            Quote(it.unitPrice, it.coins)
        }
        val full = listOfNotNull(native, market).minByOrNull { it.coins }
        if (full != null) return full
        // Standing demand can fill over several visits. Current prices and guide value budget that stock;
        // the actual purchase still enforces the native price.
        val guide = bot.world.economy.getPrice(id).takeIf { it > 0L }
            ?: ItemDefinition.ALL.retrieve(id).value.toLong()
        val shop = BotSupplySources.reachableQuote(bot, id, amount)?.maximumUnitPrice ?: 0L
        val listed = purchase.directQuote(id, 1)?.unitPrice ?: 0L
        val price = maxOf(guide, shop, listed).takeIf { it in 1L..Int.MAX_VALUE.toLong() } ?: return null
        return Quote(price, price * amount)
    }

    private fun prices(bot: Bot, missing: Map<Int, Int>): Map<Int, Quote>? =
        missing.mapValues { (id, amount) -> quote(bot, id, amount) ?: return null }

    private fun cost(prices: Map<Int, Quote>): Long {
        var total = 0L
        for (quote in prices.values) {
            if (quote.coins > Long.MAX_VALUE - total) return Long.MAX_VALUE
            total += quote.coins
        }
        return total
    }

    private fun score(bot: Bot, kit: Kit): Int {
        val primary = BotCombatGearScore.weapon(bot, kit.weapon, purpose, SKILL_RANGED, kit.ammunition)
        val backup = kit.backup ?: return primary
        val total = kit.duration.inWholeMilliseconds.coerceAtLeast(1L)
        val reserve = backup.duration.inWholeMilliseconds.coerceAtMost(total)
        return ((primary * (total - reserve) + score(bot, backup) * reserve) / total).toInt()
    }

    /**
     * Selects a complete visit, retaining its duration and purchase targets through earning and relogs.
     */
    fun plan(bot: Bot, duration: Duration): Kit? {
        if (!BotCombatActionHandler.wantsToTrain(bot, SKILL_RANGED)) {
            bot.plannedRangedVisit = ""
            return null
        }
        val previous = saved(bot)
        val plannedDuration = previous?.duration ?: duration
        val pending = emptyMap<Int, Long>()
        val wallet = BotCashBudget.optionalCoins(bot)
        val quotes = HashMap<Pair<Int, Int>, Quote?>()
        fun estimate(kit: Kit): Long {
            val deficit = missing(bot, kit, pending)
            val price = deficit.mapValues { (id, amount) ->
                quotes.getOrPut(id to amount) { quote(bot, id, amount) } ?: return Long.MAX_VALUE
            }
            return cost(price)
        }
        if (previous != null && estimate(previous) <= wallet) {
            BotTrainingSupplies.rememberRangedSession(bot, previous.targets)
            return previous
        }
        val ranked = candidates(bot, plannedDuration).map { kit -> kit to score(bot, kit) }
            .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Kit, Int>> { it.second }
            .thenByDescending { bot.totalItemAmount(it.first.weapon) > 0 }.thenBy { it.first.weapon }
            .thenBy { it.first.ammunition ?: -1 })
            .map { it.first }.toList()
        val selected = ranked.firstOrNull { estimate(it) <= wallet }
            ?: previous
            ?: ranked.minByOrNull(::estimate)?.takeIf { estimate(it) < Long.MAX_VALUE }
            ?: return null
        bot.plannedRangedVisit = "${selected.weapon},${selected.ammunition ?: -1},${selected.duration.inWholeMilliseconds}"
        selected.backup?.let { bot.plannedRangedVisit += ",${it.weapon},${it.ammunition ?: -1}" }
        BotTrainingSupplies.rememberRangedSession(bot, selected.targets)
        return selected
    }

    /**
     * Resolves the prepared visit or a fully supplied replacement after entering or restoring the combat script.
     */
    fun stocked(bot: Bot, duration: Duration, allowCrystal: Boolean = true): CombatLoadout? =
        saved(bot)?.takeIf { it.duration >= duration && (allowCrystal || it.ammunition != null) }?.loadout(bot)
            ?: candidates(bot, duration, allowCrystal = allowCrystal)
            .filter { kit -> kit.targets.all { (id, amount) -> bot.itemTracker.count(id) >= amount } }
            .maxByOrNull { score(bot, it) }
            ?.loadout(bot)

    fun started(bot: Bot) {
        bot.plannedRangedVisit = ""
    }

    fun needsFunding(bot: Bot): Boolean {
        if (!BotCombatActionHandler.wantsToTrain(bot, SKILL_RANGED)) return false
        val kit = saved(bot) ?: return false
        val deficit = missing(bot, kit, emptyMap<Int, Long>())
        val quote = prices(bot, deficit) ?: return false
        return cost(quote) > BotCashBudget.optionalCoins(bot)
    }

    /**
     * Buys toward a funded visit through the existing price-protected purchase handler.
     * Partial fills remain owned but never admit the bot to combat.
     */
    fun acquisition(bot: Bot, kit: Kit): BotScript? {
        if (kit.loadout(bot) != null || !BotScript.ActionSafety.NON_COMBAT.allows(bot)) return null
        val pending = emptyMap<Int, Long>()
        val deficit = missing(bot, kit, pending)
        val quote = prices(bot, deficit) ?: return null
        val coins = cost(quote)
        if (coins > BotCashBudget.optionalCoins(bot) || coins > Int.MAX_VALUE) return null
        val obtainable = deficit.any { (id, _) ->
            (BotSupplySources.reachableQuote(bot, id, 1)?.maximumUnitPrice ?: Long.MAX_VALUE) <= quote.getValue(id).price ||
                (BotSupplyPurchase(bot, bot.actionHandler).directQuote(id, 1)?.unitPrice ?: Long.MAX_VALUE) <= quote.getValue(id).price
        }
        val noted = kit.targets.filter { (id, amount) ->
            bot.totalItemAmount(id) >= amount && bot.itemTracker.count(id) < amount
        }
        if (!obtainable && noted.isEmpty()) return null
        if (BotGearDemand.acquisitionDeadline(bot, SKILL_RANGED) == null) return null
        return object : DynamicBotScript(bot) {
            override suspend fun run(): Boolean {
                try {
                    if (obtainable) {
                                                val purchase = BotSupplyPurchase(bot, handler)
                        for ((id, amount) in deficit) {
                            val offer = purchase.directQuote(id, amount) ?: continue
                            if (offer.unitPrice <= quote.getValue(id).price && offer.coins <= BotCashBudget.optionalCoins(bot))
                                purchase.buy(offer) { !isPaused() && !isTerminated() && isActionSafe() }
                        }
                        val remaining = missing(bot, kit, emptyMap())
                        val remainingQuotes = prices(bot, remaining)
                        if (remainingQuotes != null && cost(remainingQuotes) <= BotCashBudget.optionalCoins(bot) &&
                            cost(remainingQuotes) <= Int.MAX_VALUE) {
                            handler.shop.obtainQuotedItems(kit.targets, cost(remainingQuotes).toInt(),
                                remainingQuotes.mapValues { it.value.price }, {}, bankSupplies = true)
                        }
                    }
                    if (noted.isNotEmpty() && handler.banking.travelToBankOpen()) {
                        for ((id, _) in noted) {
                            val note = ItemDefinition.ALL.retrieve(id).notedId.orElse(-1)
                            val quantity = if (note >= 0) bot.inventory.computeAmountForId(note) else 0
                            if (quantity > 0) handler.banking.deposit(Item(note, quantity))
                        }
                    }
                } finally {
                    BotGearDemand.acquisitionFinished(bot, SKILL_RANGED, kit.loadout(bot) != null)
                }
                return true
            }
        }
    }
}
