package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFood
import api.bot.boss.BossFood
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import com.google.gson.JsonObject
import game.content.gnomeGliders.GliderSite
import game.content.gnomeGliders.GnomeGliders.GliderMap
import game.content.grandTree.GrandTree as Quest
import game.content.grandTree.GrandTree.crashedGlider
import game.content.grandTree.GrandTree.imprisoned
import game.content.grandTree.GrandTree.shipyardPassword
import game.content.grandTree.GrandTreeDialogue as Dialogue
import game.content.grandTree.GrandTreeScenes
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Follows the saved quest through normal dialogue, scenery, item use, travel and combat.
 *
 * @author lare96
 */
class GrandTreeBotScript(bot: Bot, private val data: GrandTreeData = GrandTreeData()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 30 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private val pilot = Position(2464, 3501, 3)
        private val treeLadder = Position(2466, 3495)
        private val food = BankFood.Budget(minimumBiteHealing = 8, requiredHealing = 48)
        private var Bot.retryAt by Attr.long().persist("grand_tree_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && bot.state == EntityState.ACTIVE &&
                ActionSafety.NON_COMBAT.allows(bot) && !bot.overlays.hasWindow() && !bot.preferences.isSkiller &&
                bot.controllers.primary.javaClass == PlayerController::class.java &&
                System.currentTimeMillis() >= bot.retryAt &&
                (stage > 0 || (bot.position.computeLongestDistance(Quest.surfaceKing) < 100 &&
                    bot.skill(Skill.AGILITY).staticLevel >= 25 && bot.combatLevel >= 55 && bot.equipment[Equipment.WEAPON] != null &&
                    BankFood.plan(BankFood.stock(bot.inventory, bot.bank), food) != null))
        }
    }

    /**
     * A deadline that survives ordinary script suspension and logout.
     *
     * @author lare96
     */
    class GrandTreeData : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS

        override fun load(data: JsonObject) {
            deadline = data.get("deadline").asLong
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val ignoredLoot = Quest.evidence
    override fun snapshot() = data

    var failure: String? = null
        private set

    override suspend fun run(): Boolean {
        val completed = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            while (live() && stage() < Quest.COMPLETE) {
                val before = stage()
                bot.log("The Grand Tree: working on saved stage $before.")
                if (!step(before) && stage() == before) {
                    delay(1_200)
                    if (!live() || (stage() == before && !step(before) && stage() == before)) {
                        return@withTimeoutOrNull false
                    }
                }
            }
            stage() == Quest.COMPLETE
        } == true
        if (!completed && live()) {
            failure = "Could not proceed at ${bot.position}, quest stage ${stage()}."
            bot.log("The Grand Tree: $failure")
            bot.retryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun step(before: Int): Boolean {
        val advanced = { stage() > before }
        return when (before) {
            0 -> startQuest()
            Quest.STARTED -> (has(Quest.BARK) || withdraw(Quest.BARK) ||
                king(done = { has(Quest.BARK) })) && talk(Quest.HAZELMERE_NPC, Quest.hazelmere, item = Quest.BARK, done = advanced)
            Quest.HAZELMERE -> translate(advanced)
            Quest.TRANSLATED -> talk(Quest.GLOUGH, Quest.glough, done = advanced)
            Quest.GLOUGH_TOLD -> king(done = advanced)
            Quest.PRISONER_FOUND -> top() && talk(Quest.CHARLIE, Quest.prisoner, done = advanced)
            Quest.PRISONER_SPOKEN -> cupboard(advanced)
            Quest.JOURNAL_FOUND -> prison(advanced)
            Quest.RELEASED -> shipyard(advanced)
            Quest.ORDER_FOUND -> returnFromShipyard() && top() && talk(Quest.CHARLIE, Quest.prisoner, done = advanced)
            Quest.ANITA_CLUE -> plans(advanced)
            Quest.PLANS_FOUND -> (has(Quest.PLANS) || withdraw(Quest.PLANS) || plans { has(Quest.PLANS) }) &&
                king(done = advanced)
            Quest.TWIGS_GIVEN -> pillars()
            Quest.TRAPDOOR_SOLVED -> demon(advanced)
            Quest.DEMON_DEFEATED -> undergroundKing(advanced)
            Quest.SEARCHING_ROOTS -> (has(Quest.DACONIA) || withdraw(Quest.DACONIA) || searchRoots()) &&
                undergroundKing(advanced)
            else -> false
        }
    }

    private suspend fun startQuest(): Boolean {
        if (bot.y < 6400 && !king(listOf(Dialogue.WORRIED)) { bot.y > 6400 }) return false
        return talk(Quest.KING, Quest.foundationKing, listOf(Dialogue.HELP)) { stage() >= Quest.STARTED }
    }

    private suspend fun translate(done: () -> Boolean): Boolean {
        if (has(Quest.BOOK) && !read(Quest.BOOK, 837)) return false
        if (has(Quest.MESSAGE) && !read(Quest.MESSAGE, 1136)) return false
        return king(Dialogue.translationOptions, done)
    }

    private suspend fun cupboard(done: () -> Boolean): Boolean {
        if (objectAt(Quest.OPEN_CUPBOARD, Quest.cupboard) == null &&
            !click(Quest.CUPBOARD, Quest.cupboard) { objectAt(Quest.OPEN_CUPBOARD, Quest.cupboard) != null }) return false
        return click(Quest.OPEN_CUPBOARD, Quest.cupboard, 2, done)
    }

    private suspend fun prison(done: () -> Boolean): Boolean {
        if (!bot.imprisoned || bot.position != Quest.jail) {
            if (has(Quest.GLOUGHS_JOURNAL) && !read(Quest.GLOUGHS_JOURNAL, 837)) return false
            if (!talk(Quest.GLOUGH, Quest.glough) { bot.imprisoned && bot.position == Quest.jail }) return false
        }
        return talk(Quest.CHARLIE, Quest.prisoner, additionalSpeakers = setOf(Quest.KING), done = done)
    }

    private suspend fun shipyard(done: () -> Boolean): Boolean {
        if (!bot.crashedGlider && (!top() || !talk(170, pilot, listOf("Take me to Karamja please!")) { bot.crashedGlider })) {
            return false
        }
        if (!bot.shipyardPassword && !talk(Quest.SHIPYARD_WORKER, Quest.shipyardWorker, Dialogue.passwordOptions) {
                bot.shipyardPassword
            }) return false
        if (bot.position.isWithinDistance(Quest.shipyardGate, 20) && bot.x < Quest.shipyardGate.x &&
            !click(2438, Quest.shipyardGate) { bot.x >= Quest.shipyardGate.x }) return false
        if (!bot.position.isWithinDistance(Quest.foremanOffice, 8) &&
            !talk(Quest.FOREMAN, Quest.foreman) { bot.position.isWithinDistance(Quest.foremanOffice, 8) }) return false
        return talk(Quest.FOREMAN, Quest.foremanOffice, Dialogue.foremanOptions, done = done)
    }

    private suspend fun plans(done: () -> Boolean): Boolean {
        if (!has(Quest.KEY) && !withdraw(Quest.KEY) &&
            !talk(Quest.ANITA, Quest.anita) { has(Quest.KEY) }) return false
        if (!await { objectAt(Quest.CHEST, Quest.chest) != null }) return false
        return use(Quest.KEY, Quest.CHEST, Quest.chest, done)
    }

    private suspend fun returnFromShipyard(): Boolean {
        val site = when {
            bot.position.isWithinDistance(GliderSite.KAR_HEWO.landing, 16) -> GliderSite.KAR_HEWO
            bot.z == 0 && bot.x in 2880..3010 && bot.y in 2944..3070 -> GliderSite.GANDIUS
            else -> return true
        }
        val pilot = npc(170, site.landing) ?: return false
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        if (!handler.interactions.approach(pilot, timeout = 120.seconds, allowOutOfView = true, canContinue = ::live) ||
            !bot.output.sendNpcInteraction(1, pilot) ||
            !await { bot.overlays.has(OptionDialogue::class.java) } ||
            !handler.widgets.clickDialogueOption("Can you take me on the glider?") ||
            !await { bot.overlays.getOverlay(GliderMap::class.java)?.from == site }) return false
        return bot.output.clickButton(GliderSite.TA_QUIR_PRIW.buttons.first()) &&
            await { !bot.isLocked && bot.position.isWithinDistance(GliderSite.TA_QUIR_PRIW.landing, 2) }
    }

    private suspend fun pillars(): Boolean {
        val missing = Quest.twigs.filterIndexed { index, id -> !Quest.placed(bot, index) && !has(id) }
        for (id in missing) if (bot.bank.contains(id) && !withdraw(id)) return false
        if (missing.any { !has(it) } && !king(done = { missing.all(::has) })) return false
        if (bot.z != 2 || !bot.position.isWithinDistance(Quest.trapdoor, 8)) {
            if (!click(Quest.CLIMB_TREE, Quest.climbTree) { bot.position.isWithinDistance(Quest.trapdoor, 8) }) return false
        }
        for ((index, twig) in Quest.twigs.withIndex()) {
            if (!Quest.placed(bot, index) &&
                !use(twig, Quest.PILLAR_T + index, Quest.pillarPosition(index)) { Quest.placed(bot, index) }) return false
        }
        return stage() >= Quest.TRAPDOOR_SOLVED
    }

    private suspend fun demon(done: () -> Boolean): Boolean {
        val previous = bot.reflex.isDisableCombatReflex
        bot.reflex.isDisableCombatReflex = true
        try {
            return fightDemon(done)
        } finally {
            bot.reflex.isDisableCombatReflex = previous
        }
    }

    private suspend fun fightDemon(done: () -> Boolean): Boolean {
        if (bot.position.isWithinDistance(Quest.tunnelLanding, 25) &&
            GrandTreeScenes.actor(bot, Quest.DEMON) == null && GrandTreeScenes.actor(bot, Quest.GLOUGH) == null &&
            !click(1755, Quest.foundationLadder) { bot.y < 6400 }) return false
        if (!bot.position.isWithinDistance(Quest.tunnelLanding, 25)) {
            if (BankFood.carriedHealing(bot, food) < food.requiredHealing && !restock()) return false
            if (bot.z != 2 || !bot.position.isWithinDistance(Quest.trapdoor, 8)) {
                if (!click(Quest.CLIMB_TREE, Quest.climbTree) { bot.position.isWithinDistance(Quest.trapdoor, 8) }) return false
            }
            if (!await { objectAt(Quest.TRAPDOOR, Quest.trapdoor) != null } ||
                !click(Quest.TRAPDOOR, Quest.trapdoor) { bot.position.isWithinDistance(Quest.tunnelLanding, 4) }) return false
        }
        if (GrandTreeScenes.actor(bot, Quest.DEMON) == null) {
            if (!await(6_000) { GrandTreeScenes.actor(bot, Quest.DEMON) != null } &&
                !talk(Quest.GLOUGH, Quest.tunnelGlough) { GrandTreeScenes.actor(bot, Quest.DEMON) != null }) return false
        }
        val demon = GrandTreeScenes.actor(bot, Quest.DEMON) ?: return false
        return withTimeoutOrNull(180.seconds) {
            while (live() && !done() && demon.state == EntityState.ACTIVE) {
                if (bot.healthPercent < 55 && !BossFood.eat(bot, food)) return@withTimeoutOrNull false
                if (demon.isAlive && bot.combat.target !== demon &&
                    !handler.interactions.interactLocally(3, demon, timeout = 10.seconds, allowed = ::live)) {
                    return@withTimeoutOrNull false
                }
                delay(600)
            }
            done()
        } == true
    }

    private suspend fun searchRoots(): Boolean {
        if (!goUnderground()) return false
        val remaining = Quest.roots.toMutableSet()
        while (remaining.isNotEmpty() && live()) {
            val next = remaining.minBy { bot.position.computeLongestDistance(it) }
            remaining.remove(next)
            val root = objectAt(Quest.rootIds, next) ?: continue
            interact(1, root)
            if (has(Quest.DACONIA)) return true
        }
        return has(Quest.DACONIA)
    }

    private suspend fun undergroundKing(done: () -> Boolean) =
        goUnderground() && talk(Quest.KING, Quest.foundationKing, additionalSpeakers = setOf(Quest.GUARD), done = done)

    private suspend fun goUnderground() =
        bot.x in 2432..2495 && bot.y in 9856..9919 ||
            click(Quest.KING_TRAPDOOR, Quest.kingTrapdoor) { bot.position.isWithinDistance(Quest.foundationKing, 6) }

    private suspend fun top(): Boolean {
        if (bot.position.isWithinDistance(treeLadder.setZ(0), 14) || bot.x in 2457..2472 && bot.y in 3488..3506) {
            if (bot.z == 0 && !click(1747, treeLadder) { bot.z == 1 }) return false
            if (bot.z == 1 && !click(1748, treeLadder.setZ(1), 2) { bot.z == 2 }) return false
            if (bot.z == 2 && !click(2884, treeLadder.setZ(2), 2) { bot.z == 3 }) return false
        }
        return true
    }

    private suspend fun king(options: List<String> = emptyList(), done: () -> Boolean) =
        talk(Quest.KING, Quest.surfaceKing, options, done = done)

    private suspend fun talk(id: Int, at: Position, options: List<String> = emptyList(), item: Int? = null,
                             additionalSpeakers: Set<Int> = emptySet(), done: () -> Boolean): Boolean {
        if (done()) return true
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        val npc = npc(id, at) ?: return false
        val reach = if (id == Quest.CHARLIE) Quest.prisonerReach else InteractionPolicy.STANDARD_SIZE
        if (!handler.interactions.approach(npc, reach, timeout = 240.seconds, allowOutOfView = true, canContinue = ::live)) {
            bot.log("The Grand Tree: could not reach NPC $id near $at.")
            return false
        }
        val responded = BotNpcDialogues.respond(bot, npc, options, timeout = 45.seconds, allowed = ::live,
            completed = done, advanceSpeech = options.isNotEmpty(), textPages = emptySet(), additionalSpeakers = additionalSpeakers) {
            when {
                item != null -> handler.inventory.useItem(item).onNpc(npc, ::live)
                reach !== InteractionPolicy.STANDARD_SIZE -> live() && bot.output.sendNpcInteraction(1, npc)
                else -> handler.interactions.interactLocally(1, npc, allowed = ::live)
            }
        }
        return responded || await(5_000, done)
    }

    private fun npc(id: Int, at: Position): Npc? =
        bot.world.locator.findNpcs(at, 12) {
            it.id == id && it.isAlive && it.state == EntityState.ACTIVE && GrandTreeScenes.owns(bot, it)
        }.minByOrNull { it.basePosition.computeLongestDistance(at) }

    private suspend fun read(id: Int, widget: Int): Boolean {
        if (!handler.inventory.clickItem(1, id)) return false
        if (!await { bot.overlays.getOverlay(StandardInterface::class.java)?.id == widget }) return false
        return handler.widgets.clickCloseInterface()
    }

    private suspend fun restock(): Boolean {
        if (BankFood.plan(BankFood.stock(bot.inventory, bot.bank), food) == null) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!live() || !handler.banking.open(bank)) return false
        return try {
            BankFood.takeHealing(bot, food)
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun withdraw(id: Int): Boolean {
        if (!bot.bank.contains(id)) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!live() || !handler.banking.open(bank)) return false
        return try {
            handler.banking.withdrawUnnoted(Item(id), ::live)
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun click(id: Int, at: Position, option: Int = 1, done: () -> Boolean): Boolean {
        val obj = objectAt(id, at) ?: return false
        return interact(option, obj) && await { done() && !bot.isLocked }
    }

    private suspend fun interact(option: Int, obj: GameObject): Boolean {
        if (!handler.interactions.approach(obj, timeout = 240.seconds, canContinue = ::live)) return false
        if (!handler.interactions.interactLocally(option, obj, allowed = ::live)) return false
        delay(700)
        return true
    }

    private suspend fun use(item: Int, id: Int, at: Position, done: () -> Boolean): Boolean {
        val obj = objectAt(id, at) ?: return false
        return handler.interactions.approach(obj, timeout = 240.seconds, canContinue = ::live) &&
            handler.inventory.useItem(item).onObject(obj, ::live) && await(done = done)
    }

    private fun objectAt(id: Int, at: Position) = objectAt(setOf(id), at)

    private fun objectAt(ids: Set<Int>, at: Position): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id in ids && it.state == EntityState.ACTIVE }.firstOrNull()

    private suspend fun await(timeout: Long = 12_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live() && !done()) delay(120)
        live() && done()
    } == true

    private fun has(id: Int) = bot.inventory.contains(id)
    private fun stage() = Quest.stage(bot)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
}
