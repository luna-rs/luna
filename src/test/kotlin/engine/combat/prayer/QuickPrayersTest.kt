package engine.combat.prayer

import api.bot.script.InventoryProductionFixtures
import api.predef.SKILL_PRAYER
import engine.ButtonScripts
import engine.ButtonScripts.click
import io.luna.game.event.EventMatcherListener
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.model.def.VarpDefinition
import io.luna.game.model.mob.attr.AttributeMap
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex
import io.luna.game.model.mob.varp.Varp
import io.luna.net.msg.GameMessageWriter
import io.luna.net.msg.out.VarpMessageWriter
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

/**
 * Checks quick prayers: choosing the set during setup, turning it on and off from the prayer orb, the varps the
 * prayer tab is shown, and that the set is saved with the player.
 *
 * @author cbartram
 */
class QuickPrayersTest {
    companion object {
        private const val TOGGLE = 20001
        private const val SETUP = 20002
        private const val FINISH = 20003
        private lateinit var buttons: Map<Int, EventMatcherListener<ButtonClickEvent>>

        @JvmStatic @BeforeAll fun loadScripts() {
            InventoryProductionFixtures.initializeCombat()
            for (prayer in CombatPrayer.VALUES) {
                if (VarpDefinition.ALL.get(prayer.varp).isEmpty) {
                    VarpDefinition.ALL.storeDefinition(VarpDefinition(prayer.varp, 0))
                }
            }
            buttons = ButtonScripts.load("engine.combat.prayer.UseQuickPrayers", TOGGLE, SETUP, FINISH) +
                    ButtonScripts.load("engine.combat.prayer.ActivatePrayer",
                                       *CombatPrayer.VALUES.map { it.button }.toIntArray())
        }

        private val VARP_FIELD = VarpMessageWriter::class.java.getDeclaredField("varp").apply { isAccessible = true }
    }

    private lateinit var bot: Bot
    private lateinit var prayers: CombatPrayerSet
    private val cached = HashMap<Int, Int>()
    private val messages = mutableListOf<String>()

    /** Every prayer varp value the client was sent, recorded or not, in order. */
    private val shown = mutableListOf<Varp>()

    @BeforeEach fun player() {
        bot = bot(prayerLevel = 99, points = 99)
    }

    private fun bot(prayerLevel: Int, points: Int, attributes: AttributeMap = AttributeMap()): Bot {
        cached.clear()
        messages.clear()
        shown.clear()
        val bot = InventoryProductionFixtures.bot()
        `when`(bot.attributes()).thenReturn(attributes)
        `when`(bot.skill(SKILL_PRAYER).staticLevel).thenReturn(prayerLevel)
        `when`(bot.skill(SKILL_PRAYER).level).thenReturn(points)
        `when`(bot.cachedVarps).thenReturn(cached)
        prayers = CombatPrayerSet(bot)
        `when`(bot.combat.prayers).thenReturn(prayers)
        doAnswer {
            val varp = it.getArgument<Varp>(0)
            shown += varp
            cached[varp.id] = varp.value
            null
        }.`when`(bot).sendVarp(any(Varp::class.java))
        doAnswer {
            val message = it.getArgument<GameMessageWriter>(0)
            if (message is VarpMessageWriter) shown += VARP_FIELD.get(message) as Varp
            null
        }.`when`(bot).queue(any(GameMessageWriter::class.java))
        doAnswer { messages += it.getArgument<Any>(0).toString(); null }.`when`(bot).sendMessage(any<Any>())
        return bot
    }

    private fun click(button: Int) = buttons.click(bot, button)

    private fun click(prayer: CombatPrayer) = click(prayer.button)

    /** The value of each prayer varp the client shows now, after everything sent so far. */
    private fun tab(): Set<CombatPrayer> {
        val latest = HashMap<Int, Int>()
        shown.forEach { latest[it.id] = it.value }
        return CombatPrayer.VALUES.filter { latest[it.varp] == 1 }.toSet()
    }

    /** The prayer varps a reconnecting client is sent. */
    private fun cachedTab() = CombatPrayer.VALUES.filter { cached[it.varp] == 1 }.toSet()

    private fun setUp(vararg chosen: CombatPrayer) {
        click(SETUP)
        chosen.forEach { click(it) }
        click(FINISH)
    }

    @Test fun setupChoosesPrayersWithoutActivatingThem() {
        click(SETUP)
        assertTrue(QuickPrayers.inSetup(bot))
        verify(bot.tabs).show(TabIndex.PRAYER)
        click(CombatPrayer.PROTECT_ITEM)
        click(CombatPrayer.STEEL_SKIN)
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM, CombatPrayer.STEEL_SKIN), tab())
        assertTrue(prayers.active.isEmpty())
        assertTrue(cachedTab().isEmpty(), "the shown set is never recorded as the prayer varps")

        click(FINISH)
        assertFalse(QuickPrayers.inSetup(bot))
        assertEquals(listOf(CombatPrayer.PROTECT_ITEM, CombatPrayer.STEEL_SKIN), QuickPrayers.selected(bot))
        assertTrue(tab().isEmpty(), "finishing setup shows the active prayers again")
    }

    @Test fun choosingAPrayerReplacesTheSavedPrayerOfItsGroupAndAChosenOneIsRemovedAgain() {
        click(SETUP)
        click(CombatPrayer.SUPERHUMAN_STRENGTH)
        click(CombatPrayer.ULTIMATE_STRENGTH)
        click(CombatPrayer.PROTECT_FROM_MELEE)
        click(CombatPrayer.SMITE)
        click(CombatPrayer.RAPID_HEAL)
        click(CombatPrayer.RAPID_HEAL)
        assertEquals(setOf(CombatPrayer.ULTIMATE_STRENGTH, CombatPrayer.SMITE), tab())
        assertEquals(listOf(CombatPrayer.ULTIMATE_STRENGTH, CombatPrayer.SMITE), QuickPrayers.selected(bot))
    }

    @Test fun setupRefusesPrayersAboveThePlayersLevelAndResendsTheSet() {
        bot = bot(prayerLevel = 30, points = 30)
        click(SETUP)
        click(CombatPrayer.PROTECT_ITEM)
        shown.clear()
        click(CombatPrayer.PROTECT_FROM_MELEE)
        assertEquals(listOf("Your Prayer level is not high enough to use this."), messages)
        assertEquals(listOf(CombatPrayer.PROTECT_ITEM), QuickPrayers.selected(bot))
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM), tab(), "the client's own flip of the refused prayer is undone")
    }

    @Test fun theOrbTurnsTheSetOnAndEveryPrayerOff() {
        setUp(CombatPrayer.PROTECT_ITEM, CombatPrayer.INCREDIBLE_REFLEXES)
        click(TOGGLE)
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM, CombatPrayer.INCREDIBLE_REFLEXES), prayers.active)
        assertEquals(prayers.active, tab())

        click(TOGGLE)
        assertTrue(prayers.active.isEmpty())
        assertTrue(tab().isEmpty())

        click(CombatPrayer.THICK_SKIN)
        assertEquals(setOf(CombatPrayer.THICK_SKIN), prayers.active, "a plain prayer click still activates")
        click(TOGGLE)
        assertTrue(prayers.active.isEmpty(), "any active prayer, quick or not, is turned off by the orb")
    }

    @Test fun anEmptySetSaysSoAndActivatesNothing() {
        click(TOGGLE)
        assertEquals(listOf("You haven't selected any quick prayers."), messages)
        assertTrue(prayers.active.isEmpty())
    }

    @Test fun withoutPrayerPointsTheSetIsRefusedOnce() {
        bot = bot(prayerLevel = 99, points = 0)
        setUp(CombatPrayer.PROTECT_ITEM, CombatPrayer.STEEL_SKIN, CombatPrayer.SMITE)
        messages.clear()
        click(TOGGLE)
        assertTrue(prayers.active.isEmpty())
        assertEquals(listOf("Use an altar to recharge your Prayer points."), messages)
    }

    @Test fun activePrayersChangedDuringSetupAreShownAndCachedAfterIt() {
        click(CombatPrayer.PROTECT_ITEM)
        click(SETUP)
        click(CombatPrayer.SMITE)
        assertEquals(setOf(CombatPrayer.SMITE), tab())

        // drained to zero, or killed, while choosing
        prayers.deactivateAll()
        assertEquals(setOf(CombatPrayer.SMITE), tab(), "setup keeps showing the chosen prayers")
        assertTrue(cachedTab().isEmpty(), "a reconnect would show the real prayers")

        prayers.activate(CombatPrayer.ROCK_SKIN)
        assertEquals(setOf(CombatPrayer.ROCK_SKIN), cachedTab())
        click(FINISH)
        assertEquals(setOf(CombatPrayer.ROCK_SKIN), tab())
    }

    @Test fun startingOrFinishingSetupTwiceKeepsTheSameState() {
        click(CombatPrayer.PROTECT_ITEM)
        click(FINISH)
        assertFalse(QuickPrayers.inSetup(bot), "a finish the client sends outside setup changes nothing")
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM), tab())

        click(SETUP)
        click(CombatPrayer.SMITE)
        click(SETUP)
        assertTrue(QuickPrayers.inSetup(bot), "a second start keeps setup")
        assertEquals(setOf(CombatPrayer.SMITE), tab())
        click(FINISH)
        click(FINISH)
        assertFalse(QuickPrayers.inSetup(bot))
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM), tab())
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM), prayers.active)
    }

    @Test fun aRefusedPrayerClickShowsThePrayersRealState() {
        bot = bot(prayerLevel = 30, points = 30)
        // the client flips a clicked prayer on before the server answers
        shown += Varp(CombatPrayer.PROTECT_FROM_MELEE.varp, 1)
        click(CombatPrayer.PROTECT_FROM_MELEE)
        assertTrue(prayers.active.isEmpty())
        assertTrue(tab().isEmpty(), "the refused prayer is shown off again")
    }

    @Test fun ruleChecksTreatTheOrbAsAPrayerButton() {
        assertTrue(CombatPrayer.turnsPrayersOn(TOGGLE))
        assertTrue(CombatPrayer.VALUES.all { CombatPrayer.turnsPrayersOn(it.button) })
        assertFalse(CombatPrayer.turnsPrayersOn(SETUP), "choosing prayers turns none on")
        assertFalse(CombatPrayer.turnsPrayersOn(FINISH))
        assertFalse(CombatPrayer.turnsPrayersOn(913))
    }

    @Test fun theOrbDuringSetupFinishesSetupFirst() {
        click(SETUP)
        click(CombatPrayer.PROTECT_ITEM)
        click(TOGGLE)
        assertFalse(QuickPrayers.inSetup(bot))
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM), prayers.active)
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM), tab())
    }

    @Test fun aReconnectLeavesSetup() {
        click(SETUP)
        QuickPrayers.clearSetup(bot)
        click(CombatPrayer.PROTECT_ITEM)
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM), prayers.active)
        assertTrue(QuickPrayers.selected(bot).isEmpty())
    }

    @Test fun theSetIsSavedWithThePlayerAndSetupIsNot() {
        click(SETUP)
        click(CombatPrayer.PROTECT_ITEM)
        click(CombatPrayer.PROTECT_FROM_MAGIC)
        val saved = bot.attributes().save()

        val loaded = AttributeMap().also { it.load(saved) }
        bot = bot(prayerLevel = 99, points = 99, attributes = loaded)
        assertEquals(listOf(CombatPrayer.PROTECT_ITEM, CombatPrayer.PROTECT_FROM_MAGIC), QuickPrayers.selected(bot))
        assertFalse(QuickPrayers.inSetup(bot))
        click(TOGGLE)
        assertEquals(setOf(CombatPrayer.PROTECT_ITEM, CombatPrayer.PROTECT_FROM_MAGIC), prayers.active)
    }
}
