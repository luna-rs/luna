package api.bot.action

import api.bot.bank.Supplies
import api.bot.bank.Supply
import api.bot.webwalk.plan.AvoidedGround
import api.bot.zone.SubZone
import api.bot.zone.Zone
import game.player.item.consume.potion.Potion
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.memory.BotKnowHowMemory.Lesson
import java.util.concurrent.ConcurrentHashMap

/**
 * What a bot learns from the poison of the Karamja jungle, and what it does about it.
 *
 * A tribesman's poison starts at 11 damage and runs for a quarter of an hour, so a bot that can't cure it dies. A bot
 * that a poisonous monster hurts in Karamja learns [Lesson.JUNGLE_POISON]. From then on it carries a dose of antipoison
 * for work in Karamja: every bank trip for that work tops one up ([supply]), and a trip that finds none in the bank or
 * the pack ends the work there, with the bot wanting one. While it owns none it leaves that work to others and wants
 * one. A bot that has not been poisoned there yet goes as it always did, so each bot finds out for itself.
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
     * The ground each combat level avoids, made once for each level.
     */
    private val grounds = ConcurrentHashMap<Int, AvoidedGround>()

    /**
     * Every dose that cures poison, the weakest potion and the fewest doses first, so a bot takes what it can best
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
     * Forgets the ground of each combat level, once the spawns have loaded (see [BotRoadDanger.installSpawns]).
     */
    fun forgetGrounds() {
        grounds.clear()
    }

    /**
     * The ground a bot walks around when it can: the reach of the jungle's poisonous monsters that attack on sight and
     * would attack it, if it knows the jungle's poison and carries no cure. A bot that carries one is ready for them.
     */
    fun avoidedGround(bot: Bot): AvoidedGround {
        if (!knows(bot) || carries(bot)) {
            return AvoidedGround.NONE
        }
        return grounds.computeIfAbsent(bot.combatLevel) { combat ->
            val spots = BotRoadDanger.lurkers.filter { it.poisonous && it.zone in JUNGLE && combat <= it.maxCombat }
                .map { it.spot }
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
     * The dose of a bot that knows the jungle's poison, as an entry of the kit ([api.bot.bank.TripKit]) for work in the
     * jungle: one dose of any cure, topped up at each bank trip. When the bank and the pack have none, the bot wants
     * one and the work ends.
     *
     * @param zones Where the bot is about to work.
     * @param end Ends the work.
     * @return The entry, or `null` if the bot doesn't know the poison or none of [zones] is in the jungle.
     */
    fun supply(bot: Bot, zones: Collection<SubZone>, end: () -> Unit): Supply? {
        if (!knows(bot) || zones.none { isJungle(bot, it) }) {
            return null
        }
        return Supplies.item(cures, worn = false, whenNone = Supply.WhenNone.Do {
            want(bot)
            end()
        })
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
