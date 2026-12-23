package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.bot.bank.BankFood
import api.bot.script.QuestBotScript
import game.content.treeGnomeVillage.TreeGnomeVillage as Quest
import io.luna.game.model.Entity
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.TextDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.mob.movement.NavigationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Retrieves the village's orbs using normal NPC, object, combat and dialogue interactions.
 *
 * @author lare96
 */
class TreeGnomeVillageBotScript(bot: Bot, private val data: QuestAttemptData = QuestAttemptData()) :
    QuestBotScript(bot) {
    companion object {
        private var Bot.retryAt by Attr.long().persist("tree_gnome_village_bot_retry_at")
        private val food = BankFood.Budget(minimumBiteHealing = 8, requiredHealing = 48)

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && bot.state == EntityState.ACTIVE &&
                ActionSafety.NON_COMBAT.allows(bot) && !bot.overlays.hasWindow() && !bot.preferences.isSkiller &&
                bot.controllers.primary.javaClass == PlayerController::class.java &&
                System.currentTimeMillis() >= bot.retryAt && (stage > 0 ||
                (bot.position.computeLongestDistance(Quest.king) < 100 && bot.combatLevel >= 60 &&
                    bot.equipment[Equipment.WEAPON] != null &&
                    BankFood.plan(BankFood.stock(bot.inventory, bot.bank), food) != null &&
                    owned(bot, Quest.LOGS) >= 6))
        }

        private fun owned(bot: Bot, id: Int) = bot.inventory.computeAmountForId(id) + bot.bank.computeAmountForId(id)
    }

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse: Boolean
        get() = Quest.stage(bot) !in Quest.FIRED..Quest.DEFEATED
    override val ignoredLoot = setOf(Quest.ORB, Quest.ORBS)
    override fun snapshot() = data
    private val actions = QuestBotActions(bot)
    override val questName = "Tree Gnome Village"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 30.minutes
    override val startObjective = "proceed"

    override fun questStage() = Quest.stage(bot)

    override fun questComplete() = Quest.stage(bot) == Quest.COMPLETE

    override fun setRetryAt(timestamp: Long) {
        bot.retryAt = timestamp
    }

    /**
     * Records an unfinished pass only while the bot is live and the quest is still incomplete.
     */
    override fun recordsFailure() = actions.live() && !questComplete()

    override suspend fun executeQuest(): Boolean {
        var failures = 0
        while (actions.live() && Quest.stage(bot) < Quest.COMPLETE) {
            val before = Quest.stage(bot)
            bot.log("Tree Gnome Village: working on saved stage $before.")
            val progressed = try {
                if (handleBattlefieldThreat(before)) step(before) else false
            } catch (cancelled: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancelled
                bot.log("Tree Gnome Village: native action interrupted at stage $before; retrying.")
                false
            }
            failures = if (progressed || Quest.stage(bot) != before) 0 else failures + 1
            if (failures >= 3) break
            delay(if (progressed) 600 else 2_000)
        }
        return Quest.stage(bot) == Quest.COMPLETE
    }

    private suspend fun handleBattlefieldThreat(stage: Int): Boolean {
        if (stage !in Quest.FIRED..Quest.DEFEATED) return true
        val threat = bot.actionHandler.combat.opponent() as? Npc ?: return true
        if (!threat.isAlive || threat.z != bot.z || threat.id !in setOf(475, 476, Quest.COMMANDER)) return true
        bot.log("Tree Gnome Village: defending against ${threat.id} before continuing stage $stage.")
        return actions.fight(threat) { !threat.isAlive } && actions.await(10_000L) { !threat.isAlive }
    }

    private suspend fun step(stage: Int): Boolean {
        val advanced = { Quest.stage(bot) > stage }
        return when (stage) {
            0 -> king(Quest.HELP, Quest.ACCEPT, done = advanced)
            Quest.STARTED -> leaveVillage() && talk(Quest.MONTAI, Quest.montai, Quest.GATHER, done = advanced)
            Quest.SPOKEN_MONTAI -> ensure(Quest.LOGS, 6) && talk(Quest.MONTAI, Quest.montai, done = advanced)
            Quest.GIVEN_LOGS -> talk(Quest.MONTAI, Quest.montai, Quest.TRACK, done = advanced)
            Quest.FIND_TRACKERS -> findTrackers() && fire()
            Quest.FIRED -> retrieveOrb()
            Quest.RECOVERED -> if (ensure(Quest.ORB)) king(Quest.RETURN_ORBS, done = advanced) else retrieveOrb()
            Quest.RETURNED -> leaveVillage() && fightWarlord()
            Quest.DEFEATED -> when {
                ensure(Quest.ORBS) -> king(done = advanced)
                actions.loot(Quest.ORBS, Quest.warlord) -> true
                else -> fightWarlord()
            }
            else -> false
        }
    }

    private fun inVillage() = bot.z == 0 && bot.x in 2515..2547 && bot.y in 3155..3180

    private suspend fun leaveVillage(): Boolean = !inVillage() || talk(474, Position(2514, 3159),
        "Yes please.", playerSpeech = setOf("Hello Elkoy."), done = { !inVillage() })

    private suspend fun king(vararg choices: String, done: () -> Boolean): Boolean {
        if (bot.z == 1 && bot.position.isWithinDistance(Quest.chest, 16)) {
            if (!click(1746, Position(2503, 3252, 1)) || !actions.await { bot.z == 0 }) return false
        }
        if (bot.z == 0 && bot.x in 2500..2505 && bot.y in 3250..3257) {
            val door = Position(2502, 3250)
            if (actions.objectAt(2184, door) != null && (!click(2184, door) ||
                    !actions.await { actions.objectAt(2184, door) == null })) return false
            if (bot.navigator.navigate(Position(2502, 3249), true).await() != NavigationResult.REACHED) return false
        }
        if (!inVillage() && !talk(473, Position(2504, 3191), "Yes please.",
                playerSpeech = setOf("Hello Elkoy."), done = ::inVillage)) return false
        if (bot.position.isWithinDistance(Position(2515, 3159), 3) && bot.y < 3161) {
            actions.await { bot.overlays.getOverlay(DialogueInterface::class.java) == null }
            if (!click(2186, Position(2515, 3161)) || !actions.await { bot.y >= 3161 && !bot.isLocked }) {
                bot.log("Tree Gnome Village: could not squeeze through the maze railing.")
                return false
            }
        }
        return talk(Quest.BOLREN, Quest.king, Quest.QUEST, *choices, done = done)
    }

    private suspend fun approach(target: Entity, policy: InteractionPolicy = InteractionPolicy.STANDARD_SIZE): Boolean {
        val collision = bot.world.collisionManager
        if (collision.reached(bot, target, policy)) return true
        if (target.position.z == bot.z && target.position.isWithinDistance(bot.position, 160) &&
            bot.actionHandler.interactions.interactionStands(target, policy)
                .sortedBy { it.computeLongestDistance(bot.position) }.take(8).any { stand ->
                    withTimeoutOrNull(30_000L) { bot.navigator.navigate(stand, true).await() == NavigationResult.REACHED } == true &&
                        collision.reached(bot, target, policy)
                }) return true
        return bot.actionHandler.interactions.approach(target, policy, timeout = 90.seconds,
            allowOutOfView = true, canContinue = actions::live)
    }

    private suspend fun talk(id: Int, at: Position, vararg choices: String,
                             playerSpeech: Set<String> = emptySet(), done: () -> Boolean): Boolean {
        val npc = actions.npc(id, at) ?: return false
        if (!approach(npc)) {
            bot.log("Tree Gnome Village: could not reach NPC $id at ${npc.position} from ${bot.position}.")
            return false
        }
        return actions.talk(id, at, *choices, playerSpeech = playerSpeech, done = done)
    }

    private suspend fun click(id: Int, at: Position, option: Int = 1): Boolean {
        val obj = actions.objectAt(id, at) ?: return false
        return approach(obj) && bot.output.sendObjectInteraction(option, obj)
    }

    private suspend fun ensure(id: Int, amount: Int = 1): Boolean {
        if (actions.has(id, amount)) return true
        if (owned(bot, id) < amount) return false
        return BankFetch.fetch(bot, allowed = actions::live) {
            more(id, amount - bot.inventory.computeAmountForId(id))
        }.fetched && actions.has(id, amount)
    }

    private suspend fun findTrackers(): Boolean {
        for ((id, at) in Quest.trackers) {
            if (Quest.knowsHint(bot, id)) continue
            val done = { Quest.knowsHint(bot, id) }
            if (id != 482) {
                if (!talk(id, at, done = done)) return false
            } else {
                val tracker = actions.npc(id, at) ?: return false
                val reach = InteractionPolicy(InteractionType.DISTANCE, 2)
                if (!approach(tracker, reach)) return false
                if (!BotNpcDialogues.respond(bot, tracker, emptyList(), allowed = actions::live,
                        completed = done, advanceSpeech = true) { bot.output.sendNpcInteraction(1, tracker) }) return false
            }
        }
        return true
    }

    private suspend fun fire(): Boolean {
        val previous = bot.overlays.getOverlay(DialogueInterface::class.java)
        val previousReflex = bot.reflex.isDisableDialogueReflex
        bot.reflex.isDisableDialogueReflex = true
        try {
            if (!click(Quest.BALLISTA, Quest.ballista, 2)) {
                bot.log("Tree Gnome Village: could not interact with the ballista.")
                return false
            }
            if (!actions.await {
                    val page = bot.overlays.getOverlay(DialogueInterface::class.java)
                    page !== previous && page is TextDialogue && page.text.joinToString(" ") == Quest.BALLISTA_OPENING
                }) {
                val page = bot.overlays.getOverlay(DialogueInterface::class.java)
                bot.log("Tree Gnome Village: ballista did not open the coordinate prompt: ${(page as? TextDialogue)?.text}.")
                return false
            }
            var current = bot.overlays.getOverlay(DialogueInterface::class.java)
            if (!bot.output.sendContinueDialogue()) return false
            for (value in listOf("0004", "0003", "0005")) {
                if (!actions.await {
                        val page = bot.overlays.getOverlay(DialogueInterface::class.java)
                        page !== current && page is OptionDialogue && value in page.options
                    }) {
                    bot.log("Tree Gnome Village: ballista coordinate option $value did not open.")
                    return false
                }
                current = bot.overlays.getOverlay(DialogueInterface::class.java)
                if (!bot.actionHandler.widgets.clickDialogueOption(value)) return false
            }
            return actions.await { Quest.stage(bot) == Quest.FIRED }
        } finally {
            bot.reflex.isDisableDialogueReflex = previousReflex
        }
    }

    private suspend fun retrieveOrb(): Boolean {
        if (Quest.stage(bot) == Quest.RECOVERED && actions.has(Quest.ORB)) return true
        if (Quest.stage(bot) == Quest.RECOVERED && bot.bank.contains(Quest.ORB)) return ensure(Quest.ORB)
        if (bot.position.z == 0 && bot.position.y <= Quest.wall.y) {
            if (!click(Quest.WALL, Quest.wall) || !actions.await { bot.position.y > Quest.wall.y }) return false
        }
        if (bot.z == 0) {
            if (!handleBattlefieldThreat(Quest.stage(bot))) return false
            val innerDoor = Position(2505, 3256)
            if (bot.x >= 2505 && actions.objectAt(1530, innerDoor) != null) {
                if (!click(1530, innerDoor) || !actions.await { actions.objectAt(1530, innerDoor) == null }) return false
            }
            val ladder = Position(2503, 3252)
            if (!click(1747, ladder) || !actions.await { bot.position.z == 1 }) {
                bot.log("Tree Gnome Village: could not climb the stronghold ladder from ${bot.position}.")
                return false
            }
        }
        if (actions.objectAt(Quest.OPEN_CHEST, Quest.chest) == null) {
            if (!click(Quest.CLOSED_CHEST, Quest.chest) || !actions.await {
                    actions.objectAt(Quest.OPEN_CHEST, Quest.chest) != null
                }) return false
        }
        return click(Quest.OPEN_CHEST, Quest.chest) && actions.await {
            Quest.stage(bot) >= Quest.RECOVERED && (actions.has(Quest.ORB) || bot.bank.contains(Quest.ORB))
        }
    }

    private suspend fun fightWarlord(): Boolean {
        if (BankFood.plan(BankFood.stock(bot.inventory), food) == null &&
            !BankFetch.fetch(bot, allowed = actions::live) { healing(food) }.fetched) return false
        val before = Quest.stage(bot)
        val defeated = { Quest.stage(bot) == Quest.DEFEATED && (before != Quest.DEFEATED || actions.has(Quest.ORBS)) }
        val warlord = actions.npc(Quest.WARLORD, Quest.warlord) ?: return false
        if (!approach(warlord)) {
            bot.log("Tree Gnome Village: could not reach the Khazard warlord from ${bot.position}.")
            return false
        }
        if (!actions.fight(warlord, defeated)) return false
        if (before == Quest.RETURNED && !actions.await(8_000L) { Quest.stage(bot) == Quest.DEFEATED }) return false
        return actions.await(5_000L) { actions.has(Quest.ORBS) } || ensure(Quest.ORBS) ||
            actions.loot(Quest.ORBS, Quest.warlord, wait = 5_000L)
    }
}
