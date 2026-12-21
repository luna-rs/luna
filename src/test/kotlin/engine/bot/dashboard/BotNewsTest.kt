package engine.bot.dashboard

import api.bot.script.InventoryProductionFixtures
import engine.ButtonScripts
import engine.bot.speech.BotReactions
import io.luna.game.event.impl.SkillChangeEvent
import io.luna.game.model.EntityState
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Tests what the live feed of the bot dashboard is told about.
 *
 * @author cbartram
 */
class BotNewsTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initialize()
    }

    private val start = Instant.parse("2026-12-19T12:00:00Z")
    private val news = BotNews(Clock.fixed(start, ZoneOffset.UTC))

    private fun bot(name: String): Bot = InventoryProductionFixtures.bot().also {
        val skills = SkillSet(it).also { set -> set.isFiringEvents = false }
        `when`(it.isBot).thenReturn(true)
        `when`(it.username).thenReturn(name)
        `when`(it.state).thenReturn(EntityState.ACTIVE)
        `when`(it.skills).thenReturn(skills)
    }

    private fun human(name: String): Player = mock(Player::class.java).also { `when`(it.username).thenReturn(name) }

    private fun monster(name: String?): Npc {
        val definition = mock(NpcDefinition::class.java)
        `when`(definition.name).thenReturn(name)
        return mock(Npc::class.java).also { `when`(it.def()).thenReturn(definition) }
    }

    @Test fun levelTellsTheSkillAndHowFarItCame() {
        val bot = bot("miner")
        bot.skills.getSkill(Skill.MINING).staticLevel = 15

        news.levelled(bot, Skill.MINING, 12)

        assertEquals(BotNewsEntry(start.toEpochMilli(), start, BotNewsKind.LEVEL, "miner", skill = "Mining", level = 15,
            gained = 3), news.latest().single())
    }

    @Test fun botThatIsStillBeingMadeGainsNoLevels() {
        val bot = bot("new")
        `when`(bot.state).thenReturn(EntityState.NEW)
        news.levelled(bot, Skill.MINING, 1)
        assertTrue(news.latest().isEmpty())
    }

    @Test fun deathTellsWhoDidIt() {
        val bot = bot("victim")
        news.died(bot, human("christian"))
        news.died(bot, bot("pker"))
        news.died(bot, monster("Giant spider"))
        news.died(bot, monster(null))

        assertEquals(listOf("christian" to true, "pker" to true, "Giant spider" to false, null to false),
            news.latest().map { it.killer to it.byPlayer })
        assertTrue(news.latest().all { it.kind == BotNewsKind.DEATH && it.bot == "victim" })
    }

    @Test fun onlyKilledPlayersAreNews() {
        val bot = bot("pker")
        news.killed(bot, monster("Goblin"))
        news.killed(bot, human("christian"))
        news.killed(bot, bot("victim"))

        assertEquals(listOf("christian", "victim"), news.latest().map { it.victim })
        assertTrue(news.latest().all { it.kind == BotNewsKind.KILL && it.bot == "pker" })
    }

    @Test fun killedBossTellsHowOften() {
        news.killedBoss(bot("hunter"), "Giant Mole", 3)
        assertEquals(BotNewsEntry(start.toEpochMilli(), start, BotNewsKind.BOSS, "hunter", boss = "Giant Mole", kills = 3),
            news.latest().single())
    }

    @Test fun dropTellsTheItem() {
        news.dropped(bot("lucky"), Item(995, 25_000))

        val drop = news.latest().single()
        assertEquals(BotNewsKind.DROP, drop.kind)
        assertEquals(listOf(995, "Coins", 25_000), listOf(drop.item, drop.name, drop.amount))
    }

    @Test fun nothingIsRecordedAboutPlayers() {
        val player = human("christian")
        val developer = bot("developer").also { `when`(it.isBot).thenReturn(false) }
        for (human in listOf(player, developer)) {
            news.levelled(human, Skill.MINING, 1)
            news.died(human, bot("pker"))
            news.killed(human, bot("victim"))
            news.dropped(human, Item(995, 1))
            news.killedBoss(human, "Giant Mole", 1)
        }
        assertTrue(news.latest().isEmpty())
    }

    @Test fun newestAreReturnedInOrderAndTheOldestAreForgotten() {
        val bot = bot("pker")
        val total = BotNews.CAPACITY + 30
        repeat(total) { news.killed(bot, human("victim $it")) }

        val latest = news.latest()
        assertEquals((total - BotNews.LATEST until total).map { "victim $it" }, latest.map { it.victim })
        assertEquals((1 until BotNews.LATEST).map { 1L }, latest.zipWithNext { a, b -> b.number - a.number })

        val kept = BotNews::class.java.getDeclaredField("entries").apply { isAccessible = true }.get(news)
        assertEquals(BotNews.CAPACITY, (kept as Map<*, *>).values.sumOf { (it as Collection<*>).size })
    }

    @Test fun busyKindDoesNotHideARareOne() {
        val bot = bot("hunter")
        repeat(BotNews.LATEST_OF_KIND + 5) { news.killedBoss(bot, "Giant Mole", it + 1L) }
        repeat(BotNews.LATEST * 3) { news.killed(bot, human("victim")) }

        val latest = news.latest()
        assertEquals((6L..15L).toList(), latest.filter { it.kind == BotNewsKind.BOSS }.map { it.kills })
        assertEquals(BotNews.LATEST, latest.count { it.kind == BotNewsKind.KILL })
        assertEquals(latest.map { it.number }.distinct().sorted(), latest.map { it.number })
    }

    @Test fun numbersGoOnAfterARestart() {
        val bot = bot("pker")
        repeat(BotNews.CAPACITY) { news.killed(bot, human("before")) }
        val restarted = BotNews(Clock.fixed(start.plusSeconds(1), ZoneOffset.UTC))
        restarted.killed(bot, human("after"))
        assertTrue(restarted.latest().single().number > news.latest().last().number)
    }

    @Test fun scriptRecordsNewLevelsAndNoOtherExperience() {
        val bot = bot("script tester")
        val script = ButtonScripts.loadScript("engine.bot.dashboard.RecordBotNews")
        bot.skills.getSkill(Skill.MINING).staticLevel = 15
        script.post(SkillChangeEvent(bot, 2400.0, 15, 15, Skill.MINING))
        assertTrue(BotNews.live.latest().none { it.bot == "script tester" })

        script.post(SkillChangeEvent(bot, 1000.0, 14, 14, Skill.MINING))

        val level = BotNews.live.latest().single { it.bot == "script tester" }
        assertEquals(listOf("Mining", 15, 1), listOf(level.skill, level.level, level.gained))
    }

    @Test fun reactionToAKillRecordsIt() {
        val killer = BotDetailFixture("kill tester").bot
        BotReactions.reactToKill(killer, human("christian"))
        assertEquals("christian", BotNews.live.latest().single { it.bot == "kill tester" }.victim)
    }

    @Test fun latestIsACopy() {
        val bot = bot("pker")
        news.killed(bot, human("first"))
        val before = news.latest()
        news.killed(bot, human("second"))
        assertEquals(1, before.size)
        assertThrows(UnsupportedOperationException::class.java) { (before as MutableList).clear() }
    }
}
