package engine.bot.dashboard

import api.bot.action.trading.BotTradeIntentions
import api.bot.script.AbstractBotScript
import api.bot.script.DynamicBotScript
import api.bot.script.InventoryProductionFixtures
import api.bot.script.InventoryProductionFixtures.active
import engine.bot.BotItemAcquisitionLog
import engine.bot.dashboard.BotDetailFixture.WorkScript
import engine.bot.economy.BotProductionMetrics
import engine.item.developerItem.DeveloperInspection
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.BotLogManager.CommunicationType
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType
import io.luna.game.model.mob.bot.memory.BotDiaryMemory.Standing
import io.luna.game.model.mob.bot.memory.BotGoalsMemory
import io.luna.game.model.mob.bot.memory.BotHoursMemory.Hours
import io.luna.game.model.mob.bot.memory.BotKnowHowMemory.Kind
import io.luna.game.model.mob.bot.memory.BotOutlookMemory
import io.luna.game.model.mob.bot.memory.BotPeopleMemory
import io.luna.game.model.mob.bot.memory.BotPlacesMemory
import io.luna.game.model.mob.bot.memory.BotSupplyMemory.Stock
import io.luna.game.model.mob.combat.damage.CombatDamageType
import io.luna.util.logging.LoggingSettings.FileOutputType
import kotlinx.coroutines.Job
import org.apache.logging.log4j.Level
import org.apache.logging.log4j.core.config.Configurator
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Instant

/**
 * Tests the snapshots of what a bot does, wants, aims for, remembers and did lately.
 *
 * @author cbartram
 */
class BotBehaviorSnapshotTest {
    companion object {
        private const val MINUTE = 60_000L
        private const val HALF_HOUR = 30 * MINUTE
        private const val LOGS = 1511
        private const val COAL = 453
        private const val FEATHER = 314
        private const val LOBSTER = 379
        private const val BRONZE_AXE = 1351
        private const val RUNE_AXE = 1359
        private const val RUNE_SCIMITAR = 1333

        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()
    }

    private val fileLoggers = listOf(FileOutputType.ITEM_ACQUISITION, FileOutputType.BOT_COMMUNICATION).map { it.logger }
    private lateinit var fileLevels: List<Level>
    private lateinit var fixture: BotDetailFixture
    private lateinit var bot: Bot

    @BeforeEach fun setup() {
        fileLevels = fileLoggers.map { it.level }
        fileLoggers.forEach { Configurator.setLevel(it, Level.OFF) }
        fixture = BotDetailFixture()
        bot = fixture.bot
    }

    @AfterEach fun restoreLoggers() {
        fileLoggers.forEachIndexed { index, logger -> Configurator.setLevel(logger, fileLevels[index]) }
    }

    private fun setLevel(skill: Int, level: Int) {
        bot.skills.getSkill(skill).experience = SkillSet.experienceForLevel(level).toDouble()
    }

    @Test fun botWithAnEmptyScriptStackIsDoingNothing() {
        assertEquals(BotDoingSnapshot(null, emptyList(), emptyList()), BotDoingSnapshot.of(bot))
    }

    @Test fun openDiarySessionIsTheActivity() {
        fixture.online = 5_000
        bot.memory.diary.begin("TRAINING_SKILLS", Standing(0, 0, 0))
        fixture.online = 95_000
        assertEquals(ActivitySnapshot("TRAINING_SKILLS", null, 90_000), BotDoingSnapshot.of(bot).activity)

        bot.memory.diary.training(Skill.MINING)
        assertEquals(ActivitySnapshot("TRAINING_SKILLS", "Mining", 90_000), BotDoingSnapshot.of(bot).activity)

        bot.memory.diary.end(Standing(0, 0, 0))
        assertNull(BotDoingSnapshot.of(bot).activity)
    }

    @Test fun scriptsAreListedFromTheTopWithTheirStatus() {
        bot.scriptStack.pushTail(active(WorkScript(bot)))
        bot.scriptStack.pushTail(object : DynamicBotScript(bot) {
            override suspend fun run(): Boolean = true
        })
        bot.scriptStack.pushTail(active(WorkScript(bot)).also { it.stop() })
        // Pausing the script that was on top.
        bot.scriptStack.pushHead(active(WorkScript(bot)))

        assertEquals(listOf(
            "WorkScript" to ScriptStatus.RUNNING,
            "WorkScript" to ScriptStatus.PAUSED,
            "BotBehaviorSnapshotTest" to ScriptStatus.IDLE,
            "WorkScript" to ScriptStatus.TERMINATED), BotDoingSnapshot.of(bot).scripts.map { it.name to it.status })
    }

    @Test fun completedScriptIsFinished() {
        val script = WorkScript(bot)
        bot.scriptStack.pushTail(script)
        AbstractBotScript::class.java.getDeclaredField("progress").run {
            isAccessible = true
            set(script, Job().also { it.complete() })
        }

        assertEquals(ScriptStatus.FINISHED, BotDoingSnapshot.of(bot).scripts.single().status)
    }

    @Test fun scriptTellsWhenItLastStarted() {
        val script = WorkScript(bot)
        bot.scriptStack.pushTail(script)
        assertEquals(ScriptSnapshot("WorkScript", ScriptStatus.IDLE, null), BotDoingSnapshot.of(bot).scripts.single())

        val before = Instant.now()
        assertTrue(script.start())
        val running = BotDoingSnapshot.of(bot).scripts.single()
        assertEquals(ScriptStatus.RUNNING, running.status)
        assertTrue(running.started!! in before..Instant.now())

        script.pause()
        assertEquals(running.copy(status = ScriptStatus.PAUSED), BotDoingSnapshot.of(bot).scripts.single())
        while (Instant.now() == running.started) Thread.onSpinWait()

        assertTrue(script.start())
        assertTrue(BotDoingSnapshot.of(bot).scripts.single().started!! > running.started)
        script.stop()
    }

    @Test fun productionLinesAreThoseOfTheDeveloperItem() {
        BotProductionMetrics.recordDecision(bot, BotProductionMetrics.Source.PLANNER,
            BotProductionMetrics.Reason.NO_INPUT_PRICE, "smelt:steel", Skill.SMITHING, COAL)

        val lines = BotDoingSnapshot.of(bot).production

        assertEquals(DeveloperInspection.productionLines(bot, bot.scriptStack.scripts), lines)
        assertTrue(lines.any { "smelt:steel" in it }, lines.toString())
    }

    @Test fun botWithoutWantsHasNone() {
        assertEquals(BotWantsSnapshot(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
            BotWantsSnapshot.of(bot))
    }

    @Test fun wantsAreListedByKind() {
        val now = System.currentTimeMillis()
        bot.preferences.raiseWantedItemTarget(RUNE_SCIMITAR, 1)
        bot.preferences.raiseWantedItemTarget(LOBSTER, 100)
        bot.preferences.addWantedItem(FEATHER, 250)
        BotTradeIntentions.recordStockTarget(bot, LOGS, 40, now)
        BotTradeIntentions.recordToolUpgrade(bot, setOf(BRONZE_AXE, RUNE_AXE), BRONZE_AXE, retained = BRONZE_AXE,
            activeForMillis = HALF_HOUR, now = now)

        val wants = BotWantsSnapshot.of(bot)

        assertEquals(listOf(WantedItemSnapshot(LOBSTER, "Lobster", 100),
            WantedItemSnapshot(RUNE_SCIMITAR, "Rune scimitar", 1)), wants.explicit)
        assertEquals(listOf(WantedItemSnapshot(FEATHER, "Feather", 250)), wants.temporary)
        val stock = wants.activity.single()
        assertEquals(StockTargetSnapshot(LOGS, "Logs", stock.minimum, 40, Instant.ofEpochMilli(now + HALF_HOUR)), stock)
        assertTrue(stock.minimum in 1..40)
        assertEquals(listOf(ToolUpgradeSnapshot(BRONZE_AXE, "Bronze axe", listOf("Bronze axe"), "Bronze axe",
            Instant.ofEpochMilli(now + HALF_HOUR))), wants.toolUpgrades)
    }

    @Test fun itemWantedInSeveralWaysIsListedUnderEach() {
        bot.preferences.raiseWantedItemTarget(LOGS, 500)
        bot.preferences.addWantedItem(LOGS, 30)
        BotTradeIntentions.recordStockTarget(bot, LOGS, 40)

        val wants = BotWantsSnapshot.of(bot)

        assertEquals(listOf(500, 30, 40),
            listOf(wants.explicit.single().target, wants.temporary.single().target, wants.activity.single().target))
    }

    @Test fun suppliesTellTheirSkillAndExpiry() {
        val before = System.currentTimeMillis()
        bot.memory.supplies.remember(Skill.SMITHING, 30, 35, mapOf(COAL to Stock(10, 40)), HALF_HOUR)
        bot.memory.supplies.remember(Skill.FLETCHING, 20, 0, mapOf(LOGS to Stock(1, 5), FEATHER to Stock(50, 500)),
            HALF_HOUR)

        val supplies = BotWantsSnapshot.of(bot).supplies

        assertEquals(listOf(
            listOf("Fletching", FEATHER, "Feather", 50, 500),
            listOf("Fletching", LOGS, "Logs", 1, 5),
            listOf("Smithing", COAL, "Coal", 10, 40)),
            supplies.map { listOf(it.skill, it.id, it.name, it.minimum, it.target) })
        assertTrue(supplies.all { it.expires.toEpochMilli() - HALF_HOUR in before..System.currentTimeMillis() })
    }

    @Test fun botWithoutGoalsHasNone() {
        assertEquals(BotGoalsSnapshot(null, null), BotGoalsSnapshot.of(bot))
    }

    @Test fun ambitionTellsHowFarTheBotIs() {
        setLevel(Skill.MINING, 45)
        `when`(bot.combatLevel).thenReturn(58)
        fun ambition(kind: BotGoalsMemory.Kind, skill: Int, target: Int): AmbitionSnapshot? {
            bot.memory.goals.setAmbition(kind, skill, target)
            return BotGoalsSnapshot.of(bot).ambition
        }

        assertEquals(AmbitionSnapshot("SKILL", "Mining", 45, 99), ambition(BotGoalsMemory.Kind.SKILL, Skill.MINING, 99))
        assertEquals(AmbitionSnapshot("COMBAT", null, 58, 70), ambition(BotGoalsMemory.Kind.COMBAT, -1, 70))
        assertEquals(AmbitionSnapshot("TOTAL", null, 74, 500), ambition(BotGoalsMemory.Kind.TOTAL, -1, 500))
        assertEquals(AmbitionSnapshot("BUILD", null, null, null), ambition(BotGoalsMemory.Kind.BUILD, -1, 0))
    }

    @Test fun aimTellsItsProgress() {
        setLevel(Skill.MINING, 40)
        bot.memory.goals.setAim(Skill.MINING, 45, "rune pickaxe", 40)
        assertEquals(AimSnapshot("Mining", 40, 45, "rune pickaxe", 0.0), BotGoalsSnapshot.of(bot).aim)

        val start = SkillSet.experienceForLevel(40)
        val half = start + (SkillSet.experienceForLevel(45) - start) / 2.0
        bot.skills.getSkill(Skill.MINING).experience = half

        val aim = BotGoalsSnapshot.of(bot).aim!!
        assertEquals(0.5, aim.progress, 1e-9)
        assertEquals(SkillSet.levelForExperience(half.toInt()), aim.level)
    }

    @Test fun memoryLinesAreThoseOfTheDeveloperItem() {
        bot.memory.diary.begin("TRADING", Standing(0, 0, 0))
        bot.memory.goals.setAim(Skill.MINING, 45, null, 40)

        val mind = BotMindSnapshot.of(bot)

        assertEquals(bot.memory.describe(), mind.memory)
        val lines = mind.memory!!
        assertTrue(lines.any { it.startsWith("Now: ") } && lines.any { it.startsWith("Aim: 45 Mining") })
        assertEquals(EmotionType.entries.associate { it.name to bot.emotions.score(it) }, mind.emotions)
    }

    @Test fun botThatRemembersNothingHasEmptyParts() {
        val mind = BotMindSnapshot.of(bot)

        assertEquals(emptyList<DiarySessionSnapshot>(), mind.diary)
        assertEquals(OutlookSnapshot(EmotionType.entries.associate { it.name to 0.0 }, "FAIR", emptyList()), mind.outlook)
        assertEquals(emptyList<PersonSnapshot>() to 0, mind.people to mind.peopleKnown)
        assertEquals(emptyList<MonsterSnapshot>() to 0, mind.monsters to mind.monstersKnown)
        assertEquals(emptyList<PlaceSnapshot>() to 0, mind.places to mind.placesKnown)
        assertEquals(SelfSnapshot(emptyMap(), emptyMap(), 0, null, emptyList(), null), mind.self)
        assertNull(mind.hours)
    }

    @Test fun mostKilledBossComesFirst() {
        for ((boss, kills) in listOf("Dad" to 1, "Giant Mole" to 3, "Chaos Elemental" to 1)) {
            repeat(kills) { bot.memory.self.killedMonster(boss, true) }
        }
        assertEquals(listOf("Giant Mole" to 3L, "Chaos Elemental" to 1L, "Dad" to 1L),
            BotMindSnapshot.of(bot).self.bossKills.toList())
    }

    @Test fun onlyTheMostKilledBossesAreSent() {
        val total = BotMindSnapshot.MOST_BOSSES + 5
        for (boss in 1..total) repeat(boss) { bot.memory.self.killedMonster("Boss $boss", true) }
        val self = BotMindSnapshot.of(bot).self
        assertEquals((total downTo 6).map { "Boss $it" to it.toLong() }, self.bossKills.toList())
        assertEquals(total, self.bossesKnown)
    }

    @Test fun diaryTellsWhatEachSessionChanged() {
        bot.memory.diary.begin("TRAINING_SKILLS", Standing(1_000, 50, 10_000))
        bot.memory.diary.training(Skill.MINING)
        fixture.online += 42 * MINUTE
        bot.memory.diary.end(Standing(6_200, 52, 11_200))
        bot.memory.diary.begin("FOOD_BULK", Standing(6_200, 52, 11_200))
        fixture.online += 3 * MINUTE
        bot.memory.diary.end(Standing(6_200, 52, 9_000))

        val (first, second) = BotMindSnapshot.of(bot).diary

        val remembered = bot.memory.diary.sessions()
        assertEquals(DiarySessionSnapshot("TRAINING_SKILLS", "Mining", Instant.ofEpochMilli(remembered[0].endedReal), 42,
            5_200, 2, 1_200, 0, 0, first.went), first)
        assertEquals(DiarySessionSnapshot("FOOD_BULK", null, Instant.ofEpochMilli(remembered[1].endedReal), 3, 0, 0,
            -2_200, 0, 0, second.went), second)
        assertAgrees("TRAINING_SKILLS (Mining): 42 min, 0 min ago, 5200 xp, 2 levels, +1200 gp, went ${first.went}")
        assertAgrees("FOOD_BULK: 3 min, 0 min ago, -2200 gp, went ${second.went}")
    }

    @Test fun outlookTellsItsLeansAndEvents() {
        bot.memory.outlook.felt(BotOutlookMemory.Event.RARE_DROP)
        bot.memory.outlook.felt(BotOutlookMemory.Event.KILLED_BY_MONSTER)

        val outlook = BotMindSnapshot.of(bot).outlook

        assertEquals(listOf("RARE_DROP", "KILLED_BY_MONSTER"), outlook.events.map { it.event })
        assertEquals(bot.memory.outlook.lately().map { Instant.ofEpochMilli(it.atReal) }, outlook.events.map { it.time })
        assertEquals("FAIR", outlook.run)
        fun signed(lean: Double?) = if (lean!! > 0) "+$lean" else "$lean"
        assertAgrees("Outlook: happy ${signed(outlook.leans["HAPPY"])}, scared ${signed(outlook.leans["SCARED"])}, " +
            "greedy ${signed(outlook.leans["GREEDY"])}, a fair run")
    }

    @Test fun peopleAreTheStrongestFeelingsWithTheTimeOnlineSince() {
        bot.memory.people.remember("trader", BotPeopleMemory.Event.TRADED)
        bot.memory.people.remember("killer", BotPeopleMemory.Event.KILLED_ME)
        fixture.online += 3 * 60 * MINUTE

        val (killer, trader) = BotMindSnapshot.of(bot).people

        assertEquals(PersonSnapshot("killer", killer.feeling, killer.grudge, false, 0.0, "KILLED_ME", 180 * MINUTE), killer)
        assertEquals(PersonSnapshot("trader", trader.feeling, 0.0, false, trader.liking, "TRADED", 180 * MINUTE), trader)
        assertAgrees("killer: feeling ${killer.feeling}, grudge ${killer.grudge}, KILLED_ME 3 h ago")
        assertAgrees("trader: feeling ${trader.feeling}, liking ${trader.liking}, TRADED 3 h ago")
    }

    @Test fun personWithoutALastEventHasNoTime() {
        bot.memory.people.rememberPkDeathMessage("victim")

        assertEquals(listOf(PersonSnapshot("victim", 0.5, 0.0, false, 0.0, null, null)), BotMindSnapshot.of(bot).people)
    }

    @Test fun monstersThatKilledTheBotComeFirst() {
        val knowHow = bot.memory.knowHow
        val (rat, guard) = listOf(Kind("Giant rat", 6), Kind("Guard", 21))
        repeat(5) { knowHow.killed(rat) }
        repeat(3) { knowHow.hit(guard, CombatDamageType.MELEE, 4) }
        knowHow.killedBy(guard)

        val monsters = BotMindSnapshot.of(bot).monsters

        assertEquals(listOf(MonsterSnapshot("Guard", 21, 4, "MELEE", 0, 1, monsters[0].respect),
            MonsterSnapshot("Giant rat", 6, 0, null, 5, 0, 0.0)), monsters)
        assertTrue(bot.memory.describe().any {
            it.startsWith("Guard (level-21): biggest hit 4, uses melee, kills 0, deaths 1") &&
                it.endsWith("respect ${monsters[0].respect}")
        })
    }

    @Test fun placesTellWhatTheBotThinksOfThem() {
        bot.memory.places.worked("DRAYNOR_MAIN", BotPlacesMemory.GETS_FAMILIAR)
        bot.memory.places.crowded("VARROCK_SW_MINE", BotPlacesMemory.Resource.ROCKS)
        repeat(2) { bot.memory.places.remember("EDGEVILLE_MAIN", BotPlacesMemory.Event.DIED) }

        val places = BotMindSnapshot.of(bot).places.associateBy { it.name }

        assertEquals(PlaceSnapshot("DRAYNOR_MAIN", 0.5, 0.0, false, emptyMap()), places["DRAYNOR_MAIN"])
        assertEquals(mapOf("ROCKS" to 1.0), places["VARROCK_SW_MINE"]!!.crowding)
        assertEquals(PlaceSnapshot("EDGEVILLE_MAIN", 0.0, 0.667, true, emptyMap()), places["EDGEVILLE_MAIN"])
        assertAgrees("EDGEVILLE_MAIN: preference 0.333, avoided, danger 0.667")
    }

    @Test fun selfTellsCountsMomentsAndTheBestDrop() {
        val self = bot.memory.self
        self.killedPlayer("bob")
        self.killedMonster("King Black Dragon", true)
        self.dropped(RUNE_SCIMITAR, 25_000, "Guard")
        self.dropped(LOBSTER, 200, null)
        self.worth(130_000)

        val snapshot = BotMindSnapshot.of(bot).self

        assertEquals(mapOf("PLAYER_KILLS" to 1L, "MONSTER_KILLS" to 1L, "GOOD_DROPS" to 2L), snapshot.counts)
        assertEquals(130_000L, snapshot.richest)
        assertEquals(listOf(
            listOf("FIRST_PLAYER_KILL", "bob", null, null, null),
            listOf("FIRST_BOSS_KILL", "King Black Dragon", null, null, null),
            listOf("DROP", "Guard", RUNE_SCIMITAR, "Rune scimitar", 25_000L),
            listOf("DROP", null, LOBSTER, "Lobster", 200L),
            listOf("WORTH", null, null, null, 100_000L)),
            snapshot.moments.map { listOf(it.kind, it.name, it.id, it.item, it.size) })
        assertEquals(self.moments().map { Instant.ofEpochMilli(it.atReal) }, snapshot.moments.map { it.time })
        assertEquals(snapshot.moments[2], snapshot.bestDrop)
    }

    @Test fun dropOfAnItemThatNoLongerExistsKeepsItsNumber() {
        bot.memory.self.dropped(99_999, 500, null)

        assertEquals("Item 99999", BotMindSnapshot.of(bot).self.bestDrop!!.item)
    }

    @Test fun hoursAreTheUsualOnes() {
        bot.memory.hours.give(Hours(1_080, 1_500, 720, 1_560))

        assertEquals(HoursSnapshot(1_080, 1_500, 720, 1_560), BotMindSnapshot.of(bot).hours)
        assertAgrees("Hours: 18:00 to 01:00, weekends 12:00 to 02:00")
    }

    @Test fun listsStopAtWhatThePageShowsAndTellHowMuchThereIs() {
        repeat(24) { bot.memory.people.remember("person$it", BotPeopleMemory.Event.KILLED_ME) }
        repeat(30) { bot.memory.knowHow.killed(Kind("Monster$it", it)) }
        bot.memory.knowHow.killedBy(Kind("Monster3", 3))
        repeat(18) { bot.memory.places.worked("ZONE_$it", BotPlacesMemory.GETS_FAMILIAR) }

        val mind = BotMindSnapshot.of(bot)

        assertEquals(listOf(20, 24), listOf(mind.people.size, mind.peopleKnown))
        assertEquals(listOf(20, 30), listOf(mind.monsters.size, mind.monstersKnown))
        assertEquals("Monster3", mind.monsters.first().name)
        assertEquals(listOf(12, 18), listOf(mind.places.size, mind.placesKnown))
    }

    /**
     * Checks that the developer item says the same.
     */
    private fun assertAgrees(line: String) {
        val lines = BotMindSnapshot.of(bot).memory!!
        assertTrue(line in lines, "$line is not in $lines")
    }

    @Test fun recentHistoryStartsWithTheOldest() {
        val friend = mock(Player::class.java).also { `when`(it.username).thenReturn("bob") }
        bot.logManager.log("first")
        bot.logManager.log("second")
        bot.logManager.logCommunication(CommunicationType.CHAT, "selling logs", null)
        bot.logManager.logCommunication(CommunicationType.PM, "hey", friend)
        BotItemAcquisitionLog.attach(bot)
        bot.inventory.add(Item(RUNE_SCIMITAR))

        val recent = BotRecentSnapshot.of(bot)

        assertEquals(listOf("first", "second"), recent.log.map { it.text })
        assertEquals(bot.logManager.recentEntries().map { it.timestamp }, recent.log.map { it.time })
        assertEquals(listOf(1L, 2L), recent.log.map { it.id })
        assertEquals(listOf(listOf("CHAT", "selling logs", null), listOf("PM", "hey", "bob")),
            recent.chat.map { listOf(it.channel, it.text, it.recipient) })
        val gain = BotItemAcquisitionLog.recent(bot).single()
        assertEquals(listOf(AcquisitionSnapshot(gain.timestamp, RUNE_SCIMITAR, "Rune scimitar", 1, gain.source)),
            recent.acquisitions)
    }

    @Test fun botWithoutHistoryHasNone() {
        assertEquals(BotRecentSnapshot(emptyList(), emptyList(), emptyList()), BotRecentSnapshot.of(bot))
    }
}
