package game.bot.scripts

import api.bot.bank.BankFetch
import api.bot.script.BotScript
import api.predef.hitpoints
import game.content.waterfallQuest.WaterfallQuest as Quest
import game.content.waterfallQuest.GlarialsTomb
import game.obj.entrances.WaterfallApproach as Approach
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Native tomb and waterfall crossings shared by Waterfall Quest and Roving Elves.
 *
 * @author lare96
 */
abstract class WaterfallRoute(bot: Bot) : BotScript(bot) {
    protected companion object {
        private const val LADDER_UP = 1757
        const val GNOME_LADDER = 5250
        const val STAIRS_UP = 1737
        private const val STAIRS_DOWN = 1736
        private const val LEDGE_DOOR = 2010
        val touristStairs = Position(2516, 3424)
        private val touristStairsDown = Position(2516, 3425, 1)
        val gnomeLadder = Position(2533, 3155)
        private val gnomeLadderUp = Position(2533, 9555)
        private val puzzleHallDoor = Position(2568, 9893)
    }

    protected suspend fun enterTomb(): Boolean {
        if (inTomb()) {
            if (Quest.stage(bot) >= Quest.ENTERED_TOMB) return true
            if (!leaveTomb()) return false
        }
        if (!surface() || !bankBannedGear()) return false
        if (has(Quest.PEBBLE)) return use(Quest.PEBBLE, Quest.TOMBSTONE, Quest.tombstone, local = false, done = ::inTomb)
        return click(Quest.TOMBSTONE, Quest.tombstone, local = false) { bot.overlays.hasWindow() } &&
            await(12_000) { bot.actionHandler.widgets.clickDialogueOption(GlarialsTomb.ENTER) } && await { inTomb() }
    }

    protected suspend fun enterWaterfall(): Boolean {
        if (inWaterfall()) return true
        if (!has(Approach.ROPE) && (!surface() || !handler.shop.obtainWantedItem(Approach.ROPE))) return false
        if (!onIsland() && !onRock() && bot.position != Approach.LEDGE) {
            if (!surface() || !click(Approach.RAFT, Approach.RAFT_OBJECT, local = false, done = ::onIsland)) return false
        }
        if (onIsland()) {
            if (!walk(Approach.ROCK_FROM)) return false
            val rock = objectAt(Approach.ROCK, Approach.ROCK_OBJECT) ?: return false
            val slot = bot.inventory.computeIndexForId(Approach.ROPE)
            if (slot < 0 || !bot.output.useItemOnObject(slot, Approach.ROPE, rock) || !await { onRock() && !bot.isLocked }) return false
        }
        if (onRock() && !use(Approach.ROPE, Approach.TREE, Approach.TREE_OBJECT) {
                bot.position == Approach.LEDGE
            }) return false
        return click(LEDGE_DOOR, Approach.LEDGE.translate(0, 1), done = ::inWaterfall)
    }

    protected suspend fun openPuzzleDoor(done: () -> Boolean): Boolean {
        if (inRaisedRoom()) return done()
        if (!has(Quest.DUNGEON_KEY)) {
            if (inLowerRoom() && !leaveLowerRoom()) return false
            if (!click(Quest.DUNGEON_CRATE, Quest.dungeonCrate, local = false) { has(Quest.DUNGEON_KEY) }) return false
        }
        if (inLowerRoom()) {
            if (done()) return true
            if (!leaveLowerRoom()) return false
        }
        if (!walk(Quest.puzzleDoor)) {
            if (!walk(puzzleHallDoor) && !handler.webWalkTo(puzzleHallDoor, attempts = 2, fallback = false)) return false
            if (!use(Quest.DUNGEON_KEY, Quest.PUZZLE_DOOR, puzzleHallDoor) {
                    bot.position == puzzleHallDoor.translate(0, 1)
                } || !walk(Quest.puzzleDoor)) return false
        }
        return use(Quest.DUNGEON_KEY, Quest.PUZZLE_DOOR, Quest.puzzleDoor, done = done)
    }

    private suspend fun bankBannedGear(): Boolean {
        val banned = (bot.inventory.filterNotNull() + bot.equipment.filterNotNull()).filter { GlarialsTomb.banned(it.id) }
        return BankFetch.store(bot, banned.map { it.id }, allowed = ::live).fetched
    }

    protected suspend fun surface(): Boolean {
        if (onIsland()) {
            val rock = objectAt(Approach.ROCK, Approach.ROCK_OBJECT) ?: return false
            if (!walk(Approach.ROCK_FROM) || !bot.output.sendObjectInteraction(1, rock) ||
                !await { bot.position == Approach.RIVERSIDE && !bot.isLocked }) return false
        }
        if (onRock() && !click(Approach.TREE, Approach.TREE_OBJECT) { bot.position == Approach.RIVERSIDE }) return false
        if (inWaterfall()) {
            if (inRaisedRoom() && !click(Quest.PUZZLE_DOOR, Quest.raisedDoor) { !inRaisedRoom() }) return false
            if (inLowerRoom() && !leaveLowerRoom()) return false
            if (bot.x in 2563..2570 && bot.y in 9894..9901 && walk(puzzleHallDoor.translate(0, 1)) &&
                !click(Quest.PUZZLE_DOOR, puzzleHallDoor) { bot.position == puzzleHallDoor }) return false
            if (!click(Quest.DUNGEON_EXIT, Approach.DUNGEON, local = false) { bot.position == Approach.LEDGE }) return false
        }
        if (bot.position == Approach.LEDGE &&
            !click(Approach.BARREL, Approach.BARREL_OBJECT) { bot.position == Approach.RIVERSIDE }) return false
        if (atTouristCentreTop() && !click(STAIRS_DOWN, touristStairsDown) { bot.z == 0 }) return false
        if (inGnomeDungeon()) {
            if (bot.y > Quest.golrieDoor.y && bot.x <= 2521 &&
                !click(Quest.GOLRIE_DOOR, Quest.golrieDoor) { bot.y == Quest.golrieDoor.y }) return false
            if (!click(LADDER_UP, gnomeLadderUp) { !inGnomeDungeon() }) return false
        }
        if (inTomb() && !leaveTomb()) return false
        // The web walker handles other bank exits, including Stronghold stairs and Lumbridge cellar.
        return true
    }

    private suspend fun leaveTomb() = click(LADDER_UP, Quest.tombExit) { !inTomb() }
    private suspend fun leaveLowerRoom() = click(Quest.PUZZLE_DOOR, Quest.puzzleDoor) { !inLowerRoom() }

    protected suspend fun click(id: Int, position: Position, local: Boolean = true, done: () -> Boolean): Boolean {
        val obj = objectAt(id, position) ?: return false
        val reached = if (position == Approach.BARREL_OBJECT) bot.position == Approach.LEDGE
                      else approach(obj, local)
        return reached && live() && bot.output.sendObjectInteraction(1, obj) && await { done() && !bot.isLocked }
    }

    protected suspend fun use(item: Int, id: Int, position: Position, local: Boolean = true,
                            done: () -> Boolean): Boolean {
        val obj = objectAt(id, position) ?: return false
        if (!approach(obj, local)) return false
        val slot = bot.inventory.computeIndexForId(item)
        return live() && slot >= 0 && bot.output.useItemOnObject(slot, item, obj) && await { done() && !bot.isLocked }
    }

    private suspend fun approach(obj: GameObject, local: Boolean): Boolean =
        if (local) handler.interactions.approachLocally(obj, InteractionPolicy.STANDARD_SIZE)
        else handler.interactions.approach(obj, timeout = 300.seconds, allowOutOfView = true, canContinue = ::live)

    protected suspend fun walk(position: Position): Boolean = bot.position == position || withTimeoutOrNull(65_000) {
        bot.navigator.navigate(position, false).await() == NavigationResult.REACHED
    } == true

    protected suspend fun await(timeout: Long = 12_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live()) {
            if (done()) return@withTimeoutOrNull true
            if (bot.combat.inCombat() && bot.hitpoints.level <= 20 && bot.hitpoints.staticLevel > bot.hitpoints.level) {
                handler.inventory.eatAnyFood()
            }
            delay(120)
        }
        false
    } == true

    protected fun objectAt(id: Int, at: Position): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    protected fun has(id: Int) = bot.inventory.contains(id)
    protected fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
    protected fun onIsland() = bot.z == 0 && bot.x in 2509..2515 && bot.y in 3476..3486
    private fun onRock() = bot.z == 0 && bot.x in 2510..2515 && bot.y in 3465..3469
    protected fun atTouristCentreTop() = bot.z == 1 && bot.x in 2514..2522 && bot.y in 3423..3430
    protected fun inGnomeDungeon() = bot.z == 0 && bot.x in 2508..2559 && bot.y in 9536..9599
    protected fun inTomb() = bot.z == 0 && bot.x in 2528..2559 && bot.y in 9792..9855
    protected fun inWaterfall() = bot.z == 0 && bot.x in 2560..2610 && bot.y in 9856..9919
    protected fun inLowerRoom() = inWaterfall() && bot.x < 2592 && bot.y > Quest.puzzleDoor.y
    protected fun inRaisedRoom() = inWaterfall() && bot.x >= 2592 && bot.y > Quest.raisedDoor.y
}
