package engine.bot.dashboard

import com.google.common.collect.ImmutableList
import io.luna.game.model.mob.bot.Bot

/**
 * How often the bots have killed each boss, with the best killers, for the bot dashboard.
 *
 * The counts belong to the memory of each bot, which is saved with it. This is a copy of all of them, so that bots that
 * are offline count as well. The [BotIndex] adds the saved ones once, and every later kill is [recorded][record]. Counts
 * only go up, so the higher of two is the later one, and it does not matter which of them arrives first.
 *
 * Event bots are left out. They are never saved, and their names come back with every event. Game thread only.
 *
 * @author cbartram
 */
class BossKillBoard {

    companion object {
        /**
         * The board of the running world.
         */
        val live = BossKillBoard()

        /**
         * How many bots are listed for each boss.
         */
        const val MOST_KILLERS = 5
    }

    /**
     * The kills of each bot by its username, by the name of the boss.
     */
    private val kills = HashMap<String, HashMap<String, Long>>()

    /**
     * What [standings] returned last, or `null` if there were kills since then.
     */
    private var latest: List<BossStanding>? = null

    /**
     * Takes in how often a bot has killed a boss by now.
     */
    fun record(bot: Bot, boss: String, count: Long) {
        if (!bot.isTemporary) put(bot.username, boss, count)
    }

    /**
     * Copies the bosses that have been killed, starting with the one that was killed most often.
     */
    fun standings(): List<BossStanding> = latest ?: ImmutableList.copyOf(kills.map { (boss, byBot) ->
        BossStanding(boss, byBot.values.sum(), byBot.size, ImmutableList.copyOf(byBot.entries
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(MOST_KILLERS).map { BossKiller(it.key, it.value) }))
    }.sortedWith(compareByDescending<BossStanding> { it.kills }.thenBy { it.name })).also { latest = it }

    /**
     * Takes in how often a bot had killed each boss when it was saved.
     */
    fun recordSaved(username: String, bosses: Map<String, Long>) {
        bosses.forEach { (boss, count) -> put(username, boss, count) }
    }

    private fun put(username: String, boss: String, count: Long) {
        kills.getOrPut(boss) { HashMap() }.merge(username, count, ::maxOf)
        latest = null
    }
}

/**
 * How one boss has fared against the bots.
 *
 * @property name The name of the boss.
 * @property kills How often bots have killed it in all.
 * @property bots How many bots have killed it.
 * @property best The bots that killed it most often, at most [BossKillBoard.MOST_KILLERS], with the best first.
 * @author cbartram
 */
data class BossStanding(val name: String, val kills: Long, val bots: Int, val best: List<BossKiller>)

/**
 * How often one bot has killed a boss. The bot can be offline.
 *
 * @author cbartram
 */
data class BossKiller(val bot: String, val kills: Long)
