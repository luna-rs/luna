package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.script.QuestBotScript
import api.predef.*
import api.predef.ext.*
import game.bot.scripts.quests.QuestAttemptData
import game.bot.scripts.quests.QuestBotActions
import game.content.chompyHunting.BloatedToad
import game.content.chompyHunting.ChompyBird
import game.content.chompyHunting.ChompyDialogue as Chat
import game.content.chompyHunting.ChompyHunting as Hunt
import game.content.chompyHunting.ChompyMeal
import game.content.chompyHunting.ChompyQuest as Quest
import game.skill.fletching.ogre.OgreFletching as Arrows
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Hunts an owned bird using the same bellows, bait, attack, plucking and cooking interactions as a player.
 *
 * @author lare96
 */
class BigChompyBirdHuntingBotScript(bot: Bot, private val data: HuntData = HuntData()) : QuestBotScript(bot) {
    companion object {
        private val rantz = Position(2630, 2981)
        private val entrance = Position(2629, 2998)
        private val exit = Position(2646, 9377)
        private val chest = Position(2637, 9398)
        private val spit = Position(2630, 2990)
        private val bait = Position(2635, 2966)
        private val pool = Position(2601, 2966)
        private val children = mapOf(Quest.FYCIE to Position(2650, 9393), Quest.BUGS to Position(2640, 9391))
        private var Bot.chompyRetryAt by Attr.long().persist("chompy_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            if (bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) || bot.overlays.hasWindow() ||
                bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.chompyRetryAt) return false
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE || bot.ranged.staticLevel < 30 || bot.cooking.staticLevel < 30 ||
                bot.fletching.staticLevel < 5) return false
            if (stage > 0) return true
            return bot.position.isWithinDistance(rantz, 48) &&
                bot.inventory.computeAmountForId(Arrows.FLIGHTED_OGRE_ARROW) >= 6 &&
                bot.inventory.computeAmountForId(Arrows.WOLFBONE_ARROWTIPS) >= 6
        }
    }

    /**
     * The same attempt budget survives a pause or a server save.
     *
     * @author lare96
     */
    class HuntData : QuestAttemptData(35 * 60_000L)

    private val actions = QuestBotActions(bot)
    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse get() = bot.combat.lastCombatWith !is ChompyBird
    override val questName = "Big Chompy Bird Hunting"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 30.minutes
    override val startObjective = "help Rantz"

    override fun snapshot() = data
    override fun questStage() = Quest.stage(bot)
    override fun questComplete() = questStage() == Quest.COMPLETE
    override fun setRetryAt(timestamp: Long) {
        bot.chompyRetryAt = timestamp
    }

    override suspend fun executeQuest(): Boolean {
        while (actions.live() && !questComplete()) {
            if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
            val stage = questStage()
            val tries = if (stage in Quest.SHOWN..Quest.EATEN || stage == Quest.BOW) 8 else 3
            if (!attempt.step("continue the hunt", tries, 1.seconds, actions::live) {
                    if (questStage() != stage) return@step true
                    act(stage)
                }) return false
        }
        return questComplete()
    }

    private suspend fun act(stage: Int): Boolean {
        if (stage == Quest.CHILDREN || stage == Quest.CHEST) {
            if (!Hunt.ALL_BELLOWS.any { actions.has(it) } && !bellows()) return false
            if (questStage() != stage) return true
        }
        if (stage == Quest.MEAL && !orders()) return false
        if (!outside()) return false
        return when (stage) {
            0 -> talk(Chat.HELP)
            Quest.STARTED -> makeArrows() && talk()
            Quest.ARROWS -> talk(Chat.ASK)
            Quest.CHILDREN, Quest.CHEST -> baitSupply() && talk()
            Quest.SHOWN, Quest.BAITED, Quest.EATEN -> watchRantz()
            Quest.MISSED -> talk(Chat.TRY, Chat.STRONG)
            Quest.BOW, Quest.KILLED -> hunt() && (stage == Quest.BOW || talk())
            Quest.MEAL -> cook()
            Quest.COOKED -> if (actions.has(Quest.SEASONED)) talk() else cook()
            else -> false
        }
    }

    private suspend fun talk(vararg options: String): Boolean {
        objective = "speak to Rantz"
        if (!walk(rantz, 5)) return false
        val stage = questStage()
        val topic = if (stage == 0) "Big Chompy Bird Hunting" else "About the hunt..."
        return actions.talk(Quest.RANTZ, rantz, topic, *options) { questStage() != stage }
    }

    private suspend fun makeArrows(): Boolean {
        if (Quest.flags(bot) and Quest.MADE_ARROWS != 0 && actions.has(Hunt.OGRE_ARROW, 6)) return true
        objective = "finish six ogre arrows"
        val before = bot.inventory.computeAmountForId(Hunt.OGRE_ARROW)
        return handler.inventory.useItem(Arrows.WOLFBONE_ARROWTIPS).onItem(Arrows.FLIGHTED_OGRE_ARROW) &&
            actions.await { actions.has(Hunt.OGRE_ARROW, before + 1) } && actions.has(Hunt.OGRE_ARROW, 6)
    }

    private suspend fun walk(at: Position, radius: Int = 0): Boolean {
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        if (bot.position.isWithinDistance(at, radius)) return true
        if (bot.z == at.z && bot.position.isWithinDistance(at, 60)) {
            val stand = when (at) {
                entrance -> Position(2630, 2997)
                exit -> Position(2647, 9379)
                chest -> Position(2638, 9397)
                pool -> Position(2602, 2968)
                spit -> Position(2630, 2989)
                else -> at
            }
            withTimeoutOrNull(45_000) { bot.navigator.navigate(stand, false).await() }
            if (bot.position.isWithinDistance(at, radius)) return true
        }
        return actions.walk(at, radius)
    }

    private suspend fun cave(): Boolean {
        if (bot.y > 9300) return true
        objective = "enter Rantz's cave"
        return walk(entrance, 4) && actions.click(3379, entrance) && actions.await { bot.y > 9300 }
    }

    private suspend fun outside(): Boolean {
        if (bot.y < 9300) return true
        objective = "leave Rantz's cave"
        return walk(exit, 4) && actions.click(3380, exit) && actions.await { bot.y < 9300 }
    }

    private suspend fun bellows(): Boolean {
        if (!cave() || !walk(chest, 4)) return false
        objective = "search the ogre chest"
        repeat(10) {
            if (Hunt.ALL_BELLOWS.any { actions.has(it) }) return true
            if (actions.objectAt(3378, chest) != null) {
                if (!actions.click(3378, chest)) return false
                if (!actions.await { Hunt.ALL_BELLOWS.any { actions.has(it) } }) return false
                delay(900)
                return true
            }
            if (!actions.click(3377, chest)) return false
            actions.await(4200) { actions.objectAt(3378, chest) != null }
        }
        return false
    }

    private suspend fun baitSupply(): Boolean {
        if (actions.has(Hunt.BLOATED_TOAD)) return true
        if (Hunt.ALL_BELLOWS.none { actions.has(it) } && !bellows()) return false
        if (!outside() || !walk(pool, 5)) return false
        objective = "fill the bellows and inflate swamp toads"
        if (actions.has(Hunt.EMPTY_BELLOWS)) {
            val bubbles = actions.objectAt(684, pool) ?: return false
            if (!handler.inventory.useItem(Hunt.EMPTY_BELLOWS).onObject(bubbles, actions::live) ||
                !actions.await { actions.has(Hunt.FILLED_BELLOWS.first()) }) return false
        }
        repeat(3) {
            val bellows = Hunt.FILLED_BELLOWS.firstOrNull { actions.has(it) } ?: return@repeat
            val toad = actions.npc(Hunt.SWAMP_TOAD, pool) ?: return@repeat
            if (bot.inventory.computeRemainingSize() < 2) return@repeat
            if (handler.inventory.useItem(bellows).onNpc(toad, actions::live))
                actions.await { !actions.has(bellows) }
        }
        return actions.has(Hunt.BLOATED_TOAD)
    }

    private fun bird() = bot.world.locator.findNpcs(bot.position, 20) {
        it is ChompyBird && it.isBaitedBy(bot) && it.state == EntityState.ACTIVE && it.isAlive
    }.firstOrNull()

    private fun huntingTile() = if (Quest.onHunt(bot)) bait else Position(2622, 2968)

    private fun placed() = bot.world.locator.findNpcs(huntingTile(), 6) {
        it is BloatedToad && it.isPlacedBy(bot) && !it.eaten && it.state == EntityState.ACTIVE
    }.isNotEmpty()

    private suspend fun place(): Boolean {
        if (placed()) return true
        if (!baitSupply() || !walk(huntingTile())) return false
        val count = bot.inventory.computeAmountForId(Hunt.BLOATED_TOAD)
        return handler.inventory.clickItem(1, Hunt.BLOATED_TOAD) &&
            actions.await { bot.inventory.computeAmountForId(Hunt.BLOATED_TOAD) < count }
    }

    private suspend fun watchRantz(): Boolean {
        objective = "watch Rantz take a shot"
        if (!placed() && bird() == null && !place()) return false
        if (!walk(Position(2633, 2973), 1)) return false
        return actions.await(76_000) { questStage() >= Quest.MISSED }
    }

    private suspend fun hunt(): Boolean {
        if (questStage() >= Quest.KILLED && actions.has(Hunt.RAW_CHOMPY)) return true
        if (questStage() >= Quest.KILLED && collect()) return true
        objective = "wield the ogre bow and arrows"
        if (bot.equipment.weapon?.id !in Hunt.CHOMPY_BOWS) {
            val bow = Hunt.CHOMPY_BOWS.firstOrNull { actions.has(it) } ?: return false
            if (!handler.inventory.clickItem(2, bow) || !actions.await { bot.equipment.weapon?.id == bow }) return false
        }
        if (!bot.equipment.contains(Hunt.OGRE_ARROW) && (!handler.inventory.clickItem(2, Hunt.OGRE_ARROW) ||
            !actions.await { bot.equipment.contains(Hunt.OGRE_ARROW) })) return false
        if (bird() == null && !place()) return false
        objective = "shoot the baited chompy"
        if (!actions.await(68_000) { bird() != null }) return questStage() >= Quest.KILLED && collect()
        val target = bird() ?: return false
        if (!actions.clickNpc(target, 3, InteractionPolicy.STANDARD_LINE_OF_SIGHT)) return false
        if (!actions.await(60_000) { !target.isAlive || target.state != EntityState.ACTIVE }) return false
        return collect(6500)
    }

    private suspend fun collect(wait: Long = 0L): Boolean {
        val ground = bot.world.locator.findItems(bot.position, 12) {
            it.id == Hunt.RAW_CHOMPY && it.view.isViewableFor(bot)
        }.firstOrNull()
        if (ground != null) return actions.loot(Hunt.RAW_CHOMPY, ground.position)
        fun carcass() = actions.npc(Hunt.DEAD_CHOMPY, bot.position)
        if (carcass() == null && wait > 0) actions.await(wait) { carcass() != null }
        val dead = carcass() ?: return false
        val tile = dead.position
        objective = "pluck the dead chompy and pick up the meat"
        return actions.clickNpc(dead, 4, InteractionPolicy.STANDARD_SIZE) &&
            actions.loot(Hunt.RAW_CHOMPY, tile, wait = 8000)
    }

    private suspend fun orders(): Boolean {
        if (ChompyMeal.requested(bot).size == 3) return true
        if (!cave()) return false
        for ((id, at) in children) {
            if (ChompyMeal.knows(bot, id)) continue
            objective = "ask the children what to cook"
            if (!walk(at, 4) || !actions.talk(id, at) { ChompyMeal.knows(bot, id) }) return false
        }
        return true
    }

    private suspend fun cook(): Boolean {
        if (!hunt()) return false
        val ingredients = ChompyMeal.requested(bot)
        if (ingredients.size != 3 || !ingredients.all { actions.has(it) }) {
            objective = "supply the three requested ingredients"
            return false
        }
        if (!walk(spit, 3)) return false
        objective = "roast the family's chompy"
        val roast = actions.objectAt(ChompyMeal.SPIT, spit) ?: actions.objectAt(3375, spit) ?: return false
        if (!handler.inventory.useItem(Hunt.RAW_CHOMPY).onObject(roast, actions::live)) return false
        return actions.await { !actions.has(Hunt.RAW_CHOMPY) } && actions.has(Quest.SEASONED)
    }
}
