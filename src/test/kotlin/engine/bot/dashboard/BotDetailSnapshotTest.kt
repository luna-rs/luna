package engine.bot.dashboard

import api.bot.action.trading.BotTradeIntentions
import api.bot.script.InventoryProductionFixtures
import api.bot.script.InventoryProductionFixtures.active
import com.google.common.collect.ImmutableCollection
import com.google.common.collect.ImmutableMap
import engine.bot.dashboard.BotDetailFixture.WorkScript
import io.luna.game.GameService
import io.luna.game.model.item.Bank
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.BotLogManager.CommunicationType
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionalTrigger
import io.luna.game.model.mob.bot.memory.BotDiaryMemory.Standing
import io.luna.game.model.mob.bot.memory.BotGoalsMemory
import io.luna.game.model.mob.bot.memory.BotSupplyMemory.Stock
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.lang.reflect.Modifier
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.function.Supplier

/**
 * Tests building everything about one bot on request.
 *
 * @author cbartram
 */
class BotDetailSnapshotTest {
    companion object {
        private val NOW = Instant.parse("2026-12-18T12:00:00Z")

        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()
    }

    private val syncTasks = ArrayList<Runnable>()
    private lateinit var fixture: BotDetailFixture
    private lateinit var bot: Bot
    private lateinit var snapshots: BotDashboardSnapshots

    @BeforeEach fun setup() {
        fixture = BotDetailFixture()
        bot = fixture.bot
        val world = fixture.world
        `when`(world.currentTick).thenReturn(77L)
        `when`(world.getPlayer("tester")).thenReturn(Optional.of(bot))
        `when`(world.getPlayer("offline")).thenReturn(Optional.empty())
        val game = mock(GameService::class.java)
        doAnswer { call ->
            val result = CompletableFuture<Any?>()
            syncTasks += Runnable {
                try {
                    result.complete(call.getArgument<Supplier<*>>(0).get())
                } catch (e: Exception) {
                    result.completeExceptionally(e)
                }
            }
            result
        }.`when`(game).sync(any<Supplier<Any?>>())
        snapshots = BotDashboardSnapshots(world, game, { QUIET_SERVER }, true, Clock.fixed(NOW, ZoneOffset.UTC))
    }

    /**
     * Runs what other threads asked of the game thread.
     */
    private fun sync() = syncTasks.toList().also { syncTasks.clear() }.forEach { it.run() }

    private fun detail(username: String = "tester") = snapshots.detail(username).also { sync() }.join()

    /**
     * Gives the bot something in every part of the snapshot.
     */
    private fun fill() {
        bot.inventory[0] = Item(995, 900)
        bot.equipment[Equipment.WEAPON] = Item(1333)
        InventoryProductionFixtures.bank(bot, Item(995, 10), Item(379, 4))
        bot.bank.moveToTab(1, Bank.NEW_TAB)
        bot.bank.addFillers(1)
        bot.scriptStack.pushTail(active(WorkScript(bot)))
        bot.memory.diary.begin("TRAINING_SKILLS", Standing(0, 0, 0))
        bot.memory.goals.setAmbition(BotGoalsMemory.Kind.SKILL, Skill.MINING, 99)
        bot.memory.goals.setAim(Skill.MINING, 15, "iron", 1)
        bot.memory.supplies.remember(Skill.SMITHING, 30, 35, mapOf(453 to Stock(10, 40)), 60_000)
        bot.preferences.raiseWantedItemTarget(1333, 1)
        bot.preferences.addWantedItem(314, 250)
        BotTradeIntentions.recordStockTarget(bot, 1511, 40)
        BotTradeIntentions.recordToolUpgrade(bot, setOf(1351, 1359), 1351, retained = 1351)
        bot.logManager.log("first")
        bot.logManager.logCommunication(CommunicationType.CHAT, "selling logs", null)
    }

    @Test fun detailIsTheBotsFleetRowAndEveryPart() {
        fill()

        val detail = detail().orElseThrow()

        assertEquals(77L, detail.tick)
        assertEquals(NOW, detail.time)
        assertEquals(BotFleetRow("tester", 3, 30, "JACK_OF_ALL_TRADES", "TRAINING_SKILLS", "WorkScript", "LUMBRIDGE",
            null, DashboardPosition(3222, 3219, 1), false, minutes = 0, aim = FleetAim("Mining", 1, 15)), detail.bot)
        assertEquals(BotItemsSnapshot.of(bot), detail.items)
        assertEquals(BotStatsSnapshot.of(bot), detail.stats)
        assertEquals(BotDoingSnapshot.of(bot), detail.doing)
        assertEquals(BotWantsSnapshot.of(bot), detail.wants)
        assertEquals(BotGoalsSnapshot.of(bot), detail.goals)
        assertEquals(BotMindSnapshot.of(bot), detail.mind)
        assertEquals(BotRecentSnapshot.of(bot), detail.recent)
    }

    @Test fun nothingIsReadBeforeTheGameThreadGetsToIt() {
        val waiting = snapshots.detail("tester")

        assertFalse(waiting.isDone)
        verify(fixture.world, never()).getPlayer("tester")
        sync()
        assertEquals("tester", waiting.join().orElseThrow().bot.username)
    }

    @Test fun offlineBotIsEmpty() {
        assertEquals(Optional.empty<BotDetailSnapshot>(), detail("offline"))
    }

    @Test fun playerIsOnlyShownWhileItRunsAutomation() {
        val human = mock(Player::class.java)
        `when`(fixture.world.getPlayer("human")).thenReturn(Optional.of(human))
        assertTrue(detail("human").isEmpty)

        `when`(bot.isBot).thenReturn(false)
        assertTrue(detail().isEmpty)

        `when`(bot.isAutomationActive).thenReturn(true)
        assertTrue(detail().orElseThrow().bot.automation)
    }

    @Test fun unreadableBotFailsItsOwnRequestOnly() {
        `when`(bot.position).thenThrow(IllegalStateException("broken"))
        val failed = snapshots.detail("tester")
        val other = snapshots.detail("offline")
        sync()

        val failure = assertThrows(CompletionException::class.java) { failed.join() }
        assertEquals("broken", failure.cause?.message)
        assertTrue(other.join().isEmpty)
    }

    @Test fun snapshotDoesNotFollowTheBot() {
        fill()
        val detail = detail().orElseThrow()
        val before = detail.toString()

        fixture.online = 3_600_000
        bot.inventory.clear()
        bot.equipment.clear()
        bot.bank.clear()
        bot.skills.getSkill(Skill.MINING).experience = 5_000.0
        bot.scriptStack.stopAll()
        bot.scriptStack.pushTail(WorkScript(bot))
        bot.memory.diary.end(Standing(0, 0, 0))
        bot.memory.goals.dropAim()
        bot.memory.goals.clearAmbition()
        bot.memory.supplies.forget(Skill.SMITHING)
        bot.preferences.removeWantedItem(1333)
        bot.preferences.addWantedItem(314, 900)
        BotTradeIntentions.recordStockTarget(bot, 1511, 90)
        BotTradeIntentions.recordToolUpgrade(bot, setOf(1351, 1359), null)
        bot.emotions.add(EmotionalTrigger(EmotionType.HAPPY, 0.5))
        bot.logManager.log("second")
        bot.logManager.logCommunication(CommunicationType.CHAT, "bye", null)

        assertEquals(before, detail.toString())
        val after = detail().orElseThrow()
        for ((part, old, new) in listOf(
            Triple("items", detail.items, after.items), Triple("stats", detail.stats, after.stats),
            Triple("doing", detail.doing, after.doing), Triple("wants", detail.wants, after.wants),
            Triple("goals", detail.goals, after.goals), Triple("mind", detail.mind, after.mind),
            Triple("recent", detail.recent, after.recent))) {
            assertNotEquals(old, new, "The bot changed but its new $part did not.")
        }
    }

    /**
     * Walks everything the snapshot holds, so a live collection or a game object in any part of it fails here.
     */
    @Test fun snapshotHoldsOnlyPlainData() {
        fill()
        val seen = HashSet<Class<*>>()
        fun check(path: String, value: Any?) {
            when (value) {
                null, is String, is Number, is Boolean, is Instant, is Enum<*> -> return
                is ImmutableCollection<*> -> value.forEachIndexed { index, it -> check("$path[$index]", it) }
                is ImmutableMap<*, *> -> value.forEach { (key, it) -> check("$path.$key", it) }
                else -> {
                    val type = value.javaClass
                    assertEquals(BotDetailSnapshot::class.java.packageName, type.packageName, "$path is a ${type.name}")
                    seen += type
                    for (field in type.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }) {
                        assertTrue(Modifier.isFinal(field.modifiers), "$path.${field.name} can change")
                        field.isAccessible = true
                        check("$path.${field.name}", field.get(value))
                    }
                }
            }
        }

        check("detail", detail().orElseThrow())

        assertTrue(seen.containsAll(listOf(ItemSnapshot::class.java, BankEntrySnapshot::class.java,
            ScriptSnapshot::class.java, StockTargetSnapshot::class.java, ToolUpgradeSnapshot::class.java,
            LogLineSnapshot::class.java, ChatMessageSnapshot::class.java)), seen.toString())
    }
}
