package engine.bot.dashboard

import io.luna.game.model.mob.bot.Bot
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
 *  "mind": {"memory": ["Time online: 4 h", ...], "emotions": {"HAPPY": 0.4, "SCARED": 0.6, "GREEDY": 0.1}},
 *  "recent": {"log": [{"time": 1797612470000, "text": "Pushed {...} to tail of buffer."}],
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
                             val recent: BotRecentSnapshot) {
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
    }
}
