package api.bot.action

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatThreat.Context
import api.bot.action.eating.MonsterMemory
import api.bot.webwalk.plan.AvoidedGround
import api.bot.zone.Zone
import api.predef.*
import engine.spawn.PersistentNpc
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggression
import io.luna.game.model.mob.NpcAggressionProfile.NpcAggressionPolicy
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotEmotion
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import io.luna.game.model.mob.bot.memory.BotKnowHowMemory.Kind
import io.luna.util.RandomUtils

/**
 * What a bot does about the monsters that attack on sight on its way between places.
 *
 * A bot on a walk keeps walking when something attacks it, the way most players do: it runs if it has the energy, and
 * eats as it walks. It only stops to fight a lone monster that isn't a threat, of a kind that never killed it, and only
 * now and then (see [fightsOnRoad]). Monsters on the roads come in packs, and a bot that stops for one is caught by the
 * rest.
 *
 * The monsters are found from the spawns when they load, with the ground each can reach: as far as it wanders, and
 * then as far as it looks for players to attack. For each kind that has killed it, a bot weighs a fight at full health
 * without food, with what it wears:
 *
 * - It wins easily: nothing changes.
 * - It can win, but not easily: on a walk over that kind's ground, the bot walks up to it and runs through it, so that
 *   it has the energy to (see [dangerGround]).
 * - It can't win, and still fears the kind ([BotEmotion.RUN_FROM_KILLER]): the planner also takes it around that kind's
 *   ground when there is another way, such as a ship or a teleport (see [avoidedGround]).
 *
 * The fight is weighed against one monster, and most of them come in packs. So once a kind has killed a bot often enough
 * for it to learn (see [deathsToLearn]), the bot treats it as one it can't beat, for as long as it fears the kind.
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
     * What a bot has learned about the monsters on the roads, worked out at [tick] for the [combat] level and the
     * [wielded] weapon it had then.
     *
     * @property avoided The ground of the feared kinds it can't beat, or has learned to stay away from.
     * @property danger The ground of every kind that has killed it and that it doesn't beat easily, or has learned to stay
     * away from.
     */
    private class View(val tick: Long, val combat: Int, val wielded: Int, val avoided: AvoidedGround,
                       val danger: AvoidedGround)

    /**
     * The view of a bot before the spawns have loaded.
     */
    private val NO_VIEW = View(0, 0, -1, AvoidedGround.NONE, AvoidedGround.NONE)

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
     * How many deaths to one kind of monster it takes the least intelligent bot to learn to stay away from it.
     */
    private const val MOST_DEATHS_TO_LEARN = 4

    /**
     * How far, in tiles, a bot looks for other monsters that would join a fight on the road.
     */
    private const val PACK_RADIUS = 8

    /**
     * The chance that the boldest bot stops to fight a monster on the road that it may fight. Most bots walk on.
     */
    private const val FIGHT_CHANCE = 0.3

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
            val aggression = npc.combatDef().aggression ?: return@mapNotNull null
            val policy = aggression.policy
            val huntRange = aggression.huntRange.takeIf { it >= 0 } ?: NpcAggression.radius(policy)
            if (huntRange == 0) return@mapNotNull null
            val reach = huntRange + (npc.wanderingRadius ?: 0)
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
     * The ground a bot walks around when it can: the reach of the feared kinds that would attack it and that it can't
     * beat or has learned to stay away from, and of the jungle's poisonous monsters for a bot that knows their poison
     * and carries no cure (see [BotJungleCure]).
     */
    fun avoidedGround(bot: Bot): AvoidedGround = BotJungleCure.avoidedGround(bot) + view(bot).avoided

    /**
     * The ground a bot runs through and saves its run energy for: the reach of every kind that has killed it that it
     * doesn't beat easily or has learned to stay away from, and of the jungle's poisonous monsters while it avoids them.
     */
    fun dangerGround(bot: Bot): AvoidedGround = BotJungleCure.avoidedGround(bot) + view(bot).danger

    /**
     * Decides whether a bot on a walk stops to fight off [npc], which is attacking it. It only does when [npc] isn't a
     * threat, no kind like it has killed the bot, no other monster nearby would join in, and the bot is bold enough
     * this time. Otherwise it runs on (see [runOn]).
     *
     * @return `true` to fight.
     */
    fun fightsOnRoad(bot: Bot, npc: Npc): Boolean {
        val why = when {
            bot.personality.type == PersonalityTemplateType.SKILLER || !npc.combat.isAttackable ->
                "the bot doesn't fight"
            diedTo(bot, MonsterMemory.kind(npc)) -> "one of its kind killed the bot before"
            bot.actionHandler.combat.isThreat(npc) -> "it is a threat"
            joinedBy(bot, npc) -> "others nearby would join in"
            !RandomUtils.roll(bot.personality.confidence * FIGHT_CHANCE) -> "the bot would rather keep going"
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
     * Determines if a kind of monster has killed the bot.
     */
    private fun diedTo(bot: Bot, kind: Kind): Boolean =
        bot.memory.knowHow.monsters().any { it.kind() == kind && it.deaths() > 0 }

    /**
     * Determines if another monster near the bot would join a fight with [attacker]: one already after the bot, or one
     * that attacks on sight and would attack the bot's combat level.
     */
    private fun joinedBy(bot: Bot, attacker: Npc): Boolean =
        world.locator.findNpcs(bot, PACK_RADIUS) { npc ->
            npc !== attacker && npc.isAlive && (npc.combat.target === bot || wouldAttack(npc, bot))
        }.isNotEmpty()

    /**
     * Determines if a monster attacks the bot on sight.
     */
    private fun wouldAttack(npc: Npc, bot: Bot): Boolean {
        val policy = npc.combatDef().aggression?.policy ?: return false
        return policy != NpcAggressionPolicy.MAGE_ARENA &&
            (policy != NpcAggressionPolicy.COMBAT_LEVEL || bot.combatLevel <= npc.def().combatLevel * 2)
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
     * How many deaths to one kind of monster it takes a bot to learn to stay away from it, whatever it makes of the
     * fight: one for an intelligent bot, and up to [MOST_DEATHS_TO_LEARN] for a dumb one.
     */
    private fun deathsToLearn(bot: Bot): Int =
        (1 + ((1.0 - bot.personality.intelligence) * MOST_DEATHS_TO_LEARN).toInt()).coerceIn(1, MOST_DEATHS_TO_LEARN)

    /**
     * Weighs every kind that has killed the bot and attacks on sight.
     */
    private fun look(bot: Bot, tick: Long, wielded: Int): View {
        val combat = bot.combatLevel
        val knowHow = bot.memory.knowHow
        val avoided = ArrayList<AvoidedGround.Spot>()
        val danger = ArrayList<AvoidedGround.Spot>()
        val deathsToLearn = deathsToLearn(bot)
        for (seen in knowHow.monsters()) {
            if (seen.deaths() <= 0) {
                continue
            }
            val lurking = kinds[seen.kind()] ?: continue
            val spots = lurking.filter { combat <= it.maxCombat }.map { it.spot }
            if (spots.isEmpty()) {
                continue
            }
            // A skiller never fights, so it can't beat any of them.
            val fight = if (bot.personality.type == PersonalityTemplateType.SKILLER) null else
                bot.actionHandler.combat.assessThreat(lurking.first().npc, Context.RECOVERY)
            val feared = knowHow.respect(seen.kind()) >= BotEmotion.RUN_FROM_KILLER
            val learned = feared && seen.deaths() >= deathsToLearn
            if (!learned && fight != null && fight.score <= EASY_SCORE) {
                continue
            }
            danger += spots
            if (learned || (feared && (fight == null || fight.threatened))) {
                avoided += spots
            }
        }
        fun ground(spots: List<AvoidedGround.Spot>) = if (spots.isEmpty()) AvoidedGround.NONE else AvoidedGround(spots)
        return View(tick, combat, wielded, ground(avoided), ground(danger))
    }
}
