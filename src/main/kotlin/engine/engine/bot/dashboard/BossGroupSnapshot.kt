package engine.bot.dashboard

import api.bot.boss.BossOutings
import com.google.common.collect.ImmutableList
import game.bot.scripts.BarrowsBotScript
import game.bot.scripts.DagannothKingsBotScript
import game.bot.scripts.FightCaveBotScript
import game.bot.scripts.NpcCombatScript
import game.content.barrows.BarrowsAreaListener
import game.content.fightCave.FightCaveController
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import java.time.Instant

/**
 * Bots that go for the same boss together, or one that does it alone.
 *
 * Travel parties break up when they arrive, so everybody who is in the lair of a boss counts as one group there. Bots
 * without a party that are not there yet, or that left to get supplies, are one group as well.
 *
 * @property boss The boss, or what several of them are called together: `Barrows brothers` or `Dagannoth Kings`.
 * @property zone Where the group meets while it is recruiting, and otherwise where the boss is. `null` where the place
 * is no zone.
 * @property size How many bots the party needs before it sets off, or `null` once it did and without a party.
 * @property until When the party gives up unless it sets off or arrives before that, or `null` without a party.
 * @property members The bots, with the host of a party first.
 * @property targets The bosses that members are attacking right now.
 * @author cbartram
 */
data class BossGroupSnapshot(val boss: String,
                             val phase: BossGroupPhase,
                             val zone: String?,
                             val size: Int?,
                             val until: Instant?,
                             val members: List<BossGroupMember>,
                             val targets: List<BossHealthSnapshot>) {
    companion object {

        /**
         * What a bot is on, where equal ones belong to the same group.
         */
        private data class Trip(val boss: String,
                                val phase: BossGroupPhase,
                                val zone: String?,
                                val session: BossOutings.Session? = null,
                                val loner: Bot? = null)

        /**
         * Finds the groups among some bots, with those that fight first. Only reads, so no party notices. Game thread
         * only.
         */
        fun of(bots: List<Bot>): List<BossGroupSnapshot> {
            val trips = LinkedHashMap<Trip, ArrayList<Bot>>()
            for (bot in bots) tripOf(bot)?.let { trips.getOrPut(it) { ArrayList() } += bot }
            return ImmutableList.copyOf(trips.map { (trip, members) -> describe(trip, members) }
                .sortedWith(compareBy({ it.phase }, { it.boss }, { it.members.first().bot })))
        }

        private fun tripOf(bot: Bot): Trip? = bot.scriptStack.scripts.firstNotNullOfOrNull { script ->
            when (script) {
                is NpcCombatScript -> script.bossTarget?.let { target ->
                    val boss = target.bossNpcNames.first()
                    val session = BossOutings.peek(bot)?.session?.takeIf { it.target == target }
                    when {
                        session?.phase == BossOutings.Phase.RECRUITING ->
                            Trip(boss, BossGroupPhase.RECRUITING, session.bank.name, session)
                        session != null -> Trip(boss, BossGroupPhase.TRAVELLING, target.zone.name, session)
                        else -> Trip(boss, phase(target.zone.area.contains(bot.position)), target.zone.name)
                    }
                }
                is DagannothKingsBotScript ->
                    Trip("Dagannoth Kings", phase(DagannothKingsBotScript.inside(bot.position)), null)
                is BarrowsBotScript -> alone("Barrows brothers", BarrowsAreaListener.inside(bot.position), bot)
                is FightCaveBotScript -> alone("TzTok-Jad", bot.controllers.primary is FightCaveController, bot)
                else -> null
            }
        }

        private fun phase(there: Boolean) = if (there) BossGroupPhase.FIGHTING else BossGroupPhase.PREPARING

        /**
         * A trip where every bot fights in a place of its own.
         */
        private fun alone(boss: String, there: Boolean, bot: Bot) = Trip(boss, phase(there), null, loner = bot.takeIf { there })

        private fun describe(trip: Trip, bots: List<Bot>): BossGroupSnapshot {
            val session = trip.session
            val recruiting = trip.phase == BossGroupPhase.RECRUITING
            val opponents = bots.associateWith { bot -> (bot.combat.target as? Npc)?.takeIf { it.isAlive } }
            return BossGroupSnapshot(trip.boss, trip.phase, trip.zone,
                size = session?.takeIf { recruiting }?.let { it.requiredCompanions + 1 },
                until = (if (recruiting) session?.deadline else session?.travelDeadline)?.let(Instant::ofEpochMilli),
                members = ImmutableList.copyOf(bots.map { bot ->
                    BossGroupMember(bot.username, bot.combatLevel, bot.health, bot.totalHealth,
                        host = session?.host === bot,
                        ready = BossOutings.peek(bot)?.prepared.takeIf { recruiting },
                        target = opponents[bot]?.def()?.name)
                }.sortedWith(compareBy({ !it.host }, { it.bot }))),
                targets = ImmutableList.copyOf(opponents.values.filterNotNull().filter { it.isBoss }.distinct().map {
                    BossHealthSnapshot(it.def().name, it.health, it.totalHealth)
                }.sortedBy { it.name }))
        }
    }
}

/**
 * How far a [BossGroupSnapshot] has come, in the order in which the dashboard lists them.
 *
 * @author cbartram
 */
enum class BossGroupPhase {

    /**
     * The bots are where the boss is.
     */
    FIGHTING,

    /**
     * The party is on its way to the boss.
     */
    TRAVELLING,

    /**
     * The party waits at a bank for others.
     */
    RECRUITING,

    /**
     * The bots have no party and are not where the boss is, for example because they get supplies.
     */
    PREPARING
}

/**
 * One bot of a [BossGroupSnapshot].
 *
 * @property health The hitpoints it has left, out of [totalHealth].
 * @property host Whether it called the party together.
 * @property ready Whether it has its gear and supplies, or `null` once the party set off and without one.
 * @property target The monster it is attacking, or `null` for none.
 * @author cbartram
 */
data class BossGroupMember(val bot: String,
                           val combatLevel: Int,
                           val health: Int,
                           val totalHealth: Int,
                           val host: Boolean,
                           val ready: Boolean?,
                           val target: String?)

/**
 * A boss that is being fought.
 *
 * @author cbartram
 */
data class BossHealthSnapshot(val name: String, val health: Int, val totalHealth: Int)
