package engine.bot.dashboard

import api.bot.boss.BossReadiness
import api.bot.boss.BossTarget
import api.bot.script.InventoryProductionFixtures
import com.google.gson.JsonParser
import engine.bot.gear.BotGearPurpose
import io.luna.game.GameService
import io.luna.game.model.World
import io.luna.game.model.item.Bank
import io.luna.game.model.item.IndexedItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.MobList
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.function.Supplier
import kotlin.random.Random

/**
 * Tests what is known about all bots of the world, and the pages that are made from it.
 *
 * @author cbartram
 */
class BotIndexTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()

        private val NOW = Instant.parse("2026-12-18T12:00:00Z")
    }

    private val online = ArrayList<Player>()

    private val index = BotIndex()

    @Suppress("UNCHECKED_CAST")
    private val world: World = mock(World::class.java, RETURNS_DEEP_STUBS).also { world ->
        val players = mock(MobList::class.java) as MobList<Player>
        `when`(players.iterator()).thenAnswer { online.iterator() }
        `when`(world.players).thenReturn(players)
        `when`(world.economy.peekPrice(org.mockito.ArgumentMatchers.anyInt())).thenAnswer {
            if (it.getArgument<Int>(0) == BotIndex.COINS) 1L else 10L
        }
    }

    private val game: GameService = mock(GameService::class.java).also { game ->
        `when`(game.sync(any<Supplier<Any?>>())).thenAnswer {
            CompletableFuture.completedFuture(it.getArgument<Supplier<Any?>>(0).get())
        }
    }

    private fun tick(tick: Long) = `when`(world.currentTick).thenReturn(tick)

    @Test fun savedBotsAreReadAndOnlineOnesAreFresh() {
        val saves = mapOf(
            "away" to savedBot("away", mapOf(Skill.ATTACK to 40, Skill.STRENGTH to 50)).also {
                it.bank = listOf(IndexedItem(0, BotIndex.COINS, 500), IndexedItem(1, 379, 3))
                it.inventory = listOf(IndexedItem(4, BotIndex.COINS, 20))
                it.memory = JsonParser.parseString("""{"people": {"as_of": 10800000, "known": [
                    {"name": "bob", "grudge": 0.25, "last": "KILLED_ME", "last_at": 5},
                    {"name": "amy", "liking": 0.05, "last": "TRADED", "last_at": 5}]}}""").asJsonObject
            },
            "here" to savedBot("here"))
        `when`(world.bots.savedNames).thenReturn(setOf("away", "here", "broken", "gone"))
        val here = BotDetailFixture("here").bot
        here.skills.getSkill(Skill.MINING).experience = SkillSet.experienceForLevel(30).toDouble()
        online += here
        online += BotDetailFixture("event").bot.also { `when`(it.isTemporary).thenReturn(true) }
        tick(5)

        index.readSaves(world, game, BossKillBoard()) { name ->
            if (name == "broken") throw IllegalStateException("This save is broken.")
            saves[name]
        }.get(20, TimeUnit.SECONDS)
        val bots = index.all(world)

        assertEquals(listOf("away", "here"), bots.map { it.username })
        val (away, fresh) = bots
        assertEquals(listOf(false, true), bots.map { it.online })
        assertEquals(40 to 50, away.levels[Skill.ATTACK] to away.levels[Skill.STRENGTH])
        assertEquals(10, away.levels[Skill.HITPOINTS])
        assertEquals(550L to 520L, away.wealth to away.coins)
        assertEquals(Instant.parse("2026-12-18T11:00:00Z"), away.seen)
        assertEquals(listOf(BotTie("bob", 0.25, 0.0, "KILLED_ME"), BotTie("amy", 0.0, 0.05, "TRADED")), away.ties)
        assertEquals(30, fresh.levels[Skill.MINING], "The save won over the bot in the world.")
    }

    @Test fun answerIsSharedForAMomentAndLogoutKeepsTheBot() {
        val bot = BotDetailFixture("worker").bot
        online += bot
        tick(100)
        val first = index.all(world)
        tick(100L + BotIndex.LASTS_TICKS - 1)
        assertSame(first, index.all(world))

        bot.skills.getSkill(Skill.MINING).experience = SkillSet.experienceForLevel(12).toDouble()
        index.record(bot)
        online.clear()
        tick(100L + BotIndex.LASTS_TICKS)
        val left = index.all(world).single()
        assertFalse(left.online)
        assertEquals(12, left.levels[Skill.MINING])
    }

    @Test fun combatLevelOfASaveIsThatOfTheGame() {
        val levels = mapOf(Skill.ATTACK to 60, Skill.STRENGTH to 70, Skill.DEFENCE to 50, Skill.HITPOINTS to 65,
            Skill.PRAYER to 43)
        val skills = SkillSet(mock(Bot::class.java)).also { it.isFiringEvents = false }
        levels.forEach { (id, level) -> skills.getSkill(id).experience = SkillSet.experienceForLevel(level).toDouble() }
        assertEquals(skills.combatLevel, savedSkills(savedBot("amy", levels)).combatLevel)
    }

    @Test fun tradesOfBotsAreKeptAndPlayersAreNotNamed(@TempDir folder: Path) {
        val history = EconomyHistory(folder) { "Item $it" }
        TradeNews.follow(history, Runnable::run)
        fun bot(name: String) = BotDetailFixture(name).bot.also { `when`(it.world).thenReturn(world) }
        fun player(name: String) = mock(Player::class.java).also {
            `when`(it.username).thenReturn(name)
            `when`(it.world).thenReturn(world)
        }
        val coins = listOf(Item(BotIndex.COINS, 90), null)
        val lobsters = listOf(Item(379, 2), Item(379, 3))

        TradeNews.traded(bot("amy"), bot("bob"), coins, lobsters)
        TradeNews.traded(player("Christian"), bot("bob"), lobsters, coins)
        TradeNews.traded(player("Christian"), player("Somebody"), lobsters, coins)
        TradeNews.traded(bot("amy"), bot("bob"), emptyList(), emptyList())

        val (last, first) = history.snapshot(HistorySpan.DAY, Instant.now(), emptyList()).latest
        assertEquals("amy" to "bob", first.trader to first.partner)
        assertEquals(listOf(StackSnapshot(379, "Item 379", 5, 50)), first.gave)
        assertEquals(listOf(StackSnapshot(BotIndex.COINS, "Item 995", 90, 90)), first.got)
        assertEquals("bob" to null, last.trader to last.partner)
        assertEquals(listOf(379), last.gave.map { it.id })
    }

    @Test fun socialGraphNamesEveryoneOnce() {
        val graph = SocialSnapshot.of(listOf(
            indexed("amy", ties = listOf(BotTie("bob", 0.3, 0.0, "KILLED_ME"), BotTie("a player", 0.0, 0.1, null))),
            indexed("bob", ties = listOf(BotTie("amy", 0.0, 0.2, "TRADED"))),
            indexed("loner")), NOW)
        assertEquals(3, graph.bots)
        assertEquals(listOf("amy", "bob", "a player"), graph.people.map { it.name })
        assertEquals(listOf(false, false, null), graph.people.map { it.online })
        assertEquals(listOf(0 to 1, 0 to 2, 1 to 0), graph.ties.map { it.from to it.to })
    }

    /**
     * The floors are a second telling of the rules, so this compares them with the real ones over many bots.
     */
    @Test fun readyBotsAreThoseThatTheBotsThemselvesFindReady() {
        val random = Random(4)
        val styles = listOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC)
        var ready = 0
        repeat(400) { round ->
            val base = random.nextInt(30, 99)
            fun level() = (base + random.nextInt(-12, 13)).coerceIn(1, 99)
            val skills = SkillSet(null).also { it.isFiringEvents = false }
            for (id in Skill.ATTACK..Skill.MAGIC) {
                skills.getSkill(id).experience = SkillSet.experienceForLevel(level()).toDouble()
            }
            val bot = mock(Bot::class.java, RETURNS_DEEP_STUBS)
            `when`(bot.preferences.isSkiller).thenReturn(false)
            `when`(bot.combatLevel).thenReturn(skills.combatLevel)
            `when`(bot.skills).thenReturn(skills)
            for (id in Skill.ATTACK..Skill.MAGIC) {
                val skill = skills.getSkill(id)
                `when`(bot.skill(id)).thenReturn(skill)
            }
            val copy = indexed("bot $round", skills.map { it.staticLevel }, skills.combatLevel)
            for (target in BossTarget.entries) for (group in listOf(false, true)) {
                val real = styles.any { BossReadiness.levelsReady(bot, target, group, it) }
                assertEquals(real, levelFloors(target, group)?.all { it.of(copy) >= it.level } ?: false,
                    "$target group=$group ${copy.combatLevel} ${copy.levels}")
                if (real) ready++
            }
        }
        assertTrue(ready > 200, "Too few of the bots were ready to compare anything.")
    }

    @Test fun readinessTellsWhichLevelIsMissing() {
        val able = List(21) { 99 }
        val weak = able.toMutableList().also { it[Skill.HITPOINTS] = 50 }
        val snapshot = BossReadinessSnapshot.of(listOf(indexed("able", able, 126), indexed("weak", weak, 114),
            indexed("new"), indexed("skiller", able, 126, personality = "SKILLER")), NOW)
        assertEquals(4 to 1, snapshot.bots to snapshot.skillers)
        val mole = snapshot.trips.first { it.boss == "Giant Mole" && !it.group }
        assertEquals(1, mole.ready)
        val hitpoints = mole.floors.first { it.stat == "Hitpoints" }
        assertEquals(BossFloorSnapshot("Hitpoints", 60, 1, 1), hitpoints)
        assertEquals(CloseBotSnapshot("weak", 10), mole.closest.first())
        assertEquals(listOf("weak", "new"), mole.closest.map { it.bot })
        assertEquals(8, snapshot.trips.size)
    }

    @Test fun saveOfAnOfflineBotFillsItsPage() {
        val data = savedBot("away", mapOf(Skill.MINING to 41)).also {
            it.inventory = listOf(IndexedItem(4, 379, 2))
            it.bank = listOf(IndexedItem(0, BotIndex.COINS, 100), IndexedItem(2, 379, 1))
            it.bankTabs = intArrayOf(2, 0)
            it.bankPlaceholders = arrayOf(intArrayOf(1, 379), intArrayOf(3, Bank.FILLER))
            it.memory = JsonParser.parseString("""{"people": {"as_of": 10800000, "known": [
                {"name": "bob", "grudge": 0.25, "last": "KILLED_ME", "last_at": 5}]}}""").asJsonObject
        }
        val bot = BotDetailSnapshot.of("away", data, world.economy)
        assertEquals(Instant.parse("2026-12-18T11:00:00Z"), bot.savedAt)
        assertEquals("LUMBRIDGE", bot.bot.zone)
        assertEquals(41, bot.stats.skills[Skill.MINING].level)
        assertEquals(130L, bot.items.wealth)
        assertEquals(listOf(4), bot.items.inventory.items.map { it.slot })
        assertEquals(listOf(BankEntryKind.ITEM, BankEntryKind.PLACEHOLDER, BankEntryKind.ITEM, BankEntryKind.FILLER),
            bot.items.bank.entries.map { it.kind })
        assertEquals(listOf(1, 1, 0, 0), bot.items.bank.entries.map { it.tab })
        assertEquals("bob", bot.mind.people.single().name)
        assertTrue(bot.mind.emotions.isEmpty())
    }
}
