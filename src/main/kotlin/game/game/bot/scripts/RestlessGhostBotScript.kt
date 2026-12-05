package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.webwalk.plan.BankAccess
import com.google.gson.JsonObject
import engine.obj.SpecialLadder
import game.content.restlessGhost.RestlessGhost as Quest
import game.content.restlessGhost.RestlessGhostDialogue as Dialogue
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Helps the Lumbridge ghost through ordinary dialogue, equipment, travel and item interactions.
 *
 * @author lare96
 */
class RestlessGhostBotScript(bot: Bot, private val data: RestlessGhostData = RestlessGhostData()) : BotScript(bot) {
    companion object {
        private var Bot.restlessGhostRetryAt by Attr.long().persist("restless_ghost_bot_retry_at")
        private val down = SpecialLadder.WIZARDS_TOWER_DOWN
        private val up = SpecialLadder.WIZARDS_TOWER_UP

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && bot.state == EntityState.ACTIVE &&
                ActionSafety.NON_COMBAT.allows(bot) && !bot.overlays.hasWindow() &&
                !bot.overlays.has(DialogueInterface::class.java) &&
                bot.controllers.primary.javaClass == PlayerController::class.java &&
                System.currentTimeMillis() >= bot.restlessGhostRetryAt &&
                (stage > Quest.NOT_STARTED || bot.position.isWithinDistance(Quest.church, 48))
        }
    }

    /**
     * Keeps the attempt bounded across logout. The quest varp and ordinary items determine the next action.
     *
     * @author lare96
     */
    class RestlessGhostData : BotScriptData() {
        var deadline = System.currentTimeMillis() + 12.minutes.inWholeMilliseconds

        override fun load(data: JsonObject) {
            deadline = data["deadline"]?.asLong ?: deadline
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    override val allowsPaidTravel = false
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        var objective = "speak to Father Aereck"
        suspend fun step(description: String, action: suspend () -> Boolean): Boolean {
            objective = description
            bot.log("The Restless Ghost: $objective.")
            repeat(3) {
                if (!live()) return false
                if (action()) return true
                delay(600)
            }
            return false
        }

        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            while (stage() < Quest.COMPLETE && live()) {
                val progressed = when (stage()) {
                    Quest.NOT_STARTED -> step("speak to Father Aereck") {
                        talk(npc(Quest.AERECK, Quest.church), listOf(Dialogue.ASK_FOR_QUEST)) { stage() >= Quest.STARTED }
                    }
                    Quest.STARTED -> step("get Father Urhney's advice") {
                        (ownsAmulet() || makeRoom(Quest.AMULET)) &&
                            talk(npc(Quest.URHNEY, Quest.hut), listOf(Dialogue.REFERRED, Dialogue.HAUNTED)) {
                                stage() >= Quest.SPOKE_TO_URHNEY
                            }
                    }
                    Quest.SPOKE_TO_URHNEY -> step("wear the amulet and speak to the ghost") {
                        wearAmulet() && callGhost() && talk(Quest.findGhost(bot), listOf(Dialogue.UNDERSTAND),
                            setOf(Dialogue.ASK_PROBLEM)) { stage() >= Quest.SPOKE_TO_GHOST }
                    }
                    else -> if (Quest.SKULL !in bot.inventory) {
                        step("retrieve the skull from the Wizards' Tower") { obtainSkull() }
                    } else {
                        step("return the skull to the coffin") { leaveBasement() && returnSkull() }
                    }
                }
                if (!progressed) break
            }
            stage() == Quest.COMPLETE
        } == true
        if (!finished && stage() < Quest.COMPLETE) {
            failure = "Could not $objective at ${bot.position}, quest stage ${stage()}."
            bot.log("The Restless Ghost: $failure")
            bot.restlessGhostRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private fun stage() = Quest.stage(bot)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
    private fun safe() = live() && ActionSafety.NON_COMBAT.allows(bot)
    private fun ownsAmulet() = Quest.AMULET in bot.equipment || Quest.AMULET in bot.inventory || Quest.AMULET in bot.bank

    private fun npc(id: Int, at: Position): Npc? =
        bot.world.locator.findNpcs(at, 12) { it.id == id && it.isAlive && it.state == EntityState.ACTIVE }.firstOrNull()

    private fun objectAt(at: Position, id: Int): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    private suspend fun talk(target: Npc?, choices: List<String>, speech: Set<String> = emptySet(),
                             text: Set<String> = emptySet(),
                             done: () -> Boolean): Boolean {
        if (done()) return true
        if (target == null || !awaitActionSafety()) return false
        if (!handler.interactions.approach(target, timeout = 180.seconds, allowOutOfView = true, canContinue = ::safe)) {
            return false
        }
        return BotNpcDialogues.respond(bot, target, choices, timeout = 35.seconds,
            completed = done, allowed = ::safe, playerSpeech = speech, advanceSpeech = true, textPages = text) {
            val previous = bot.dialogues
            bot.output.sendNpcInteraction(1, target) &&
                waitFor(8.seconds) { !safe() || done() || bot.dialogues?.let { it !== previous } == true }
        }
    }

    private suspend fun wearAmulet(): Boolean {
        if (Quest.AMULET in bot.equipment) return true
        if (Quest.AMULET !in bot.inventory) {
            if (!makeRoom(Quest.AMULET)) return false
            if (Quest.AMULET !in bot.inventory &&
                !talk(npc(Quest.URHNEY, Quest.hut), listOf(Dialogue.LOST_AMULET),
                    text = setOf("Father Urhney sighs.")) { Quest.AMULET in bot.inventory }) {
                return false
            }
        }
        return handler.equipment.equip(Quest.AMULET)
    }

    private suspend fun makeRoom(item: Int): Boolean {
        val banked = item in bot.bank
        if (!banked && !bot.inventory.isFull) return true
        if (!leaveBasement() || !awaitActionSafety()) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank, allowed = ::safe)) return false
        try {
            if (bot.inventory.isFull) {
                val spare = bot.inventory.filterNotNull().firstOrNull { it.id != Quest.SKULL && it.id != Quest.AMULET }
                    ?: return false
                if (!handler.banking.deposit(spare)) return false
            }
            return if (banked) handler.banking.withdrawUnnoted(Item(item), ::safe) else !bot.inventory.isFull
        } finally {
            if (bot.bank.isOpen) handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun callGhost(): Boolean {
        if (Quest.findGhost(bot) != null) return true
        val closed = objectAt(Quest.coffin, Quest.COFFIN_CLOSED)
        val coffin = closed ?: objectAt(Quest.coffin, Quest.COFFIN_OPEN) ?: return false
        return clickObject(coffin, if (closed == null) 2 else 1, ::safe) &&
            waitFor(6.seconds) { Quest.findGhost(bot) != null }
    }

    private fun inBasement() = bot.position.isWithinDistance(up.ladder, 30)

    private suspend fun leaveBasement(): Boolean = !inBasement() || climb(up, 2148) { !inBasement() }

    private suspend fun climb(ladder: SpecialLadder, id: Int, arrived: () -> Boolean): Boolean {
        val target = objectAt(ladder.ladder, id) ?: return false
        return clickObject(target, 1, ::live) && waitFor(8.seconds) { arrived() && !bot.isLocked }
    }

    private suspend fun clickObject(target: GameObject, option: Int, allowed: () -> Boolean): Boolean =
        handler.interactions.approach(target, timeout = 180.seconds, canContinue = allowed) &&
            allowed() && bot.output.sendObjectInteraction(option, target)

    private suspend fun obtainSkull(): Boolean {
        if (!makeRoom(Quest.SKULL)) return false
        if (Quest.SKULL in bot.inventory) return true
        if (!inBasement() && !climb(down, 2147, ::inBasement)) return false
        if (!handler.webWalkTo(Quest.skull, radius = 2, bank = BankAccess.NONE, fallback = false)) return false
        fun skull() = bot.world.locator.findItemsOnTile(Quest.skull) {
            Quest.isTowerSkull(it) && it.state == EntityState.ACTIVE && it.isVisibleTo(bot)
        }.firstOrNull()
        if (!waitFor(65.seconds) { skull() != null }) return false
        val item = skull() ?: return false
        return handler.loot.pickup(item, ::live) && Quest.SKULL in bot.inventory
    }

    private suspend fun returnSkull(): Boolean {
        if (!awaitActionSafety()) return false
        val closed = objectAt(Quest.coffin, Quest.COFFIN_CLOSED)
        if (closed != null && !clickObject(closed, 1, ::safe)) return false
        if (!waitFor(8.seconds) { objectAt(Quest.coffin, Quest.COFFIN_OPEN) != null }) return false
        val open = objectAt(Quest.coffin, Quest.COFFIN_OPEN) ?: return false
        return handler.inventory.useItem(Quest.SKULL).onObject(open, ::safe) &&
            waitFor(8.seconds) { stage() == Quest.COMPLETE }
    }
}
