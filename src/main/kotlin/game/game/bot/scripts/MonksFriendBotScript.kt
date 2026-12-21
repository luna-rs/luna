package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.webwalk.plan.BankAccess
import api.predef.woodcutting
import com.google.gson.JsonObject
import game.content.monksFriend.MonksFriend as Quest
import game.content.monksFriend.MonksFriendCave as Cave
import game.content.monksFriend.MonksFriendDialogue as Dialogue
import game.obj.resource.fillable.WaterResource
import game.skill.woodcutting.cutTree.Axe
import game.skill.woodcutting.cutTree.Tree
import game.skill.woodcutting.cutTree.TreeStump
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Retrieves the blanket and assists Cedric through the normal quest interactions.
 *
 * @author lare96
 */
class MonksFriendBotScript(bot: Bot) : BotScript(bot) {
    companion object {
        private var Bot.monksFriendRetryAt by Attr.long().persist("monks_friend_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && bot.state == EntityState.ACTIVE && ActionSafety.NON_COMBAT.allows(bot) &&
                !bot.overlays.hasWindow() && !bot.overlays.has(DialogueInterface::class.java) &&
                bot.controllers.primary.javaClass == PlayerController::class.java &&
                System.currentTimeMillis() >= bot.monksFriendRetryAt &&
                (stage > Quest.NOT_STARTED || bot.position.isWithinDistance(Quest.monastery, 48))
        }
    }

    /**
     * The saved quest varp and carried supplies determine the next action after a restart.
     *
     * @author lare96
     */
    class MonksFriendData : BotScriptData() {
        override fun load(data: JsonObject) {}
        override fun save(data: JsonObject) {}
    }

    override val allowsPaidTravel = false
    override fun snapshot() = MonksFriendData()

    var failure: String? = null
        private set

    override suspend fun run(): Boolean {
        var objective = "speak to Brother Omad"
        val finished = withTimeoutOrNull(12.minutes) {
            var failures = 0
            while (stage() < Quest.COMPLETE && live()) {
                val before = stage()
                val progressed = when (before) {
                    Quest.NOT_STARTED -> {
                        objective = "accept Brother Omad's request"
                        leaveCave() && talk(Quest.OMAD, Quest.monastery, listOf(Dialogue.WHY, Dialogue.HELP), Quest.FIND_BLANKET)
                    }
                    Quest.FIND_BLANKET -> {
                        objective = "recover and return the blanket"
                        obtainBlanket() && leaveCave() && talk(Quest.OMAD, Quest.monastery, emptyList(), Quest.RETURNED_BLANKET)
                    }
                    Quest.RETURNED_BLANKET -> {
                        objective = "ask about Brother Cedric"
                        talk(Quest.OMAD, Quest.monastery, listOf(Dialogue.WHO, Dialogue.WHERE), Quest.FIND_CEDRIC)
                    }
                    Quest.FIND_CEDRIC -> {
                        objective = "find Brother Cedric"
                        talk(Quest.CEDRIC, Quest.cedric, emptyList(), Quest.FIND_WATER)
                    }
                    Quest.FIND_WATER, Quest.GIVEN_WATER -> {
                        objective = "bring Cedric water and offer to fix the cart"
                        (before == Quest.GIVEN_WATER || obtainWater()) &&
                            talk(Quest.CEDRIC, Quest.cedric, listOf(Dialogue.CART), Quest.FIX_CART)
                    }
                    Quest.FIX_CART -> {
                        objective = "bring Cedric logs"
                        obtainLogs() && talk(Quest.CEDRIC, Quest.cedric, emptyList(), Quest.FIXED_CART)
                    }
                    Quest.FIXED_CART -> {
                        objective = "return to Brother Omad"
                        makeRoom(Quest.LAW_RUNE) && talk(Quest.OMAD, Quest.monastery, emptyList(), Quest.COMPLETE)
                    }
                    else -> false
                }
                failures = if (progressed || stage() > before) 0 else failures + 1
                if (failures >= 3) break
                if (!progressed) delay(600)
            }
            stage() == Quest.COMPLETE
        } == true
        if (!finished && stage() < Quest.COMPLETE) {
            failure = "Could not $objective at ${bot.position}, quest stage ${stage()}."
            bot.log("Monk's Friend: $failure")
            bot.monksFriendRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private fun stage() = Quest.stage(bot)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
    private fun safe() = live() && ActionSafety.NON_COMBAT.allows(bot)
    private fun has(id: Int) = id in bot.inventory
    private fun inCave() = bot.position.isWithinDistance(Cave.exit, 22) && bot.position.x in 2560..2580

    private suspend fun talk(id: Int, location: Position, choices: List<String>, nextStage: Int): Boolean {
        if (stage() >= nextStage) return true
        if (!awaitActionSafety()) return false
        val npc = bot.world.locator.findNpcs(location, 12) { it.id == id && it.isAlive }.firstOrNull() ?: return false
        if (!handler.interactions.approach(npc, timeout = 3.minutes, allowOutOfView = true, canContinue = ::safe)) return false
        return BotNpcDialogues.respond(bot, npc, choices, timeout = 45.seconds, allowed = ::safe,
            completed = { stage() >= nextStage }, advanceSpeech = true) {
            handler.interactions.interactLocally(1, npc, allowed = ::safe)
        }
    }

    private fun objectAt(position: Position, id: Int): GameObject? =
        bot.world.locator.findObjectsOnTile(position) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    private suspend fun climb(position: Position, id: Int, arrived: () -> Boolean): Boolean {
        val ladder = objectAt(position, id) ?: return false
        return handler.interactions.interact(1, ladder, ::live) &&
            waitFor(10.seconds) { arrived() && !bot.isLocked }
    }

    private suspend fun leaveCave(): Boolean = !inCave() || climb(Cave.exit, Cave.LADDER_UP) { !inCave() }

    private suspend fun makeRoom(id: Int): Boolean {
        if (!bot.inventory.isFull || id == Quest.LAW_RUNE && has(id)) return true
        if (!leaveCave() || !awaitActionSafety()) return false
        return BankFetch.makeRoom(bot, 1, setOf(Quest.BLANKET, Quest.WATER, Quest.JUG, Quest.LOGS), allowed = ::safe).fetched
    }

    private suspend fun withdraw(id: Int): Boolean {
        if (has(id)) return true
        if (id !in bot.bank || !leaveCave() || !awaitActionSafety()) return false
        return BankFetch.fetch(bot, allowed = ::safe) {
            more(id)
            keep(Quest.BLANKET, Quest.WATER, Quest.JUG, Quest.LOGS)
            makeRoom()
        }.fetched && has(id)
    }

    private suspend fun obtainBlanket(): Boolean {
        if (has(Quest.BLANKET) || withdraw(Quest.BLANKET)) return true
        if (!makeRoom(Quest.BLANKET)) return false
        if (!inCave()) {
            if (!handler.webWalkTo(Cave.entrance, radius = 2, bank = BankAccess.NONE, fallback = false)) return false
            if (!waitFor(5.seconds) { objectAt(Cave.entrance, Cave.LADDER_DOWN) != null }) return false
            if (!climb(Cave.entrance, Cave.LADDER_DOWN, ::inCave)) return false
        }
        fun blanket() = bot.world.locator.findItems(Quest.blanket, 0) {
            it.id == Quest.BLANKET && it.state == EntityState.ACTIVE && (it.isGlobal || it.isVisibleTo(bot))
        }.firstOrNull()
        if (!waitFor(70.seconds) { blanket() != null || !live() }) return false
        val item = blanket() ?: return false
        return handler.interactions.interact(1, item, ::live) &&
            waitFor(5.seconds) { has(Quest.BLANKET) }
    }

    private suspend fun obtainWater(): Boolean {
        if (has(Quest.WATER) || withdraw(Quest.WATER)) return true
        if (!makeRoom(Quest.JUG)) return false
        if (!has(Quest.JUG) && !withdraw(Quest.JUG) && !handler.shop.obtainWantedItem(Quest.JUG)) return false
        val sources = bot.world.locator.findObjects(Quest.cedric, 60) {
            it.state == EntityState.ACTIVE && WaterResource.isResource(it.def())
        }.sortedBy { it.position.computeLongestDistance(bot.position) }
        for (source in sources.take(3)) {
            if (handler.inventory.useItem(Quest.JUG).onObject(source, ::safe) && waitFor(8.seconds) { has(Quest.WATER) }) return true
        }
        return false
    }

    private suspend fun obtainLogs(): Boolean {
        if (has(Quest.LOGS) || withdraw(Quest.LOGS)) return true
        if (Axe.computeAxeType(bot) == null) {
            val axe = Axe.entries.lastOrNull { it.level <= bot.woodcutting.level && it.id in bot.bank }
            if (axe != null) {
                if (!withdraw(axe.id)) return false
            } else if (!handler.shop.obtainWantedItem(Axe.BRONZE.id)) return false
        }
        if (!makeRoom(Quest.LOGS)) return false
        if (Axe.computeAxeType(bot) == null) return false
        val trees = bot.world.locator.findObjects(Quest.cedric, 30) {
            it.state == EntityState.ACTIVE && TreeStump.TREE_ID_MAP[it.id]?.tree == Tree.NORMAL
        }.sortedBy { it.position.computeLongestDistance(bot.position) }
        for (tree in trees.take(3)) {
            if (handler.interactions.interact(1, tree, ::safe) && waitFor(28.seconds) { has(Quest.LOGS) }) return true
        }
        return false
    }
}
