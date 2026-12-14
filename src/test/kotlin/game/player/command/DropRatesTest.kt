package game.player.command

import api.bot.script.InventoryProductionFixtures
import api.drops.DropTable
import api.drops.DropTableItem
import api.drops.GenericDropTables
import api.drops.MergedDropTable
import api.drops.SimpleDropTable
import io.luna.game.model.Entity
import io.luna.game.model.mob.Mob
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/**
 * Checks the drop chances that `::drops` shows against the way drop tables roll.
 *
 * @author cbartram
 */
class DropRatesTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun initialize() {
            InventoryProductionFixtures.initialize()
        }

        private const val DELTA = 1e-9
    }

    private fun item(id: Int, chance: Double, amount: IntRange = 1..1) = DropTableItem(id, amount, chance)

    private fun chances(table: DropTable) = DropRates.of(table).associate { it.id to it.chance }

    @Test
    fun alwaysItemsDropWheneverTheirTableRolls() {
        val rates = chances(SimpleDropTable(listOf(item(526, 1.0), item(995, 0.5)), 0.25))
        assertEquals(0.25, rates.getValue(526), DELTA)
        assertEquals(0.125, rates.getValue(995), DELTA)
    }

    @Test
    fun itemsSharingARollKeepTheirChanceUntilItAddsUpToMoreThanOne() {
        val under = chances(SimpleDropTable(listOf(item(1, 0.5), item(2, 0.25)), 0.1))
        assertEquals(0.05, under.getValue(1), DELTA)
        assertEquals(0.025, under.getValue(2), DELTA)

        val over = chances(SimpleDropTable(listOf(item(1, 0.8), item(2, 0.8))))
        assertEquals(0.5, over.getValue(1), DELTA)
        assertEquals(0.5, over.getValue(2), DELTA)
    }

    @Test
    fun nothingEntriesTakeTheirShareButAreNotListed() {
        val rates = DropRates.of(SimpleDropTable(listOf(item(-1, 0.75), item(4151, 0.25))))
        assertEquals(1, rates.size)
        assertEquals(0.25, rates.single().chance, DELTA)
    }

    @Test
    fun mergedTablesMultiplyTheirChances() {
        val rare = SimpleDropTable(listOf(item(1, 0.5)), 0.1)
        val nested = MergedDropTable(listOf(rare))
        val rates = chances(MergedDropTable(listOf(SimpleDropTable(listOf(item(526, 1.0))), nested)))
        assertEquals(1.0, rates.getValue(526), DELTA)
        assertEquals(0.05, rates.getValue(1), DELTA)
    }

    @Test
    fun tablesThatPickAnItemListAreOneNamedRow() {
        // The fixtures load no noted items, so the rare drop table (noted runite bars) cannot be built here.
        val rates = DropRates.of(MergedDropTable(listOf(SimpleDropTable(listOf(item(526, 1.0))),
                                                        GenericDropTables.gemDropTable(2.0 / 128))))
        assertEquals(2, rates.size)
        val gem = rates.single { it.table == "Gem drop table" }
        assertEquals(-1, gem.id)
        assertEquals(2.0 / 128, gem.chance, DELTA)
        assertEquals("1/64", DropRates.format(gem.chance))
    }

    @Test
    fun unknownTablesThatPickAnItemListAreNamedSpecial() {
        val special = object : DropTable(0.5) {
            override fun computeTable(mob: Mob?, source: Entity?) =
                listOf(item(4151, 1.0))

            override fun computePossibleItems() = listOf(item(4151, 1.0), item(1333, 1.0))
        }
        val rate = DropRates.of(special).single()
        assertEquals("Special drop table", rate.table)
        assertEquals(0.5, rate.chance, DELTA)
    }

    @Test
    fun keepsAmountRanges() {
        val rate = DropRates.of(SimpleDropTable(listOf(item(995, 1.0, 5..15)))).single()
        assertEquals(5..15, rate.amount)
    }

    @Test
    fun formatsChancesAsOneInN() {
        assertEquals("Always", DropRates.format(1.0))
        assertEquals("1/2", DropRates.format(0.5))
        assertEquals("1/128", DropRates.format(1 / 128.0))
        assertEquals("Never", DropRates.format(0.0))
    }
}
