package engine.bot.dashboard

import com.google.common.collect.ImmutableList
import io.luna.game.model.mob.Skill
import java.time.Instant

/**
 * Every bot of the world with its levels, those that are offline included. Immutable, so any thread may read it.
 *
 * As JSON, where a property that is `null` is left out:
 * ```
 * {"time": 1797612479645, "skills": ["Attack", "Defence", ...],
 *  "bots": [{"username": "brad_nomad", "personality": "NO_LIFE", "combatLevel": 3, "levels": [1, 1, ...],
 *            "wealth": 28900, "online": false, "seen": 1797608870000}]}
 * ```
 *
 * @property skills The names of the skills, in the order of [ResidentSnapshot.levels].
 * @property bots Every bot by its username.
 * @author cbartram
 */
data class PopulationSnapshot(val time: Instant, val skills: List<String>, val bots: List<ResidentSnapshot>) {
    companion object {
        fun of(bots: List<IndexedBot>, time: Instant) = PopulationSnapshot(time, Skill.NAMES,
            ImmutableList.copyOf(bots.map {
                ResidentSnapshot(it.username, it.personality, it.combatLevel, it.levels, it.wealth, it.online,
                    it.seen.takeUnless { _ -> it.online })
            }))
    }
}

/**
 * One bot in a [PopulationSnapshot].
 *
 * @property levels Its level in each skill, without boosts or drains.
 * @property wealth What its items are worth. That of a bot that is offline is from when it logged out, or from the
 * start of the server.
 * @property seen When it logged out, or `null` while it is online.
 * @author cbartram
 */
data class ResidentSnapshot(val username: String,
                            val personality: String,
                            val combatLevel: Int,
                            val levels: List<Int>,
                            val wealth: Long,
                            val online: Boolean,
                            val seen: Instant?)
