package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFood
import api.bot.boss.BossFood
import api.bot.script.BotScript
import api.bot.webwalk.plan.BankAccess
import api.bot.zone.SubZone
import engine.obj.Trapdoor
import game.bot.scripts.quests.QuestAttemptData
import game.content.knightsSword.KnightsSword as Quest
import game.content.knightsSword.KnightsSwordDialogue as Dialogue
import game.content.questRewards.QuestRewards.owns
import game.content.shieldOfArrav.ShieldOfArrav
import game.skill.mining.Ore
import game.skill.mining.Pickaxe
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Completes The Knight's Sword through the same dialogue, cupboard and mining interactions as players.
 *
 * @author lare96
 */
class KnightsSwordBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private val squire = Position(2977, 3342)
        private val reldo = Position(3209, 3495)
        private val thurgo = Position(3001, 3144)
        private val caveEntrance = Position(3008, 3150)
        private val caveExit = Position(3008, 9550)
        private val iceChamber = SubZone.ASGARNIAN_ICE.inside
        private val food = BankFood.Budget(minimumBiteHealing = 5, requiredHealing = 24)
        private val rockIds = Ore.BLURITE.rocks.map { it.first }.toSet()
        private var Bot.knightsSwordRetryAt by Attr.long().persist("knights_sword_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.knightsSwordRetryAt) return false
            if (stage >= Quest.SEEK_MATERIALS && owns(bot, Quest.SWORD)) return true
            if (stage <= Quest.SPOKE_TO_RELDO && !owns(bot, Quest.PIE)) return false
            if (owned(bot, Quest.IRON_BAR) < 2 || !canObtainBlurite(bot)) return false
            return stage > 0 || bot.combatLevel >= 20 && bot.position.isWithinDistance(squire, 32)
        }

        private fun canObtainBlurite(bot: Bot) = owns(bot, Quest.BLURITE) ||
            bot.skill(Skill.MINING).staticLevel >= Quest.MINING_LEVEL && usablePicks(bot).any { owns(bot, it.id) }

        private fun usablePicks(bot: Bot) =
            Pickaxe.entries.filter { it.level <= bot.skill(Skill.MINING).staticLevel }.sortedBy { it.speed }

        private fun owned(bot: Bot, id: Int) = bot.inventory.computeAmountForId(id) + bot.bank.computeAmountForId(id)
    }

    /**
     * Persists the attempt deadline while story progress remains in the player's native save.
     *
     * @author lare96
     */
    class Data : QuestAttemptData(20.minutes.inWholeMilliseconds)

    var failure: String? = null
        private set
    private var objective = "start the quest with the Squire"

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val finished = withTimeoutOrNull((data.deadline - System.currentTimeMillis()).coerceAtLeast(1)) {
            var failures = 0
            while (stage() < Quest.COMPLETE && awaitActionSafety(if (inCave()) ActionSafety.COMBAT else ActionSafety.NON_COMBAT)) {
                if (step()) failures = 0 else if (++failures == 3) break
                delay(600)
            }
            stage() == Quest.COMPLETE
        } == true
        if (!finished) {
            failure = "Could not $objective at ${bot.position}, quest stage ${stage()}."
            bot.log("The Knight's Sword: $failure")
            bot.knightsSwordRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private fun stage() = Quest.stage(bot)
    private fun has(id: Int, quantity: Int = 1) = bot.inventory.computeAmountForId(id) >= quantity
    private fun live() = bot.state == EntityState.ACTIVE && isActionSafe()
    private fun inCave() = bot.y in 9500..9599 && bot.x in 2980..3100

    private suspend fun step(): Boolean = when (stage()) {
        0 -> {
            objective = "start the quest with the Squire"
            talk(Quest.SQUIRE, squire, listOf(Dialogue.SQUIRE_LIFE, Dialogue.OFFER_SWORD, Dialogue.ASK_DWARVES, Dialogue.ACCEPT)) {
                stage() == Quest.STARTED
            }
        }
        Quest.STARTED -> {
            objective = "ask Reldo about the Imcando dwarves"
            talk(ShieldOfArrav.RELDO, reldo, listOf(Dialogue.ASK_IMCANDO), portrait = ShieldOfArrav.RELDO_PORTRAIT) {
                stage() == Quest.SPOKE_TO_RELDO
            }
        }
        Quest.SPOKE_TO_RELDO -> {
            objective = "give Thurgo a redberry pie"
            carry(Quest.PIE) && talk(Quest.THURGO, thurgo, listOf(Dialogue.OFFER_PIE)) { stage() == Quest.GAVE_PIE }
        }
        Quest.GAVE_PIE -> {
            objective = "ask Thurgo to copy the sword"
            talk(Quest.THURGO, thurgo, speech = setOf("I need a copy of a Falador knight's sword. His squire lost the original.")) {
                stage() == Quest.SPOKE_TO_THURGO
            }
        }
        Quest.SPOKE_TO_THURGO -> {
            objective = "ask the Squire where to find a portrait"
            talk(Quest.SQUIRE, squire, speech = setOf("Thurgo needs a picture of the sword before he can make it.")) {
                stage() == Quest.SEEK_PORTRAIT
            }
        }
        Quest.SEEK_PORTRAIT -> when {
            has(Quest.PORTRAIT) -> {
                objective = "give Thurgo the portrait"
                talk(Quest.THURGO, thurgo) { stage() == Quest.SEEK_MATERIALS }
            }
            Quest.PORTRAIT in bot.bank -> {
                objective = "retrieve the portrait"
                carry(Quest.PORTRAIT)
            }
            else -> findPortrait()
        }
        Quest.SEEK_MATERIALS -> materials()
        else -> false
    }

    private suspend fun findPortrait(): Boolean {
        objective = "search Sir Vyvin's cupboard"
        if (bot.inventory.computeRemainingSize() == 0) return false
        val cupboard = bot.world.locator.findObjectsOnTile(Quest.cupboard) {
            it.id == Quest.CLOSED_CUPBOARD || it.id == Quest.OPEN_CUPBOARD
        }.firstOrNull() ?: return false
        if (!handler.interactions.approach(cupboard, timeout = 3.minutes, allowOutOfView = true, canContinue = ::live)) {
            return false
        }
        if (cupboard.id == Quest.CLOSED_CUPBOARD) {
            return bot.output.sendObjectInteraction(1, cupboard) && waitFor(6.seconds) {
                bot.world.locator.findObjectsOnTile(Quest.cupboard) { it.id == Quest.OPEN_CUPBOARD }.isNotEmpty()
            }
        }
        val stands = handler.interactions.interactionStands(cupboard, InteractionPolicy.STANDARD_SIZE)
        var unwatched = emptyList<Position>()
        if (!waitFor(45.seconds) {
                unwatched = stands.filter { Quest.watcher(bot, it) == null }
                unwatched.isNotEmpty()
            }) return false
        if (bot.position !in unwatched && !handler.webWalkToAny(unwatched)) return false
        return handler.interactions.interactLocally(1, cupboard, allowed = {
            live() && Quest.watcher(bot) == null
        }) && waitFor(6.seconds) { has(Quest.PORTRAIT) }
    }

    private suspend fun materials(): Boolean = when {
        inCave() && has(Quest.BLURITE) -> {
            objective = "climb out of the Asgarnian Ice Dungeon"
            crossCave(entering = false)
        }
        has(Quest.SWORD) -> {
            objective = "hand the replacement sword to the Squire"
            talk(Quest.SQUIRE, squire, text = setOf("You hand the replacement sword to the Squire.")) {
                stage() == Quest.COMPLETE
            }
        }
        Quest.SWORD in bot.equipment -> {
            objective = "unequip the replacement sword"
            handler.equipment.unequip(Equipment.WEAPON)
        }
        Quest.SWORD in bot.bank -> {
            objective = "retrieve the replacement sword"
            carry(Quest.SWORD)
        }
        !has(Quest.IRON_BAR, 2) -> {
            objective = "retrieve two iron bars"
            carry(Quest.IRON_BAR, 2)
        }
        !has(Quest.BLURITE) -> {
            objective = "mine blurite below Thurgo's house"
            when {
                Quest.BLURITE in bot.bank -> carry(Quest.BLURITE)
                Pickaxe.computePickType(bot) == null -> usablePicks(bot).firstOrNull { it.id in bot.bank }?.let {
                    carry(it.id)
                } == true
                else -> mineBlurite()
            }
        }
        else -> {
            objective = "have Thurgo make the sword"
            talk(Quest.THURGO, thurgo) { has(Quest.SWORD) }
        }
    }

    private suspend fun mineBlurite(): Boolean {
        if (bot.skill(Skill.MINING).level < Quest.MINING_LEVEL || bot.inventory.computeRemainingSize() == 0) return false
        if (!inCave()) return crossCave(entering = true)
        if (!handler.webWalkTo(iceChamber, radius = 2, attempts = 2, bank = BankAccess.NONE, fallback = false)) return false
        if (bot.healthPercent <= 50 && !BossFood.eat(bot, food)) return false

        val rock = bot.world.locator.findObjects(iceChamber, 20) {
            it.id in rockIds && it.position.z == 0
        }.minByOrNull { it.position.computeLongestDistance(bot.position) } ?: return false
        if (!handler.interactions.approach(rock, timeout = 45.seconds, canContinue = ::live) ||
            !bot.output.sendObjectInteraction(1, rock)) return false
        return withTimeoutOrNull(75.seconds) {
            while (live() && !has(Quest.BLURITE)) {
                if (bot.healthPercent <= 50) {
                    BossFood.eat(bot, food)
                    return@withTimeoutOrNull false
                }
                delay(600)
            }
            has(Quest.BLURITE)
        } == true
    }

    private suspend fun crossCave(entering: Boolean): Boolean {
        val tile = if (entering) caveEntrance else caveExit
        val id = if (entering) Trapdoor.PORT_SARIM.open else 1755
        val passage = bot.world.locator.findObjectsOnTile(tile) { it.id == id }.firstOrNull() ?: return false
        return handler.interactions.approach(passage, timeout = 60.seconds, allowOutOfView = true, canContinue = ::live) &&
            bot.output.sendObjectInteraction(1, passage) && waitFor(10.seconds) { inCave() == entering && !bot.isLocked }
    }

    private suspend fun carry(id: Int, quantity: Int = 1): Boolean {
        if (has(id, quantity)) return true
        val missing = quantity - bot.inventory.computeAmountForId(id)
        if (bot.bank.computeAmountForId(id) < missing || bot.inventory.computeRemainingSize() < missing) return false
        return try {
            handler.banking.travelToBankWithdraw(listOf(Item(id, missing))) && has(id, quantity)
        } finally {
            if (bot.bank.isOpen) handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun talk(id: Int, position: Position, options: List<String> = emptyList(), portrait: Int = id,
                             speech: Set<String> = emptySet(), text: Set<String> = emptySet(),
                             done: () -> Boolean): Boolean {
        val npc = bot.world.locator.findNpcs(position, 10) {
            it.id == id && it.z == position.z && it.isAlive
        }.firstOrNull() ?: return false
        if (!handler.interactions.approach(npc, timeout = 3.minutes, allowOutOfView = true, canContinue = ::live)) return false
        if (!awaitActionSafety(ActionSafety.NON_COMBAT)) return false
        return BotNpcDialogues.respond(bot, npc, options, timeout = 30.seconds, allowed = ::live, completed = done,
            playerSpeech = speech, advanceSpeech = true, speakerId = portrait, textPages = text) {
            handler.interactions.interactLocally(1, npc, allowed = ::live)
        }
    }
}
