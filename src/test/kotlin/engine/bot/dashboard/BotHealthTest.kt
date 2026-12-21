package engine.bot.dashboard

import api.bot.script.InventoryProductionFixtures
import io.luna.game.model.Position
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/**
 * Tests what counts as a bot that stands still, a script in a loop, a failed trip and trouble.
 *
 * @author cbartram
 */
class BotHealthTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initialize()
    }

    // The log writes the real time into its lines.
    private var now = Instant.now()

    private val health = BotHealth(now)

    private val log = BotDetailFixture("worker").bot.logManager

    private fun look(tile: Position = Position(3222, 3218, 0), progress: Long = 0, activity: String = "TRAINING_SKILLS",
                     username: String = "worker") =
        BotLook(username, activity, "MineBotScript", tile, progress, log)

    private fun pass(minutes: Long) {
        now += Duration.ofMinutes(minutes)
    }

    @Test fun botThatNeitherMovesNorGainsStandsStill() {
        health.look(listOf(look()), now)
        pass(4)
        health.look(listOf(look()), now)
        assertEquals(0, health.snapshot(now).standingInAll)
        pass(1)
        val standing = health.snapshot(now).standing.single()
        assertEquals("worker" to "LUMBRIDGE", standing.bot to standing.zone)
        assertEquals(now - Duration.ofMinutes(5), standing.since)

        for (busy in listOf(look(progress = 1), look(Position(3223, 3218, 0), 1))) {
            health.look(listOf(busy), now)
            assertEquals(0, health.snapshot(now).standingInAll)
            pass(6)
            assertEquals(1, health.snapshot(now).standingInAll)
        }
        health.look(emptyList(), now)
        assertEquals(0, health.snapshot(now).standingInAll, "A bot that logged out stands still.")
    }

    @Test fun waitingForOthersIsExpected() {
        health.look(listOf(look(activity = "MERCHANTING"), look(username = "miner")), now)
        pass(6)
        val snapshot = health.snapshot(now)
        assertEquals(1 to 1, snapshot.standingInAll to snapshot.waitingInAll)
        assertEquals(listOf("miner", "worker"), snapshot.standing.map { it.bot })
    }

    @Test fun startingOverIsALoopButCarryingOnIsNot() {
        repeat(BotHealth.MANY_STARTS) {
            log.log("Running script {game.bot.scripts.SmeltBotScript}.")
            log.log("Pausing script {game.bot.scripts.FightBotScript}.")
            log.log("Running script {game.bot.scripts.FightBotScript}.")
        }
        health.look(listOf(look()), now)
        assertEquals(listOf(LoopingScript("worker", "SmeltBotScript", BotHealth.MANY_STARTS)), health.snapshot(now).loops)
        pass(11)
        health.look(listOf(look()), now)
        assertTrue(health.snapshot(now).loops.isEmpty())
    }

    @Test fun troubleBelongsToTheScriptThatRanAndEachLineCountsOnce() {
        log.log("WebWalk: attempt 1 of 3 failed, planning again. No route.")
        log.log("Running script {game.bot.scripts.SmeltBotScript}.")
        log.log("Banking request aborted, could not reach it.")
        log.log("WebWalk: all 3 attempts to (3210,3424,0) failed. No route.")
        repeat(3) { health.look(listOf(look()), now) }

        val snapshot = health.snapshot(now)
        assertEquals(mapOf("MineBotScript" to 1, "SmeltBotScript" to 1), snapshot.scripts.associate { it.script to it.day })
        val trip = snapshot.trips.single()
        assertEquals("VARROCK" to DashboardPosition(3210, 3424, 0), trip.zone to trip.position)
        assertEquals(Triple(1, 1, "No route."), Triple(trip.day, trip.hour, trip.text))
        assertEquals(0, snapshot.missedLines)

        repeat(130) { log.log("Line $it") }
        health.look(listOf(look()), now)
        assertEquals(30, health.snapshot(now).missedLines)

        pass(70)
        health.look(emptyList(), now)
        assertEquals(1 to 0, health.snapshot(now).trips.single().let { it.day to it.hour })
        pass(25 * 60)
        health.look(emptyList(), now)
        assertTrue(health.snapshot(now).let { it.trips.isEmpty() && it.scripts.isEmpty() })
    }

    @Test fun scriptsHaveTheNameThatTheFleetShows() {
        assertEquals("MineBotScript", scriptName("game.bot.scripts.MineBotScript"))
        assertEquals("ObtainSupplies", scriptName("api.bot.PkRuneRestocking\$ObtainSupplies"))
        assertEquals("MinigameCoordinator", scriptName("engine.bot.MinigameCoordinator\$push\$1"))
    }

    /**
     * The page of a bot and the health page have to agree on what trouble is.
     */
    @Test fun pageKnowsTroubleByTheSamePattern() {
        val rules = javaClass.getResource("/dashboard/steps.js")!!.readText()
        assertTrue("/${BotHealth.TROUBLE.pattern}/i" in rules)
        for (start in BotHealth.NO_TROUBLE.pattern.removePrefix("^(").removeSuffix(")").split('|')) {
            assertTrue(start in rules, start)
        }
    }
}
