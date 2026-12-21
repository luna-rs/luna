package engine.bot.dashboard

import api.bot.zone.Zone
import com.google.common.collect.ImmutableList
import io.luna.game.model.item.economy.WorldEconomy
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.persistence.PlayerData
import java.time.Instant

/**
 * Everything the dashboard shows about one bot, as it was at one moment. Immutable, so any thread may read it.
 *
 * As JSON, where [time] and every other time is in epoch milliseconds and a property that is `null` is left out:
 * ```
 * {"tick": 1042, "time": 1797612479645,
 *  "bot": {"username": "brad_nomad", "combatLevel": 3, "position": {"x": 3182, "y": 3376, "plane": 0}, ...},
 *  "items": {"inventory": {...}, "equipment": {...}, "bank": {...}, "wealth": 28900},
 *  "stats": {"combatLevel": 3, "hitpoints": 10, ..., "skills": [...]},
 *  "doing": {"activity": {"name": "TRAINING_SKILLS", "skill": "Mining", "elapsedMillis": 340000},
 *            "scripts": [{"name": "MineBotScript", "status": "RUNNING", "started": 1797612139645}],
 *            "production": []},
 *  "wants": {"explicit": [{"id": 1359, "name": "Rune axe", "target": 1}], "temporary": [],
 *            "activity": [{"id": 453, "name": "Coal", "minimum": 10, "target": 40, "expires": 1797614279645}],
 *            "toolUpgrades": [{"id": 1275, "name": "Rune pickaxe", "satisfying": ["Rune pickaxe"],
 *                              "fallback": "Iron pickaxe", "expires": 1797614279645}],
 *            "supplies": [{"id": 314, "name": "Feather", "minimum": 50, "target": 500, "expires": 1797614279645,
 *                          "skill": "Fishing"}]},
 *  "goals": {"ambition": {"kind": "SKILL", "skill": "Mining", "level": 12, "target": 99},
 *            "aim": {"skill": "Mining", "level": 12, "target": 15, "reason": "iron", "progress": 0.31}},
 *  "mind": {"memory": ["Time online: 4 h", ...], "emotions": {"HAPPY": 0.4, "SCARED": 0.6, "GREEDY": 0.1},
 *           "diary": [{"activity": "TRAINING_SKILLS", "skill": "Mining", "ended": 1797608870000, "minutes": 42,
 *                      "experience": 5200, "levels": 2, "coins": 1200, "kills": 0, "deaths": 0, "went": 0.53}],
 *           "outlook": {"leans": {"HAPPY": 0.31, "SCARED": 0.0, "GREEDY": -0.1}, "run": "GOOD",
 *                       "events": [{"event": "REACHED_GOAL", "time": 1797608870000}]},
 *           "people": [{"name": "bob", "feeling": 0.25, "grudge": 0.25, "deep": false, "liking": 0.0,
 *                       "last": "KILLED_ME", "playedSinceMillis": 10800000}], "peopleKnown": 1,
 *           "monsters": [{"name": "Giant rat", "level": 6, "biggestHit": 2, "style": "MELEE", "kills": 14,
 *                         "deaths": 1, "respect": 0.4}], "monstersKnown": 1,
 *           "places": [{"name": "VARROCK_SW_MINE", "familiarity": 0.34, "danger": 0.0, "avoided": false,
 *                       "crowding": {"ROCKS": 0.5}}], "placesKnown": 1,
 *           "self": {"counts": {"MONSTER_KILLS": 14, "GOOD_DROPS": 1}, "bossKills": {"Giant Mole": 3},
 *                    "bossesKnown": 1, "richest": 130000,
 *                    "moments": [{"kind": "WORTH", "time": 1797600000000, "size": 100000}],
 *                    "bestDrop": {"kind": "DROP", "time": 1797590000000, "name": "Giant rat", "id": 1333,
 *                                 "item": "Rune scimitar", "size": 25000}},
 *           "hours": {"from": 1080, "until": 1500, "weekendFrom": 720, "weekendUntil": 1560}},
 *  "recent": {"log": [{"id": 412, "time": 1797612470000, "text": "Pushed {...} to tail of buffer."}],
 *             "chat": [{"time": 1797612471000, "channel": "PM", "text": "hey", "recipient": "bob"}],
 *             "acquisitions": [{"time": 1797612472000, "id": 1333, "name": "Rune scimitar", "amount": 1,
 *                               "source": "TRADE partner=bob"}]}}
 * ```
 *
 * [BotItemsSnapshot] and [BotStatsSnapshot] show their part in full.
 *
 * @property tick The world tick it was built on.
 * @property time When it was built.
 * @property bot The same row the bot has in the [BotFleetSnapshot].
 * @property savedAt When the bot logged out, or `null` while it is online. What it wants and did lately is not known
 * then, nor how it feels. The epoch stands for a save that does not say when.
 * @author cbartram
 */
data class BotDetailSnapshot(val tick: Long,
                             val time: Instant,
                             val bot: BotFleetRow,
                             val items: BotItemsSnapshot,
                             val stats: BotStatsSnapshot,
                             val doing: BotDoingSnapshot,
                             val wants: BotWantsSnapshot,
                             val goals: BotGoalsSnapshot,
                             val mind: BotMindSnapshot,
                             val recent: BotRecentSnapshot,
                             val savedAt: Instant? = null) {

    /**
     * Makes a copy without the lines of [BotMindSnapshot.memory], which tell again what the parts beside them tell. With
     * a full bank and a full memory they would push an event of the live stream over the 64 KB after which Netty counts
     * a connection as busy, and the browser would miss the fleet that follows.
     */
    fun forStream() = copy(mind = mind.copy(memory = null))

    companion object {

        /**
         * Copies the state of [bot], whose [row] was read on the same tick. Game thread only.
         */
        internal fun of(bot: Bot, row: BotFleetRow, tick: Long, time: Instant) = BotDetailSnapshot(
            tick = tick,
            time = time,
            bot = row,
            items = BotItemsSnapshot.of(bot),
            stats = BotStatsSnapshot.of(bot),
            doing = BotDoingSnapshot.of(bot),
            wants = BotWantsSnapshot.of(bot),
            goals = BotGoalsSnapshot.of(bot),
            mind = BotMindSnapshot.of(bot),
            recent = BotRecentSnapshot.of(bot))

        /**
         * Copies what the save of a bot says, for one that is offline. Safe to call from any thread.
         */
        internal fun of(username: String, data: PlayerData, economy: WorldEconomy): BotDetailSnapshot {
            val savedAt = data.logoutTime ?: Instant.EPOCH
            val memory = savedMemory(data)
            val skills = savedSkills(data)
            val items = BotItemsSnapshot.of(data, economy)
            val activity = memory.diary.current().orElse(null)
            val scripts = data.scripts.orEmpty().filter { it.scriptClass != "null" }.map {
                ScriptSnapshot(scriptName(it.scriptClass), ScriptStatus.PAUSED, null)
            }
            return BotDetailSnapshot(
                tick = 0,
                time = savedAt,
                bot = BotFleetRow(
                    username = username,
                    combatLevel = skills.combatLevel,
                    totalLevel = totalLevel(skills),
                    personality = (data.personality ?: BotPersonality.DEFAULT).type.name,
                    activity = activity?.activity,
                    script = scripts.firstOrNull()?.name,
                    zone = Zone.of(data.position)?.name,
                    subZone = null,
                    position = DashboardPosition(data.position.x, data.position.y, data.position.z),
                    automation = false,
                    wealth = items.wealth),
                items = items,
                stats = BotStatsSnapshot.of(data, skills),
                doing = BotDoingSnapshot(activity?.let {
                    ActivitySnapshot(it.activity, skillName(it.skill), it.elapsedMillis)
                }, ImmutableList.copyOf(scripts), emptyList()),
                wants = BotWantsSnapshot(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
                goals = BotGoalsSnapshot.of(memory.goals, skills, skills.combatLevel),
                mind = BotMindSnapshot.of(memory, emptyMap()),
                recent = BotRecentSnapshot(emptyList(), emptyList(), emptyList()),
                savedAt = savedAt)
        }
    }
}
