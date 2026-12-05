package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import com.google.gson.JsonObject
import game.content.witchsHouse.WitchsExperiment
import game.content.witchsHouse.WitchsGarden
import game.content.witchsHouse.WitchsHouse as Quest
import game.content.witchsHouse.WitchsHouse.frontUnlocked
import game.content.witchsHouse.WitchsHouse.insulatedGate
import game.content.witchsHouse.WitchsHouse.shedUnlocked
import game.content.witchsHouse.WitchsHouseDialogue as Dialogue
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

/**
 * Retrieves the boy's ball with native dialogue, object, inventory and combat interactions.
 *
 * @author lare96
 */
class WitchsHouseBotScript(bot: Bot, private val data: WitchsHouseData = WitchsHouseData()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 20 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private val gloveSpawn = Position(3097, 3486)
        private val cheeseSpawn = Position(3083, 3260)
        private val porch = Quest.backDoor.translate(0, 1)
        private val southwest = Position(2901, 3460)
        private val southeast = Position(2933, 3460)
        private val northeast = Position(2933, 3466)
        private val fountainGap = Position(2912, 3466)
        private val fountainCover = Position(2912, 3467)
        private val shedStep = Quest.shedDoor.translate(-1, 0)
        private var Bot.retryAt by Attr.long().persist("witchs_house_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || !bot.isAlive || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.retryAt) return false
            if (stage == Quest.DEFEATED) return true
            return bot.skill(Skill.HITPOINTS).staticLevel >= 30 && bot.skill(Skill.ATTACK).staticLevel >= 30 &&
                bot.equipment[Equipment.WEAPON] != null && (stage > 0 ||
                    bot.position.isWithinDistance(Quest.boy, 48) &&
                    (bot.equipment[Equipment.HANDS]?.id == Quest.GLOVES || Quest.owns(bot, Quest.GLOVES)) &&
                    Quest.owns(bot, Quest.CHEESE))
        }
    }

    /**
     * Retains the original attempt deadline across a logout and restoration.
     *
     * @author lare96
     */
    class WitchsHouseData : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS

        override fun load(data: JsonObject) {
            deadline = data.get("deadline").asLong
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override val ignoredLoot = setOf(Quest.FRONT_KEY, Quest.MAGNET, Quest.DIARY, Quest.SHED_KEY, Quest.BALL)
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        var objective = "speak to the boy"
        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            var failures = 0
            while (live() && stage() < Quest.COMPLETE) {
                if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
                objective = when {
                    stage() == 0 -> "accept the boy's request"
                    stage() == Quest.DEFEATED && !has(Quest.BALL) -> "retrieve the ball"
                    stage() == Quest.DEFEATED -> "return the ball"
                    !bot.frontUnlocked -> "unlock the front door"
                    !bot.insulatedGate || stage() == Quest.STARTED -> "search the cellar wearing leather gloves"
                    !Quest.openedMouseDoor(bot) -> "unlock the garden door"
                    stage() == Quest.MOUSE_DOOR -> "read the diary"
                    !bot.shedUnlocked -> "find the fountain key and unlock the shed"
                    else -> "defeat the Experiment"
                }
                bot.log("Witch's House: $objective (stage ${stage()}).")
                val progressed = when {
                    stage() == 0 -> talk(start = true)
                    stage() == Quest.DEFEATED && !has(Quest.BALL) -> retrieveBall()
                    stage() == Quest.DEFEATED -> leaveForBoy() && talk(start = false)
                    !bot.frontUnlocked -> unlockFront()
                    !bot.insulatedGate || stage() == Quest.STARTED -> magnet()
                    !Quest.openedMouseDoor(bot) -> mouse()
                    stage() == Quest.MOUSE_DOOR -> readDiary()
                    !bot.shedUnlocked -> unlockShed()
                    else -> fight()
                }
                if (progressed) failures = 0
                else {
                    await(7_000) { !bot.isLocked }
                    if (++failures >= 4) return@withTimeoutOrNull false
                }
                delay(600)
            }
            stage() == Quest.COMPLETE
        } == true
        if (!finished && live()) {
            failure = "Could not $objective at ${bot.position} (stage ${stage()})."
            bot.log("Witch's House: $failure")
            bot.retryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun talk(start: Boolean): Boolean {
        val boy = bot.world.locator.findNpcs(Quest.boy, 8) { it.id == Quest.BOY && it.state == EntityState.ACTIVE }
            .firstOrNull() ?: return false
        if (!handler.interactions.approach(boy, timeout = 120.seconds, allowOutOfView = true, canContinue = ::live)) {
            return false
        }
        val done = { if (start) stage() > 0 else stage() == Quest.COMPLETE }
        val options = if (start) listOf(Dialogue.ASK, Dialogue.ACCEPT) else emptyList()
        val responded = BotNpcDialogues.respond(bot, boy, options, allowed = ::live, completed = done,
            playerSpeech = setOf("Hello there.", "I've got your ball. It was harder to get than I expected!"),
            advanceSpeech = true, textPages = setOf("The boy is sobbing.", "You hand the ball to the boy.")) {
            handler.interactions.interactLocally(1, boy, allowed = ::live)
        }
        return responded || await(done = done)
    }

    private suspend fun unlockFront(): Boolean {
        if (!has(Quest.FRONT_KEY) && !withdraw(Quest.FRONT_KEY) &&
            !click(Quest.POT, Quest.pot) { has(Quest.FRONT_KEY) }) return false
        return use(Quest.FRONT_KEY, Quest.FRONT_DOOR, Quest.frontDoor) { bot.frontUnlocked }
    }

    private suspend fun magnet(): Boolean {
        if (bot.equipment[Equipment.HANDS]?.id != Quest.GLOVES && !bot.insulatedGate) {
            if (!has(Quest.GLOVES) && !withdraw(Quest.GLOVES) &&
                !collect(Quest.GLOVES, gloveSpawn) && !handler.shop.obtainWantedItem(Quest.GLOVES)) return false
            if (!handler.equipment.equip(Quest.GLOVES)) return false
        }
        if (bot.z == 1 && !downstairs()) return false
        if (!inCellar() && !click(Quest.LADDER_DOWN, Quest.upperLadder, done = ::inCellar)) return false
        if (bot.x >= 2903 || !bot.insulatedGate) {
            if (!click(Quest.EAST_GATE, Quest.eastGate) { bot.x <= 2902 && bot.insulatedGate }) return false
        }
        if (objectAt(Quest.OPEN_CUPBOARD, Quest.cupboard) == null &&
            !click(Quest.CUPBOARD, Quest.cupboard) { objectAt(Quest.OPEN_CUPBOARD, Quest.cupboard) != null }) return false
        return click(Quest.OPEN_CUPBOARD, Quest.cupboard) { has(Quest.MAGNET) && stage() >= Quest.FOUND_MAGNET }
    }

    private suspend fun mouse(): Boolean {
        if (!has(Quest.MAGNET) && !withdraw(Quest.MAGNET) && !magnet()) return false
        if (!leaveCellar() || !downstairs()) return false
        if (!has(Quest.CHEESE) && !withdraw(Quest.CHEESE) &&
            !handler.shop.obtainWantedItem(Quest.CHEESE) && !collect(Quest.CHEESE, cheeseSpawn)) return false
        if (WitchsGarden.mouse(bot) == null &&
            !use(Quest.CHEESE, Quest.MOUSE_HOLE, Quest.mouseHole) { WitchsGarden.mouse(bot) != null }) return false
        val target = WitchsGarden.mouse(bot) ?: return false
        return handler.inventory.useItem(Quest.MAGNET).onNpc(target, ::live) && await { Quest.openedMouseDoor(bot) }
    }

    private suspend fun readDiary(): Boolean {
        if (!has(Quest.DIARY) && !withdraw(Quest.DIARY)) {
            if (!leaveCellar()) return false
            if (bot.z == 0 && !click(Quest.UPSTAIRS, Quest.upstairs) { bot.z == 1 }) return false
            if (!collect(Quest.DIARY, Quest.diary) || !await { has(Quest.DIARY) }) return false
        }
        return handler.inventory.clickItem(1, Quest.DIARY) && await { stage() >= Quest.READ_DIARY }
    }

    private suspend fun unlockShed(): Boolean {
        if (!has(Quest.SHED_KEY) && !withdraw(Quest.SHED_KEY)) {
            if (!reachFountain() || !click(Quest.FOUNTAIN, Quest.fountain, option = 2) { has(Quest.SHED_KEY) }) return false
        }
        if (!reachShedDoor()) return false
        return use(Quest.SHED_KEY, Quest.SHED_DOOR, Quest.shedDoor) { bot.shedUnlocked }
    }

    private suspend fun reachFountain(): Boolean {
        if (nearFountain()) return true
        if (bot.y != northeast.y || bot.x !in fountainGap.x..northeast.x) {
            if (!reachEastPassage() || !waitForNora(northeast.x, northeast.x, 9) ||
                !walkInGarden(northeast)) return false
        }
        return crossGardenLane(fountainGap) && walkInGarden(fountainCover)
    }

    private suspend fun reachShedDoor(): Boolean {
        if (nearFountain() || bot.y == northeast.y && bot.x in fountainGap.x..northeast.x) {
            if (nearFountain() && (!walkInGarden(fountainCover) || !walkInGarden(fountainGap))) return false
            if (!crossGardenLane(northeast)) return false
        } else if (!reachEastPassage()) return false
        return waitForNora(shedStep.x, shedStep.x, 9) && walkInGarden(shedStep)
    }

    private suspend fun reachEastPassage(): Boolean {
        if (bot.x == southeast.x && bot.y in southeast.y..northeast.y) return true
        if (bot.y != southwest.y || bot.x !in southwest.x..southeast.x) {
            if (!enterGarden() || !waitForNora(southwest.x, southwest.x, 9) ||
                !walkInGarden(southwest)) return false
        }
        return crossGardenLane(southeast)
    }

    private fun nearFountain(): Boolean = bot.z == 0 && bot.x in 2908..2912 && bot.y in 3467..3475

    /**
     * Walks the corridor in reaches between hedges. For an exposed reach, leave room for Nora
     * to walk toward it at one tile per tick while the bot moves to the next cover.
     */
    private suspend fun crossGardenLane(end: Position): Boolean {
        if (bot.y != end.y || bot.z != end.z) return false
        while (live() && bot.position != end) {
            val start = bot.x
            val remaining = if (start < end.x) start + 1..end.x else start - 1 downTo end.x
            val tiles = remaining.map { Position(it, end.y, end.z) }
            val covered = tiles.takeWhile { WitchsGarden.hasHedgeCover(bot.world, it) }.lastOrNull()
            val next = covered ?: tiles.firstOrNull { WitchsGarden.hasHedgeCover(bot.world, it) } ?: end
            if (covered == null && !waitForNora(minOf(start, next.x), maxOf(start, next.x), abs(next.x - start) + 4)) {
                return false
            }
            if (!walkInGarden(next)) return false
        }
        return live() && bot.position == end
    }

    private suspend fun waitForNora(west: Int, east: Int, clearance: Int): Boolean = await(45_000) {
        !bot.isLocked && bot.world.locator.findNpcs(southwest, 35) {
            it.id == Quest.NORA && it.x in west - clearance..east + clearance
        }.isEmpty()
    }

    private suspend fun walkInGarden(tile: Position): Boolean {
        if (!live() || bot.isLocked) return false
        if (bot.position == tile) return true
        return try {
            bot.navigator.navigate(tile, false).await() == NavigationResult.REACHED && bot.position == tile
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            false
        }
    }

    private suspend fun fight(): Boolean {
        if (!reachShed()) return false
        if (WitchsExperiment.current(bot) == null && !collect(Quest.BALL, Quest.ball) &&
            !await { WitchsExperiment.current(bot) != null }) return false
        return withTimeoutOrNull(260_000) {
            var attacked: Npc? = null
            while (live() && WitchsExperiment.inShed(bot) && stage() < Quest.DEFEATED) {
                if (bot.health < maxOf(12, bot.skill(Skill.HITPOINTS).staticLevel / 2)) {
                    if (!handler.inventory.eatAnyFood() && bot.health < 8) return@withTimeoutOrNull false
                }
                val form = WitchsExperiment.current(bot)
                if (form != null && attacked !== form) {
                    bot.log("Witch's House: attacking Experiment form ${form.id}.")
                    if (handler.interactions.interactLocally(3, form, allowed = ::live)) attacked = form
                }
                delay(600)
            }
            stage() >= Quest.DEFEATED
        } == true
    }

    private suspend fun retrieveBall(): Boolean {
        if (bot.bank.contains(Quest.BALL)) return withdraw(Quest.BALL)
        return reachShed() && collect(Quest.BALL, Quest.ball) && await { has(Quest.BALL) }
    }

    private suspend fun reachShed(): Boolean = WitchsExperiment.inShed(bot) ||
        reachShedDoor() && click(Quest.SHED_DOOR, Quest.shedDoor) { WitchsExperiment.inShed(bot) }

    private suspend fun enterGarden(): Boolean {
        if (!leaveCellar() || !downstairs()) return false
        if (bot.x == Quest.backDoor.x && bot.y in 3460..3465) return true
        if (bot.x !in 2901..2907 || bot.y !in 3466..3476) {
            if (!click(Quest.FRONT_DOOR, Quest.frontDoor) { bot.position == Quest.frontDoor }) return false
        }
        if (!handler.webWalkTo(porch, attempts = 2, fallback = false)) return false
        return click(Quest.BACK_DOOR, Quest.backDoor) { bot.position == Quest.backDoor }
    }

    private suspend fun leaveForBoy(): Boolean {
        if (!leaveCellar() || !downstairs()) return false
        if (WitchsExperiment.inShed(bot) &&
            !click(Quest.SHED_DOOR, Quest.shedDoor) { !WitchsExperiment.inShed(bot) }) return false
        val inGarden = nearFountain() || bot.x in southwest.x..northeast.x && bot.y in southwest.y..northeast.y
        if (inGarden) {
            if (nearFountain() || bot.y == northeast.y && bot.x in fountainGap.x..northeast.x) {
                if (!reachShedDoor()) return false
            }
            val onWestSide = bot.x == southwest.x && bot.y in southwest.y..Quest.backDoor.y
            if (!onWestSide) {
                if (bot.y != southwest.y && (!waitForNora(southeast.x, southeast.x, 9) ||
                        !walkInGarden(southeast))) return false
                if (!crossGardenLane(southwest)) return false
            }
            if (!waitForNora(southwest.x, southwest.x, 9) || !walkInGarden(Quest.backDoor) ||
                !click(Quest.BACK_DOOR, Quest.backDoor) { bot.position == porch }) return false
        }
        return if (bot.x in 2901..2907 && bot.y in 3466..3476) {
            click(Quest.FRONT_DOOR, Quest.frontDoor) { bot.position == Quest.frontDoor.translate(-1, 0) }
        } else true
    }

    private suspend fun leaveCellar(): Boolean {
        if (!inCellar()) return true
        if (bot.x <= 2902 && !click(Quest.EAST_GATE, Quest.eastGate) { bot.x >= 2903 }) return false
        return click(Quest.LADDER_UP, Quest.lowerLadder) { !inCellar() }
    }

    private suspend fun downstairs(): Boolean = bot.z == 0 ||
        click(Quest.DOWNSTAIRS, Quest.downstairs) { bot.z == 0 }

    private suspend fun withdraw(id: Int): Boolean {
        if (!bot.bank.contains(id)) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank)) return false
        return try {
            handler.banking.withdrawUnnoted(Item(id), ::live)
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun collect(id: Int, at: Position): Boolean {
        val item = bot.world.locator.findItemsOnTile(at) {
            it.id == id && it.state == EntityState.ACTIVE && (it.isGlobal || it.view.isViewableFor(bot))
        }.firstOrNull() ?: return false
        return handler.interactions.interact(1, item, ::live)
    }

    private suspend fun click(id: Int, at: Position, option: Int = 1, done: () -> Boolean): Boolean {
        val obj = objectAt(id, at) ?: return false
        return handler.interactions.interact(option, obj, ::live) && await { done() && !bot.isLocked }
    }

    private suspend fun use(item: Int, id: Int, at: Position, done: () -> Boolean): Boolean {
        val obj = objectAt(id, at) ?: return false
        return handler.inventory.useItem(item).onObject(obj, ::live) && await(done = done)
    }

    private fun objectAt(id: Int, at: Position): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    private suspend fun await(timeout: Long = 10_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live() && !done()) delay(120)
        live() && done()
    } == true

    private fun stage() = Quest.stage(bot)
    private fun live() = bot.isAlive && bot.state == EntityState.ACTIVE
    private fun has(id: Int) = bot.inventory.contains(id)
    private fun inCellar() = bot.z == 0 && bot.x in 2897..2908 && bot.y in 9871..9877
}
