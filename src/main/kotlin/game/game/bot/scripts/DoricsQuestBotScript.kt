package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.zone.SubZone
import api.predef.mining
import com.google.gson.JsonObject
import game.content.doricsQuest.DoricsQuest as Quest
import game.content.doricsQuest.DoricsQuestDialogue as Dialogue
import game.skill.mining.Ore
import game.skill.mining.Pickaxe
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Completes Doric's request through Talk-to, banking and ordinary Mining.
 *
 * @author lare96
 */
class DoricsQuestBotScript(bot: Bot) : BotScript(bot) {
    companion object {
        private val smithy = Position(2952, 3451)
        private val mine = SubZone.RIMMINGTON_MINE
        private val materialIds = Quest.materials.keys.mapTo(hashSetOf()) { it.item }
        private var Bot.doricsQuestRetryAt by Attr.long().persist("dorics_quest_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                busy(bot) || bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.doricsQuestRetryAt ||
                stage == Quest.NOT_STARTED && !bot.position.isWithinDistance(smithy, 48)) return false
            return Quest.materials.all { (ore, amount) ->
                owned(bot, ore.item) >= amount || bot.mining.level >= ore.level &&
                    (Pickaxe.computePickType(bot) != null || bankedPickaxe(bot) != null)
            }
        }

        private fun owned(bot: Bot, id: Int): Long =
            bot.inventory.computeAmountForId(id).toLong() + bot.bank.computeAmountForId(id)

        private fun busy(bot: Bot): Boolean =
            bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java)

        private fun bankedPickaxe(bot: Bot): Pickaxe? =
            Pickaxe.entries.lastOrNull { it.level <= bot.mining.level && it.id in bot.bank }
    }

    /**
     * Restores progress from Doric's saved stage and the character's ordinary item containers.
     *
     * @author lare96
     */
    class DoricsQuestData : BotScriptData() {
        override fun load(data: JsonObject) {}
        override fun save(data: JsonObject) {}
    }

    var failure: String? = null
        private set

    override fun snapshot(): DoricsQuestData = DoricsQuestData()

    override suspend fun run(): Boolean {
        var step = "accept Doric's request"
        val finished = withTimeoutOrNull(12.minutes) {
            var failures = 0
            while (Quest.stage(bot) < Quest.COMPLETE && awaitActionSafety()) {
                val missing = Quest.materials.mapValues { (ore, amount) -> (amount - count(ore.item)).coerceAtLeast(0) }
                    .filterValues { it > 0 }
                val ore = missing.keys.firstOrNull()
                val progressed = when {
                    Quest.stage(bot) == Quest.NOT_STARTED -> talk(starting = true)
                    ore == null -> {
                        step = "hand the materials to Doric"
                        talk(starting = false)
                    }
                    missing.keys.any { it.item in bot.bank } || Pickaxe.computePickType(bot) == null ||
                        bot.inventory.computeRemainingSize() < missing.values.sum() -> {
                        step = "prepare materials and a pickaxe"
                        prepare(missing)
                    }
                    else -> {
                        step = "mine ${ore.name.lowercase()}"
                        gather(ore)
                    }
                }
                if (!live()) continue
                failures = if (progressed) 0 else failures + 1
                if (failures >= 3) break
                if (!progressed) delay(600)
            }
            Quest.stage(bot) == Quest.COMPLETE
        } == true
        if (!finished) {
            failure = "Could not $step at ${bot.position}, quest stage ${Quest.stage(bot)}."
            bot.log("Doric's Quest: $failure")
            bot.doricsQuestRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private fun live(): Boolean = bot.state == EntityState.ACTIVE && isActionSafe(ActionSafety.NON_COMBAT)

    private fun count(id: Int): Int = bot.inventory.computeAmountForId(id)

    private suspend fun talk(starting: Boolean): Boolean {
        if (!waitFor(15.seconds) { !busy(bot) || !live() } || !live()) return false
        val doric = bot.world.locator.findNpcs(smithy, 10) { it.id == Quest.DORIC && it.isAlive }
            .firstOrNull() ?: return false
        if (!handler.interactions.approach(doric, timeout = 3.minutes, allowOutOfView = true, canContinue = ::live)) return false
        val responses = if (starting) listOf(Dialogue.ANVILS, Dialogue.ACCEPT) else emptyList()
        return BotNpcDialogues.respond(bot, doric, responses, timeout = 35.seconds, allowed = ::live,
            completed = {
                if (starting) Quest.stage(bot) == Quest.STARTED && !busy(bot)
                else Quest.stage(bot) == Quest.COMPLETE
            }, playerSpeech = setOf(Dialogue.HAVE_MATERIALS), advanceSpeech = true) {
            handler.interactions.interactLocally(1, doric, allowed = ::live)
        }
    }

    private suspend fun prepare(missing: Map<Ore, Int>): Boolean {
        val willMine = missing.any { (ore, amount) -> bot.bank.computeAmountForId(ore.item) < amount }
        val pick = Pickaxe.computePickType(bot)
        val withdrawPick = if (willMine && pick == null) bankedPickaxe(bot) ?: return false else null
        val requiredSlots = missing.values.sum() + if (withdrawPick != null) 1 else 0
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!live() || !handler.banking.open(bank, allowed = ::live)) return false
        try {
            if (bot.inventory.computeRemainingSize() < requiredSlots) {
                handler.banking.depositInventory(except = materialIds + listOfNotNull(pick?.id))
                for ((ore, amount) in Quest.materials) {
                    val extra = count(ore.item) - amount
                    if (extra > 0 && !handler.banking.deposit(Item(ore.item, extra))) return false
                }
            }
            if (bot.inventory.computeRemainingSize() < requiredSlots) return false
            if (withdrawPick != null && !handler.banking.withdrawUnnoted(Item(withdrawPick.id), ::live)) return false
            for ((ore, amount) in missing) {
                val withdraw = minOf(amount, bot.bank.computeAmountForId(ore.item))
                if (withdraw > 0 && !handler.banking.withdrawUnnoted(Item(ore.item, withdraw), ::live)) return false
            }
        } finally {
            if (live()) handler.widgets.clickCloseInterface()
        }
        return !bot.overlays.hasWindow()
    }

    private suspend fun gather(ore: Ore): Boolean {
        if (bot.mining.level < ore.level) return false
        if (bot.position !in mine.area && !handler.webWalkTo(mine, radius = 1, attempts = 2, fallback = false)) return false
        fun nearestRock() = bot.world.locator.findObjects(mine.inside, mine.area.tileRadius) {
            it.state == EntityState.ACTIVE && it.position in mine.area && Ore.ROCK_MAP[it.id] == ore
        }.minByOrNull { it.position.computeLongestDistance(bot.position) }
        if (!waitFor(12.seconds) { nearestRock() != null || !live() } || !live()) return false
        val rock = nearestRock() ?: return false
        val before = count(ore.item)
        if (!handler.interactions.interactLocally(1, rock, allowed = ::live)) return false
        waitFor(28.seconds) { count(ore.item) > before || rock.state != EntityState.ACTIVE || !live() }
        return count(ore.item) > before
    }
}
