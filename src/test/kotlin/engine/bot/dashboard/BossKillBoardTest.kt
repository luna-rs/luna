package engine.bot.dashboard

import api.bot.script.InventoryProductionFixtures
import com.google.gson.JsonParser
import engine.bot.speech.BotReactions
import game.content.barrows.BarrowsBrother
import game.content.barrows.BarrowsBrotherNpc
import game.content.barrows.BarrowsEncounters
import io.luna.game.GameService
import io.luna.game.model.World
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.persistence.PlayerData
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.function.Supplier

/**
 * Tests how often each boss was killed by which bot, and which kills are counted.
 *
 * @author cbartram
 */
class BossKillBoardTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()
    }

    private val board = BossKillBoard()

    private fun bot(name: String, temporary: Boolean = false): Bot = mock(Bot::class.java).also {
        `when`(it.username).thenReturn(name)
        `when`(it.isTemporary).thenReturn(temporary)
    }

    /**
     * Gives a mocked monster a name, and makes it a boss or an ordinary one.
     */
    private fun <T : Npc> named(npc: T, name: String?, boss: Boolean): T {
        val definition = mock(NpcDefinition::class.java)
        `when`(definition.name).thenReturn(name)
        `when`(npc.def()).thenReturn(definition)
        `when`(npc.isBoss).thenReturn(boss)
        return npc
    }

    private fun monster(name: String?, boss: Boolean) = named(mock(Npc::class.java, RETURNS_DEEP_STUBS), name, boss)

    /**
     * What the board of the running world says about one bot.
     */
    private fun killsOnLiveBoard(bot: String) = BossKillBoard.live.standings()
        .flatMap { boss -> boss.best.filter { it.bot == bot }.map { boss.name to it.kills } }.toMap()

    @Test fun mostKilledBossAndBestKillerComeFirst() {
        board.record(bot("amy"), "Giant Mole", 2)
        board.record(bot("bob"), "Giant Mole", 5)
        board.record(bot("amy"), "Kalphite Queen", 9)
        assertEquals(listOf(
            BossStanding("Kalphite Queen", 9, 1, listOf(BossKiller("amy", 9))),
            BossStanding("Giant Mole", 7, 2, listOf(BossKiller("bob", 5), BossKiller("amy", 2)))), board.standings())
    }

    @Test fun laterKillsReplaceTheCount() {
        val bot = bot("amy")
        for (kills in 1L..3L) {
            board.record(bot, "Giant Mole", kills)
            assertEquals(kills, board.standings().single().kills)
        }
    }

    @Test fun onlyTheBestKillersAreListedButAllCount() {
        repeat(8) { board.record(bot("bot $it"), "Giant Mole", it + 1L) }
        val mole = board.standings().single()
        assertEquals(36L to 8, mole.kills to mole.bots)
        assertEquals(listOf("bot 7", "bot 6", "bot 5", "bot 4", "bot 3"), mole.best.map { it.bot })
    }

    @Test fun equalKillsAreInOrderOfTheirNames() {
        listOf("cat", "amy", "bob").forEach { board.record(bot(it), "Giant Mole", 1) }
        listOf("cat", "amy", "bob").forEach { board.record(bot(it), "Dad", 1) }
        assertEquals(listOf("Dad", "Giant Mole"), board.standings().map { it.name })
        assertEquals(listOf("amy", "bob", "cat"), board.standings().first().best.map { it.bot })
    }

    @Test fun eventBotsAreLeftOut() {
        board.record(bot("event", temporary = true), "Giant Mole", 1)
        assertTrue(board.standings().isEmpty())
    }

    @Test fun savesAreAddedOnTheGameThreadAndNeverLowerACount() {
        val ids = setOf("offline", "online", "new", "broken")
        val world = mock(World::class.java, RETURNS_DEEP_STUBS)
        `when`(world.bots.savedNames).thenReturn(ids)
        val gameThread = ConcurrentLinkedQueue<Runnable>()
        val game = mock(GameService::class.java)
        `when`(game.sync(any<Supplier<Any?>>())).thenAnswer { call ->
            val result = CompletableFuture<Any?>()
            gameThread += Runnable { result.complete(call.getArgument<Supplier<Any?>>(0).get()) }
            result
        }
        val saved = mapOf("offline" to 4, "online" to 2)
        // It killed two more since its save was written.
        board.record(bot("online"), "Giant Mole", 4)

        val done = BotIndex().readSaves(world, game, board) { name ->
            if (name == "broken") throw IllegalStateException("This save is broken.")
            saved[name]?.let { kills ->
                savedBot(name).also {
                    it.memory = JsonParser.parseString("""{"self": {"boss_kills": {"Giant Mole": $kills}}}""").asJsonObject
                }
            }
        }

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (gameThread.isEmpty() && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals(4, board.standings().single().kills)
        gameThread.single().run()
        done.get(20, TimeUnit.SECONDS)
        assertEquals(BossStanding("Giant Mole", 8, 2, listOf(BossKiller("offline", 4), BossKiller("online", 4))),
            board.standings().single())
    }

    @Test fun killOfABossReachesTheBoardAndTheNews() {
        val killer = BotDetailFixture("mole hunter").bot
        repeat(2) { BotReactions.reactToKill(killer, monster("Giant Mole", boss = true)) }
        BotReactions.reactToKill(killer, monster("Goblin", boss = false))
        BotReactions.reactToKill(killer, monster(null, boss = true))

        assertEquals(mapOf("Giant Mole" to 2L), killsOnLiveBoard("mole hunter"))
        val news = BotNews.live.latest().filter { it.bot == "mole hunter" }
        assertEquals(listOf(BotNewsKind.BOSS to 1L, BotNewsKind.BOSS to 2L), news.map { it.kind to it.kills })
        assertEquals(setOf("Giant Mole"), news.map { it.boss }.toSet())
        assertEquals(mapOf("Giant Mole" to 2L), BotMindSnapshot.of(killer).self.bossKills)
    }

    @Test fun barrowsBrotherCountsForItsOwnerOnly() {
        val owner = BotDetailFixture("grave robber").bot
        val other = BotDetailFixture("bystander").bot
        val brother = named(mock(BarrowsBrotherNpc::class.java, RETURNS_DEEP_STUBS), "Dharok the Wretched", boss = true)
        `when`(brother.owner).thenReturn(owner)
        `when`(brother.brother).thenReturn(BarrowsBrother.DHAROK)

        BarrowsEncounters.defeated(brother, other)
        assertEquals(emptyMap<String, Long>(), owner.memory.self.bossKills())

        BarrowsEncounters.defeated(brother, owner)
        assertEquals(mapOf("Dharok the Wretched" to 1L), owner.memory.self.bossKills())
        assertEquals(mapOf("Dharok the Wretched" to 1L), killsOnLiveBoard("grave robber"))
        assertEquals(emptyMap<String, Long>(), other.memory.self.bossKills())
    }
}
