package io.luna.net.dashboard

import api.bot.script.InventoryProductionFixtures
import engine.bot.dashboard.*
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Bank
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.model.mob.bot.memory.BotDiaryMemory.Standing
import io.luna.game.model.mob.bot.memory.BotHoursMemory.Hours
import io.luna.game.model.mob.bot.memory.BotKnowHowMemory.Kind
import io.luna.game.model.mob.bot.memory.BotMemory
import io.luna.game.model.mob.bot.memory.BotOutlookMemory
import io.luna.game.model.mob.bot.memory.BotPeopleMemory
import io.luna.game.model.mob.bot.memory.BotPlacesMemory
import io.luna.game.model.mob.bot.memory.BotSelfMemory
import io.luna.game.model.mob.combat.damage.CombatDamageType
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Instant

/**
 * Tests that everything about one bot stays small enough for the live stream.
 *
 * @author cbartram
 */
class BotDetailSizeTest {
    companion object {

        /**
         * Netty's high water mark. A connection with more than that to send counts as busy, and the event that follows
         * is skipped.
         */
        private const val MOST_BYTES = 64 * 1024

        private const val MINUTE = 60_000L

        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()
    }

    private val fixture = BotDetailFixture()

    private val bot: Bot = fixture.bot

    /**
     * Gives the bot the personality that remembers most.
     */
    private fun makeClever() {
        val clever = mock(BotPersonality::class.java)
        `when`(clever.intelligence).thenReturn(1.0)
        `when`(clever.social).thenReturn(1.0)
        `when`(clever.kindness).thenReturn(0.5)
        `when`(clever.confidence).thenReturn(0.5)
        val memory = BotMemory({ fixture.online }, System::currentTimeMillis, { clever })
        `when`(bot.memory).thenReturn(memory)
    }

    /**
     * Fills the bank with the items that have the longest names among many.
     */
    private fun fillBank() {
        val items = ItemDefinition.ALL.filterNotNull().filter { it.isTradeable && !it.isNoted }.take(2 * Bank.CAPACITY)
            .sortedByDescending { it.name.length }.take(Bank.CAPACITY)
        InventoryProductionFixtures.bank(bot, *items.map { Item(it.id(), 1_000) }.toTypedArray())
        assertEquals(Bank.CAPACITY, bot.bank.size())
    }

    /**
     * Fills every part of the memory up to what this bot can keep.
     */
    private fun fillMemory() {
        val memory = bot.memory
        repeat(40) {
            memory.diary.begin("GENERAL_PRODUCTION", Standing(100_000, 500, 1_000_000))
            memory.diary.training(20)
            memory.diary.killed()
            memory.diary.died()
            fixture.online += 73 * MINUTE
            memory.diary.end(Standing(223_456, 507, 1_234_567))
        }
        repeat(20) { memory.outlook.felt(BotOutlookMemory.Event.KILLED_BY_MONSTER) }
        repeat(60) {
            memory.people.remember("longname_%03d".format(it), BotPeopleMemory.Event.SCAMMED_ME)
            memory.people.remember("longname_%03d".format(it), BotPeopleMemory.Event.PARTNERED)
        }
        repeat(60) { number ->
            val kind = Kind("Dagannoth mother %02d".format(number), 100 + number)
            repeat(5) { memory.knowHow.hit(kind, CombatDamageType.RANGED, 25) }
            memory.knowHow.killed(kind)
            memory.knowHow.killedBy(kind)
            memory.knowHow.traded(1_000 + number, 12_345, true)
            memory.knowHow.traded(1_000 + number, 12_345, false)
        }
        repeat(40) { number ->
            val zone = "SOUTH_FALADOR_FARM_WEST_CHICKENS_%02d".format(number)
            memory.places.worked(zone, BotPlacesMemory.GETS_FAMILIAR)
            memory.places.remember(zone, BotPlacesMemory.Event.DIED)
            listOf(BotPlacesMemory.Resource.ROCKS, BotPlacesMemory.Resource.GROUND_ITEMS).forEach {
                memory.places.crowded(zone, it)
            }
        }
        memory.self.killedPlayer("longname_001")
        memory.self.worth(123_456_789)
        memory.self.cheated("longname_002")
        // More than there are bosses.
        repeat(60) { memory.self.killedMonster("Chaos Elemental %02d".format(it), true) }
        repeat(20) {
            memory.self.dropped(1_333, 1_000_000L + it, "Chaos Elemental")
        }
        memory.self.died(true)
        memory.self.died(false)
        memory.hours.give(Hours(1_080, 1_500, 720, 1_560))
    }

    private fun size(): Int {
        val row = BotFleetRow("longname_000", 126, 2_079, "JACK_OF_ALL_TRADES", "GENERAL_PRODUCTION", "NpcDropGatheringScript",
            "SOUTH_FALADOR_FARM", "SOUTH_FALADOR_FARM_WEST_CHICKENS", DashboardPosition(3222, 3219, 1), false)
        return DashboardJson.encode(BotDetailSnapshot.of(bot, row, 1_000_000, Instant.now()).forStream()).size
    }

    @Test fun fullBankAndFullMemoryFitIntoOneWrite() {
        makeClever()
        // Of real logs, one in a hundred has more than 80 characters to a line.
        repeat(100) { bot.logManager.log("Searching for a new target in SOUTH_FALADOR_FARM because there is no current one") }
        val empty = size()
        fillMemory()
        val memory = size() - empty
        fillBank()
        val full = size()

        val mind = BotMindSnapshot.of(bot)
        assertEquals(listOf(BotMindSnapshot.MOST_SESSIONS, BotMindSnapshot.MOST_PEOPLE, BotMindSnapshot.MOST_MONSTERS,
            BotMindSnapshot.MOST_PLACES, BotSelfMemory.MOST_MOMENTS),
            listOf(mind.diary.size, mind.people.size, mind.monsters.size, mind.places.size, mind.self.moments.size))
        println("A bot event takes $empty bytes without a memory and a bank, $memory more for a full memory, $full in all.")
        assertTrue(full < MOST_BYTES, "$full bytes, of which the memory takes $memory")
    }
}
