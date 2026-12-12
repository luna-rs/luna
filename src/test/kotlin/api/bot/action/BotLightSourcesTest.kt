package api.bot.action

import api.bot.action.trading.BotTradeIntentions
import api.bot.script.InventoryProductionFixtures
import api.predef.SKILL_FIREMAKING
import game.skill.firemaking.Firemaking
import game.skill.firemaking.lightSource.LightAssembly
import game.skill.firemaking.lightSource.LightSource
import io.luna.game.model.def.WantedItemDefinition
import io.luna.game.model.def.WantedItemDefinition.WantedItemTag
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/**
 * Checks that bots only want a candle lantern when they need a sealed light and own none.
 *
 * @author cbartram
 */
class BotLightSourcesTest {

    companion object {
        private val LANTERN = LightSource.CANDLE_LANTERN
        private val CANDLE = LightAssembly.CANDLE_LANTERN.part

        @JvmStatic
        @BeforeAll
        fun initialize() {
            InventoryProductionFixtures.initialize()
        }
    }

    /**
     * A fixture bot with the given Firemaking level and no wanted items.
     */
    private fun bot(firemaking: Int): Bot {
        val bot = InventoryProductionFixtures.bot()
        `when`(bot.skill(SKILL_FIREMAKING).staticLevel).thenReturn(firemaking)
        `when`(bot.skill(SKILL_FIREMAKING).level).thenReturn(firemaking)
        `when`(bot.preferences.getWantedItem(anyInt())).thenReturn(null)
        return bot
    }

    @Test
    fun wantsLanternAndCandleWithoutALight() {
        val bot = bot(firemaking = 10)
        BotLightSources.want(bot)

        val wanted = ArgumentCaptor.forClass(WantedItemDefinition::class.java)
        verify(bot.preferences).addWantedItem(wanted.capture())
        assertEquals(LANTERN.unlit, wanted.value.id())
        assertEquals(1, wanted.value.target())
        assertTrue(WantedItemTag.TOOL in wanted.value.tags())
        assertEquals(1, BotTradeIntentions.literalSupplyTarget(bot, CANDLE))
    }

    @Test
    fun doesNotWantACandleItAlreadyOwns() {
        val bot = bot(firemaking = 10)
        InventoryProductionFixtures.bank(bot, Item(CANDLE))
        BotLightSources.want(bot)

        verify(bot.preferences).addWantedItem(any(WantedItemDefinition::class.java))
        assertEquals(0, BotTradeIntentions.literalSupplyTarget(bot, CANDLE))
    }

    @Test
    fun wantsNothingWithALitLantern() {
        val bot = bot(firemaking = 10)
        InventoryProductionFixtures.bank(bot, Item(LANTERN.lit))
        BotLightSources.want(bot)

        verify(bot.preferences, never()).addWantedItem(any(WantedItemDefinition::class.java))
        assertEquals(0, BotTradeIntentions.literalSupplyTarget(bot, CANDLE))
    }

    @Test
    fun wantsNothingWithAnUnlitLanternAndTinderbox() {
        val bot = bot(firemaking = 10)
        InventoryProductionFixtures.bank(bot, Item(LANTERN.unlit), Item(Firemaking.TINDERBOX))
        BotLightSources.want(bot)

        verify(bot.preferences, never()).addWantedItem(any(WantedItemDefinition::class.java))
    }

    @Test
    fun wantsNothingBelowTheLanternLevel() {
        val bot = bot(firemaking = LANTERN.level - 1)
        BotLightSources.want(bot)

        verify(bot.preferences, never()).addWantedItem(any(WantedItemDefinition::class.java))
        assertEquals(0, BotTradeIntentions.literalSupplyTarget(bot, CANDLE))
    }
}
