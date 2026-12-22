package game.skill.runecrafting.craftRune

import api.bot.script.InventoryProductionFixtures
import api.predef.*
import game.skill.runecrafting.craftRune.CombinationRunecrafting.BINDING_NECKLACE
import game.skill.runecrafting.craftRune.CombinationRunecrafting.PURE_ESSENCE
import game.skill.runecrafting.craftRune.CombinationRunecrafting.Recipe
import game.skill.runecrafting.craftRune.CombinationRunecrafting.bindingNecklaceCharges
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.never
import org.mockito.Mockito.verify

/**
 * Checks what binding combination runes uses up and gives.
 *
 * @author cbartram
 */
class CombinationRunecraftingTest {

    companion object {

        @JvmStatic
        @BeforeAll
        fun setUp() = InventoryProductionFixtures.initialize()

        private val STEAM = Recipe.STEAM_AT_FIRE
        private val WATER_RUNE = STEAM.brought.id
        private val STEAM_RUNE = STEAM.result.id
    }

    private fun crafter(vararg items: Item, level: Int = 19, necklace: Boolean = false): Bot {
        val bot = InventoryProductionFixtures.bot()
        `when`(bot.skill(SKILL_RUNECRAFTING).level).thenReturn(level)
        `when`(bot.equipment[Equipment.AMULET]).thenReturn(if (necklace) Item(BINDING_NECKLACE) else null)
        InventoryProductionFixtures.inventory(bot, *items)
        return bot
    }

    private fun Bot.count(id: Int) = inventory.computeAmountForId(id)

    @Test
    fun aRuneIsMadeAtBothOfItsAltars() {
        assertEquals(12, Recipe.entries.size)
        for ((result, recipes) in Recipe.entries.groupBy { it.result }) {
            assertEquals(2, recipes.size, "$result")
            val (first, second) = recipes
            assertEquals(first.altar to first.brought, second.brought to second.altar)
            assertEquals(first.level, second.level)
            assertEquals(result.represents.map { it.id }.toSet(), setOf(first.altar.id, first.brought.id))
        }
    }

    @Test
    fun failedRunesAreLostAndOnlyTheOthersGiveExperience() {
        val bot = crafter(Item(PURE_ESSENCE, 5), Item(WATER_RUNE, 8), Item(STEAM.talisman))
        var roll = 0
        CombinationRunecrafting.craft(bot, STEAM) { roll++ % 2 == 0 }
        assertEquals(3, bot.count(STEAM_RUNE))
        assertEquals(0, bot.count(PURE_ESSENCE))
        assertEquals(3, bot.count(WATER_RUNE))
        assertEquals(0, bot.count(STEAM.talisman))
        verify(bot.skill(SKILL_RUNECRAFTING)).addExperience(30.0)
    }

    @Test
    fun aBindingNecklaceBindsEveryRuneAndLosesOneChargePerUse() {
        val bot = crafter(Item(PURE_ESSENCE, 5), Item(WATER_RUNE, 5), Item(STEAM.talisman), necklace = true)
        CombinationRunecrafting.craft(bot, STEAM) { false }
        assertEquals(5, bot.count(STEAM_RUNE))
        assertEquals(15, bot.bindingNecklaceCharges)
        verify(bot.equipment, never())[Equipment.AMULET] = null
    }

    @Test
    fun theLastChargeDestroysTheNecklaceAndTheNextOneIsFull() {
        val bot = crafter(Item(PURE_ESSENCE), Item(WATER_RUNE), Item(STEAM.talisman), necklace = true)
        bot.bindingNecklaceCharges = 1
        CombinationRunecrafting.craft(bot, STEAM) { false }
        assertEquals(1, bot.count(STEAM_RUNE))
        verify(bot.equipment)[Equipment.AMULET] = null
        assertEquals(16, bot.bindingNecklaceCharges)
    }

    @Test
    fun nothingIsUsedUpWithoutTheLevelOrAnIngredient() {
        val essence = Item(PURE_ESSENCE, 2)
        val runes = Item(WATER_RUNE, 2)
        val talisman = Item(STEAM.talisman)
        for (bot in listOf(crafter(essence, runes, talisman, level = 18), crafter(essence, runes), crafter(essence, talisman),
                           crafter(runes, talisman))) {
            val before = bot.inventory.toList()
            CombinationRunecrafting.craft(bot, STEAM) { true }
            assertEquals(before, bot.inventory.toList())
        }
    }

    @Test
    fun theTalismanBelongsToTheBroughtRune() {
        assertTrue(Recipe.entries.all { it.talisman == it.brought.altar.talisman && it.talisman != it.altar.altar.talisman })
    }
}
