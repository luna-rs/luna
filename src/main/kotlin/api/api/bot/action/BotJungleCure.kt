package api.bot.action

import api.bot.webwalk.plan.AvoidedGround
import api.bot.zone.SubZone
import api.bot.zone.Zone
import engine.spawn.PersistentNpc
import game.player.item.consume.potion.Potion
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggression
import io.luna.game.model.mob.NpcAggressionProfile.NpcAggressionPolicy
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.memory.BotKnowHowMemory.Lesson
import java.util.concurrent.ConcurrentHashMap

/**
 * What a bot learns from the poison of the Karamja jungle, and what it does about it.
 *
 * A tribesman's poison starts at 11 damage and runs for a quarter of an hour, so a bot that can't cure it dies. A bot
 * that a poisonous monster hurts in Karamja learns [Lesson.JUNGLE_POISON]. From then on it packs a dose of antipoison
 * whenever it banks for work in Karamja, and while it owns none it leaves that work to others and wants one. A bot
 * that has not been poisoned there yet goes as it always did, so each bot finds out for itself.
 *
 * Most bots are poisoned passing through, on the walk to the glider at the shipyard, not working there. So a bot that
 * knows the lesson and carries no cure also walks around the reach of the jungle's poisonous monsters when there is
 * another way, such as a ship (see [avoidedGround]).
 *
 * @author TheLining
 */
object BotJungleCure {

    /**
     * The zones whose work lies in the jungle or past it.
     */
    private val JUNGLE = setOf(Zone.KARAMJA, Zone.BRIMHAVEN, Zone.SHILO_VILLAGE)

    /**
     * Where a poisonous monster of the jungle that attacks on sight can reach, and the highest combat level it attacks.
     */
    private class Lurker(val spot: AvoidedGround.Spot, val maxCombat: Int)

    /**
     * The lurkers of the jungle, found from the spawns when they load.
     */
    @Volatile
    private var lurkers: List<Lurker> = emptyList()

    /**
     * The ground each combat level avoids, made once for each level.
     */
    private val grounds = ConcurrentHashMap<Int, AvoidedGround>()

    /**
     * Every dose that cures poison, the weakest potion and the fewest doses first, so a bot packs what it can best
     * spare.
     */
    private val cures by lazy {
        listOf(Potion.ANTIPOISON_POTION, Potion.SUPER_ANTIPOISON, Potion.ANTIDOTE_PLUS, Potion.ANTIDOTE_PLUS_PLUS)
            .flatMap { it.doses }
    }

    /**
     * The cure a bot wants when it owns none.
     */
    private val wanted get() = Potion.ANTIPOISON_POTION.doses.last()

    /**
     * @return Whether work in [zone] takes the bot into the jungle or past it.
     */
    fun isJungle(bot: Bot, zone: SubZone): Boolean = zone.parent(bot) in JUNGLE

    /**
     * @return Whether the bot has learned that the jungle's poison kills.
     */
    fun knows(bot: Bot): Boolean = bot.memory.knowHow.knows(Lesson.JUNGLE_POISON)

    /**
     * @return Whether the bot owns a cure, carried or banked.
     */
    fun owns(bot: Bot): Boolean = cures.any { it in bot.inventory || it in bot.bank }

    /**
     * @return Whether the bot carries a cure.
     */
    fun carries(bot: Bot): Boolean = cures.any { it in bot.inventory }

    /**
     * @return The cure the bot would take from its bank, or `null` if it has none there.
     */
    fun banked(bot: Bot): Int? = cures.firstOrNull { it in bot.bank }

    /**
     * Finds the jungle's poisonous monsters that attack on sight, and how far each can reach from its spawn: as far as
     * it wanders, and then as far as it looks for players to attack.
     *
     * @param loaded Every spawn.
     */
    fun installSpawns(loaded: Collection<PersistentNpc>) {
        lurkers = loaded.mapNotNull { npc ->
            val policy = npc.combatDef().aggression?.policy ?: return@mapNotNull null
            if (!npc.combatDef().isPoisonous || Zone.of(npc) !in JUNGLE) {
                return@mapNotNull null
            }
            val reach = NpcAggression.radius(policy) + (npc.wanderingRadius ?: 0)
            val maxCombat = if (policy == NpcAggressionPolicy.COMBAT_LEVEL) npc.def().combatLevel * 2 else Int.MAX_VALUE
            Lurker(AvoidedGround.Spot(npc.basePosition, reach), maxCombat)
        }
        grounds.clear()
    }

    /**
     * The ground a bot walks around when it can: the reach of the jungle's poisonous monsters that would attack it, if it
     * knows the jungle's poison and carries no cure. A bot that carries one is ready for them.
     */
    fun avoidedGround(bot: Bot): AvoidedGround {
        if (!knows(bot) || carries(bot)) {
            return AvoidedGround.NONE
        }
        return grounds.computeIfAbsent(bot.combatLevel) { combat ->
            val spots = lurkers.filter { combat <= it.maxCombat }.map { it.spot }
            if (spots.isEmpty()) AvoidedGround.NONE else AvoidedGround(spots)
        }
    }

    /**
     * Teaches the lesson when a poisonous monster's hit hurts the bot in Karamja. Every hit that does damage poisons.
     *
     * @param npc The monster that hit the bot.
     * @param amount The damage dealt.
     */
    fun learnFrom(bot: Bot, npc: Npc, amount: Int) {
        val zone = bot.zone ?: return
        if (amount <= 0 || zone !in JUNGLE || !npc.combatDef().isPoisonous) {
            return
        }
        val first = !knows(bot)
        bot.memory.knowHow.learn(Lesson.JUNGLE_POISON)
        if (first && knows(bot)) {
            bot.log("Learned that the jungle's poison kills: ${npc.def().name} poisoned the bot. It brings a cure from now on.")
        }
    }

    /**
     * Leaves out the jungle candidates of a bot that knows the jungle's poison and owns no cure, and makes it want a
     * cure.
     *
     * @param zones The candidate zones, changed in place.
     * @return `false` if that leaves no candidates, so the bot should choose another activity.
     */
    fun avoidWithoutCure(bot: Bot, zones: MutableList<SubZone>): Boolean {
        if (!knows(bot) || owns(bot) || zones.none { isJungle(bot, it) }) {
            return true
        }
        want(bot)
        zones.removeAll { isJungle(bot, it) }
        return zones.isNotEmpty()
    }

    /**
     * Withdraws one dose from the open bank before work in the jungle, ahead of the activity's own supplies so they
     * cannot fill its place.
     *
     * @param zones Where the bot is about to work.
     */
    suspend fun pack(bot: Bot, zones: Collection<SubZone>) {
        if (!knows(bot) || zones.none { isJungle(bot, it) } || cures.any { it in bot.inventory }) {
            return
        }
        val id = cures.firstOrNull { it in bot.bank }
        if (id == null) {
            want(bot)
            return
        }
        if (bot.actionHandler.banking.withdraw(Item(id))) {
            bot.log("Packed a cure for the jungle's poison.")
        }
    }

    /**
     * Makes the bot want a cure, unless it already does.
     */
    fun want(bot: Bot) {
        if (bot.preferences.getWantedItem(wanted) == null) {
            bot.preferences.addWantedItem(wanted, 1)
        }
    }
}
