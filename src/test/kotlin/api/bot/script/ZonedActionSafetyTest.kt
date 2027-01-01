package api.bot.script

import api.bot.action.tools.BotTools
import api.bot.action.trading.BotMarketplace
import api.bot.script.BotScript.ActionSafety
import api.bot.zone.ProductionZones
import api.bot.zone.SubZone
import api.bot.webwalk.plan.BankAccess
import engine.bot.gear.BotGearLocator
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.*
import java.util.EnumSet
import kotlin.time.Duration.Companion.minutes

/**
 * Covers safety changes inside suspendable initialization, marketplace travel and recurring banking.
 *
 * @author lare96
 */
class ZonedActionSafetyTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initialize()
    }
    private lateinit var bot: Bot
    private var position = Position(2728, 3494)

    @BeforeEach fun setup() {
        bot = InventoryProductionFixtures.bot()
        `when`(bot.state).thenReturn(EntityState.ACTIVE)
        doReturn(EnumSet.of(SubZone.SEERS_VILLAGE_MARKETPLACE)).`when`(bot).subZones
        `when`(bot.position).thenAnswer { position }
        `when`(bot.abs()).thenAnswer { position }
    }

    /**
     * Exercises the shared final lifecycle methods with observable activity and banking hooks.
     *
     * @author lare96
     */
    private class Activity(
        bot: Bot,
        override val actionSafety: ActionSafety = ActionSafety.NON_COMBAT,
        zones: MutableList<SubZone> = mutableListOf(SubZone.SEERS_VILLAGE_MARKETPLACE)
    ) : ZonedBotScript(bot, 8.minutes, zones) {
        var setups = 0
        var bankVisits = 0
        var executions = 0
        var initialBank = false
        init { depositInventoryWhenBanking = false }
        fun chosenWorkZone(): SubZone? = selectWorkZone()
        override suspend fun onInit(resumed: Boolean): Boolean { setups++; return true }
        override suspend fun equipment(): BotGearLocator? = null
        override suspend fun onBankRequested(initial: Boolean) = !initial || initialBank
        override suspend fun onBankOpen(initial: Boolean) { bankVisits++ }
        override suspend fun executeInZone(): Boolean { executions++; return true }
        override fun snapshot(): BotScriptData? = null
    }

    private fun setZone(script: Activity) {
        ZonedBotScript::class.java.getDeclaredField("activeZone").apply {
            isAccessible = true
            set(script, SubZone.SEERS_VILLAGE_MARKETPLACE)
        }
    }

    @Test fun resumedInitializationWaitsBeforeCallingSetup() = runTest {
        val script = Activity(bot)
        `when`(bot.isLocked).thenReturn(true)
        val pending = async(start = CoroutineStart.UNDISPATCHED) { script.init(true) }
        assertEquals(0, script.setups)
        `when`(bot.isLocked).thenReturn(false)
        assertFalse(withTimeout(4_000) { pending.await() })
        assertEquals(1, script.setups)
    }

    @Test fun initialBankHookWaitsForInterruptionAfterTravelToSettle() = runTest {
        val script = Activity(bot).also { it.initialBank = true }
        val banking = bot.actionHandler.banking
        `when`(banking.travelToBankDepositAll()).thenAnswer {
            `when`(bot.isLocked).thenReturn(true)
            true
        }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { script.init(false) }
        assertFalse(pending.isCompleted)
        assertEquals(0, script.bankVisits)
        `when`(bot.isLocked).thenReturn(false)
        assertFalse(withTimeout(4_000) { pending.await() })
        assertEquals(1, script.bankVisits)
    }

    @ParameterizedTest @ValueSource(booleans = [true, false])
    fun marketplaceTravelRechecksSafetyBeforeExecutingProduction(travelSucceeded: Boolean) = runTest {
        val script = Activity(bot)
        assertFalse(script.init(true))
        setZone(script)
        val handler = bot.actionHandler
        var firstWalk = true
        `when`(handler.webWalkTo(any(Position::class.java) ?: Position(0, 0), eq(0), eq(1),
                               eq(BankAccess.ALL) ?: BankAccess.ALL, eq(true))).thenAnswer {
            if (firstWalk) {
                firstWalk = false
                if (travelSucceeded) position = it.getArgument(0)
                `when`(bot.isLocked).thenReturn(true)
                travelSucceeded
            } else {
                position = it.getArgument(0)
                true
            }
        }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { script.run() }
        assertFalse(pending.isCompleted)
        assertEquals(0, script.executions)
        `when`(bot.isLocked).thenReturn(false)
        assertFalse(withTimeout(5_000) { pending.await() })
        assertEquals(0, script.executions)
        assertFalse(script.run())
        assertEquals(1, script.executions)
        assertTrue(BotMarketplace.SEERS_VILLAGE.contains(position))
        assertEquals(1, script.zones.size)
    }

    @Test fun selectWorkZoneProjectsUndergroundPositionsToSurfaceCoordinates() {
        position = Position(3219, 9623)
        doReturn(EnumSet.noneOf(SubZone::class.java)).`when`(bot).subZones
        val personality = mock(io.luna.game.model.mob.bot.brain.BotPersonality::class.java)
        `when`(personality.isDextrous).thenReturn(true)
        `when`(bot.personality).thenReturn(personality)
        val script = Activity(bot, zones = ProductionZones.ANVILS.toMutableList())

        assertEquals(SubZone.HOME, script.chosenWorkZone())
        assertEquals(0, SubZone.LUMBRIDGE_CASTLE_RANGE.travelDistance(Position(3208, 3211), bot))
        assertEquals(279, SubZone.ROGUES_DEN.travelDistance(Position(3185, 3436), bot))
        assertEquals(15, SubZone.ROGUES_DEN.travelDistance(Position(3030, 4972, 1), bot))
        assertEquals(22, SubZone.FREMENNIK_SLAYER_DUNGEON.travelDistance(Position(2825, 9999), bot))
        assertEquals(41, SubZone.EARTH_OBELISK.travelDistance(Position(3091, 3494), bot))
        assertEquals(5, BotTools.distance(Position(3219, 9623), Position(3222, 3218)))
    }

}
