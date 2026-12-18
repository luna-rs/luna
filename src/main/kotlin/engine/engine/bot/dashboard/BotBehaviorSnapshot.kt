package engine.bot.dashboard

import api.bot.action.trading.BotTradeIntentions
import api.bot.script.BotScript
import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableMap
import engine.bot.BotItemAcquisitionLog
import engine.item.developerItem.DeveloperInspection
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType
import io.luna.game.model.mob.bot.memory.BotGoalsMemory
import java.time.Instant

/**
 * What one bot is doing now.
 *
 * @property activity What the bot chose to do, or `null` between activities.
 * @property scripts The script stack from the top: the script the bot is running, then the ones that wait for it.
 * @property production The lines that the developer item shows above its script queue: what the bot last decided to
 * produce and how far its current recipe is. Empty when it has neither.
 * @author cbartram
 */
data class BotDoingSnapshot(val activity: ActivitySnapshot?,
                            val scripts: List<ScriptSnapshot>,
                            val production: List<String>) {
    companion object {

        /**
         * Copies what [bot] is doing. Game thread only.
         */
        fun of(bot: Bot): BotDoingSnapshot {
            val scripts = bot.scriptStack.scripts
            return BotDoingSnapshot(
                activity = bot.memory.diary.current().orElse(null)?.let {
                    ActivitySnapshot(it.activity, skillName(it.skill), it.elapsedMillis)
                },
                scripts = ImmutableList.copyOf(scripts.map { ScriptSnapshot.of(it) }),
                production = ImmutableList.copyOf(DeveloperInspection.productionLines(bot, scripts)))
        }
    }
}

/**
 * The activity a bot chose.
 *
 * @property skill The skill it is about, or `null` when it is about none.
 * @property elapsedMillis How long the bot has been at it. The time it spent logged out meanwhile does not count.
 * @author cbartram
 */
data class ActivitySnapshot(val name: String, val skill: String?, val elapsedMillis: Long)

/**
 * One script on a bot's stack.
 *
 * @property name The simple class name, or that of the class that declares the script when it is anonymous.
 * @property started When it last started or resumed, or `null` before its first start.
 * @author cbartram
 */
data class ScriptSnapshot(val name: String, val status: ScriptStatus, val started: Instant?) {
    companion object {

        /**
         * Reads only where [script] is in its life. Its saved state is left alone, because some scripts update their
         * budgets when they are asked for it.
         */
        internal fun of(script: BotScript) = ScriptSnapshot(scriptName(script), status(script), script.lastStartedAt)

        private fun status(script: BotScript) = when {
            script.isIdle() -> ScriptStatus.IDLE
            script.isRunning() -> ScriptStatus.RUNNING
            script.isPaused() -> ScriptStatus.PAUSED
            script.isTerminated() -> ScriptStatus.TERMINATED
            else -> ScriptStatus.FINISHED
        }
    }
}

/**
 * Where a script is in its life.
 *
 * @author cbartram
 */
enum class ScriptStatus {

    /**
     * It has not started yet.
     */
    IDLE,

    /**
     * It is running now.
     */
    RUNNING,

    /**
     * It was interrupted, and carries on when it is at the top of the stack again.
     */
    PAUSED,

    /**
     * It was stopped for good, and leaves the stack when it is at the top.
     */
    TERMINATED,

    /**
     * It is done, and leaves the stack when it is at the top.
     */
    FINISHED
}

/**
 * The items one bot is trying to get, by the kind of want. An item can be wanted in more than one way. The lists are
 * ordered by item id, [supplies] by skill first.
 *
 * @property explicit Saved targets that the bot restocks forever.
 * @property temporary Wants that end as soon as the bot owns enough.
 * @property activity Stock that an activity needs. The bot drops it when it expires.
 * @property toolUpgrades Better tools the bot wants to buy. It drops them when they expire.
 * @property supplies What the bot keeps in stock for the skills it trains. It drops them when they expire.
 * @author cbartram
 */
data class BotWantsSnapshot(val explicit: List<WantedItemSnapshot>,
                            val temporary: List<WantedItemSnapshot>,
                            val activity: List<StockTargetSnapshot>,
                            val toolUpgrades: List<ToolUpgradeSnapshot>,
                            val supplies: List<StockTargetSnapshot>) {
    companion object {

        /**
         * Copies what [bot] wants. Game thread only.
         */
        fun of(bot: Bot): BotWantsSnapshot {
            val preferences = bot.preferences
            return BotWantsSnapshot(
                explicit = ImmutableList.copyOf(preferences.explicitWantedItemTargets.map { (id, target) ->
                    WantedItemSnapshot(id, itemName(id), target)
                }.sortedBy { it.id }),
                temporary = ImmutableList.copyOf(preferences.temporaryWantedItems.asSequence().map {
                    WantedItemSnapshot(it.id, itemName(it.id), it.target)
                }.sortedBy { it.id }.iterator()),
                activity = ImmutableList.copyOf(BotTradeIntentions.recordedSupplyPlans(bot).map {
                    StockTargetSnapshot(it.itemId, itemName(it.itemId), it.minimum, it.target,
                        Instant.ofEpochMilli(it.expires))
                }),
                toolUpgrades = ImmutableList.copyOf(BotTradeIntentions.recordedToolUpgrades(bot).map { plan ->
                    ToolUpgradeSnapshot(plan.itemId, itemName(plan.itemId),
                        ImmutableList.copyOf(plan.satisfying.map { itemName(it) }), plan.fallback?.let { itemName(it) },
                        Instant.ofEpochMilli(plan.expires))
                }),
                supplies = ImmutableList.copyOf(bot.memory.supplies.plans().flatMap { plan ->
                    plan.items.entries.sortedBy { it.key }.map { (id, stock) ->
                        StockTargetSnapshot(id, itemName(id), stock.minimum, stock.target,
                            Instant.ofEpochMilli(plan.expiresAt), skillName(plan.skill))
                    }
                }))
        }
    }
}

/**
 * An item a bot wants until it owns enough.
 *
 * @property target How many it wants to own.
 * @author cbartram
 */
data class WantedItemSnapshot(val id: Int, val name: String, val target: Int)

/**
 * An item a bot wants in stock for a while.
 *
 * @property minimum The least it needs to own to start working.
 * @property target How many it wants to own.
 * @property expires When it drops the want.
 * @property skill The skill the stock is for, or `null` for the stock of an activity.
 * @author cbartram
 */
data class StockTargetSnapshot(val id: Int,
                               val name: String,
                               val minimum: Int,
                               val target: Int,
                               val expires: Instant,
                               val skill: String? = null)

/**
 * A better tool a bot wants.
 *
 * @property satisfying The tools that end the search, best first. The wanted one is the last.
 * @property fallback The owned tool the bot keeps until then, or `null` when it has none.
 * @property expires When it drops the want.
 * @author cbartram
 */
data class ToolUpgradeSnapshot(val id: Int,
                               val name: String,
                               val satisfying: List<String>,
                               val fallback: String?,
                               val expires: Instant)

/**
 * What one bot is working toward.
 *
 * @property ambition What the account is for, or `null` when it has none.
 * @property aim The next level it is going for, or `null` when it has none.
 * @author cbartram
 */
data class BotGoalsSnapshot(val ambition: AmbitionSnapshot?, val aim: AimSnapshot?) {
    companion object {

        /**
         * Copies the goals of [bot]. Game thread only.
         */
        fun of(bot: Bot): BotGoalsSnapshot {
            val goals = bot.memory.goals
            return BotGoalsSnapshot(
                ambition = goals.ambitionKind()?.let { kind ->
                    AmbitionSnapshot(kind.name, skillName(goals.ambitionSkill()), when (kind) {
                        BotGoalsMemory.Kind.SKILL -> bot.skills.getSkill(goals.ambitionSkill()).staticLevel
                        BotGoalsMemory.Kind.COMBAT -> bot.combatLevel
                        BotGoalsMemory.Kind.TOTAL -> totalLevel(bot)
                        BotGoalsMemory.Kind.BUILD -> null
                    }, goals.ambitionTarget().takeIf { it > 0 })
                },
                aim = if (goals.hasAim()) {
                    AimSnapshot(Skill.getName(goals.aimSkill()), bot.skills.getSkill(goals.aimSkill()).staticLevel,
                        goals.aimTarget(), goals.aimReason(), goals.progress())
                } else null)
        }
    }
}

/**
 * The long goal of a bot.
 *
 * @property kind `SKILL` for a level in one skill, `BUILD` for a finished PK build, `COMBAT` for a combat level or
 * `TOTAL` for a total level.
 * @property skill The skill of a `SKILL` ambition, otherwise `null`.
 * @property level How far the bot is now, as the same kind of level as [target]. `null` for a build.
 * @property target The level it is going for. `null` for a build.
 * @author cbartram
 */
data class AmbitionSnapshot(val kind: String, val skill: String?, val level: Int?, val target: Int?)

/**
 * The near goal of a bot.
 *
 * @property level The level it has now, without boosts or drains.
 * @property target The level it is going for.
 * @property reason What that level unlocks, or `null` when the bot has no reason.
 * @property progress How much of the experience it has gained since it set the aim, from 0.0 to 1.0.
 * @author cbartram
 */
data class AimSnapshot(val skill: String, val level: Int, val target: Int, val reason: String?, val progress: Double)

/**
 * What one bot remembers and feels.
 *
 * @property memory The lines that the developer item shows under "View memory", without the last one. That one is the
 * mood, which is in [emotions].
 * @property emotions How likely the bot is to feel each emotion, by its name. 0.0 or less is never and 1.0 or more
 * always.
 * @author cbartram
 */
data class BotMindSnapshot(val memory: List<String>, val emotions: Map<String, Double>) {
    companion object {

        /**
         * Copies the mind of [bot]. Game thread only.
         */
        fun of(bot: Bot): BotMindSnapshot {
            val emotions = ImmutableMap.builder<String, Double>()
            EmotionType.entries.forEach { emotions.put(it.name, bot.emotions.score(it)) }
            return BotMindSnapshot(ImmutableList.copyOf(bot.memory.describe()), emotions.build())
        }
    }
}

/**
 * What one bot did lately. Every list starts with the oldest.
 *
 * @property log The last lines of its decision log.
 * @property chat The last messages it sent. The ones it receives are not recorded.
 * @property acquisitions The last notable items it got.
 * @author cbartram
 */
data class BotRecentSnapshot(val log: List<LogLineSnapshot>,
                             val chat: List<ChatMessageSnapshot>,
                             val acquisitions: List<AcquisitionSnapshot>) {
    companion object {

        /**
         * Copies what [bot] did lately. Game thread only.
         */
        fun of(bot: Bot) = BotRecentSnapshot(
            log = ImmutableList.copyOf(bot.logManager.recentEntries().map { LogLineSnapshot(it.timestamp, it.text) }),
            chat = ImmutableList.copyOf(bot.logManager.recentMessages().map {
                ChatMessageSnapshot(it.timestamp, it.type.name, it.text, it.recipient)
            }),
            acquisitions = ImmutableList.copyOf(BotItemAcquisitionLog.recent(bot).map {
                AcquisitionSnapshot(it.timestamp, it.itemId, itemName(it.itemId), it.amount, it.source)
            }))
    }
}

/**
 * One line of a bot's decision log.
 *
 * @author cbartram
 */
data class LogLineSnapshot(val time: Instant, val text: String)

/**
 * One message a bot sent.
 *
 * @property channel `CHAT` for public chat, `PM` for a private message or `GENERIC` for a notice to one player.
 * @property recipient Who it was sent to, or `null` when it was not sent to one player.
 * @author cbartram
 */
data class ChatMessageSnapshot(val time: Instant, val channel: String, val text: String, val recipient: String?)

/**
 * One notable item a bot got.
 *
 * @property id The item as it arrived, so a bank note has the note's id.
 * @property source Where it came from, such as `TRADE partner=bob`.
 * @author cbartram
 */
data class AcquisitionSnapshot(val time: Instant, val id: Int, val name: String, val amount: Int, val source: String)

/**
 * The script's class name. An anonymous script has none, so it goes by the class that declares it, such as
 * `MinigameCoordinator`.
 */
internal fun scriptName(script: BotScript): String =
    script.javaClass.simpleName.ifEmpty { script.javaClass.name.substringAfterLast('.').substringBefore('$') }

/**
 * The levels in all skills together, without boosts or drains.
 */
internal fun totalLevel(bot: Bot): Int = bot.skills.sumOf { it.staticLevel }

private fun skillName(skill: Int): String? = Skill.NAMES.getOrNull(skill)

private fun itemName(id: Int): String = ItemDefinition.ALL.retrieve(id).name
