package api.bot.action

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatThreat.Context
import api.bot.action.eating.MonsterMemory
import api.bot.webwalk.plan.ArmedGround
import api.bot.webwalk.plan.AvoidedGround
import api.bot.webwalk.plan.BankItems
import api.bot.webwalk.plan.WebWalkPlan
import api.bot.zone.Zone
import api.predef.*
import engine.spawn.PersistentNpc
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.NpcCombatDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Equipment.EquipmentBonus
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggression
import io.luna.game.model.mob.NpcAggressionProfile.NpcAggressionPolicy
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotEmotion
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import io.luna.game.model.mob.bot.memory.BotKnowHowMemory.Kind
import kotlin.math.floor

/**
 * What a bot does about the monsters that attack on sight on its way between places, once their kind has killed it.
 *
 * The monsters are found from the spawns when they load, with the ground each can reach: as far as it wanders, and
 * then as far as it looks for players to attack. For each kind that has killed it, a bot weighs a fight at full health
 * without food, with what it wears and with the best melee weapon it owns:
 *
 * - It wins easily as it is: nothing changes.
 * - It could win with its best weapon: a walk over that kind's ground goes by the bank for the weapon when the bot
 *   doesn't carry it, the bot wields it and takes a little food if it carries none, and it fights the kind off on the
 *   road (see [armedGround]).
 * - It can't win, and still fears the kind ([BotEmotion.RUN_FROM_KILLER]): the planner takes it around that kind's
 *   ground when there is another way, such as a ship or a teleport (see [avoidedGround]).
 *
 * A bot walking over any of that ground walks up to it and runs through it, so that it has the energy to (see
 * [dangerGround]). A monster that attacks a walking bot is fought off unless it is a threat or one of a feared kind the
 * bot can't beat, which the bot runs on past instead (see [fightsOnRoad]).
 *
 * @author TheLining
 */
object BotRoadDanger {

    /**
     * A monster that attacks on sight.
     *
     * @property npc The monster, as it spawned.
     * @property kind Its kind.
     * @property spot The ground it can reach.
     * @property maxCombat The highest combat level it attacks.
     * @property poisonous Whether its hits poison.
     * @property zone Where it spawned, or `null` outside the zones.
     */
    class Lurker(val npc: PersistentNpc, val kind: Kind, val spot: AvoidedGround.Spot, val maxCombat: Int,
                 val poisonous: Boolean, val zone: Zone?)

    /**
     * How a fight with a kind of monster would go for a bot.
     */
    private enum class Verdict {

        /**
         * It wins easily with what it wears.
         */
        EASY,

        /**
         * It wins with its best weapon.
         */
        ARMED,

        /**
         * It can't win.
         */
        BEYOND
    }

    /**
     * What a bot has learned about the monsters on the roads, worked out at [tick] for the [combat] level and the
     * [wielded] weapon it had then.
     *
     * @property armed The ground of the kinds it could beat with [weapon].
     * @property avoided The ground of the feared kinds it can't beat.
     * @property danger The ground of every kind that has killed it and that it doesn't beat easily.
     * @property weapon The best melee weapon it owns for [armed], or `null` if it wields it already.
     * @property armedKinds The kinds of [armed], for the log.
     */
    private class View(val tick: Long, val combat: Int, val wielded: Int, val armed: AvoidedGround,
                       val avoided: AvoidedGround, val danger: AvoidedGround, val weapon: Int?,
                       val armedKinds: List<Kind>)

    /**
     * The view of a bot before the spawns have loaded.
     */
    private val NO_VIEW = View(0, 0, -1, AvoidedGround.NONE, AvoidedGround.NONE, AvoidedGround.NONE, null, emptyList())

    /**
     * How long, in ticks, a bot's [View] holds. A trip takes several snapshots of the bot within a tick or two.
     */
    private const val VIEW_TICKS = 10

    /**
     * The score of [BotCombatThreat.assess] at or under which a bot wins a fight easily, half of what makes a fight a
     * threat when it recovers.
     */
    private const val EASY_SCORE = 0.4

    /**
     * How much food a bot takes for a walk where it fights.
     */
    private const val ROAD_FOOD = 4

    /**
     * The attack bonuses of melee.
     */
    private val MELEE = setOf(EquipmentBonus.STAB_ATTACK, EquipmentBonus.SLASH_ATTACK, EquipmentBonus.CRUSH_ATTACK)

    /**
     * The monsters that attack on sight, found from the spawns when they load.
     */
    @Volatile
    var lurkers: List<Lurker> = emptyList()
        private set

    /**
     * The [lurkers] of each kind.
     */
    @Volatile
    private var kinds: Map<Kind, List<Lurker>> = emptyMap()

    /**
     * The view of each bot, kept for [VIEW_TICKS].
     */
    private var Bot.roadView by Attr.nullableObj(View::class)

    /**
     * Finds the monsters that attack on sight, and how far each can reach from its spawn: as far as it wanders, and
     * then as far as it looks for players to attack.
     *
     * @param loaded Every spawn.
     */
    fun installSpawns(loaded: Collection<PersistentNpc>) {
        val found = loaded.mapNotNull { npc ->
            val policy = npc.combatDef().aggression?.policy ?: return@mapNotNull null
            val reach = NpcAggression.radius(policy) + (npc.wanderingRadius ?: 0)
            val maxCombat = if (policy == NpcAggressionPolicy.COMBAT_LEVEL) npc.def().combatLevel * 2 else Int.MAX_VALUE
            Lurker(npc, MonsterMemory.kind(npc), AvoidedGround.Spot(npc.basePosition, reach), maxCombat,
                   npc.combatDef().isPoisonous, Zone.of(npc))
        }
        lurkers = found
        kinds = found.groupBy { it.kind }
        BotJungleCure.forgetGrounds()
        logger.info("Found ${found.size} monster spawns that attack on sight, of ${kinds.size} kinds.")
    }

    /**
     * The ground a bot walks around when it can: the reach of the feared kinds it can't beat that would attack it, and
     * of the jungle's poisonous monsters for a bot that knows their poison and carries no cure (see [BotJungleCure]).
     */
    fun avoidedGround(bot: Bot): AvoidedGround = BotJungleCure.avoidedGround(bot) + view(bot).avoided

    /**
     * The ground where a bot fights what attacks it, and the weapon it fetches for that: the one it carries, or with
     * [bank] the one in its bank, unless it wields it already.
     *
     * @param bank The items of the bank that the trip may withdraw, or `null` for none.
     */
    fun armedGround(bot: Bot, bank: BankItems?): ArmedGround {
        val view = view(bot)
        if (view.armed.isEmpty) {
            return ArmedGround.NONE
        }
        val weapon = view.weapon?.takeIf { it in bot.inventory || bank != null && bank.amount(it) > 0 }
        return ArmedGround(view.armed, weapon)
    }

    /**
     * The weapon a bot would fetch from its bank for a walk where it fights, or `null` if it carries or wields it.
     */
    fun bankedWeapon(bot: Bot): Int? = view(bot).weapon?.takeIf { it !in bot.inventory }

    /**
     * The ground a bot runs through and saves its run energy for: the reach of every kind that has killed it that it
     * doesn't beat easily, and of the jungle's poisonous monsters while it avoids them.
     */
    fun dangerGround(bot: Bot): AvoidedGround = BotJungleCure.avoidedGround(bot) + view(bot).danger

    /**
     * Wields the weapon the bot carries for a walk where it fights, if [plan] walks there. Must be called from a bot
     * script.
     */
    suspend fun arm(bot: Bot, plan: WebWalkPlan) {
        val view = view(bot)
        val weapon = view.weapon ?: return
        if (weapon !in bot.inventory || !ArmedGround(view.armed, weapon).crossedBy(plan)) {
            return
        }
        if (bot.actionHandler.equipment.equip(weapon)) {
            bot.log("Wielded ${itemName(weapon)} for the walk past ${describe(view.armedKinds)}.")
        }
    }

    /**
     * Takes a little food from the open bank for a walk where the bot fights, if [plan] walks there and it carries
     * none. Must be called from a bot script.
     */
    suspend fun packFood(bot: Bot, plan: WebWalkPlan) {
        val view = view(bot)
        if (!bot.bank.isOpen || bot.actionHandler.inventory.hasAnyFood() ||
            !ArmedGround(view.armed, null).crossedBy(plan)) {
            return
        }
        if (bot.actionHandler.banking.withdrawAnyFood(ROAD_FOOD)) {
            bot.log("Packed food for the walk past ${describe(view.armedKinds)}.")
        }
    }

    /**
     * Decides whether a bot on a walk fights off [npc], which is attacking it. It doesn't if it never fights, if the
     * fight is a threat, or if one of [npc]'s kind killed it before and it can't beat [npc] with what it wears. A bot
     * that doesn't fight runs on (see [runOn]).
     *
     * @return `true` to fight.
     */
    fun fightsOnRoad(bot: Bot, npc: Npc): Boolean {
        val combat = bot.actionHandler.combat
        val why = when {
            bot.personality.type == PersonalityTemplateType.SKILLER || !npc.combat.isAttackable ->
                "the bot doesn't fight"
            combat.isThreat(npc) -> "it is a threat"
            bot.memory.knowHow.respect(MonsterMemory.kind(npc)) >= BotEmotion.RUN_FROM_KILLER &&
                combat.isThreat(npc, Context.RECOVERY) -> "one of its kind killed the bot before"
            else -> null
        }
        bot.log(if (why == null) "Fighting off $npc on the road." else "Running on past $npc on the road: $why.")
        return why == null
    }

    /**
     * Keeps a bot that runs on past an attacker running while it has the energy. It keeps walking, and the eating
     * reflex looks after its hitpoints.
     */
    fun runOn(bot: Bot) {
        if (bot.runEnergy >= 1.0 && !bot.walking.isRunning) {
            bot.walking.isRunning = true
        }
    }

    /**
     * Returns the bot's view, worked out again once it is [VIEW_TICKS] old or the bot's combat level or weapon changed.
     */
    private fun view(bot: Bot): View {
        if (kinds.isEmpty()) {
            return NO_VIEW
        }
        val tick = world.currentTick
        val wielded = bot.equipment.computeIdForIndex(Equipment.WEAPON)
        val held = bot.roadView
        if (held != null && tick - held.tick in 0 until VIEW_TICKS && held.combat == bot.combatLevel &&
            held.wielded == wielded) {
            return held
        }
        return look(bot, tick, wielded).also { bot.roadView = it }
    }

    /**
     * Weighs every kind that has killed the bot and attacks on sight.
     */
    private fun look(bot: Bot, tick: Long, wielded: Int): View {
        val combat = bot.combatLevel
        val knowHow = bot.memory.knowHow
        val armed = ArrayList<AvoidedGround.Spot>()
        val avoided = ArrayList<AvoidedGround.Spot>()
        val danger = ArrayList<AvoidedGround.Spot>()
        val armedKinds = ArrayList<Kind>()
        var weapon: Int? = null
        var hardest = -1.0
        val owned by lazy { ownedWeapons(bot) }
        for (seen in knowHow.monsters()) {
            if (seen.deaths() <= 0) {
                continue
            }
            val spots = kinds[seen.kind()]?.filter { combat <= it.maxCombat }?.map { it.spot }
            if (spots.isNullOrEmpty()) {
                continue
            }
            val npc = kinds.getValue(seen.kind()).first().npc
            val now = bot.actionHandler.combat.assessThreat(npc, Context.RECOVERY)
            val (verdict, best) = weigh(bot, npc, now) { owned }
            if (verdict == Verdict.EASY) {
                continue
            }
            danger += spots
            if (verdict == Verdict.ARMED) {
                armed += spots
                armedKinds += seen.kind()
                // One weapon is wielded for the whole walk: the best against the hardest of the kinds.
                if (now.score > hardest) {
                    hardest = now.score
                    weapon = best.takeIf { it != wielded }
                }
            } else if (knowHow.respect(seen.kind()) >= BotEmotion.RUN_FROM_KILLER) {
                avoided += spots
            }
        }
        fun ground(spots: List<AvoidedGround.Spot>) = if (spots.isEmpty()) AvoidedGround.NONE else AvoidedGround(spots)
        return View(tick, combat, wielded, ground(armed), ground(avoided), ground(danger), weapon, armedKinds)
    }

    /**
     * Weighs a fight with [npc] at full health without food.
     *
     * @param now The fight with what the bot wears.
     * @param owned The melee weapons the bot owns and can wield.
     * @return The verdict, and the bot's best weapon against [npc] for [Verdict.ARMED].
     */
    private fun weigh(bot: Bot, npc: Npc, now: BotCombatThreat.Assessment,
                      owned: () -> List<Int>): Pair<Verdict, Int?> {
        if (bot.personality.type == PersonalityTemplateType.SKILLER) {
            return Verdict.BEYOND to null
        }
        if (now.score <= EASY_SCORE) {
            return Verdict.EASY to null
        }
        val best = owned().maxByOrNull { meleeDamage(bot, npc, it) }
        val armedScore = best?.let { minOf(now.score, scoreWith(bot, npc, now, it)) } ?: now.score
        return if (armedScore < Context.RECOVERY.threshold) Verdict.ARMED to best else Verdict.BEYOND to null
    }

    /**
     * The score of [BotCombatThreat.assess] at full health without food, with [weapon] wielded instead of what the bot
     * wields now.
     *
     * @param now The fight with what the bot wears.
     */
    private fun scoreWith(bot: Bot, npc: Npc, now: BotCombatThreat.Assessment, weapon: Int): Double {
        val outgoing = meleeDamage(bot, npc, weapon)
        if (outgoing <= 0.0) {
            return now.score
        }
        val health = bot.totalHealth.coerceAtLeast(1).toDouble()
        val allowance = 1.0 + (if (npc.isBoss) 0.15 else 0.0) + (if (now.uncertain) 0.15 else 0.0)
        val sustained = now.incomingDamagePerTick * npc.totalHealth.coerceAtLeast(1) / outgoing / health
        val burst = 2.0 * now.maximumIncomingHit / health
        return (maxOf(sustained, burst) * allowance).coerceIn(0.0, 100.0)
    }

    /**
     * Estimates the melee damage a tick the bot deals [npc] with [weapon] in place of what it wields, by the game's
     * formulas with its levels and the best of the weapon's styles it may train with.
     */
    private fun meleeDamage(bot: Bot, npc: Npc, weapon: Int): Double {
        val npcDef = NpcCombatDefinition.ALL.get(npc.id).orElse(null) ?: return 0.0
        val styles = WeaponDefinition.ALL.get(weapon).orElse(null)?.typeDef?.styles ?: return 0.0
        val wielded = EquipmentDefinition.ALL.get(bot.equipment.computeIdForIndex(Equipment.WEAPON)).orElse(null)
        val swapped = EquipmentDefinition.ALL.get(weapon).orElse(null) ?: return 0.0
        fun bonus(type: EquipmentBonus) =
            bot.equipment.getBonus(type) - (wielded?.getBonus(type.index) ?: 0) + swapped.getBonus(type.index)
        val strength = bot.skill(Skill.STRENGTH).staticLevel
        val maximum = floor(0.5 + (strength + 8.0) * (bonus(EquipmentBonus.STRENGTH) + 64.0).coerceAtLeast(0.0) / 640.0)
            .coerceAtLeast(1.0)
        val attackLevel = bot.skill(Skill.ATTACK).staticLevel + 8.0
        val defenceLevel = npc.skill(Skill.DEFENCE).staticLevel + 9.0
        val usable = BotCombatActionHandler.allowedStyles(bot, styles).ifEmpty { styles }.filter { it.bonus in MELEE }
        return usable.maxOfOrNull { style ->
            val attack = attackLevel * (bonus(style.bonus) + 64.0).coerceAtLeast(0.0)
            val defence = defenceLevel * (npcDef.getMatchingDefenceBonus(style.bonus) + 64.0).coerceAtLeast(0.0)
            val chance = if (attack > defence) 1.0 - (defence + 2) / (2 * (attack + 1))
                else attack / (2 * (defence + 1))
            chance.coerceIn(0.0, 1.0) * maximum / (2.0 * style.speed.coerceIn(1, 20))
        } ?: 0.0
    }

    /**
     * The melee weapons the bot owns, carried, worn or banked, that it can wield.
     */
    private fun ownedWeapons(bot: Bot): List<Int> =
        (bot.inventory.asSequence() + bot.equipment.asSequence() + bot.bank.asSequence())
            .filterNotNull().map { it.id }.distinct().filter { id ->
                val definition = EquipmentDefinition.ALL.get(id).orElse(null)
                definition != null && definition.index == Equipment.WEAPON && definition.meetsAllRequirements(bot) &&
                    WeaponDefinition.ALL.get(id).orElse(null)?.typeDef?.styles?.any { it.bonus in MELEE } == true
            }.toList()

    /**
     * Names kinds for the log.
     */
    private fun describe(kinds: List<Kind>): String = kinds.joinToString { it.name() }
}
