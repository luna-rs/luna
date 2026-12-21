package engine.bot.dashboard

import api.bot.isRealBot
import com.google.common.collect.EvictingQueue
import com.google.common.collect.ImmutableList
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import java.time.Clock
import java.time.Instant
import java.util.EnumMap

/**
 * What happened to the bots of the world lately, for the live feed of the bot dashboard.
 *
 * Only what happens to server bots is recorded. A player can be named as the killer or the victim of one, and nothing
 * else about players is kept. Game thread only.
 *
 * @param clock Tells when something happened.
 * @author cbartram
 */
class BotNews(private val clock: Clock = Clock.systemUTC()) {

    companion object {

        /**
         * The news of the running world.
         */
        val live = BotNews()

        /**
         * The most entries of one kind that are kept. The oldest one goes when another of its kind comes in.
         */
        const val CAPACITY = 50

        /**
         * How many of the newest entries [latest] returns, whatever their kind.
         */
        const val LATEST = 50

        /**
         * How many of the newest entries of each kind [latest] returns at least, so that a busy kind such as levels
         * does not hide a rare one such as bosses.
         */
        const val LATEST_OF_KIND = 10
    }

    /**
     * The number of the next entry. It starts from the time, so that numbers also rise from one start of the server to
     * the next, and a page that stayed open can tell new entries from the ones it has.
     */
    private var next = clock.millis()

    private val entries = EnumMap<BotNewsKind, EvictingQueue<BotNewsEntry>>(BotNewsKind::class.java)

    private val counts = EnumMap<BotNewsKind, Int>(BotNewsKind::class.java)

    /**
     * Records that a skill reached a higher level. A bot that is not in the world yet is still being made, so its
     * levels are no news.
     *
     * @param oldLevel The level before, without boosts or drains.
     */
    fun levelled(player: Player, skillId: Int, oldLevel: Int) {
        if (!player.isRealBot() || player.state != EntityState.ACTIVE) return
        val level = player.skills.getSkill(skillId).staticLevel
        add(player, BotNewsKind.LEVEL) {
            copy(skill = Skill.getName(skillId), level = level, gained = level - oldLevel)
        }
    }

    /**
     * Records a death.
     */
    fun died(player: Player, killer: Mob) {
        val name = when (killer) {
            is Player -> killer.username
            is Npc -> killer.def().name
            else -> null
        }
        add(player, BotNewsKind.DEATH) { copy(killer = name, byPlayer = killer is Player) }
    }

    /**
     * Records that a bot killed a player, who may be a bot as well. Other victims are no news, except for bosses, which
     * [killedBoss] records.
     */
    fun killed(player: Player, victim: Mob) {
        if (victim is Player) add(player, BotNewsKind.KILL) { copy(victim = victim.username) }
    }

    /**
     * Records that a bot killed a boss.
     *
     * @param boss The name of the boss.
     * @param kills How often the bot has killed it by now.
     */
    fun killedBoss(player: Player, boss: String, kills: Long) {
        add(player, BotNewsKind.BOSS) { copy(boss = boss, kills = kills) }
    }

    /**
     * Records a rare or valuable drop.
     */
    fun dropped(player: Player, item: Item) {
        add(player, BotNewsKind.DROP) { copy(item = item.id, name = item.itemDef.name, amount = item.amount) }
    }

    /**
     * Copies the newest [LATEST] entries and the newest [LATEST_OF_KIND] of each kind, with the oldest first.
     */
    fun latest(): List<BotNewsEntry> {
        val newest = entries.values.flatten().sortedBy { it.number }.takeLast(LATEST)
        val ofEachKind = entries.values.flatMap { it.toList().takeLast(LATEST_OF_KIND) }
        return ImmutableList.copyOf((newest + ofEachKind).distinctBy { it.number }.sortedBy { it.number })
    }

    /**
     * Counts every entry of one kind since the start, also those that are no longer kept.
     */
    fun count(kind: BotNewsKind): Int = counts[kind] ?: 0

    private fun add(player: Player, kind: BotNewsKind, details: BotNewsEntry.() -> BotNewsEntry) {
        if (!player.isRealBot()) return
        counts.merge(kind, 1, Int::plus)
        entries.getOrPut(kind) { EvictingQueue.create(CAPACITY) } +=
            BotNewsEntry(next++, clock.instant(), kind, player.username).details()
    }
}

/**
 * What a [BotNewsEntry] is about.
 *
 * @author cbartram
 */
enum class BotNewsKind {

    /**
     * A skill reached a higher level. Has a [BotNewsEntry.skill], [BotNewsEntry.level] and [BotNewsEntry.gained].
     */
    LEVEL,

    /**
     * The bot died. Has a [BotNewsEntry.killer] and [BotNewsEntry.byPlayer].
     */
    DEATH,

    /**
     * The bot killed a player or another bot. Has a [BotNewsEntry.victim].
     */
    KILL,

    /**
     * The bot killed a boss. Has a [BotNewsEntry.boss] and [BotNewsEntry.kills].
     */
    BOSS,

    /**
     * The bot got a rare or valuable drop. Has an [BotNewsEntry.item], [BotNewsEntry.name] and [BotNewsEntry.amount].
     */
    DROP
}

/**
 * One thing that happened to a bot. What does not belong to its [kind] is `null`.
 *
 * @property number Tells it apart from every other entry. Later ones have higher numbers.
 * @property bot The username of the bot it happened to.
 * @property skill The name of the skill.
 * @property level The level it reached, without boosts.
 * @property gained How many levels it gained at once.
 * @property killer The name of the monster or player, or `null` for a monster without a name.
 * @property byPlayer Whether the killer was a player, who may be a bot as well.
 * @property victim The username of who was killed.
 * @property item The id of the item.
 * @property name The name of the item.
 * @property amount How many of the item there were.
 * @property boss The name of the boss that was killed.
 * @property kills How often the bot has killed that boss by now.
 * @author cbartram
 */
data class BotNewsEntry(val number: Long,
                        val time: Instant,
                        val kind: BotNewsKind,
                        val bot: String,
                        val skill: String? = null,
                        val level: Int? = null,
                        val gained: Int? = null,
                        val killer: String? = null,
                        val byPlayer: Boolean? = null,
                        val victim: String? = null,
                        val item: Int? = null,
                        val name: String? = null,
                        val amount: Int? = null,
                        val boss: String? = null,
                        val kills: Long? = null)
