package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import com.google.gson.JsonObject
import game.content.murderMystery.MurderDialogue as Dialogue
import game.content.murderMystery.MurderEvidence as Evidence
import game.content.murderMystery.MurderMystery as Quest
import game.content.murderMystery.Sinclair
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.DialogueQueue
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.TextDialogue
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Investigates the Sinclairs using their public clues and the native mansion interactions.
 *
 * @author lare96
 */
class MurderMysteryBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 12 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private val guardTile = Position(2741, 3562)
        private val salesmanTile = Position(2695, 3495)
        private val ladderTile = Position(2737, 3582)
        private const val LADDER_UP = 1747
        private const val LADDER_DOWN = 1746
        private var Bot.murderMysteryRetryAt by Attr.long().persist("murder_mystery_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE || bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.murderMysteryRetryAt ||
                BotCombatActionHandler.limitExperience(bot, bot.skill(Skill.CRAFTING), Quest.CRAFTING_XP) <
                    Quest.CRAFTING_XP) return false
            return stage == Quest.STARTED || bot.y < 4000 &&
                bot.position.computeLongestDistance(guardTile) <= 85 && bot.inventory.computeRemainingSize() >= 6
        }
    }

    /**
     * Stores the time budget when an interrupted script is saved.
     *
     * @author lare96
     */
    class Data : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS

        override fun load(data: JsonObject) {
            deadline = data.get("deadline")?.asLong ?: deadline
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    override fun snapshot(): Data = data

    var failure: String? = null
        private set

    override suspend fun run(): Boolean {
        if (Quest.stage(bot) == Quest.COMPLETE) return true
        var objective = "accept the investigation"
        suspend fun step(description: String, action: suspend () -> Boolean): Boolean {
            objective = description
            bot.log("Murder Mystery: $description.")
            repeat(3) {
                if (withTimeoutOrNull(20.seconds) { awaitActionSafety() } != true || !live()) return false
                if (action()) return true
                delay(600)
            }
            return false
        }

        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            if (Quest.stage(bot) == 0 && !step("accept the investigation") {
                    talk(Quest.GUARD, guardTile, Dialogue.ACCEPT) { Quest.stage(bot) == Quest.STARTED }
                }) return@withTimeoutOrNull false
            if (!Quest.hasProof(bot)) {
                if (!step("recover banked evidence and tools", ::recoverBankedItems)) return@withTimeoutOrNull false
                if (!step("inspect the study window", ::findThread)) return@withTimeoutOrNull false
                if (Quest.poisonProgress(bot) == 0 && !step("find the pot and interview the poison salesman", ::salesman)) {
                    return@withTimeoutOrNull false
                }
                if (!Quest.matchedPrint(bot) && !step("dust and compare fingerprints", ::fingerprints)) {
                    return@withTimeoutOrNull false
                }
                if (Quest.poisonProgress(bot) < Quest.POISON_DISPROVED && !step("check the suspect's poison claim", ::poison)) {
                    return@withTimeoutOrNull false
                }
            }
            step("report the evidence to the guard") {
                talk(Quest.GUARD, guardTile, Dialogue.ACCUSE) { Quest.stage(bot) == Quest.COMPLETE }
            }
        } == true
        if (!finished && Quest.stage(bot) != Quest.COMPLETE) {
            failure = "Could not $objective at ${bot.position} " +
                "(quest stage ${Quest.stage(bot)}, poison evidence ${Quest.poisonProgress(bot)})."
            bot.log("Murder Mystery: $failure")
            bot.murderMysteryRetryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun recoverBankedItems(): Boolean {
        val evidence = when {
            !Quest.matchedPrint(bot) -> Evidence.caseItems
            else -> Evidence.threadIds + Sinclair.entries.map { it.print } + Evidence.POISON_POT
        }
        val ids = evidence.toList() + listOf(Evidence.EMPTY_POT, Evidence.FLOUR)
        val missing = ids.distinct().filter { !has(it) && bot.bank.contains(it) }.map { Item(it) }
        if (missing.isEmpty()) return true
        if (!bot.inventory.hasSpaceForAll(missing) || !reachFloor(0)) return false
        return try {
            handler.banking.travelToBankWithdraw(missing)
        } finally {
            if (bot.bank.isOpen) bot.overlays.closeWindows()
        }
    }

    private suspend fun findThread(): Boolean {
        if (Evidence.threadIds.any(::has) && Quest.foundThread(bot)) return true
        return inspect(Evidence.WINDOW, Evidence.windowTile) { Evidence.threadIds.any(::has) && Quest.foundThread(bot) }
    }

    private suspend fun salesman(): Boolean {
        if (!has(Evidence.POISON_POT) && !collect(Evidence.POISON_POT, Evidence.poisonPotTile)) return false
        return talk(Quest.SALESMAN, salesmanTile, Dialogue.ASK_SALES) {
            Quest.poisonProgress(bot) >= Quest.SALESMAN_INTERVIEWED
        }
    }

    private fun suspects(): List<Sinclair> = Sinclair.entries.filter { has(it.thread) }

    private suspend fun fingerprints(): Boolean {
        if (!has(Evidence.UNKNOWN_PRINT) &&
            !liftPrint(Evidence.DAGGER, Evidence.DUSTED_DAGGER, Evidence.UNKNOWN_PRINT) {
                collect(Evidence.DAGGER, Evidence.daggerTile)
            }) return false

        for (suspect in suspects()) {
            if (!has(suspect.print) && !liftPrint(suspect.possession, suspect.dusted, suspect.print) {
                    inspect(suspect.barrel, suspect.barrelTile) { has(suspect.possession) }
                }) return false
            if (!handler.inventory.useItem(Evidence.UNKNOWN_PRINT).onItem(suspect.print) ||
                !await { Quest.matchedPrint(bot) || !has(suspect.print) }) return false
            if (Quest.matchedPrint(bot)) return true
        }
        return false
    }

    private suspend fun liftPrint(item: Int, dusted: Int, print: Int, obtain: suspend () -> Boolean): Boolean {
        val worn = bot.equipment[Equipment.AMULET]?.id
        if ((worn == item || worn == dusted) && !handler.equipment.unequip(Equipment.AMULET)) return false
        if (!has(dusted)) {
            if (!has(item) && !obtain()) return false
            if (!has(Evidence.FLOUR) && !fillPot()) return false
            if (!handler.inventory.useItem(Evidence.FLOUR).onItem(item) || !await { has(dusted) }) return false
        }
        if (!has(Evidence.FLYPAPER) && !takePaper()) return false
        return handler.inventory.useItem(Evidence.FLYPAPER).onItem(dusted) && await { has(print) }
    }

    private suspend fun fillPot(): Boolean {
        if (!has(Evidence.EMPTY_POT)) {
            if (!reachFloor(0) || !handler.shop.obtainWantedItem(Evidence.EMPTY_POT) || !has(Evidence.EMPTY_POT)) return false
        }
        return inspect(Evidence.FLOUR_BARREL, Evidence.flourBarrelTile) { has(Evidence.FLOUR) }
    }

    private suspend fun takePaper(): Boolean {
        if (!reachFloor(0)) return false
        val sacks = objectAt(Evidence.SACKS, Evidence.sacksTile) ?: return false
        val previous = bot.dialogues
        if (!handler.interactions.interact(2, sacks, ::live)) return false
        val reflexDisabled = bot.reflex.isDisableDialogueReflex
        bot.reflex.isDisableDialogueReflex = true
        try {
            var advanced = false
            var selected = false
            return await {
                if (has(Evidence.FLYPAPER)) return@await true
                val current = bot.overlays.getOverlay(DialogueInterface::class.java)
                val queue = bot.dialogues
                if (queue == null || queue === previous || current == null || !queue.owns(current)) return@await false
                if (!advanced && current is TextDialogue &&
                    current.text.joinToString(" ") == "There is some flypaper in the sacks.") {
                    advanced = bot.output.sendContinueDialogue()
                } else if (!selected && current is OptionDialogue && Evidence.TAKE_PAPER in current.options) {
                    selected = handler.widgets.clickDialogueOption(Evidence.TAKE_PAPER)
                }
                false
            }
        } finally {
            bot.reflex.isDisableDialogueReflex = reflexDisabled
        }
    }

    private suspend fun poison(): Boolean {
        // The comparison leaves the matching suspect's paper. A lost print can be worked around by interviewing both.
        val suspects = suspects().sortedByDescending { has(it.print) }
        if (Quest.poisonProgress(bot) < Quest.SUSPECT_INTERVIEWED) {
            for (suspect in suspects) {
                if (talk(suspect.npcId, suspect.contact, Dialogue.ASK_POISON, 12.seconds) {
                        Quest.poisonProgress(bot) >= Quest.SUSPECT_INTERVIEWED
                    }) break
            }
        }
        if (Quest.poisonProgress(bot) < Quest.SUSPECT_INTERVIEWED) return false
        for (suspect in suspects) {
            if (inspect(suspect.clue, suspect.clueTile, waitForClue = true) {
                    Quest.poisonProgress(bot) == Quest.POISON_DISPROVED
                }) return true
        }
        return false
    }

    private suspend fun talk(id: Int, at: Position, choice: String, timeout: Duration = 30.seconds,
                             done: () -> Boolean): Boolean {
        if (!reachFloor(at.z)) return false
        val npc = bot.world.locator.findNpcs(at, 12) { it.id == id && it.z == at.z && it.isAlive }
            .minByOrNull { it.position.computeLongestDistance(at) } ?: return false
        if (!handler.interactions.approach(npc, timeout = 90.seconds, allowOutOfView = true, canContinue = ::live)) return false
        return BotNpcDialogues.respond(bot, npc, listOf(choice), timeout = timeout, allowed = ::live,
            completed = done, advanceSpeech = true, playerSpeech = setOf(
                "Nobody heard the guard dog bark or heard a struggle. I think the dagger was meant to mislead us."
            ) + Sinclair.entries.flatMap {
                listOf("The thread on the window matches ${it.displayName}'s clothes. " +
                    "The ${it.location} shows the poison wasn't used as claimed.",
                    "And ${it.displayName}'s fingerprints match those on the dagger.")
            }) {
            handler.interactions.interactLocally(1, npc, allowed = ::live)
        }
    }

    private suspend fun inspect(id: Int, at: Position, waitForClue: Boolean = false, done: () -> Boolean): Boolean {
        if (!reachFloor(at.z)) return false
        val obj = objectAt(id, at) ?: return false
        val previous = bot.dialogues
        if (!handler.interactions.interact(2, obj, ::live)) return false
        val changed = await {
            done() || waitForClue && bot.dialogues !== previous &&
                bot.overlays.getOverlay(TextDialogue::class.java) != null
        }
        dismissText(previous)
        return changed && done()
    }

    private suspend fun collect(id: Int, at: Position): Boolean {
        if (!reachFloor(at.z)) return false
        val item = bot.world.locator.findItems(at, 0) { it.id == id && it.state == EntityState.ACTIVE }
            .firstOrNull() ?: return false
        val previous = bot.dialogues
        val collected = handler.interactions.interact(1, item, ::live) && await { has(id) }
        dismissText(previous)
        return collected
    }

    private fun dismissText(previous: DialogueQueue?) {
        val queue = bot.dialogues
        val text = bot.overlays.getOverlay(TextDialogue::class.java)
        if (queue != null && queue !== previous && text != null && queue.owns(text)) bot.output.sendContinueDialogue()
    }

    private suspend fun reachFloor(z: Int): Boolean {
        if (bot.z == z) return true
        if (bot.z !in 0..1 || z !in 0..1) return false
        val at = Position(ladderTile.x, ladderTile.y, bot.z)
        val ladder = objectAt(if (z == 1) LADDER_UP else LADDER_DOWN, at) ?: return false
        return handler.interactions.interact(1, ladder, ::live) && await { bot.z == z && !bot.isLocked }
    }

    private fun objectAt(id: Int, at: Position) =
        bot.world.locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    private fun has(id: Int) = bot.inventory.contains(id)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive && !bot.combat.inCombat()

    private suspend fun await(done: () -> Boolean): Boolean = withTimeoutOrNull(8_000) {
        while (live() && !done()) delay(150)
        live() && done()
    } == true
}
