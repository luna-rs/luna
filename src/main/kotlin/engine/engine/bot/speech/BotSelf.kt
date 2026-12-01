package engine.bot.speech

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.script.BotGoals
import api.predef.*
import engine.bot.speech.BotReactionSpeechPool.ReactionSpeech
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.ItemNicknameDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Event
import io.luna.game.model.mob.bot.memory.BotSelfMemory.Count
import io.luna.game.model.mob.bot.memory.BotSelfMemory.Moment
import io.luna.game.model.mob.bot.speech.BotSpeech
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil

/**
 * A bot's own past: where it is written, and how the bot tells it.
 *
 * The reactions call in here when a bot kills, dies, gets a good drop or is cheated, and the brain when a session
 * leaves it worth more than ever. Each call counts what happened in the bot's memory of itself. A first, a round
 * number or a new best also gets a line, said after whatever the bot already says about it.
 *
 * Asked about its past, a bot answers the way a player would, without a count in front of it: small numbers exactly
 * and larger ones roughly. Some bots brag. A [PersonalityTemplateType.KID] and a bot that is confident and not bright
 * claim more kills and fewer deaths than they have, always by the same share, so their story doesn't change. The
 * memory itself holds the true numbers.
 *
 * @author TheLining
 */
object BotSelf {

    /**
     * What a bot is about to say about itself, for the tags of its lines. A part it has nothing for is
     * [BotGoals.MISSING], and a line that names it is skipped.
     *
     * @property drop The item of a drop, as the bot calls it.
     * @property from The monster a drop came from, in the plural.
     * @property kills The bot's player kills in words, such as "14 kills".
     * @property deaths The bot's deaths to players in words, such as "9 deaths".
     * @property times How often the bot has died, such as "twice" or "like 40 times".
     * @property monster The monster that has killed the bot most, in the plural.
     * @property played How long the bot has played, such as "3 weeks".
     * @property since The month the bot started in.
     * @property boss A boss, as the bot calls it.
     * @property worth A sum, such as "1m".
     */
    class Line(val drop: String = BotGoals.MISSING, val from: String = BotGoals.MISSING,
               val kills: String = BotGoals.MISSING, val deaths: String = BotGoals.MISSING,
               val times: String = BotGoals.MISSING, val monster: String = BotGoals.MISSING,
               val played: String = BotGoals.MISSING, val since: String = BotGoals.MISSING,
               val boss: String = BotGoals.MISSING, val worth: String = BotGoals.MISSING)

    /**
     * What a question about a bot's past is about.
     */
    enum class About {

        /**
         * Its best drop, or its latest one.
         */
        DROP,

        /**
         * The players it has killed, and how often players have killed it.
         */
        KILLS,

        /**
         * How often it has died.
         */
        DEATHS,

        /**
         * How long it has played.
         */
        PLAYED
    }

    /**
     * How far back a drop counts as a recent one, in milliseconds of real time.
     */
    internal const val LATELY_MILLIS = 24 * 3_600_000L

    /**
     * The largest number a bot gives exactly. Larger ones are rounded.
     */
    private const val EXACT_UP_TO = 12L

    /**
     * How many deaths to one kind of monster make it the one a bot names.
     */
    private const val NAMED_KILLER_DEATHS = 2

    /**
     * The fewest days an account has existed for before its bot stops calling itself new.
     */
    internal const val NEW_DAYS = 3L

    /**
     * How many ticks may pass between a kill and its drop.
     */
    private const val DROP_TICKS = 2L

    /**
     * The words bots put in front of a number they have rounded. Each bot always uses the same one.
     */
    private val ROUGHLY = listOf("like", "about", "around", "")

    /**
     * What players call the bosses.
     */
    private val BOSS_NAMES = mapOf("king black dragon" to "kbd", "kalphite queen" to "kq",
                                   "chaos elemental" to "chaos ele", "giant mole" to "mole")

    /**
     * What the bot is about to say about itself.
     */
    var Bot.selfLine by Attr.obj { Line() }

    /**
     * The name of the last monster this bot killed, and the world tick it died on.
     */
    private var Bot.lastMonsterKilled by Attr.obj { "" to -1L }

    /**
     * Takes in a kill. A bot's first player kill, a round number of them and its first kill of a boss get a line.
     *
     * @param bot The bot that made the kill.
     * @param victim The mob it killed.
     */
    fun killed(bot: Bot, victim: Mob) {
        val self = bot.memory.self
        if (victim is Player) {
            val moment = self.killedPlayer(victim.username) ?: return
            if (moment.what == Moment.FIRST_PLAYER_KILL) {
                announce(bot, ReactionSpeech.RECORD_FIRST_KILL, Line())
            } else {
                announce(bot, ReactionSpeech.RECORD_KILLS, Line(kills = "${moment.size} kills"))
            }
        } else if (victim is Npc) {
            val name = victim.def().name ?: return
            bot.lastMonsterKilled = name to world.currentTick
            if (self.killedMonster(name, victim.isBoss) != null) {
                announce(bot, ReactionSpeech.RECORD_BOSS, Line(boss = bossName(bot, name)))
            }
        }
    }

    /**
     * Takes in a death.
     *
     * @param bot The bot that died.
     * @param killer The mob that killed it.
     */
    fun died(bot: Bot, killer: Mob) {
        if (killer is Player || killer is Npc) {
            bot.memory.self.died(killer is Player)
        }
    }

    /**
     * Takes in a rare or valuable drop. One worth more than every drop the bot remembers gets a line.
     *
     * @param bot The bot that got the drop.
     * @param item The item.
     */
    fun dropped(bot: Bot, item: Item) {
        val (monster, tick) = bot.lastMonsterKilled
        val from = monster.takeIf { it.isNotEmpty() && world.currentTick - tick <= DROP_TICKS }
        val worth = world.economy.getPrice(item.id) * item.amount
        if (bot.memory.self.dropped(item.id, worth, from)) {
            announce(bot, ReactionSpeech.RECORD_DROP, Line(drop = itemName(bot, item.id)))
        }
    }

    /**
     * Takes in the bot being scammed or lured. Whoever did it is already in its memory of people.
     *
     * @param bot The bot that was cheated.
     */
    fun cheated(bot: Bot) {
        bot.memory.self.cheated(bot.memory.people.latest(Event.SCAMMED_ME, Event.LURED_ME))
    }

    /**
     * Takes in what a bot is worth as a session ends. Passing a round sum for the first time gets a line.
     *
     * @param bot The bot.
     * @param wealth What everything it owns is worth.
     */
    @JvmStatic
    fun worth(bot: Bot, wealth: Long) {
        val mark = bot.memory.self.worth(wealth) ?: return
        announce(bot, ReactionSpeech.RECORD_WORTH, Line(worth = sum(mark.size)))
    }

    /**
     * Whether a bot has anything to tell about a part of its past.
     *
     * @param bot The bot.
     * @param about The part asked about.
     * @param lately Whether a question about drops asks for a recent one.
     */
    fun has(bot: Bot, about: About, lately: Boolean): Boolean {
        val self = bot.memory.self
        return when (about) {
            About.DROP -> (if (lately) self.latest(Moment.DROP, LATELY_MILLIS) else self.best(Moment.DROP)) != null
            About.KILLS -> self.count(Count.PLAYER_KILLS) > 0 || self.count(Count.DEATHS_TO_PLAYERS) > 0
            About.DEATHS -> self.deaths() > 0
            About.PLAYED -> true
        }
    }

    /**
     * Picks the kind of line that answers a question about a bot's past and what fills its tags.
     *
     * @param bot The bot answering.
     * @param about The part asked about.
     * @param lately Whether a question about drops asks for a recent one.
     */
    fun answer(bot: Bot, about: About, lately: Boolean): Pair<ReactionSpeech, Line> {
        val self = bot.memory.self
        val roughly = roughly(bot.username)
        return when (about) {
            About.DROP -> {
                val drop = if (lately) self.latest(Moment.DROP, LATELY_MILLIS) else self.best(Moment.DROP)
                if (drop == null) {
                    ReactionSpeech.SELF_DROP_NONE to Line()
                } else {
                    ReactionSpeech.SELF_DROP to Line(
                        drop = itemName(bot, drop.item),
                        from = drop.name?.let { BotMonsterQuestions.plural(it.lowercase()) } ?: BotGoals.MISSING)
                }
            }
            About.KILLS -> kills(self.count(Count.PLAYER_KILLS), self.count(Count.DEATHS_TO_PLAYERS),
                                 bot.personality, roughly)
            About.DEATHS -> deaths(self.deaths(), worstKiller(bot), bot.personality, roughly)
            About.PLAYED -> played(bot.createdAt, Instant.ofEpochMilli(bot.memory.realTime()))
        }
    }

    /**
     * The drop a bot got lately, as it calls it, for saying why it is in a good mood.
     *
     * @param bot The bot.
     * @return The item's name, or `null` if the bot remembers no drop from the last day.
     */
    internal fun latestDrop(bot: Bot): String? =
        bot.memory.self.latest(Moment.DROP, LATELY_MILLIS)?.let { itemName(bot, it.item) }

    /**
     * The answer to a question about a bot's player kills.
     *
     * @param kills The players it has killed.
     * @param deaths The times a player has killed it.
     * @param personality Its personality, which decides whether it brags.
     * @param roughly The word it puts in front of a rounded number.
     */
    internal fun kills(kills: Long, deaths: Long, personality: BotPersonality,
                       roughly: String): Pair<ReactionSpeech, Line> {
        val saidKills = claimedKills(kills, personality)
        val saidDeaths = claimedDeaths(deaths, personality)
        val line = Line(kills = if (saidKills > 0) counted(saidKills, "kill", roughly) else BotGoals.MISSING,
                        deaths = if (saidDeaths > 0) counted(saidDeaths, "death", roughly) else BotGoals.MISSING)
        return (if (saidKills > 0) ReactionSpeech.SELF_KILLS else ReactionSpeech.SELF_KILLS_NONE) to line
    }

    /**
     * The answer to a question about how often a bot has died.
     *
     * @param deaths Its deaths to players and monsters together.
     * @param killer The monster that has killed it most, in the plural, or `null`.
     * @param personality Its personality, which decides whether it brags.
     * @param roughly The word it puts in front of a rounded number.
     */
    internal fun deaths(deaths: Long, killer: String?, personality: BotPersonality,
                        roughly: String): Pair<ReactionSpeech, Line> {
        val said = claimedDeaths(deaths, personality)
        if (said <= 0) {
            return ReactionSpeech.SELF_DEATHS_NONE to Line()
        }
        return ReactionSpeech.SELF_DEATHS to Line(times = times(said, roughly), monster = killer ?: BotGoals.MISSING)
    }

    /**
     * The answer to a question about how long a bot has played.
     *
     * @param created When its account was made.
     * @param now The time now.
     */
    internal fun played(created: Instant, now: Instant): Pair<ReactionSpeech, Line> {
        val days = ChronoUnit.DAYS.between(created, now).coerceAtLeast(0)
        if (days < NEW_DAYS) {
            return ReactionSpeech.SELF_PLAYED_NEW to Line()
        }
        val played = when {
            days < 6 -> "$days days"
            days < 10 -> "a week"
            days < 18 -> "2 weeks"
            days < 25 -> "3 weeks"
            days < 45 -> "a month"
            days < 320 -> "${maxOf(2, Math.round(days / 30.4))} months"
            days < 550 -> "a year"
            else -> "${Math.round(days / 365.0)} years"
        }
        // A month name alone is only clear for an account under a year old.
        val since = if (days >= 25 && days < 320) {
            created.atZone(ZoneId.systemDefault()).month.name.lowercase()
        } else {
            BotGoals.MISSING
        }
        return ReactionSpeech.SELF_PLAYED to Line(played = played, since = since)
    }

    /**
     * Whether a bot with this personality brags about its kills and deaths.
     */
    internal fun brags(personality: BotPersonality): Boolean =
        personality.type == PersonalityTemplateType.KID || personality.isStupidlyConfident

    /**
     * The player kills a bot says it has. A bragging bot claims half as many again, up to two and a half times as
     * many for the most confident. A bot with no kills claims none.
     */
    internal fun claimedKills(kills: Long, personality: BotPersonality): Long {
        if (kills <= 0 || !brags(personality)) {
            return kills.coerceAtLeast(0)
        }
        val confidence = personality.confidence.let { if (it.isFinite()) it.coerceIn(0.0, 1.0) else 0.5 }
        // The small step back keeps a product that should be whole from rounding up to the next number.
        return ceil(kills * (1.5 + confidence) - 1e-9).toLong()
    }

    /**
     * The deaths a bot says it has had. A bragging bot admits to half.
     */
    internal fun claimedDeaths(deaths: Long, personality: BotPersonality): Long =
        if (brags(personality)) deaths.coerceAtLeast(0) / 2 else deaths.coerceAtLeast(0)

    /**
     * A number as a player would give it from memory: exact up to [EXACT_UP_TO], then to the nearest 5, 10, 50 or 100.
     */
    internal fun rough(count: Long): Long {
        val step = when {
            count <= EXACT_UP_TO -> return count
            count < 50 -> 5L
            count < 200 -> 10L
            count < 1_000 -> 50L
            else -> 100L
        }
        return (count + step / 2) / step * step
    }

    /**
     * A count of things in words: "1 kill", "9 kills", "like 40 kills".
     *
     * @param count How many. At least one.
     * @param noun The thing counted, in the singular.
     * @param roughly The word that goes in front of a rounded number, or an empty one.
     */
    internal fun counted(count: Long, noun: String, roughly: String): String = when {
        count == 1L -> "1 $noun"
        count <= EXACT_UP_TO -> "$count ${noun}s"
        else -> "$roughly ${rough(count)} ${noun}s".trim()
    }

    /**
     * How often something happened, in words: "once", "twice", "5 times", "like 40 times".
     *
     * @param count How often. At least once.
     * @param roughly The word that goes in front of a rounded number, or an empty one.
     */
    internal fun times(count: Long, roughly: String): String = when {
        count == 1L -> "once"
        count == 2L -> "twice"
        count <= EXACT_UP_TO -> "$count times"
        else -> "$roughly ${rough(count)} times".trim()
    }

    /**
     * A round sum of coins as players write it: "100k", "1m", "10m", "1b".
     */
    internal fun sum(amount: Long): String = when {
        amount >= 1_000_000_000L -> "${amount / 1_000_000_000L}b"
        amount >= 1_000_000L -> "${amount / 1_000_000L}m"
        amount >= 1_000L -> "${amount / 1_000L}k"
        else -> amount.toString()
    }

    /**
     * The word a bot puts in front of a number it has rounded, always the same for one bot.
     */
    internal fun roughly(username: String): String = ROUGHLY[abs(username.hashCode() % ROUGHLY.size)]

    /**
     * The monster that has killed a bot most, in the plural, if one has killed it at least [NAMED_KILLER_DEATHS]
     * times.
     */
    private fun worstKiller(bot: Bot): String? =
        bot.memory.knowHow.monsters().filter { it.deaths >= NAMED_KILLER_DEATHS }.maxByOrNull { it.deaths }
            ?.let { BotMonsterQuestions.plural(it.kind.name.lowercase()) }

    /**
     * An item as a bot calls it. A social bot uses the name players give it.
     */
    private fun itemName(bot: Bot, id: Int): String =
        if (rand(social(bot))) ItemNicknameDefinition.getNickname(id)
        else ItemDefinition.ALL.retrieve(id).name.lowercase()

    /**
     * A boss as a bot calls it. A social bot uses the short name if players have one.
     */
    private fun bossName(bot: Bot, name: String): String {
        val plain = name.lowercase()
        return BOSS_NAMES[plain]?.takeIf { rand(social(bot)) } ?: plain
    }

    /**
     * Queues a line about a moment, more readily for a social bot. It goes to the head of the bot's speech, so a
     * reaction queued right after it is said first.
     */
    private fun announce(bot: Bot, kind: ReactionSpeech, line: Line) {
        if (!rand(0.5 + 0.5 * social(bot))) {
            return
        }
        bot.selfLine = line
        BotReactionSpeechPool.take(bot, kind, BotGoals::complete)?.let {
            bot.speechStack.pushHead(BotSpeech(it, rand(6, 14)))
        }
    }

    /**
     * A bot's social trait as a chance from 0 to 1.
     */
    private fun social(bot: Bot): Double {
        val social = bot.personality.social
        return if (social.isFinite()) social.coerceIn(0.0, 1.0) else 0.0
    }
}
