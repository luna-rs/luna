package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotLightSources
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.bot.script.QuestBotScript
import api.bot.social.BotIdleEmotes
import engine.widget.settings.Emote
import game.bot.scripts.quests.QuestAttemptData
import game.content.lostTribe.LostTribe as Quest
import game.content.lostTribe.TribeCaves as Caves
import game.content.lostTribe.TribeDialogue as Dialogue
import game.content.questRewards.QuestRewards.owns
import game.skill.mining.Pickaxe
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.path.route.RoutePathfinder
import io.luna.game.model.path.route.RouteStrategy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Investigates the breach using the player's interactions, including a first unescorted crossing of the mine.
 *
 * @author lare96
 */
class LostTribeBotScript(bot: Bot, private val data: Data = Data()) : QuestBotScript(bot) {
    companion object {
        private val castle = Position(3209, 3219, 1)
        private val kitchen = Position(3209, 3215)
        private val library = Position(3209, 3495)
        private val village = Position(2958, 3511)
        private val chest = Position(3209, 3217, 1)
        private val crate = Position(3152, 9645)
        private val shelf = Position(3207, 3496)
        private var Bot.lostTribeRetryAt by Attr.long().persist("lost_tribe_bot_retry_at")

        private fun pick(bot: Bot) = Pickaxe.entries.firstOrNull {
            it.level <= bot.skill(Skill.MINING).staticLevel && owns(bot, it.id)
        }

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.lostTribeRetryAt) return false
            if (stage == 0 && (!Quest.qualified(bot) || bot.inventory.computeRemainingSize() < 6)) return false
            if (stage <= Quest.RUBBLE && pick(bot) == null) return false
            if (stage in Quest.PEACE..Quest.THEFT) return true
            return BotLightSources.owned(bot, sealed = true) != null
        }
    }

    /**
     * Saves the current attempt's deadline. The quest varp records every completed interaction.
     *
     * @author lare96
     */
    class Data : QuestAttemptData(45.minutes.inWholeMilliseconds)

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override val questName = "The Lost Tribe"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 15.minutes
    override val startObjective = "investigate the castle cellar"
    override val keepsObjective = true
    override val minimumAttemptTime = 1.milliseconds
    override fun questStage() = Quest.stage(bot)
    override fun questComplete() = questStage() == Quest.COMPLETE
    override fun snapshot() = data

    override fun setRetryAt(timestamp: Long) {
        bot.lostTribeRetryAt = timestamp
    }

    private val route by lazy {
        RoutePathfinder(bot.world.collisionManager, 1, 0, RouteStrategy.NORMAL) {
            it.z == 0 && it.x in 3221..3325 && it.y in 9602..9657 && Caves.safe(it)
        }
    }

    private fun live() = bot.state == EntityState.ACTIVE && isActionSafe()
    private fun has(id: Int) = bot.inventory.contains(id)
    private fun underground() = bot.x in 3221..3325 && bot.y in 9602..9657 && bot.z == 0
    private fun inside() = bot.x in 3200..3220 && bot.y in 9605..9628 && bot.z == 0

    override suspend fun executeQuest(): Boolean {
        var failures = 0
        while (!questComplete() && awaitActionSafety(ActionSafety.COMBAT)) {
            objective = when (questStage()) {
                Quest.LIBRARY -> "identify the brooch in Varrock Palace"
                Quest.VILLAGE -> "learn the goblin greeting"
                Quest.CONTACT -> "make contact with Mistag"
                Quest.PEACE, Quest.THEFT -> "recover the Duke's silverware"
                Quest.DELIVER -> "deliver the Duke's peace treaty"
                else -> startObjective
            }
            if (step()) failures = 0 else if (++failures >= 3) return false
            delay(600)
        }
        return questComplete()
    }

    private suspend fun step(): Boolean {
        val stage = questStage()
        if (underground() && stage != Quest.CONTACT && stage != Quest.DELIVER) {
            if (stage in Quest.TUNNEL..Quest.LIBRARY && !has(Quest.BROOCH)) return collectBrooch()
            return leave()
        }
        return when (stage) {
            0 -> talk(Quest.SIGMUND, castle, listOf(Dialogue.ACCEPT), 2082)
            Quest.WITNESS -> talk(278, kitchen)
            Quest.REPORT, Quest.PEACE -> duke()
            Quest.RUBBLE -> dig()
            Quest.TUNNEL -> if (has(Quest.BROOCH)) duke() else findBrooch()
            Quest.LIBRARY -> when {
                !has(Quest.BROOCH) -> findBrooch()
                !Quest.consulted(bot) -> talk(647, library, listOf(Dialogue.RELDO_TOPIC), 2661) { Quest.consulted(bot) }
                !has(Quest.BOOK) && bot.bank.contains(Quest.BOOK) -> carry(Quest.BOOK)
                !has(Quest.BOOK) -> click(6916, shelf) { has(Quest.BOOK) }
                else -> bot.output.sendInventoryItemClick(1, bot.inventory.computeIndexForId(Quest.BOOK), Quest.BOOK) &&
                    waitFor { questStage() != stage }
            }
            Quest.VILLAGE -> talk(296, village)
            Quest.CONTACT -> if (Quest.permission(bot)) contact() else duke { Quest.permission(bot) }
            Quest.THEFT -> investigate()
            Quest.DELIVER -> when {
                has(Quest.TREATY) -> contact()
                bot.bank.contains(Quest.TREATY) -> carry(Quest.TREATY)
                else -> duke { has(Quest.TREATY) }
            }
            else -> false
        }
    }

    private suspend fun investigate(): Boolean {
        return when {
            has(Quest.SILVERWARE) -> duke()
            bot.bank.contains(Quest.SILVERWARE) -> carry(Quest.SILVERWARE)
            Quest.flag(bot, Quest.CHEST) -> click(6911, crate) { has(Quest.SILVERWARE) }
            has(Quest.KEY) -> bot.inventory.computeRemainingSize() >= 2 &&
                click(6910, chest) { Quest.flag(bot, Quest.CHEST) }
            bot.bank.contains(Quest.KEY) -> carry(Quest.KEY)
            else -> {
                val sigmund = bot.world.locator.findNpcs(castle, 10) { it.id == Quest.SIGMUND && it.z == 1 }.firstOrNull()
                    ?: return false
                handler.interactions.approach(sigmund, allowOutOfView = true, canContinue = ::live) &&
                    handler.interactions.interactLocally(2, sigmund, allowed = ::live) && waitFor { has(Quest.KEY) }
            }
        }
    }

    private suspend fun carry(id: Int) = has(id) || bot.bank.contains(id) &&
        BankFetch.fetch(bot, BankFetch.Route.OrHome) { take(id, 1) }.fetched && has(id)

    private suspend fun dig(): Boolean {
        val pick = pick(bot) ?: return false
        if (!Pickaxe.hasPick(bot, pick) && !carry(pick.id)) return false
        if (!BotLightSources.collect(bot, sealed = true) || !toCellar()) return false
        if (!has(pick.id)) {
            val index = bot.equipment.computeIndexForId(pick.id)
            if (index < 0 || !bot.output.sendItemWidgetClick(1, index, 1688, pick.id) || !waitFor { has(pick.id) }) return false
        }
        val wall = bot.world.locator.findObjectsOnTile(Caves.cellar) { it.id == 6898 }.firstOrNull() ?: return false
        return handler.interactions.approach(wall, canContinue = ::live) &&
            handler.inventory.useItem(pick.id).onObject(wall, ::live) && waitFor { questStage() == Quest.TUNNEL }
    }

    private suspend fun findBrooch(): Boolean {
        if (bot.bank.contains(Quest.BROOCH)) return carry(Quest.BROOCH)
        return enter() && collectBrooch()
    }

    private suspend fun collectBrooch(): Boolean {
        if (!walk(Caves.brooch)) return false
        val brooch = bot.world.locator.findItems(Caves.brooch, 0) { it.id == Quest.BROOCH }.firstOrNull() ?: return false
        return handler.interactions.interactLocally(1, brooch, allowed = ::live) && waitFor { has(Quest.BROOCH) }
    }

    private suspend fun toCellar() = inside() ||
        handler.webWalkTo(Position(3215, 9618), radius = 2, attempts = 2, fallback = false)

    private suspend fun enter(): Boolean {
        if (underground()) return BotLightSources.ensureLit(bot, sealed = true)
        return BotLightSources.collect(bot, sealed = true) && toCellar() && BotLightSources.ensureLit(bot, sealed = true) &&
            click(6898, Caves.cellar) { underground() && !bot.isLocked }
    }

    private suspend fun leave(): Boolean {
        if (bot.x > 3308 && questStage() >= Quest.THEFT) {
            return talk(Quest.MISTAG, Caves.mine, listOf(Dialogue.GUIDE)) { bot.x < 3240 && !bot.isLocked }
        }
        return walk(Caves.mouth) && click(6899, Position(3221, 9618)) { inside() && !bot.isLocked }
    }

    private suspend fun contact(): Boolean {
        if (!enter()) return false
        if (questStage() == Quest.DELIVER && bot.x < 3240) {
            if (!walk(Caves.brooch) || !talk(Quest.KAZGAR, Caves.guide, listOf(Dialogue.GUIDE), 2086) {
                bot.x > 3308 && !bot.isLocked
            }) return false
        }
        if (!walk(Caves.mine.translate(-1, 0))) return false
        if (questStage() == Quest.DELIVER) return talk(Quest.MISTAG, Caves.mine)
        val mistag = bot.world.locator.findNpcs(Caves.mine, 8) { it.id == Quest.MISTAG && it.isAlive }.firstOrNull()
            ?: return false
        if (!handler.interactions.approach(mistag, canContinue = ::live)) return false
        if (!waitFor { BotIdleEmotes.ready(bot) }) return false
        return BotIdleEmotes.request(bot, Emote.GOBLIN_BOW, ::live) &&
            waitFor { bot.overlays.has(DialogueInterface::class.java) } &&
            BotNpcDialogues.respondVirtual(bot, Quest.MISTAG, emptyList(), 30.seconds, ::live,
                { questStage() == Quest.PEACE }, advanceSpeech = true) { true }
    }

    private suspend fun walk(at: Position): Boolean = try {
        bot.position == at || bot.navigator.navigate(at, route, false).await() == NavigationResult.REACHED
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        false
    }

    private suspend fun click(id: Int, at: Position, done: () -> Boolean): Boolean {
        val obj = bot.world.locator.findObjectsOnTile(at) { it.id == id }.firstOrNull() ?: return false
        return handler.interactions.approach(obj, timeout = 3.minutes, allowOutOfView = true, canContinue = ::live) &&
            bot.output.sendObjectInteraction(1, obj) && waitFor { done() }
    }

    private suspend fun duke(done: (() -> Boolean)? = null) =
        talk(741, Position(3212, 3220, 1), listOf(Dialogue.DUKE_TOPIC), done = done)

    private suspend fun talk(id: Int, at: Position, choices: List<String> = emptyList(), portrait: Int = id,
                             done: (() -> Boolean)? = null): Boolean {
        val before = questStage()
        val npc = bot.world.locator.findNpcs(at, 10) { it.id == id && it.z == at.z && it.isAlive }.firstOrNull()
            ?: return false
        if (!handler.interactions.approach(npc, timeout = 3.minutes, allowOutOfView = true, canContinue = ::live)) return false
        val completed = done ?: { questStage() != before }
        return BotNpcDialogues.respond(bot, npc, choices, timeout = 35.seconds, allowed = ::live, completed = completed,
            advanceSpeech = true, speakerId = portrait, textPages = emptySet(), additionalSpeakers = setOf(2087, 2088)) {
            handler.interactions.interactLocally(1, npc, allowed = ::live)
        }
    }
}
