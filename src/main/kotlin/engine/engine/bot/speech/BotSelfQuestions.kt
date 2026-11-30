package engine.bot.speech

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.script.BotGoals
import api.predef.*
import engine.bot.speech.BotSelf.About
import engine.bot.speech.BotSelf.selfLine
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotAttention
import io.luna.game.model.mob.bot.brain.BotAttention.Notice
import io.luna.game.model.mob.bot.speech.BotSpeech

/**
 * Bots answering a real player who asks about their past: their best drop, their kills, how often they have died and
 * how long they have played.
 *
 * A question put to a bot by name ("bob whats ur best drop") is answered by that bot, whatever it has to tell. A
 * question to everyone gets one answer, from a bot that can see the speaker, is free to chat and passes a roll on its
 * social trait. A bot with something to tell is preferred, and sometimes one with nothing says so.
 *
 * Each answer goes to the bot's [BotAttention], like a greeting, so it waits a few ticks and is dropped if the speaker
 * has gone.
 *
 * @author TheLining
 */
object BotSelfQuestions : BotChatHandler {

    /**
     * A question about a bot's past.
     *
     * @property about The part of its past asked about.
     * @property lately Whether a question about drops asks for a recent one.
     */
    class Question(val about: About, val lately: Boolean)

    /**
     * How many ticks pass before bots hear the same player ask again.
     */
    private const val SPEAKER_COOLDOWN = 50L

    /**
     * How many ticks pass before a bot answers another question about its past.
     */
    private const val ANSWER_COOLDOWN = 300L

    /**
     * How many ticks an answer may still be said in, if the bot is busy when its delay ends.
     */
    private const val REPLY_LIFETIME = 15

    /**
     * The chance that a question to everyone is answered by a bot with nothing to tell, when no bot has anything.
     */
    private const val NOTHING_ANSWER_CHANCE = 0.5

    private const val YOU = "(?:you|u|ya)"
    private const val YOUR = "(?:your|ur|yer|ya)"
    private const val WHATS = "(?:whats|what s|what is|what was|wats|wat s|wuts)"
    private const val BEST = "(?:best|biggest|rarest|luckiest|nicest)"
    private const val ACCOUNT = "(?:acc|account|char|character)"

    /**
     * How players ask about drops: "whats ur best drop", "best drop?", "whats the best drop u ever got", "any good
     * drops".
     */
    private val DROP = Regex(
        "\\b$WHATS $YOUR $BEST (?:drop|loot)\\b|" +
            "\\b$WHATS (?:the )?$BEST (?:drop|loot) $YOU(?: ve| have)?(?: ever)? (?:got|gotten|get|had)\\b|" +
            "^(?:$YOUR )?$BEST (?:drop|loot)(?: ever)?$|" +
            "\\b(?:any|ever (?:get|got|had)|got any|had any|get any|getting any) " +
            "(?:good|nice|rare|decent|big) (?:drops?|loot)\\b")

    /**
     * Words that make a question about drops one about recent drops.
     */
    private val LATELY = Regex("\\b(?:lately|today|recently|tonight|so far|yet)\\b")

    /**
     * How players ask about player kills: "how many kills u got", "how many ppl have u pked", "whats ur kdr", "have u
     * ever killed anyone".
     */
    private val KILLS = Regex(
        "\\bhow many (?:kills|pks|pk s|players|ppl|people) (?:(?:do|have|did) )?$YOU\\b|" +
            "\\b$WHATS $YOUR (?:kdr|kd|k d|k d r|kill count|killcount|kills|pk count)\\b|" +
            "^(?:$YOUR )?(?:kdr|k d r|k d)$|" +
            "\\b(?:have |did )?$YOU ever (?:pked|pk ed|pk d|pk|killed|kill) " +
            "(?:any1|any 1|anyone|anybody|some1|someone|a player|players|ppl|people)\\b")

    /**
     * How players ask about deaths: "how many times have u died", "have you ever died", "how many deaths u got".
     */
    private val DEATHS = Regex(
        "\\bhow (?:many|often) (?:times )?(?:(?:have|did|do) )?$YOU (?:died|die|dyed|been killed)\\b|" +
            "\\b(?:have |did )?$YOU ever (?:died|die|dyed)\\b|" +
            "\\bhow many deaths (?:(?:do|have) )?$YOU\\b")

    /**
     * How players ask how long someone has played: "how long have u played", "how long u been playing", "when did
     * you start", "how old is ur acc", "u new?".
     */
    private val PLAYED = Regex(
        "\\bhow long (?:(?:have|did) )?$YOU (?:been )?(?:played|playing|play|had (?:this|that|$YOUR) $ACCOUNT)\\b|" +
            "\\bwhen did $YOU (?:start|join|begin|make (?:this|that|$YOUR) $ACCOUNT)\\b|" +
            "\\bhow old is (?:this|that|$YOUR) $ACCOUNT\\b|" +
            "^(?:are |r )?$YOU new(?: here| to (?:rs|runescape|this|the game))?$")

    /**
     * Words one of the short questions has, which only read as a question once a bot's name is taken off: "bob
     * kdr?", "best drop bob?", "bob u new".
     */
    private val SHORT_QUESTION = Regex("\\b(?:drop|loot|kdr|k d|new)\\b")

    /**
     * The most words a short question put to a bot by name has.
     */
    private const val MOST_SHORT_WORDS = 7

    /**
     * The world tick from which bots hear this player's questions again.
     */
    private var Player.nextSelfQuestionHeard by Attr.long()

    /**
     * The world tick from which this bot answers another question about its past.
     */
    private var Bot.nextSelfAnswer by Attr.long()

    override fun handle(message: BotChatMessage): Boolean {
        val speaker = message.speaker
        val now = world.currentTick
        if (speaker.isBot || now < speaker.nextSelfQuestionHeard) {
            return false
        }
        val words = BotGreetings.words(message.text)
        val rest = words.drop(BotGreetings.greetingWords(words))
        val question = parse(rest) ?: addressed(rest, message) ?: return false
        speaker.nextSelfQuestionHeard = now + SPEAKER_COOLDOWN
        val named = message.hearers.filter { BotGreetings.names(rest, it.username) }
        val willing = if (named.isNotEmpty()) {
            named.filter { BotGreetings.onSpeakingTerms(it, speaker) && rand(0.5 + 0.5 * social(it)) }
        } else {
            val free = message.hearers.filter { now >= it.nextSelfAnswer && BotGreetings.onSpeakingTerms(it, speaker) }
            free.filter { BotSelf.has(it, question.about, question.lately) && rand(social(it)) }.ifEmpty {
                if (rand(NOTHING_ANSWER_CHANCE)) free.filter { rand(social(it)) } else emptyList()
            }
        }
        val answer = BotAttention.Reaction { bot, source -> say(bot, source, question) }
        for (bot in BotReactions.pickResponders(willing, 1)) {
            val delay = BotGreetings.replyTicks(bot.personality.dexterity)
            if (bot.attention.offer(Notice.QUESTION, speaker, delay, REPLY_LIFETIME, answer)) {
                bot.nextSelfAnswer = now + ANSWER_COOLDOWN
                return true
            }
        }
        return false
    }

    /**
     * Reads a question about a bot's past from a message.
     *
     * @param words The words of the message in lowercase, without a leading greeting.
     * @return The question, or `null` if the message doesn't ask about anyone's past.
     */
    internal fun parse(words: List<String>): Question? {
        if (words.isEmpty()) {
            return null
        }
        val text = words.joinToString(" ")
        val about = when {
            DROP.containsMatchIn(text) -> About.DROP
            KILLS.containsMatchIn(text) -> About.KILLS
            DEATHS.containsMatchIn(text) -> About.DEATHS
            PLAYED.containsMatchIn(text) -> About.PLAYED
            else -> return null
        }
        return Question(about, about == About.DROP && LATELY.containsMatchIn(text))
    }

    /**
     * A message with a player's name taken off its start or end, whether the full name or the name less its digits.
     *
     * @param words The words of the message, without a leading greeting.
     * @param username The name to take off.
     * @return The rest of the message, or `null` if it doesn't start or end with the name or is nothing else.
     */
    internal fun withoutName(words: List<String>, username: String): List<String>? {
        val full = BotGreetings.words(username.lowercase())
        val short = BotGreetings.words(BotGreetings.shortName(username))
        for (name in listOf(full, short)) {
            if (name.isEmpty() || name.size >= words.size) {
                continue
            }
            if (words.take(name.size) == name) {
                return words.drop(name.size)
            }
            if (words.takeLast(name.size) == name) {
                return words.dropLast(name.size)
            }
        }
        return null
    }

    /**
     * Reads a short question put to a bot by name, which [parse] misses because the name is in the way. The bots
     * that hear the message are only looked up for a short message with one of the words such a question has.
     */
    private fun addressed(words: List<String>, message: BotChatMessage): Question? {
        if (words.size > MOST_SHORT_WORDS || !SHORT_QUESTION.containsMatchIn(words.joinToString(" "))) {
            return null
        }
        return message.hearers.firstNotNullOfOrNull { bot -> withoutName(words, bot.username)?.let(::parse) }
    }

    /**
     * A bot's social trait as a chance from 0 to 1.
     */
    private fun social(bot: Bot): Double {
        val social = bot.personality.social
        return if (social.isFinite()) social.coerceIn(0.0, 1.0) else 0.0
    }

    private fun say(bot: Bot, source: Mob, question: Question): Boolean {
        if (source !is Player) {
            return true
        }
        if (!BotGreetings.canTalk(bot)) {
            return false
        }
        val (kind, line) = BotSelf.answer(bot, question.about, question.lately)
        bot.selfLine = line
        BotReactionSpeechPool.take(bot, kind, BotGoals::complete)?.let { bot.speechStack.pushHead(BotSpeech(it, 0)) }
        return true
    }
}
