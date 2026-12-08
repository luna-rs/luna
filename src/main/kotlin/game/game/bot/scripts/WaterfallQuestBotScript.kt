package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.predef.hitpoints
import com.google.gson.JsonObject
import game.content.waterfallQuest.WaterfallQuest as Quest
import game.content.waterfallQuest.GlarialsTomb
import game.content.waterfallQuest.BaxtorianBook
import game.obj.entrances.WaterfallApproach as Approach
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Follows Waterfall's saved story and uses native dialogue, crossings, searches and item interactions.
 *
 * @author lare96
 */
class WaterfallQuestBotScript(bot: Bot, private val data: WaterfallData = WaterfallData()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 24 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private const val LADDER_UP = 1757
        private const val GNOME_LADDER = 5250
        private const val STAIRS_UP = 1737
        private const val STAIRS_DOWN = 1736
        private const val LEDGE_DOOR = 2010
        private val touristStairs = Position(2516, 3424)
        private val touristStairsDown = Position(2516, 3425, 1)
        private val gnomeLadder = Position(2533, 3155)
        private val gnomeLadderUp = Position(2533, 9555)
        private val puzzleHallDoor = Position(2568, 9893)
        private val props = setOf(Quest.BOOK, Quest.GOLRIE_KEY, Quest.PEBBLE, Quest.AMULET, Quest.ASHES,
            Quest.EMPTY_URN, Quest.DUNGEON_KEY)
        private var Bot.waterfallRetryAt by Attr.long().persist("waterfall_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && bot.state == EntityState.ACTIVE && ActionSafety.NON_COMBAT.allows(bot) &&
                !bot.overlays.hasWindow() && bot.controllers.primary.javaClass == PlayerController::class.java &&
                System.currentTimeMillis() >= bot.waterfallRetryAt &&
                (stage > 0 || (bot.hitpoints.staticLevel >= 25 && bot.z == 0 &&
                    bot.position.computeLongestDistance(Quest.almera) < 100))
        }
    }

    /**
     * Holds the active attempt's deadline across logout.
     *
     * @author lare96
     */
    class WaterfallData : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS

        override fun load(data: JsonObject) {
            deadline = data.get("deadline")?.asLong ?: deadline
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val ignoredLoot = props
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        var objective = "speak to Almera"
        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            while (live() && stage() < Quest.COMPLETE) {
                val before = stage()
                objective = when (before) {
                    0 -> "speak to Almera"
                    Quest.STARTED -> "find Hudon"
                    Quest.SPOKE_TO_HUDON -> "read the Book on Baxtorian"
                    Quest.READ_BOOK -> "find Golrie and enter Glarial's tomb"
                    Quest.ENTERED_TOMB -> "recover Glarial's amulet and ashes and enter the falls"
                    Quest.ENTERED_DUNGEON -> "find the key to Baxtorian's chamber"
                    Quest.ENTERED_PUZZLE -> "offer the runes and amulet"
                    Quest.RAISED_ROOM -> "return Glarial's ashes"
                    else -> return@withTimeoutOrNull false
                }
                bot.log("Waterfall Quest: $objective.")
                if (!advance(before) && stage() == before) {
                    delay(1_200)
                    if (!live() || (!advance(before) && stage() == before)) return@withTimeoutOrNull false
                }
            }
            stage() == Quest.COMPLETE
        } == true
        if (!finished && stage() < Quest.COMPLETE) {
            failure = "Could not $objective at ${bot.position}, stage ${stage()}."
            bot.waterfallRetryAt = System.currentTimeMillis() + RETRY_MS
            bot.log("Waterfall Quest: $failure")
        }
        return true
    }

    private suspend fun advance(stage: Int): Boolean = when (stage) {
        0 -> acceptQuest()
        Quest.STARTED -> hudon()
        Quest.SPOKE_TO_HUDON -> readBook()
        Quest.READ_BOOK -> (has(Quest.PEBBLE) || getPebble()) && enterTomb()
        Quest.ENTERED_TOMB -> recoverTombItems(amulet = true) && collectRunes() && enterWaterfall() &&
            stage() >= Quest.ENTERED_DUNGEON
        Quest.ENTERED_DUNGEON -> preparePuzzle() && openPuzzleDoor { stage() >= Quest.ENTERED_PUZZLE }
        Quest.ENTERED_PUZZLE -> preparePuzzle() && solvePuzzle()
        Quest.RAISED_ROOM -> returnAshes()
        else -> false
    }

    private suspend fun acceptQuest(): Boolean {
        if (!surface()) return false
        val npc = npcAt(Quest.ALMERA, Quest.almera) ?: return false
        if (!handler.interactions.approach(npc, timeout = 120.seconds, allowOutOfView = true, canContinue = ::live)) return false
        return talk(npc, listOf(Quest.ACCEPT), setOf("I could go and take a look for you if you like?"),
            { stage() >= Quest.STARTED }) { handler.interactions.interactLocally(1, npc, allowed = ::live) }
    }

    private suspend fun hudon(): Boolean {
        val npc = npcAt(Quest.HUDON, Quest.hudon) ?: return false
        return talk(npc, emptyList(), setOf("Hello. Are you all right? Your mum sent me to find you.",
            "Where is this treasure you talk of?", "Maybe I could help."), { stage() >= Quest.SPOKE_TO_HUDON }) {
            if (onIsland()) handler.interactions.interactLocally(1, npc, allowed = ::live)
            else surface() && click(Approach.RAFT, Approach.RAFT_OBJECT, local = false) { onIsland() }
        }
    }

    private suspend fun readBook(): Boolean {
        if (!has(Quest.BOOK)) {
            if (!atTouristCentreTop() && (!surface() || !click(STAIRS_UP, touristStairs, local = false) {
                    atTouristCentreTop()
                })) return false
            if (!click(Quest.BOOKCASE, Quest.bookcase) { has(Quest.BOOK) }) return false
        }
        if (!handler.inventory.clickItem(1, Quest.BOOK) || !await { stage() >= Quest.READ_BOOK }) return false
        handler.widgets.clickButton(837, BaxtorianBook.CLOSE)
        return await { !bot.overlays.hasWindow() }
    }

    private suspend fun getPebble(): Boolean {
        if (!inGnomeDungeon() && (!surface() || !click(GNOME_LADDER, gnomeLadder, local = false, done = ::inGnomeDungeon))) {
            return false
        }
        if (!has(Quest.GOLRIE_KEY)) {
            if (bot.y > Quest.golrieDoor.y && bot.x <= 2521 && !click(Quest.GOLRIE_DOOR, Quest.golrieDoor) {
                    bot.y == Quest.golrieDoor.y
                }) return false
            if (!click(Quest.GOLRIE_CRATE, Quest.golrieCrate) { has(Quest.GOLRIE_KEY) }) return false
        }
        if (bot.y <= Quest.golrieDoor.y || bot.x > 2521) {
            if (!walk(Quest.golrieDoor) || !use(Quest.GOLRIE_KEY, Quest.GOLRIE_DOOR, Quest.golrieDoor) {
                    bot.y == Quest.golrieDoor.y + 1
                }) return false
        }
        val npc = npcAt(Quest.GOLRIE, Quest.golrie) ?: return false
        return talk(npc, emptyList(), setOf("Hello, is your name Golrie?", "Could I take this old pebble?"),
            { has(Quest.PEBBLE) }) { handler.interactions.interactLocally(1, npc, allowed = ::live) }
    }

    private suspend fun enterTomb(): Boolean {
        if (inTomb()) {
            if (stage() >= Quest.ENTERED_TOMB) return true
            if (!leaveTomb()) return false
        }
        if (!surface() || !bankBannedGear()) return false
        if (has(Quest.PEBBLE)) return use(Quest.PEBBLE, Quest.TOMBSTONE, Quest.tombstone, local = false, done = ::inTomb)
        return click(Quest.TOMBSTONE, Quest.tombstone, local = false) { bot.overlays.hasWindow() } &&
            await(12_000) { bot.actionHandler.widgets.clickDialogueOption(GlarialsTomb.ENTER) } && await { inTomb() }
    }

    private suspend fun recoverTombItems(amulet: Boolean): Boolean {
        if (has(Quest.ASHES) && (!amulet || Quest.hasAmulet(bot))) return true
        if (!inTomb() && !enterTomb()) return false
        if (amulet && !Quest.hasAmulet(bot)) {
            if (objectAt(Quest.CLOSED_CHEST, Quest.chest) != null &&
                !click(Quest.CLOSED_CHEST, Quest.chest) { objectAt(Quest.OPEN_CHEST, Quest.chest) != null }) return false
            if (!click(Quest.OPEN_CHEST, Quest.chest) { has(Quest.AMULET) }) return false
        }
        return has(Quest.ASHES) || click(Quest.COFFIN, Quest.coffin) { has(Quest.ASHES) }
    }

    private suspend fun preparePuzzle(): Boolean {
        if (!recoverTombItems(amulet = true) || !collectRunes()) return false
        if (!has(Quest.AMULET) && !handler.equipment.unequip(Equipment.AMULET)) return false
        return enterWaterfall()
    }

    private suspend fun collectRunes(): Boolean {
        val needed = Quest.runes.mapIndexed { rune, id ->
            id to Quest.pillars.indices.count { !Quest.placed(bot, it, rune) }
        }.filter { (id, count) -> amount(id) < count }.toMap()
        return needed.isEmpty() || (surface() && handler.shop.obtainWantedItems(needed).containsAll(needed.keys))
    }

    private suspend fun enterWaterfall(): Boolean {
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

    private suspend fun openPuzzleDoor(done: () -> Boolean): Boolean {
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

    private suspend fun solvePuzzle(): Boolean {
        if (!inLowerRoom() && !openPuzzleDoor(::inLowerRoom)) return false
        for ((index, pillar) in Quest.pillars.withIndex()) {
            for ((rune, item) in Quest.runes.withIndex()) {
                if (!Quest.placed(bot, index, rune) && !use(item, Quest.PILLAR, pillar) {
                        Quest.placed(bot, index, rune)
                    }) return false
            }
        }
        return use(Quest.AMULET, Quest.GLARIAL, Quest.statue) { stage() >= Quest.RAISED_ROOM && inRaisedRoom() }
    }

    private suspend fun returnAshes(): Boolean {
        if (!recoverTombItems(amulet = false)) return false
        if (bot.inventory.computeRemainingSize() < 5 &&
            (!surface() || !withBank { handler.banking.depositInventory(props + Approach.ROPE) })) return false
        if (!inRaisedRoom() && (!enterWaterfall() || !openPuzzleDoor(::inRaisedRoom))) return false
        return use(Quest.ASHES, Quest.CHALICE, Quest.raisedChalice) { stage() == Quest.COMPLETE }
    }

    private suspend fun bankBannedGear(): Boolean {
        val worn = bot.equipment.withIndex().filter { it.value?.id?.let(GlarialsTomb::banned) == true }
        val carried = bot.inventory.filterNotNull().filter { GlarialsTomb.banned(it.id) }
        if (worn.isEmpty() && carried.isEmpty()) return true
        return withBank {
            for (item in carried.distinctBy { it.id }) if (!handler.banking.depositAll(item.id)) return@withBank false
            for ((slot, item) in worn) {
                if (!handler.equipment.unequip(slot) || !handler.banking.depositAll(item!!.id)) return@withBank false
            }
            true
        }
    }

    private suspend fun withBank(block: suspend () -> Boolean): Boolean {
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!live() || !handler.banking.open(bank)) return false
        return try {
            block()
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun surface(): Boolean {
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
        return bot.z == 0 && bot.y < 6400
    }

    private suspend fun leaveTomb() = click(LADDER_UP, Quest.tombExit) { !inTomb() }
    private suspend fun leaveLowerRoom() = click(Quest.PUZZLE_DOOR, Quest.puzzleDoor) { !inLowerRoom() }

    private suspend fun talk(npc: Npc, choices: List<String>, speech: Set<String>, done: () -> Boolean,
                             start: suspend () -> Boolean): Boolean =
        BotNpcDialogues.respond(bot, npc, choices, 90.seconds, ::live, done, speech, advanceSpeech = true, start = start)

    private suspend fun click(id: Int, position: Position, local: Boolean = true, done: () -> Boolean): Boolean {
        val obj = objectAt(id, position) ?: return false
        val reached = if (position == Approach.BARREL_OBJECT) bot.position == Approach.LEDGE
                      else approach(obj, local)
        return reached && live() && bot.output.sendObjectInteraction(1, obj) && await { done() && !bot.isLocked }
    }

    private suspend fun use(item: Int, id: Int, position: Position, local: Boolean = true,
                            done: () -> Boolean): Boolean {
        val obj = objectAt(id, position) ?: return false
        if (!approach(obj, local)) return false
        val slot = bot.inventory.computeIndexForId(item)
        return live() && slot >= 0 && bot.output.useItemOnObject(slot, item, obj) && await { done() && !bot.isLocked }
    }

    private suspend fun approach(obj: GameObject, local: Boolean): Boolean =
        if (local) handler.interactions.approachLocally(obj, InteractionPolicy.STANDARD_SIZE)
        else handler.interactions.approach(obj, timeout = 120.seconds, allowOutOfView = true, canContinue = ::live)

    private suspend fun walk(position: Position): Boolean = bot.position == position || withTimeoutOrNull(65_000) {
        bot.navigator.navigate(position, false).await() == NavigationResult.REACHED
    } == true

    private suspend fun await(timeout: Long = 12_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live()) {
            if (done()) return@withTimeoutOrNull true
            if (bot.combat.inCombat() && bot.hitpoints.level <= 20 && bot.hitpoints.staticLevel > bot.hitpoints.level) {
                handler.inventory.eatAnyFood()
            }
            delay(120)
        }
        false
    } == true

    private fun objectAt(id: Int, at: Position): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    private fun npcAt(id: Int, at: Position): Npc? =
        bot.world.locator.findNpcs(at, 9) { it.id == id && it.state == EntityState.ACTIVE && it.isAlive }.firstOrNull()

    private fun stage() = Quest.stage(bot)
    private fun has(id: Int) = bot.inventory.contains(id)
    private fun amount(id: Int) = bot.inventory.computeAmountForId(id)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
    private fun onIsland() = bot.z == 0 && bot.x in 2509..2515 && bot.y in 3476..3486
    private fun onRock() = bot.z == 0 && bot.x in 2510..2515 && bot.y in 3465..3469
    private fun atTouristCentreTop() = bot.z == 1 && bot.x in 2514..2522 && bot.y in 3423..3430
    private fun inGnomeDungeon() = bot.z == 0 && bot.x in 2508..2559 && bot.y in 9536..9599
    private fun inTomb() = bot.z == 0 && bot.x in 2528..2559 && bot.y in 9792..9855
    private fun inWaterfall() = bot.z == 0 && bot.x in 2560..2610 && bot.y in 9856..9919
    private fun inLowerRoom() = inWaterfall() && bot.x < 2592 && bot.y > Quest.puzzleDoor.y
    private fun inRaisedRoom() = inWaterfall() && bot.x >= 2592 && bot.y > Quest.raisedDoor.y
}
