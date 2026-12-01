package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import com.google.gson.JsonObject
import game.content.clockTower.ClockTower as Quest
import game.content.clockTower.ClockTower.Cog
import game.content.clockTower.ClockTowerDungeon as Dungeon
import game.obj.resource.fillable.WaterResource
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** Fits all four cogs using ordinary ladders, pickups, dialogue and item interactions. */
class ClockTowerBotScript(bot: Bot, private val data: ClockTowerData = ClockTowerData()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 18 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private val kojo = Position(2569, 3249)
        private val cellarEntrance = Position(2566, 3242)
        private val stairs = Position(2572, 3240)
        private val upperStairs = Position(2572, 3241, 2)
        private val cedricBucket = Position(2616, 3255)
        private val blueExitSide = Position(2574, 9631)
        private val redDoor = Position(2582, 9648)
        private val redDoorWest = redDoor.translate(-1, 0)
        private const val RED_PASSAGE_DOOR = 1530
        private val eastEntranceSide = Position(2596, 9657)
        private var Bot.clockTowerRetryAt by Attr.long().persist("clock_tower_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && bot.state == EntityState.ACTIVE && ActionSafety.NON_COMBAT.allows(bot) &&
                !bot.overlays.hasWindow() && bot.controllers.primary.javaClass == PlayerController::class.java &&
                System.currentTimeMillis() >= bot.clockTowerRetryAt &&
                (stage > 0 || bot.position.computeLongestDistance(kojo) < 100)
        }
    }

    class ClockTowerData : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS

        override fun load(data: JsonObject) {
            deadline = data.get("deadline").asLong
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val ignoredLoot = Quest.cogItems + Dungeon.RAT_POISON
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val offset = bot.username.hashCode().mod(Cog.entries.size)
        val order = Cog.entries.drop(offset) + Cog.entries.take(offset)
        var objective = "speak to Brother Kojo"
        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            while (live() && Quest.stage(bot) < Quest.COMPLETE) {
                val carried = Cog.entries.firstOrNull { has(it.item) }
                val next = carried ?: order.firstOrNull { !Quest.placed(bot, it) }
                objective = when {
                    Quest.stage(bot) == 0 -> "ask Brother Kojo about the clock"
                    next == null -> "return to Brother Kojo for the reward"
                    carried != null -> "fit the ${next.colour} cog"
                    else -> "recover the ${next.colour} cog"
                }
                bot.log("Clock Tower: $objective.")
                if (!advance(next)) {
                    delay(1_200)
                    if (!live() || !advance(next)) return@withTimeoutOrNull false
                }
            }
            Quest.stage(bot) == Quest.COMPLETE
        } == true

        if (!finished && Quest.stage(bot) < Quest.COMPLETE) {
            failure = "Could not $objective at ${bot.position}, quest stage ${Quest.stage(bot)}."
            bot.log("Clock Tower: $failure")
            bot.clockTowerRetryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun advance(cog: Cog?): Boolean = when {
        Quest.stage(bot) == 0 -> talk(true)
        cog == null -> makeSpace() && talk(false)
        has(cog.item) && Quest.placed(bot, cog) -> handler.inventory.dropItem(cog.item)
        has(cog.item) -> place(cog)
        !makeSpace() -> false
        else -> when (cog) {
            Cog.RED -> redCog()
            Cog.BLACK -> blackCog()
            Cog.BLUE -> blueCog()
            Cog.WHITE -> whiteCog()
        }
    }

    private suspend fun talk(starting: Boolean): Boolean {
        if (!surface(0)) return false
        val npc = bot.world.locator.findNpcs(kojo, 12) { it.id == Quest.KOJO && it.isAlive && it.state == EntityState.ACTIVE }
            .firstOrNull() ?: return false
        if (!handler.interactions.approach(npc, timeout = 150.seconds, allowOutOfView = true, canContinue = ::live)) return false
        val options = if (starting) listOf(Quest.ACCEPT) else emptyList()
        return BotNpcDialogues.respond(bot, npc, options, completed = {
            if (starting) Quest.stage(bot) >= Quest.STARTED else Quest.stage(bot) == Quest.COMPLETE
        }, playerSpeech = setOf(Quest.FINISH_SPEECH), advanceSpeech = true, allowed = ::live) {
            handler.interactions.interactLocally(1, npc, allowed = ::live)
        }
    }

    private suspend fun place(cog: Cog): Boolean {
        if (!(if (cog == Cog.BLACK) inDungeon() || basement() else surface(cog.pole.z))) return false
        val spindle = objectAt(cog.spindle, cog.pole) ?: return false
        return handler.inventory.useItem(cog.item).onObject(spindle, ::live) && await { Quest.placed(bot, cog) }
    }

    private suspend fun blackCog(): Boolean {
        val needsWater = !Quest.cooled(bot) && !bot.equipment.contains(Quest.ICE_GLOVES)
        if (needsWater && !has(Quest.WATER) && !getWater()) return false
        if (!basement()) return false
        if (needsWater) {
            val cog = findGround(Cog.BLACK.item, Cog.BLACK.ground) ?: return false
            if (!handler.inventory.useItem(Quest.WATER).onGroundItem(cog, ::live) || !await { Quest.cooled(bot) }) return false
        }
        return collect(Cog.BLACK.item, Cog.BLACK.ground, local = false)
    }

    private suspend fun getWater(): Boolean {
        if (!surface(0)) return false
        if (bot.bank.contains(Quest.WATER)) return withdraw(Quest.WATER)
        if (!has(Quest.BUCKET) && !collect(Quest.BUCKET, cedricBucket, local = false) &&
            !handler.shop.obtainWantedItem(Quest.BUCKET)) return false
        val well = bot.world.locator.findObjects(cedricBucket, 10) { WaterResource.isResource(it.def()) }
            .minByOrNull { it.position.computeLongestDistance(cedricBucket) } ?: return false
        return handler.inventory.useItem(Quest.BUCKET).onObject(well, ::live) && await { has(Quest.WATER) }
    }

    private suspend fun redCog(): Boolean {
        if (!inDungeon() && !basement()) return false
        if (!crossRedDoor(entering = true)) {
            if (!basement() || !crossRedDoor(entering = true)) return false
        }
        return collect(Cog.RED.item, Cog.RED.ground)
    }

    /**
     * The south-east corridor starts behind an ordinary door. Walk from its reachable side so the route also works
     * when the web graph has no stand near the ogres or the bot resumes on the far side.
     */
    private suspend fun crossRedDoor(entering: Boolean): Boolean {
        val destination = if (entering) redDoor else redDoorWest
        if (walkLocally(destination)) return true
        val from = if (entering) redDoorWest else redDoor
        if (!walkLocally(from)) return false
        if (objectAt(RED_PASSAGE_DOOR, redDoor) != null &&
            !click(RED_PASSAGE_DOOR, redDoor) { objectAt(RED_PASSAGE_DOOR, redDoor) == null }) return false
        return walkLocally(destination)
    }

    private suspend fun blueCog(): Boolean {
        val cog = Cog.BLUE
        if (inDungeon() && collect(cog.item, cog.ground)) return true
        if (!inDungeon() || objectAt(Dungeon.SECRET_WALL, Dungeon.secretWall)?.let {
                handler.interactions.approachLocally(it, InteractionPolicy.STANDARD_SIZE)
            } != true) {
            if (!surface(0) || !click(Dungeon.LADDER_DOWN, Dungeon.blueEntrance, local = false, done = ::inDungeon)) return false
        }
        if (!click(Dungeon.SECRET_WALL, Dungeon.secretWall) { bot.x <= blueExitSide.x + 1 }) return false
        return collect(cog.item, cog.ground)
    }

    private suspend fun whiteCog(): Boolean {
        if (inDungeon() && Quest.troughPoisoned(bot) && collect(Cog.WHITE.item, Cog.WHITE.ground)) return true
        if (!basement()) return false
        if (!Quest.troughPoisoned(bot) && !has(Dungeon.RAT_POISON) &&
            !collect(Dungeon.RAT_POISON, Dungeon.ratPoison, local = false)) return false

        if (!Quest.troughPoisoned(bot)) {
            val through = objectAt(Dungeon.WORKING_LEVER_PULLED, Dungeon.workingLever)
            if (through == null && !click(Dungeon.WORKING_LEVER, Dungeon.workingLever, local = false) {
                    objectAt(Dungeon.WORKING_LEVER_PULLED, Dungeon.workingLever) != null
                }) return false
            val trough = objectAt(Dungeon.TROUGH, Dungeon.trough) ?: return false
            if (!handler.inventory.useItem(Dungeon.RAT_POISON).onObject(trough, ::live) ||
                !await { Quest.troughPoisoned(bot) }) return false
        } else if (!localApproach(Dungeon.WEST_GATE, Dungeon.westGate)) {
            if (!click(Dungeon.EAST_GATE, Dungeon.eastGate, local = false) { bot.x < eastEntranceSide.x }) return false
        }
        return click(Dungeon.WEST_GATE, Dungeon.westGate) { bot.x < Dungeon.westGate.x } &&
            collect(Cog.WHITE.item, Cog.WHITE.ground)
    }

    private suspend fun surface(level: Int): Boolean {
        if (inDungeon() && !leaveDungeon()) return false
        while (bot.z != level) {
            val from = bot.z
            val id = when (from) {
                0 -> 1738
                1 -> 1739
                2 -> 1740
                else -> return false
            }
            val option = if (from == 1) if (level == 0) 3 else 2 else 1
            if (!click(id, if (from == 2) upperStairs else stairs.setZ(from), option, local = from != 0) {
                    bot.z != from
                }) return false
        }
        return true
    }

    private suspend fun basement(): Boolean {
        if (inDungeon() && localApproach(Cog.BLACK.spindle, Cog.BLACK.pole)) return true
        return surface(0) && click(Dungeon.LADDER_DOWN, cellarEntrance, local = false, done = ::inDungeon)
    }

    private suspend fun leaveDungeon(): Boolean {
        val exits = listOf(Dungeon.cellarLadder, Dungeon.blueLadder, Dungeon.whiteLadder, Dungeon.blueEntrance.translate(0, 6400))
        for (exit in exits.sortedBy { it.computeLongestDistance(bot.position) }) {
            if (click(Dungeon.LADDER_UP, exit) { !inDungeon() }) return true
        }
        if (crossRedDoor(entering = false) && click(Dungeon.LADDER_UP, Dungeon.cellarLadder) { !inDungeon() }) return true
        return click(Dungeon.LADDER_UP, Dungeon.cellarLadder, local = false) { !inDungeon() }
    }

    private suspend fun makeSpace(): Boolean {
        if (!bot.inventory.isFull) return true
        if (!surface(0)) return false
        val spare = bot.inventory.filterNotNull().firstOrNull {
            it.id !in ignoredLoot && it.id != Quest.WATER && it.id != Quest.BUCKET
        } ?: return false
        return withBank { handler.banking.deposit(Item(spare.id)) }
    }

    private suspend fun withdraw(id: Int): Boolean = withBank { handler.banking.withdrawUnnoted(Item(id), ::live) }

    private suspend fun withBank(action: suspend () -> Boolean): Boolean {
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!live() || !handler.banking.open(bank)) return false
        return try {
            action()
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun collect(id: Int, at: Position, local: Boolean = true): Boolean {
        val item = findGround(id, at) ?: run {
            if (!await(28_000) { findGround(id, at) != null }) return false
            findGround(id, at) ?: return false
        }
        val clicked = if (local) handler.interactions.interactLocally(1, item, timeout = 50.seconds, allowed = ::live)
                      else handler.interactions.interact(1, item, ::live)
        return clicked && await { has(id) }
    }

    private fun findGround(id: Int, at: Position): GroundItem? = bot.world.locator.findItems(at, 0) {
        it.id == id && it.state == EntityState.ACTIVE && (it.isGlobal || it.view.isViewableFor(bot))
    }.firstOrNull()

    private suspend fun click(id: Int, at: Position, option: Int = 1, local: Boolean = true,
                              done: () -> Boolean): Boolean {
        val obj = objectAt(id, at) ?: return false
        val reached = if (local) handler.interactions.approachLocally(obj, InteractionPolicy.STANDARD_SIZE)
                      else handler.interactions.approach(obj, timeout = 90.seconds, canContinue = ::live)
        return reached && live() && bot.output.sendObjectInteraction(option, obj) && await { done() && !bot.isLocked }
    }

    private suspend fun localApproach(id: Int, at: Position): Boolean {
        val obj = objectAt(id, at) ?: return false
        return handler.interactions.approachLocally(obj, InteractionPolicy.STANDARD_SIZE)
    }

    private suspend fun walkLocally(at: Position): Boolean =
        bot.position == at || withTimeoutOrNull(50_000) {
            bot.navigator.navigate(at, false).await() == NavigationResult.REACHED
        } == true

    private fun objectAt(id: Int, at: Position): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    private suspend fun await(timeout: Long = 9_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live() && !done()) delay(120)
        live() && done()
    } == true

    private fun has(item: Int) = bot.inventory.contains(item)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
    private fun inDungeon() = bot.z == 0 && bot.x in 2560..2625 && bot.y in 9600..9664
}
