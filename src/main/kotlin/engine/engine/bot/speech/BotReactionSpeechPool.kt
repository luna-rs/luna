package engine.bot.speech

import api.bot.script.BotGoals.goalLine
import engine.bot.speech.BotGreetings.lastGreetedBy
import engine.bot.speech.BotMonsterQuestions.monsterLine
import engine.bot.speech.BotReactionSpeechPool.ReactionSpeech
import engine.bot.speech.BotReactions.lastImpressedBy
import engine.bot.speech.BotReactions.lastRareDrop
import engine.bot.speech.BotReactions.lastSkillAdvanced
import engine.bot.speech.BotReactions.lastWitnessedSkillAdvance
import engine.bot.speech.BotSelf.selfLine
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Event
import io.luna.game.model.mob.bot.speech.BotSpeechPool
import java.nio.file.Paths

/**
 * A [BotSpeechPool] for short bot reactions to gameplay events.
 *
 * This pool loads event-specific reaction lines from `data/bots/speech/reactions.jsonc`. Each top-level JSONC key maps
 * to a [ReactionSpeech] category and contains short chat lines that can be selected when the matching event occurs.
 *
 * Some reaction lines support runtime tags. These tags are replaced when the line is selected, allowing reactions to
 * reference the relevant player, skill, level, drop, scammer, monster, or the reason for the bot's mood.
 *
 * @author lare96
 */
object BotReactionSpeechPool :
    BotSpeechPool<ReactionSpeech>(Paths.get("reactions.jsonc"), ReactionSpeech::class.java) {

    /**
     * Enumerates event-triggered bot reaction speech categories.
     *
     * Each category corresponds to a top-level key in `reactions.jsonc`. The lines in each category are intended to be
     * short and casual, with delivery determined by the matching event.
     */
    enum class ReactionSpeech {

        /**
         * Lines a bot may say when a real player says its name without greeting it.
         *
         * This category does not currently define any runtime tags.
         */
        CALLED,

        /**
         * Lines a bot may say after dying.
         *
         * This category does not currently define any runtime tags.
         */
        DIED,

        /**
         * Lines a bot may say after dying when it has already died today, in place of a [DIED] line.
         *
         * Supports `<count>` for how many times it has died today.
         */
        DIED_AGAIN,

        /**
         * Lines a bot may privately send to the player who killed it in the Wilderness.
         */
        PK_DEATH_PM,

        /**
         * Private follow-ups for a killer the bot previously messaged after a PK.
         */
        PK_DEATH_PM_FOLLOWUP,

        /**
         * Lines a bot may say back to a real player who greets it or the people around it.
         *
         * Supports `<name>` for the name of the player being greeted.
         */
        GREETED,

        /**
         * Lines a bot may say back to a real player it remembers, in place of a [GREETED] line.
         *
         * Supports `<name>` for the name of the player being greeted.
         */
        GREETED_AGAIN,

        /**
         * Lines a bot may privately send to a real player on its friends list who has just logged in.
         *
         * Supports `<name>` for the name of the player being greeted.
         */
        FRIEND_LOGIN,

        /**
         * Lines a bot may say when reacting positively to another player, item, achievement, or display of wealth.
         *
         * Supports `<name>` for the name of the player or entity that impressed the bot.
         */
        IMPRESSED,

        /**
         * Lines a bot may say when a real player asks what it is going for.
         *
         * Supports the goal tags: `<skill>`, `<level>`, `<target>`, `<left>`, `<unlock>` and `<ambition>`.
         */
        GOAL_ANSWER,

        /**
         * Lines a bot may say after gaining a level that leaves its aim a few levels off.
         *
         * Supports the goal tags.
         */
        GOAL_CLOSE,

        /**
         * Lines a bot may say when asked what it is going for, if it has no aim.
         *
         * This category does not currently define any runtime tags.
         */
        GOAL_NONE,

        /**
         * Lines a bot may say after reaching a level it was working toward.
         *
         * Supports the goal tags.
         */
        GOAL_REACHED,

        /**
         * Lines a bot may say after gaining a level.
         *
         * Supports `<skill>` for the advanced skill name and `<level>` for the new level.
         */
        LEVEL_UP,

        /**
         * Lines a bot may say after gaining a level while things have been going badly for it, in place of a
         * [LEVEL_UP] line.
         *
         * Supports `<skill>` for the advanced skill name and `<level>` for the new level.
         */
        LEVEL_UP_BAD_RUN,

        /**
         * Lines a bot may say after gaining a level while things have been going well for it, in place of a
         * [LEVEL_UP] line.
         *
         * Supports `<skill>` for the advanced skill name and `<level>` for the new level.
         */
        LEVEL_UP_GOOD_RUN,

        /**
         * Lines a bot may say when a real player asks whether a monster is hard, if one has killed it.
         *
         * Supports the monster tags: `<monster>`, `<hit>`, `<times>` and `<style>`.
         */
        MONSTER_DEADLY,

        /**
         * Lines a bot may say when a real player asks whether a monster is hard, if it has killed plenty and never
         * died to one.
         *
         * Supports the monster tags.
         */
        MONSTER_EASY,

        /**
         * Lines a bot may say when a real player asks whether a monster is hard, if it has fought a few.
         *
         * Supports the monster tags.
         */
        MONSTER_FINE,

        /**
         * Lines a bot may say when a real player asks how hard a monster hits, if one has hurt it.
         *
         * Supports the monster tags.
         */
        MONSTER_HIT,

        /**
         * Lines a bot may say when a real player asks how a monster attacks or what to pray against it, if it has
         * seen enough of its attacks.
         *
         * Supports the monster tags.
         */
        MONSTER_STYLE,

        /**
         * Lines a bot may say when a real player asks about a monster it has not fought.
         *
         * Supports `<monster>`.
         */
        MONSTER_UNKNOWN,

        /**
         * Lines a bot may say when a real player asks how it is doing, if things have been going badly.
         *
         * Supports `<why>` for the reason in a few words.
         */
        MOOD_BAD,

        /**
         * Lines a bot may say when a real player asks how it is doing, if things have been going well.
         *
         * Supports `<why>` for the reason in a few words.
         */
        MOOD_GOOD,

        /**
         * Lines a bot may say when a real player asks how it is doing, if nothing much has happened either way.
         *
         * This category does not currently define any runtime tags.
         */
        MOOD_OK,

        /**
         * Lines a bot may say after witnessing another player die.
         *
         * This category does not currently define any runtime tags.
         */
        OTHER_DIED,

        /**
         * Lines a bot may say after witnessing another player gain a level.
         *
         * Supports `<name>` for the name of the player who gained the level.
         */
        OTHER_LEVEL_UP,

        /**
         * Lines a bot may say after receiving a rare or valuable drop.
         *
         * Supports `<drop>` for the name of the rare or valuable drop.
         */
        RARE_DROP,

        /**
         * Lines a bot may say after its first kill of a boss.
         *
         * Supports `<boss>` for the boss as the bot calls it.
         */
        RECORD_BOSS,

        /**
         * Lines a bot may say after a drop worth more than any it remembers, following its [RARE_DROP] line.
         *
         * Supports `<drop>` for the name of the drop.
         */
        RECORD_DROP,

        /**
         * Lines a bot may say after the first player it kills.
         *
         * This category does not currently define any runtime tags.
         */
        RECORD_FIRST_KILL,

        /**
         * Lines a bot may say after reaching a round number of player kills.
         *
         * Supports `<kills>` for the number in words, such as "50 kills".
         */
        RECORD_KILLS,

        /**
         * Lines a bot may say when a session leaves it worth a round sum for the first time.
         *
         * Supports `<worth>` for the sum, such as "1m".
         */
        RECORD_WORTH,

        /**
         * Lines a bot may say as it attacks a player it holds a grudge against.
         *
         * This category does not currently define any runtime tags.
         */
        REVENGE,

        /**
         * Lines a bot may say when a real player asks how often it has died, if it has.
         *
         * Supports `<times>` for how often, such as "twice" or "like 40 times", and `<monster>` for the monster that
         * has killed it most, in the plural.
         */
        SELF_DEATHS,

        /**
         * Lines a bot may say when asked how often it has died, if it has not, or will not admit to it.
         *
         * This category does not currently define any runtime tags.
         */
        SELF_DEATHS_NONE,

        /**
         * Lines a bot may say when a real player asks about its best drop, or its latest.
         *
         * Supports `<drop>` for the name of the drop and `<from>` for the monster it came from, in the plural.
         */
        SELF_DROP,

        /**
         * Lines a bot may say when asked about its drops, if it remembers none.
         *
         * This category does not currently define any runtime tags.
         */
        SELF_DROP_NONE,

        /**
         * Lines a bot may say when a real player asks how many players it has killed, if it has killed any.
         *
         * Supports `<kills>` for its kills in words, such as "14 kills", and `<deaths>` for its deaths to players, such
         * as "9 deaths".
         */
        SELF_KILLS,

        /**
         * Lines a bot may say when asked how many players it has killed, if it has killed none.
         *
         * Supports `<deaths>` for its deaths to players in words.
         */
        SELF_KILLS_NONE,

        /**
         * Lines a bot may say when a real player asks how long it has played.
         *
         * Supports `<played>` for how long, such as "3 weeks", and `<since>` for the month it started in.
         */
        SELF_PLAYED,

        /**
         * Lines a bot may say when asked how long it has played, if its account is a few days old.
         *
         * This category does not currently define any runtime tags.
         */
        SELF_PLAYED_NEW,

        /**
         * Lines a bot may say after being scammed.
         *
         * Supports `<name>` for the name of the bot that scammed this bot.
         */
        SCAMMED
    }

    /**
     * Registers runtime tag resolvers for reaction lines.
     */
    init {
        setTag(ReactionSpeech.DIED_AGAIN, "<count>") { BotReactions.deathsToday(it) }
        setTag(ReactionSpeech.FRIEND_LOGIN, "<name>") { it.lastGreetedBy }
        setTag(ReactionSpeech.GREETED, "<name>") { it.lastGreetedBy }
        setTag(ReactionSpeech.GREETED_AGAIN, "<name>") { it.lastGreetedBy }
        setTag(ReactionSpeech.IMPRESSED, "<name>") { it.lastImpressedBy }
        for (goal in listOf(ReactionSpeech.GOAL_ANSWER, ReactionSpeech.GOAL_CLOSE, ReactionSpeech.GOAL_REACHED)) {
            setTag(goal, "<skill>") { it.goalLine.skill }
            setTag(goal, "<level>") { it.goalLine.level }
            setTag(goal, "<target>") { it.goalLine.target }
            setTag(goal, "<left>") { it.goalLine.left }
            setTag(goal, "<unlock>") { it.goalLine.unlock }
            setTag(goal, "<ambition>") { it.goalLine.ambition }
        }
        for (levelUp in listOf(ReactionSpeech.LEVEL_UP, ReactionSpeech.LEVEL_UP_BAD_RUN,
                               ReactionSpeech.LEVEL_UP_GOOD_RUN)) {
            setTag(levelUp, "<skill>") { it.lastSkillAdvanced.first }
            setTag(levelUp, "<level>") { it.lastSkillAdvanced.second }
        }
        for (monster in listOf(ReactionSpeech.MONSTER_DEADLY, ReactionSpeech.MONSTER_EASY,
                               ReactionSpeech.MONSTER_FINE, ReactionSpeech.MONSTER_HIT,
                               ReactionSpeech.MONSTER_STYLE, ReactionSpeech.MONSTER_UNKNOWN)) {
            setTag(monster, "<monster>") { it.monsterLine.monster }
            setTag(monster, "<hit>") { it.monsterLine.hit }
            setTag(monster, "<times>") { it.monsterLine.times }
            setTag(monster, "<style>") { it.monsterLine.style }
        }
        setTag(ReactionSpeech.MOOD_BAD, "<why>") { BotMoodQuestions.why(it) }
        setTag(ReactionSpeech.MOOD_GOOD, "<why>") { BotMoodQuestions.why(it) }
        setTag(ReactionSpeech.OTHER_LEVEL_UP, "<name>") { it.lastWitnessedSkillAdvance }
        setTag(ReactionSpeech.RARE_DROP, "<drop>") { it.lastRareDrop }
        setTag(ReactionSpeech.RECORD_BOSS, "<boss>") { it.selfLine.boss }
        setTag(ReactionSpeech.RECORD_DROP, "<drop>") { it.selfLine.drop }
        setTag(ReactionSpeech.RECORD_KILLS, "<kills>") { it.selfLine.kills }
        setTag(ReactionSpeech.RECORD_WORTH, "<worth>") { it.selfLine.worth }
        setTag(ReactionSpeech.SCAMMED, "<name>") {
            it.memory.people.latest(Event.SCAMMED_ME, Event.LURED_ME) ?: "null"
        }
        setTag(ReactionSpeech.SELF_DEATHS, "<times>") { it.selfLine.times }
        setTag(ReactionSpeech.SELF_DEATHS, "<monster>") { it.selfLine.monster }
        setTag(ReactionSpeech.SELF_DROP, "<drop>") { it.selfLine.drop }
        setTag(ReactionSpeech.SELF_DROP, "<from>") { it.selfLine.from }
        setTag(ReactionSpeech.SELF_KILLS, "<kills>") { it.selfLine.kills }
        setTag(ReactionSpeech.SELF_KILLS, "<deaths>") { it.selfLine.deaths }
        setTag(ReactionSpeech.SELF_KILLS_NONE, "<deaths>") { it.selfLine.deaths }
        setTag(ReactionSpeech.SELF_PLAYED, "<played>") { it.selfLine.played }
        setTag(ReactionSpeech.SELF_PLAYED, "<since>") { it.selfLine.since }
    }
}
