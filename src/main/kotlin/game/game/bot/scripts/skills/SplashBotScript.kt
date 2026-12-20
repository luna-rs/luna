package game.bot.scripts.skills

import engine.bot.coordinator.skill.MagicScriptFactory

import api.bot.bank.Supply.WhenNone
import api.bot.action.BotCombatActionHandler
import api.bot.action.CombatLoadout
import api.bot.action.MagicOnlyCombat
import api.bot.action.MagicSupplyPreparation
import api.bot.action.MagicSpellPolicy
import api.bot.action.BotSupplySources
import api.bot.action.trading.BotCashBudget
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTradePurpose
import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.naturalDelay
import api.bot.bank.TripKit
import api.bot.bank.Supplies
import api.bot.bank.Supply
import api.bot.script.ZonedBotScript
import api.bot.script.ZonedBotScript.Companion.ZonedBotScriptData
import api.bot.webwalk.plan.BankAccess
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.*
import com.google.gson.JsonObject
import engine.bot.gear.BotGearLocator
import engine.bot.gear.BotGearSelector
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import io.luna.game.model.def.CombatSpellDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment.AMMUNITION
import io.luna.game.model.item.Equipment.EquipmentBonus.MAGIC_ATTACK
import io.luna.game.model.item.Equipment.SHIELD
import io.luna.game.model.item.Equipment.WEAPON
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.CombatStance
import io.luna.game.model.mob.combat.Weapon
import io.luna.game.model.mob.combat.attack.CombatAttack
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Trains with native failed casts and an equipment-validated Magic attack bonus of at most -64.
 * Missing armour and duration-sized rune batches use normal wanted-item acquisition. Low-level accounts
 * manually cast without a staff when its positive bonus would prevent guaranteed splashes.
 * New sessions run for one to six hours, with banking and bounded replenishment when supplies run out.
 *
 * @author lare96
 */
class SplashBotScript(bot: Bot, duration: Duration = rand(60, 360).minutes,
                      zones: MutableList<SubZone> = SPLASH_ZONES.toMutableList()) :
    ZonedBotScript(bot, duration, zones), MagicOnlyCombat {

    override val actionSafety = ActionSafety.COMBAT
    override val magicOnly = true
    override val allowsCombatResponse = false
    override val allowsGoalExtension = false
    private var spell: CombatSpellDefinition? = null
    private var usingStaff: Int? = null
    private var splashEquipment: Array<Int?>? = null
    private val supplies = MagicSupplyPreparation(bot)
    private var searchingZone: SubZone? = null
    private var searchStartedAt: Long? = null
    private var started = false
    private var runeBatchCasts = 0

    companion object {
        private const val CAST_MILLIS = 3_000L
        private const val MAX_BATCH_CASTS = 7_200
        private const val MIN_PREFERRED_CASTS = 100

        /**
         * How many pieces of food a splashing bot takes along.
         */
        private const val SPLASH_FOOD = 3
        const val MAX_SPLASH_MAGIC_BONUS = -64
        private const val RAT = 47
        private const val LESSER_DEMON = 82
        private const val CAST_RANGE = 10
        private val RAT_ZONES = listOf(SubZone.LUMBRIDGE_COURTYARD_RATS, SubZone.LUMBRIDGE_WEST_RATS,
            SubZone.RIMMINGTON_RATS, SubZone.DRAYNOR_SEWER_RATS, SubZone.VARROCK_SEWER_RATS)
        private val SPLASH_ZONES = RAT_ZONES + SubZone.WIZARDS_TOWER_SPLASHING
        private val ORIGINAL_ZONES = setOf(SubZone.LUMBRIDGE_COURTYARD_RATS, SubZone.WIZARDS_TOWER_SPLASHING)
        private val STARTER_ARMOUR = setOf(1155, 1117, 1075, 1189)
        /**
         * Budgets one cast per native five-tick attack cycle, up to six hours of continuous work.
         */
        internal fun castsFor(duration: Duration): Int =
            ((duration.inWholeMilliseconds + CAST_MILLIS - 1) / CAST_MILLIS)
                .coerceIn(1, MAX_BATCH_CASTS.toLong()).toInt()

        private var Bot.splashSessions by Attr.long().persist("splash_sessions")
        private var Bot.splashCasts by Attr.long().persist("splash_casts")
        private val SPLASH_SPELLS = listOf(
            CombatSpell.WIND_STRIKE, CombatSpell.WATER_STRIKE, CombatSpell.EARTH_STRIKE, CombatSpell.FIRE_STRIKE,
            CombatSpell.WIND_BOLT, CombatSpell.WATER_BOLT, CombatSpell.EARTH_BOLT, CombatSpell.FIRE_BOLT,
            CombatSpell.WIND_BLAST, CombatSpell.WATER_BLAST, CombatSpell.EARTH_BLAST, CombatSpell.FIRE_BLAST,
            CombatSpell.WIND_WAVE, CombatSpell.WATER_WAVE, CombatSpell.EARTH_WAVE, CombatSpell.FIRE_WAVE)

        /**
         * Estimates funded casts after allowing for the cost of any missing starter armour.
         */
        internal fun availableCasts(bot: Bot): Int {
            val outfit = chooseEquipment(bot)
            if (outfit == null) {
                var remaining = BotCashBudget.optionalCoins(bot)
                for (id in STARTER_ARMOUR) {
                    if (bot.itemTracker.contains(id)) continue
                    val quote = BotSupplySources.reachableQuote(bot, id, 1) ?: return 0
                    if (quote.quantity < 1 || quote.totalCoins > remaining) return 0
                    remaining -= quote.totalCoins
                }
            }
            val supplies = MagicSupplyPreparation(bot)
            return SPLASH_SPELLS.asSequence().map { it.def }
                .filter { it.level <= bot.magic.level }
                .maxOfOrNull { supplies.affordableCasts(it, outfit?.get(WEAPON)) } ?: 0
        }

        /**
         * Finds a wearable splash outfit among owned items. A staff is preferred when the total still
         * guarantees a miss. Ordinary bronze armour can qualify for unarmed manual casting.
         */
        internal fun chooseEquipment(bot: Bot): Array<Int?>? {
            val owned = bot.itemTracker
            val gear = BotGearSelector.ALL_GEAR.value
            val equipment = arrayOfNulls<Int>(14)
            for (slot in equipment.indices) {
                if (slot == WEAPON || slot == AMMUNITION) continue
                equipment[slot] = gear[slot].asSequence().map { it.id }
                    .filter { it in owned }
                    .filter { equipDef(it).index == slot && equipDef(it).getBonus(MAGIC_ATTACK.index) < 0 }
                    .filter { equipDef(it).meetsAllRequirements(bot) }
                    .minByOrNull { equipDef(it).getBonus(MAGIC_ATTACK.index) }
            }

            val shield = equipment[SHIELD]
            val staves = gear[WEAPON].asSequence().map { it.id }
                .filter { it in owned && WeaponDefinition.ALL[it].orElse(null)?.type == Weapon.STAFF }
                .filter { equipDef(it).meetsAllRequirements(bot) }
            for (staff in staves + sequenceOf(null)) {
                equipment[WEAPON] = staff
                equipment[SHIELD] = if (staff != null && equipDef(staff).isTwoHanded) null else shield
                val magicBonus = equipment.filterNotNull().sumOf { equipDef(it).getBonus(MAGIC_ATTACK.index) }
                if (magicBonus <= MAX_SPLASH_MAGIC_BONUS) return equipment
            }
            return null
        }

        /**
         * Retains the session and interrupted shopping deadline through logout or restart.
         *
         * @author lare96
         */
        class SplashData : ZonedBotScriptData() {
            var supplyDeadline = 0L
            var supplyInterruptedAt = 0L
            var started = false
            override fun load(data: JsonObject) {
                super.load(data)
                if (zones.isEmpty() || zones.any { it !in SPLASH_ZONES } || zones.toSet() == ORIGINAL_ZONES) {
                    zones = SPLASH_ZONES.toMutableList()
                }
                supplyDeadline = data.get("supply_deadline")?.asLong ?: 0L
                supplyInterruptedAt = data.get("supply_interrupted_at")?.asLong ?: 0L
                started = data.get("started")?.asBoolean ?: false
            }
            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("supply_deadline", supplyDeadline)
                data.addProperty("supply_interrupted_at", supplyInterruptedAt)
                data.addProperty("started", started)
            }
        }
    }

    constructor(bot: Bot, data: SplashData) : this(bot, data.duration, data.zones) {
        supplies.deadline = data.supplyDeadline
        supplies.interruptedAt = data.supplyInterruptedAt
        started = data.started
    }

    override suspend fun onInit(resumed: Boolean): Boolean {
        clearCombat()
        if (!BotCombatActionHandler.wantsToTrain(bot, SKILL_MAGIC)) return false
        if (!handler.combat.switchSpellbook(Spellbook.REGULAR)) return false
        var equipment = chooseEquipment(bot)
        if (equipment == null) {
            val missing = STARTER_ARMOUR.filter { id ->
                val definition = equipDef(id)
                BotGearSelector.ALL_GEAR.value[definition.index].none { candidate ->
                    candidate.id in bot.itemTracker && equipDef(candidate.id).meetsAllRequirements(bot) &&
                        equipDef(candidate.id).getBonus(MAGIC_ATTACK.index) <= definition.getBonus(MAGIC_ATTACK.index)
                }
            }
            if (!supplies.obtain(missing.associateWith { 1 })) return false
            equipment = chooseEquipment(bot) ?: return false
        }
        splashEquipment = equipment
        usingStaff = equipment[WEAPON]
        spell = ownedSpell(false)
        if (resumed) {
            if (!validEquipment() && !BotGearLocator(bot, equipment.copyOf(), clearUnselected = true).locateAndEquip()) return false
            bankToPrepare("setting up again after resuming")
        }
        return true
    }

    override suspend fun equipment(): BotGearLocator? = splashEquipment?.let { BotGearLocator(bot, it.copyOf(), clearUnselected = true) }
    override suspend fun onEquipmentFailed(equipmentLocator: BotGearLocator) { stop() }

    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean =
        handler.webWalkTo(zone.inside, bank = bank)

    override suspend fun onBankOpen(initial: Boolean) {
        clearCombat()
        if (!validEquipment() || !prepareRunes()) {
            if (!isPaused()) stop()
            return
        }
        if (!bot.bank.isOpen && !handler.banking.travelToBankOpen()) { stop(); return }
        handler.banking.clickBankingMode(false)
        val selected = spell ?: return
        for ((id, amount) in CombatLoadout.runeCosts(selected, usingStaff)) {
            val missing = (amount * runeBatchCasts - bot.inventory.computeAmountForId(id))
                .coerceIn(0, bot.bank.computeAmountForId(id))
            if (missing > 0) handler.banking.withdraw(Item(id, missing))
        }
        if (bot.combat.stance == CombatStance.DEFENSIVE) {
            val style = bot.combat.weapon.typeDef.styles.firstOrNull { it.stance != CombatStance.DEFENSIVE }
                ?: run { stop(); return }
            bot.combat.weapon.changeStyle(style.button)
        }
        if (!hasRunes(selected, inventoryOnly = true) || usingStaff != null && !handler.combat.setAutocastSpell(selected)) {
            stop()
            return
        }
        if (!started) {
            bot.splashSessions = (bot.splashSessions + 1).coerceAtLeast(bot.splashSessions)
            started = true
        }
    }

    override suspend fun executeInZone(): Boolean {
        if (!BotCombatActionHandler.wantsToTrain(bot, SKILL_MAGIC) || !validEquipment()) { stop(); return true }
        val available = spell?.takeIf { hasRunes(it, inventoryOnly = true) } ?: ownedSpell(true)
        if (available == null) {
            clearCombat()
            // A spell can fail for more than its runes, and a trip for runes the bot has would be dropped.
            bankFor(*runeSupplies().filter { it.isShort(bot) }.toTypedArray())
            return true
        }
        spell = available
        if (usingStaff != null && (!bot.combat.magic.isAutocasting || bot.combat.magic.autocastSpell != available)) {
            if (!handler.combat.setAutocastSpell(available)) { stop(); return true }
        }
        val zone = activeZone ?: return false
        if (searchingZone != zone) {
            searchingZone = zone
            searchStartedAt = null
        }
        val current = bot.combat.target
        if (usingStaff != null && current is Npc && canSplash(current, zone) && bot.combat.inCombat()) return true
        val target = world.locator.findNpcs(bot, CAST_RANGE) { canSplash(it, zone) }
            .minByOrNull { bot.position.computeLongestDistance(it.position) }
        if (target == null) {
            bot.combat.target = null
            val now = System.nanoTime()
            val started = searchStartedAt ?: now.also { searchStartedAt = it }
            if (now - started >= 180.seconds.inWholeNanoseconds) return false
            if (zone in RAT_ZONES && !bot.combat.inCombat()) {
                val next = world.locator.findNpcs(zone.area.centerPosition, zone.area.tileRadius) {
                    matchesTarget(it, zone) && it.isAlive && it.combat.isAttackable &&
                        bot.combat.checkMultiCombat(it)
                }.filter { !bot.isWithinDistance(it, CAST_RANGE) ||
                    !world.collisionManager.raycast(bot.position, it.position) }
                    .minByOrNull { bot.position.computeLongestDistance(it.position) }
                if (next != null) handler.webWalkTo(next.position, radius = 2, bank = BankAccess.NONE)
            }
            return true
        }
        searchStartedAt = null
        if (usingStaff == null && !handler.combat.selectAndUseSpell(available.spell)) return true
        bot.combat.attack(target)
        bot.naturalDelay()
        return true
    }

    /**
     * The selected spell's runes stay in the inventory at the bank instead of being put away and taken out again.
     * [onBankOpen] still withdraws them. When the bank holds too few for a cast the bot buys them where it stands, as
     * it would at the bank, and stops if it can't. Three pieces of food come along when the bank has them.
     */
    override fun tripKit(): TripKit? {
        if (spell == null) return null
        return TripKit(runeSupplies() + Supplies.food(fill = SPLASH_FOOD, required = false))
    }

    private fun runeSupplies(): List<Supply> {
        val costs = CombatLoadout.runeCosts(spell ?: return emptyList(), usingStaff)
        return Supplies.runes(costs, runeBatchCasts) {
            WhenNone.Do {
                // Runes counted as owned but neither carried nor banked would only send the bot back here.
                if (!prepareRunes() || !runesAtHand()) stop()
            }
        }
    }

    /**
     * Whether the bot carries or banks the runes for one cast of the spell it settled on, which [prepareRunes] may
     * change.
     */
    private fun runesAtHand(): Boolean {
        val selected = spell ?: return false
        return CombatLoadout.runeCosts(selected, usingStaff).all { (id, amount) ->
            bot.inventory.computeAmountForId(id) >= amount || id in bot.bank
        }
    }

    override fun onPaused() {
        searchStartedAt = null
        clearCombat()
    }
    override suspend fun finish() {
        clearCombat()
        if (!started && !isPaused() && bot.isAlive && trainingGoal == SKILL_MAGIC && remainingDuration() > Duration.ZERO) {
            MagicScriptFactory.afterFailedSplash(bot, remainingDuration())?.let { bot.scriptStack.softPushHead(it) }
        }
    }

    override fun permitsMagicAttack(attack: CombatAttack<*>): Boolean {
        val ready = validEquipment() && BotCombatActionHandler.isNativeMagicAttack(bot, attack)
        if (!ready) {
            clearCombat()
            bankToPrepare("not set up for a magic attack")
        }
        return ready
    }

    override fun onMagicCast() {
        bot.splashCasts = (bot.splashCasts + 1).coerceAtLeast(bot.splashCasts)
    }

    override fun snapshot(): SplashData = SplashData().also {
        it.duration = remainingDuration()
        it.zones = originalZones.toMutableList()
        it.supplyDeadline = supplies.deadline
        it.supplyInterruptedAt = supplies.interruptedAt
        it.started = started
    }

    private fun clearCombat() {
        bot.combat.target = null
        bot.combat.autoRetaliateTarget = null
        bot.combat.setFirstAttack(null)
        val magic = bot.combat.magic
        magic.isAutocasting = false
        magic.autocastSpell = CombatSpellDefinition.NONE
        magic.selectedSpell = CombatSpellDefinition.NONE
        magic.refreshAutocast()
    }

    private fun validEquipment(): Boolean = splashEquipment != null &&
        bot.equipment.weapon?.id == usingStaff && bot.equipment.getBonus(MAGIC_ATTACK) <= MAX_SPLASH_MAGIC_BONUS

    private fun spells() = SPLASH_SPELLS.asSequence().map { it.def }
        .filter { it.spellbook == bot.spellbook && bot.magic.level >= it.level }

    private fun affordableCasts(selected: CombatSpellDefinition, desired: Int, budget: Long): Int {
        val costs = CombatLoadout.runeCosts(selected, usingStaff)
        val prices = costs.mapValues { (id, _) -> world.economy.getPrice(id).coerceAtLeast(1) }
        val stock = costs.mapValues { (id, _) -> bot.totalItemAmount(id) }
        var low = 0
        var high = desired
        while (low < high) {
            val middle = (low + high + 1) / 2
            val price = costs.entries.sumOf { (id, amount) ->
                (amount * middle - stock.getValue(id)).coerceAtLeast(0).toDouble() * prices.getValue(id)
            }
            if (price <= budget.toDouble()) low = middle else high = middle - 1
        }
        return low
    }

    private suspend fun prepareRunes(): Boolean {
        val desired = castsFor(remainingDuration())
        val cash = bot.inventory.computeAmountForId(995).toLong() + bot.bank.computeAmountForId(995)
        val budget = minOf(BotCashBudget.optionalCoins(bot),
            (cash * BotTradeIntentions.budgetFraction(bot, BotTradePurpose.BUY)).toLong())
        val options = spells().map { it to affordableCasts(it, desired, budget) }.filter { it.second > 0 }.toList()
        val preferred = options.filter { it.second >= minOf(MIN_PREFERRED_CASTS, desired) }.ifEmpty { options }
        val plan = preferred.maxByOrNull { (selected, casts) ->
            val score = MagicSpellPolicy.trainingScore(bot, selected, usingStaff, splash = true)
            if (bot.personality.isDextrous) score else score * (casts.toDouble() / desired).coerceAtLeast(0.1)
        }
        if (plan != null) {
            val (selected, casts) = plan
            val costs = CombatLoadout.runeCosts(selected, usingStaff)
            spell = selected
            runeBatchCasts = casts
            if (supplies.obtain(costs.mapValues { it.value * casts }, costs, replenish = true)) {
                runeBatchCasts = minOf(casts, costs.minOf { (id, amount) -> bot.totalItemAmount(id) / amount })
                return runeBatchCasts > 0
            }
        }
        // If shopping could not supply the plan, use the best remaining physical stock.
        val fallback = ownedSpell(false) ?: return false
        spell = fallback
        runeBatchCasts = minOf(desired, CombatLoadout.runeCosts(fallback, usingStaff).minOf { (id, amount) ->
            bot.totalItemAmount(id) / amount
        })
        return runeBatchCasts > 0
    }

    private fun hasRunes(selected: CombatSpellDefinition, inventoryOnly: Boolean): Boolean =
        CombatLoadout.runeCosts(selected, usingStaff).all { (id, amount) ->
            (if (inventoryOnly) bot.inventory.computeAmountForId(id) else bot.totalItemAmount(id)) >= amount
        }

    private fun ownedSpell(inventoryOnly: Boolean): CombatSpellDefinition? = spells()
        .filter { hasRunes(it, inventoryOnly) }
        .maxByOrNull { MagicSpellPolicy.trainingScore(bot, it, usingStaff, splash = true) }

    private fun matchesTarget(npc: Npc, zone: SubZone): Boolean = npc.position in zone.area && when (zone) {
        in RAT_ZONES -> npc.id == RAT && npc.combatLevel == 1
        SubZone.WIZARDS_TOWER_SPLASHING -> npc.id == LESSER_DEMON
        else -> false
    }

    private fun canSplash(npc: Npc, zone: SubZone): Boolean {
        return matchesTarget(npc, zone) && npc.isAlive && npc.combat.isAttackable &&
            bot.isWithinDistance(npc, CAST_RANGE) && world.collisionManager.raycast(bot.position, npc.position) &&
            bot.combat.checkMultiCombat(npc)
    }
}
