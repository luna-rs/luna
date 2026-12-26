package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.predef.hitpoints
import game.bot.scripts.quests.QuestAttemptData
import game.content.waterfallQuest.WaterfallQuest as Quest
import game.content.waterfallQuest.BaxtorianBook
import game.obj.entrances.WaterfallApproach as Approach
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Follows Waterfall's saved story and uses native dialogue, crossings, searches and item interactions.
 *
 * @author lare96
 */
class WaterfallQuestBotScript(bot: Bot, private val data: WaterfallData = WaterfallData()) : WaterfallRoute(bot) {
    companion object {
        private const val ATTEMPT_MS = 24 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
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
    class WaterfallData : QuestAttemptData(ATTEMPT_MS)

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
                    if (!live() || (stage() == before && !advance(before) && stage() == before)) {
                        return@withTimeoutOrNull false
                    }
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
            (!surface() || !BankFetch.fetch(bot, allowed = ::live) {
                keep(props + Approach.ROPE)
                bankRest()
            }.fetched)) return false
        if (!inRaisedRoom() && (!enterWaterfall() || !openPuzzleDoor(::inRaisedRoom))) return false
        return use(Quest.ASHES, Quest.CHALICE, Quest.raisedChalice) { stage() == Quest.COMPLETE }
    }

    private suspend fun talk(npc: Npc, choices: List<String>, speech: Set<String>, done: () -> Boolean,
                             start: suspend () -> Boolean): Boolean =
        BotNpcDialogues.respond(bot, npc, choices, 90.seconds, ::live, done, speech, advanceSpeech = true, start = start)

    private fun npcAt(id: Int, at: Position): Npc? =
        bot.world.locator.findNpcs(at, 9) { it.id == id && it.state == EntityState.ACTIVE && it.isAlive }.firstOrNull()

    private fun stage() = Quest.stage(bot)
    private fun amount(id: Int) = bot.inventory.computeAmountForId(id)
}
