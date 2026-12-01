package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.delay
import api.bot.Suspendable.waitFor
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import com.google.gson.JsonObject
import game.content.junglePotion.JunglePotion as Quest
import game.content.junglePotion.JunglePotion.Find
import game.content.junglePotion.JunglePotionDialogue as Dialogue
import game.obj.entrances.JungleCave
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.GiveItemDialogue
import io.luna.game.model.mob.dialogue.NpcDialogue
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.PlayerDialogue
import io.luna.game.model.mob.dialogue.TextDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Collects and identifies each assigned herb, then delivers it to Trufitus through normal interactions.
 *
 * @author lare96
 */
class JunglePotionBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 25 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private const val STEP_ATTEMPTS = 3
        private var Bot.junglePotionRetryAt by Attr.long().persist("jungle_potion_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || stage == Quest.NOT_STARTED && !Quest.canStart(bot)) return false
            if (stage < Quest.ALL_HERBS_DELIVERED && bot.skill(Skill.HERBLORE).staticLevel < 3)
                return false
            return bot.state == EntityState.ACTIVE && bot.isAlive && ActionSafety.NON_COMBAT.allows(bot) &&
                !bot.overlays.hasWindow() && bot.controllers.primary.javaClass == PlayerController::class.java &&
                System.currentTimeMillis() >= bot.junglePotionRetryAt
        }
    }

    /**
     * Keeps the attempt deadline when the bot's script stack is saved.
     *
     * @author lare96
     */
    class Data : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS

        override fun load(data: JsonObject) {
            deadline = data["deadline"].asLong
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            var attempts = 0
            while (stage() < Quest.COMPLETE && bot.state == EntityState.ACTIVE && bot.isAlive) {
                val before = stage()
                if (!waitFor(25.seconds, ::ready)) return@withTimeoutOrNull false
                bot.log("Jungle Potion: stage $before.")
                step(before)
                if (stage() > before) {
                    attempts = 0
                } else if (++attempts == STEP_ATTEMPTS) {
                    return@withTimeoutOrNull false
                }
                delay(300.milliseconds)
            }
            stage() >= Quest.COMPLETE
        } == true
        if (!finished && stage() < Quest.COMPLETE) {
            failure = "Could not finish stage ${stage()} at ${bot.position}."
            bot.log("Jungle Potion: $failure")
            bot.junglePotionRetryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private fun stage() = Quest.stage(bot)

    private fun ready() = bot.state == EntityState.ACTIVE && bot.isAlive &&
        ActionSafety.NON_COMBAT.allows(bot) && !bot.combat.inCombat()

    private suspend fun step(before: Int) {
        when (before) {
            Quest.NOT_STARTED -> {
                if (!Quest.canStart(bot)) return
                talk(listOf(Dialogue.BWANA, Dialogue.COME_IN_PEACE, Dialogue.PROPOSITION, Dialogue.OFFER_HELP,
                    Dialogue.ACCEPT)) { stage() > before }
                continueTrufitus()
            }
            Quest.ALL_HERBS_DELIVERED -> {
                if (trufitusPage(dialogue())) continueTrufitus()
                if (stage() >= Quest.COMPLETE) return
                val npc = approachTrufitus() ?: return
                continueTrufitus {
                    bot.output.sendNpcInteraction(1, npc) && waitFor(7.seconds) { lessonPage(dialogue()) }
                }
            }
            else -> {
                val find = Quest.currentFind(before) ?: return
                if (before == find.assignedStage) {
                    gather(find, requireFind = true)
                } else if (carryCleanHerb(find)) {
                    talk(listOf(Dialogue.HAND_OVER)) { stage() > before }
                    if (stage() > before) continueTrufitus()
                }
            }
        }
    }

    private suspend fun carryCleanHerb(find: Find): Boolean {
        val herb = find.herb
        if (bot.inventory.contains(herb.identified)) return true
        if (!bot.inventory.contains(herb.id) &&
            (!withdrawHerb(find) && !gather(find, requireFind = false))) return false
        if (bot.inventory.contains(herb.identified)) return true
        if (!ready() || !handler.inventory.clickItem(1, herb.id)) return false
        return waitFor(7.seconds) { bot.inventory.contains(herb.identified) }
    }

    private suspend fun withdrawHerb(find: Find): Boolean {
        val item = listOf(find.herb.identifiedItem, find.herb.idItem).firstOrNull { bot.bank.contains(it) }
            ?: return false
        if (!makeSpace() || !leaveCave()) return false
        return atBank { handler.banking.withdrawUnnoted(item, ::ready) }
    }

    private suspend fun makeSpace(): Boolean {
        if (!bot.inventory.isFull) return true
        val spare = bot.inventory.filterNotNull().firstOrNull { it.id !in 1525..1534 } ?: return false
        if (!leaveCave()) return false
        return atBank { handler.banking.deposit(spare) && !bot.inventory.isFull }
    }

    private suspend fun atBank(action: suspend () -> Boolean): Boolean {
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank)) return false
        try {
            return action()
        } finally {
            if (bot.bank.isOpen) bot.overlays.closeWindows()
        }
    }

    private suspend fun gather(find: Find, requireFind: Boolean): Boolean {
        if (!makeSpace()) return false
        if (find == Find.ROGUES_PURSE) {
            if (!inCave(bot.position) && !crossCave(entering = true)) return false
        } else if (!leaveCave()) return false

        val before = bot.inventory.computeAmountForId(find.herb.id)
        fun done() = if (requireFind) stage() == find.foundStage
            else bot.inventory.computeAmountForId(find.herb.id) > before
        fun available() = bot.world.locator.findObjects(find.area, 16, true) { it.id == find.objectId }
        if (!waitFor(65.seconds) { available().isNotEmpty() }) return false
        for (obj in available().take(6)) {
            if (!ready()) return false
            if (!objectClick(obj, 2) || !waitFor(5.seconds, ::done)) continue
            if (dialogue() is GiveItemDialogue) bot.output.sendContinueDialogue()
            return true
        }
        return false
    }

    private suspend fun approachTrufitus(): Npc? {
        if (!leaveCave()) return null
        val npc = bot.world.locator.findNpcs(Quest.trufitusPosition, 12) {
            it.id == Quest.TRUFITUS && it.state == EntityState.ACTIVE && it.isAlive
        }.firstOrNull() ?: return null
        repeat(3) {
            if (!ready()) return null
            val anchor = npc.position
            val stands = handler.interactions.interactionStands(npc, InteractionPolicy.STANDARD_SIZE).filter {
                abs(it.x - anchor.x) + abs(it.y - anchor.y) == 1
            }
            if (bot.position in stands && bot.walking.isEmpty) return npc
            if (stands.isEmpty() || !handler.webWalkToAny(stands)) return null
        }
        return null
    }

    private suspend fun talk(responses: List<String>, done: () -> Boolean): Boolean {
        val npc = approachTrufitus() ?: return false
        return BotNpcDialogues.respond(bot, npc, responses, timeout = 55.seconds, allowed = ::ready,
            completed = done, advanceSpeech = true) {
            val previous = bot.dialogues
            bot.output.sendNpcInteraction(1, npc) && waitFor(8.seconds) {
                !ready() || done() || bot.dialogues?.let { it !== previous } == true
            }
        }
    }

    private fun dialogue() = bot.overlays.getOverlay(DialogueInterface::class.java)

    private fun lessonPage(page: DialogueInterface?) = page is TextDialogue &&
        page.text.joinToString(" ") == "${Dialogue.LESSON} ${Dialogue.EXPERIENCE}"

    private fun trufitusPage(page: DialogueInterface?) = when (page) {
        is NpcDialogue -> page.npcId == Quest.TRUFITUS
        is PlayerDialogue -> page.lines.joinToString(" ") == Dialogue.ACCEPT
        is GiveItemDialogue -> true
        else -> lessonPage(page)
    }

    private suspend fun continueTrufitus(start: suspend () -> Boolean = { true }) {
        val previousReflex = bot.reflex.isDisableDialogueReflex
        bot.reflex.isDisableDialogueReflex = true
        try {
            if (!start()) return
            val queue = bot.dialogues
            while (ready() && bot.dialogues === queue) {
                val page = dialogue() ?: return
                if (!lessonPage(page) && (queue?.owns(page) != true || !trufitusPage(page))) return
                if (!bot.output.sendContinueDialogue()) return
                if (!waitFor(6.seconds) { dialogue() !== page }) return
            }
        } finally {
            bot.reflex.isDisableDialogueReflex = previousReflex
        }
    }

    private fun inCave(position: Position) = position.x in 2816..2879 && position.y in 9472..9535

    private suspend fun leaveCave() = !inCave(bot.position) || crossCave(entering = false)

    private suspend fun crossCave(entering: Boolean): Boolean {
        val position = if (entering) JungleCave.entrancePosition else JungleCave.exitPosition
        val id = if (entering) JungleCave.ENTRANCE else JungleCave.EXIT
        val obj = bot.world.locator.findObjectsOnTile(position) { it.id == id }.firstOrNull() ?: return false
        val previousReflex = bot.reflex.isDisableDialogueReflex
        bot.reflex.isDisableDialogueReflex = true
        try {
            val previous = dialogue()
            if (!objectClick(obj, if (entering) 2 else 1) ||
                !waitFor(8.seconds) { dialogue().let { it is TextDialogue && it !== previous } }) return false
            val completed = if (entering) {
                continueText(JungleCave.FOUND_ENTRANCE) &&
                    waitFor(5.seconds) { (dialogue() as? OptionDialogue)?.options?.contains(JungleCave.ENTER_CHOICE) == true } &&
                    handler.widgets.clickDialogueOption(JungleCave.ENTER_CHOICE) &&
                    waitFor(5.seconds) { dialogue() is TextDialogue } && continueText(JungleCave.DESCENT)
            } else {
                continueText(JungleCave.ASCENT)
            }
            return completed && waitFor(7.seconds) { inCave(bot.position) == entering }
        } finally {
            bot.reflex.isDisableDialogueReflex = previousReflex
        }
    }

    private fun continueText(text: String): Boolean {
        val page = dialogue() as? TextDialogue ?: return false
        return ready() && page.text.joinToString(" ") == text && bot.output.sendContinueDialogue()
    }

    private suspend fun objectClick(obj: GameObject, option: Int): Boolean {
        val stands = handler.interactions.interactionStands(obj, InteractionPolicy.STANDARD_SIZE)
        if (bot.position !in stands && !handler.webWalkToAny(stands)) return false
        return ready() && handler.interactions.interact(option, obj, ::ready)
    }
}
