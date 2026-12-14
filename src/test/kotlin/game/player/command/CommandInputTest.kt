package game.player.command

import api.bot.script.InventoryProductionFixtures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/**
 * Checks how commands read amounts, item names, durations and player names.
 *
 * @author cbartram
 */
class CommandInputTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun initialize() {
            InventoryProductionFixtures.initialize()
        }
    }

    @Test
    fun readsAmountsWithAndWithoutSuffixes() {
        assertEquals(500, CommandInput.amount("500"))
        assertEquals(10_000, CommandInput.amount("10k"))
        assertEquals(7_000, CommandInput.amount(" 7K "))
        assertEquals(2_500_000, CommandInput.amount("2.5m"))
        assertEquals(1_000_000_000, CommandInput.amount("1b"))
        assertEquals(Int.MAX_VALUE, CommandInput.amount(Int.MAX_VALUE.toString()))
    }

    @Test
    fun rejectsAmountsThatAreNotWholeNumbersInRange() {
        for (text in listOf("", "k", "abc", "0", "-5", "1.5", "0.0001k", "3b", "2147483648", "1e3", "100e2147483647",
                            ".5k", "99999999999999999999")) {
            assertNull(CommandInput.amount(text), "text [$text]")
        }
    }

    @Test
    fun splitsATrailingAmountFromTheItem() {
        assertEquals("rune scimitar" to 5, CommandInput.itemAndAmount(listOf("rune", "scimitar", "5")))
        assertEquals("995" to 10_000, CommandInput.itemAndAmount(listOf("995", "10k")))
        assertEquals("1000" to null, CommandInput.itemAndAmount(listOf("1000")))
        assertEquals("rune 2h sword" to null, CommandInput.itemAndAmount(listOf("rune", "2h", "sword")))
    }

    @Test
    fun findsItemsByIdAndByName() {
        assertEquals(4151, CommandInput.item("4151"))
        assertEquals(1333, CommandInput.item("Rune_Scimitar"))
        assertEquals(1333, CommandInput.item(" rune scimitar "))
    }

    @Test
    fun prefersTheUsualItemWhenNamesRepeat() {
        // 617 is a single coin, 995 the stackable coins.
        assertEquals(995, CommandInput.item("coins"))
        assertEquals(556, CommandInput.item("air rune"))
        assertEquals(526, CommandInput.item("bones"))
    }

    @Test
    fun acceptsPartOfANameThatOnlyOneItemHas() {
        assertEquals(4151, CommandInput.item("abyssal wh"))
        assertEquals(1333, CommandInput.item("rune scim"))
    }

    @Test
    fun findsNothingForAmbiguousOrUnknownItems() {
        for (text in listOf("", "rune", "dragon d", "zzzz", "-1", "99999")) {
            assertNull(CommandInput.item(text), "text [$text]")
        }
    }

    @Test
    fun explainsItemsItCannotFind() {
        assertEquals("There is no item called 'zzzz'.", CommandInput.unknownItem("zzzz"))
        assertNull(CommandInput.item("bronze ax"))
        val bronze = CommandInput.unknownItem("bronze ax")
        assertTrue(bronze == "Did you mean Bronze axe head, Bronze axe?" ||
                       bronze == "Did you mean Bronze axe, Bronze axe head?", bronze)
        val dragon = CommandInput.unknownItem("dragon d")
        assertTrue(dragon.startsWith("4 items match, such as Dragon dagger"), dragon)
        for (text in listOf("dragon d", "rune", "coal", "a")) {
            val message = CommandInput.unknownItem(text)
            assertTrue(message.length <= 80, message)
        }
    }

    @Test
    fun describesDurations() {
        assertEquals("0 seconds", CommandInput.duration(0))
        assertEquals("0 seconds", CommandInput.duration(-5_000))
        assertEquals("1 minute, 1 second", CommandInput.duration(61_000))
        assertEquals("4 minutes, 59 seconds", CommandInput.duration(299_000))
        assertEquals("1 hour, 1 minute", CommandInput.duration(3_661_000))
        assertEquals("2 days, 3 hours", CommandInput.duration((51 * 60 * 60) * 1_000L))
    }

    @Test
    fun spellsUsernamesTheWayLoginsDo() {
        assertEquals("some_name", CommandInput.username("Some Name"))
        assertEquals("some_name", CommandInput.username("some_name"))
        assertEquals("bob", CommandInput.username(" Bob "))
    }
}
