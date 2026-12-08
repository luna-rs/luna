package engine.bot.coordinator

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.script.BotScript
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.model.mob.controller.PlayerController

/**
 * Keeps a roster of regulars for each minigame. New regulars are selected among willing bots that can start that
 * game and remember it across logins. A regular keeps its favorite when supplies are short or a game is unavailable.
 * The review runs on the game thread. Paused outings still reserve a place until their native script ends.
 *
 * @author lare96
 */
internal object MinigameCoverage {
    private const val MAX_STARTS_PER_GAME = 4
    private const val MAX_CHECKS_PER_GAME = 24
    private const val MAX_STARTS_PER_REVIEW = 24
    private const val REVIEW_WINDOW_MILLIS = 12_000L
    private const val BETWEEN_VISITS_MILLIS = 120_000L
    private const val FAILED_CHECK_MILLIS = 60_000L
    private const val REPORT_INTERVAL_MILLIS = 300_000L

    /**
     * Counts current outings and a larger roster to cover regulars busy elsewhere or short on supplies.
     *
     * @author lare96
     */
    private class Staffing {
        var regulars = 0
        var outings = 0
        var atVenue = 0
        var target = 0
        var starts = 0
        var checks = 0
    }

    private val staffing = Array(Minigame.entries.size) { Staffing() }
    private var startsLeft = 0
    private var reviewedAt = Long.MIN_VALUE
    private var reportedAt = Long.MIN_VALUE
    private var Bot.minigameRetryAt by Attr.long()
    private var Bot.onFavoriteOuting by Attr.boolean()

    @JvmStatic
    fun idleScript(bot: Bot): BotScript? {
        val favorite = bot.preferences.favoriteMinigame ?: return null
        val now = System.currentTimeMillis()
        if (reviewedAt == Long.MIN_VALUE || now - reviewedAt >= REVIEW_WINDOW_MILLIS ||
            bot.scriptStack.size() != 0 || !PkCoverage.online(bot) || !willing(bot) || !ready(bot, now)) return null
        if (bot.onFavoriteOuting) {
            finishedOuting(bot, now)
            return null
        }
        return dispatch(bot, favorite, staffing[favorite.ordinal], now)
    }

    /**
     * Recounts staffing and fills open places with available regulars first, then offers absent games to new ones.
     */
    fun review(bots: Collection<Bot>, now: Long): String? {
        val online = bots.filter(PkCoverage::online)
        if (online.isEmpty() && reviewedAt == Long.MIN_VALUE) return null
        reviewedAt = now
        startsLeft = MAX_STARTS_PER_REVIEW
        for (game in Minigame.entries) {
            val state = staffing[game.ordinal]
            state.regulars = 0
            state.outings = 0
            state.atVenue = 0
            state.target = game.target(online.size)
            state.starts = MAX_STARTS_PER_GAME
            state.checks = MAX_CHECKS_PER_GAME
        }
        val returning = Array(Minigame.entries.size) { mutableListOf<Bot>() }
        val newcomers = mutableListOf<Bot>()
        for (bot in online.shuffled()) {
            if (!willing(bot)) continue
            val favorite = bot.preferences.favoriteMinigame
            if (favorite == null) {
                if (ready(bot, now)) newcomers += bot
                continue
            }
            val active = bot.scriptStack.findActiveMatching(favorite::matches).isPresent
            val state = staffing[favorite.ordinal]
            if (active) {
                state.outings++
                if (favorite.atVenue(bot)) state.atVenue++
                bot.onFavoriteOuting = true
            } else {
                if (bot.onFavoriteOuting) finishedOuting(bot, now)
                if (ready(bot, now)) returning[favorite.ordinal] += bot
            }
            state.regulars++
        }
        // Fill the least staffed games first without letting one game's entry checks consume another's budget.
        val order = Minigame.entries.filter { staffing[it.ordinal].target > 0 }.shuffled()
            .sortedBy { staffing[it.ordinal].let { state -> state.outings.toDouble() / state.target } }
        for (game in order) {
            val state = staffing[game.ordinal]
            val candidates = returning[game.ordinal]
            candidates.sortBy { it.position.computeLongestDistance(game.gathering) }
            for (bot in candidates) {
                if (!hasOpening(state)) break
                // Let the brain open the normal minigame diary when the bot is already idle.
                if (bot.scriptStack.size() != 0) dispatch(bot, game, state, now)?.let(bot.scriptStack::pushHead)
            }
        }
        for (game in order) {
            val state = staffing[game.ordinal]
            if (!hasOpening(state) || state.regulars >= state.target * 2) continue
            val idleRegulars = returning[game.ordinal].count { it.scriptStack.size() == 0 }
            // Give nearby recruits a head start while keeping distant candidates in the pool.
            val candidates = newcomers.sortedBy { it.position.computeLongestDistance(game.gathering) / 64 }
            for (bot in candidates) {
                if (!hasOpening(state) || state.outings >= state.target - idleRegulars ||
                    state.regulars >= state.target * 2) break
                if (bot.preferences.favoriteMinigame != null) continue
                val outing = dispatch(bot, game, state, now) ?: continue
                bot.preferences.favoriteMinigame = game
                state.regulars++
                bot.scriptStack.pushHead(outing)
            }
        }
        if (online.isEmpty() || reportedAt != Long.MIN_VALUE && now - reportedAt < REPORT_INTERVAL_MILLIS) return null
        reportedAt = now
        return Minigame.entries.joinToString(prefix = "Minigame regulars (outings/target, online regulars, at venue): ") {
            val state = staffing[it.ordinal]
            "${it.name}=${state.outings}/${state.target},${state.regulars},${state.atVenue}"
        }
    }

    private fun willing(bot: Bot): Boolean {
        val preference = bot.preferences
        val interest = preference.activities[BotActivity.MINIGAMES] ?: return false
        return interest.isFinite() && interest > 0.20 && preference.canChooseActivity(BotActivity.MINIGAMES) &&
            !bot.isEventBot && !preference.isPker && !preference.runeRunning.isIntroductory
    }

    private fun ready(bot: Bot, now: Long): Boolean = bot.minigameRetryAt <= now &&
        PkCoverage.safeToRecruit(bot) && bot.controllers.primary.javaClass == PlayerController::class.java

    private fun finishedOuting(bot: Bot, now: Long) {
        bot.onFavoriteOuting = false
        bot.minigameRetryAt = now + BETWEEN_VISITS_MILLIS
    }

    private fun hasOpening(state: Staffing): Boolean =
        startsLeft > 0 && state.outings < state.target && state.starts > 0 && state.checks > 0

    private fun dispatch(bot: Bot, game: Minigame, state: Staffing, now: Long): BotScript? {
        if (!hasOpening(state)) return null
        state.checks--
        val script = game.select(bot)
        if (script == null) {
            if (bot.preferences.favoriteMinigame == game) bot.minigameRetryAt = now + FAILED_CHECK_MILLIS
            return null
        }
        bot.onFavoriteOuting = true
        state.outings++
        state.starts--
        startsLeft--
        return script
    }
}
