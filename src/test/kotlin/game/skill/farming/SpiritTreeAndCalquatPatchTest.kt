package game.skill.farming

import api.bot.script.InventoryProductionFixtures
import game.content.spiritTrees.SpiritTrees
import game.skill.farming.calquat.CalquatPatch
import game.skill.farming.calquat.CalquatPatchLocation
import game.skill.farming.calquat.CalquatSapling
import game.skill.farming.compostBin.CompostBinType
import game.skill.farming.patch.FarmingPatch
import game.skill.farming.spiritTree.SpiritTreePatch
import game.skill.farming.spiritTree.SpiritTreePatchLocation
import game.skill.farming.spiritTree.SpiritTreeSapling
import game.skill.farming.toolLeprechaun.CropNoting
import io.luna.game.model.Position
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/**
 * Checks the life of spirit and calquat trees, and that each state is drawn with the value the 377 patch objects define
 * for it (Lost City's `farming.loc`).
 *
 * @author cbartram
 */
class SpiritTreeAndCalquatPatchTest {

    companion object {

        @JvmStatic
        @BeforeAll
        fun setUp() = InventoryProductionFixtures.initialize()

        private const val MINUTE = 60_000L
    }

    private fun spirit(stage: Int) = SpiritTreePatch(SpiritTreePatchLocation.PORT_SARIM).at(SpiritTreeSapling.SPIRIT, stage)

    private fun calquat(stage: Int) = CalquatPatch(CalquatPatchLocation.TAI_BWO_WANNAI).at(CalquatSapling.CALQUAT, stage)

    private fun <T : FarmingPatch> T.at(crop: game.skill.farming.patch.Crop, stage: Int): T = apply {
        reset(false)
        plant(crop, MINUTE)
        this.stage = stage
    }

    @Test
    fun aSpiritTreeIsDrawnInEveryState() {
        assertEquals(0, SpiritTreePatch(SpiritTreePatchLocation.PORT_SARIM).encode())
        assertEquals((8..19).toList(), (1..12).map { spirit(it).encode() })
        assertEquals((21..31).toList(), (2..12).map { spirit(it).apply { diseased = true }.encode() })
        assertEquals((32..42).toList(), (2..12).map { spirit(it).apply { dead = true }.encode() })
        val grown = spirit(13)
        assertEquals(44, grown.encode())
        grown.checkHealth()
        assertEquals(20, grown.encode())
    }

    @Test
    fun aCalquatTreeIsDrawnInEveryState() {
        assertEquals((4..11).toList(), (1..8).map { calquat(it).encode() })
        assertEquals((19..25).toList(), (2..8).map { calquat(it).apply { diseased = true }.encode() })
        assertEquals((26..32).toList(), (2..8).map { calquat(it).apply { dead = true }.encode() })
        val grown = calquat(9)
        assertEquals(34, grown.encode())
        grown.checkHealth()
        assertEquals((18 downTo 12).toList(), (0..6).map { picked -> if (picked > 0) grown.pick(); grown.encode() })
    }

    @Test
    fun theFourPatchesDoNotOverlapInTheirVarp() {
        val shifts = SpiritTreePatchLocation.entries.map { it.shifts } + CalquatPatchLocation.entries.map { it.shifts }
        assertEquals(listOf(0, 8, 16, 24), shifts)
        val locations = Farming.LOCATIONS
        assertEquals(locations.size, locations.map { it.key }.toSet().size)
        assertEquals(locations.size, locations.map { it.objectId }.toSet().size)
    }

    @Test
    fun growingTakesTheTimeOfTheWiki() {
        assertEquals(3840, (SpiritTreeSapling.SPIRIT.stages - 1) * spirit(1).cycleMinutes)
        assertEquals(1280, (CalquatSapling.CALQUAT.stages - 1) * calquat(1).cycleMinutes)
    }

    @Test
    fun calquatFruitGrowsBackUntilTheTreeIsFull() {
        val tree = calquat(9)
        tree.checkHealth()
        repeat(6) { tree.pick() }
        assertFalse(tree.canPick())
        assertTrue(tree.canUproot())
        tree.advanceTimers(20 * MINUTE)
        assertTrue(tree.advanceTimers(60 * MINUTE))
        assertEquals(2, tree.fruit)
        assertFalse(tree.canUproot())
        tree.advanceTimers(6000 * MINUTE)
        assertEquals(6, tree.fruit)
    }

    @Test
    fun aSavedCalquatTreeKeepsItsFruit() {
        val tree = calquat(9).apply { checkHealth(); pick() }
        val loaded = CalquatPatch(CalquatPatchLocation.TAI_BWO_WANNAI).apply { load(tree.save()) }
        assertEquals(5, loaded.fruit)
        assertEquals(tree.encode(), loaded.encode())
    }

    @Test
    fun onlyACheckedSpiritTreeCanBeTravelledWithOrDugUp() {
        val tree = spirit(13)
        assertFalse(tree.canTravel() || tree.canUproot())
        tree.checkHealth()
        assertTrue(tree.canTravel() && tree.canUproot())
        assertFalse(tree.canChop())
    }

    @Test
    fun higherLevelsAllowMoreSpiritTrees() {
        assertEquals(listOf(0, 1, 1, 2, 2, 3, 3), listOf(82, 83, 87, 88, 92, 93, 99).map(SpiritTreePatch::maximumTrees))
    }

    @Test
    fun spiritSaplingsDoNotRotAndCalquatFruitCanBeNoted() {
        assertNull(CompostBinType.lookup(SpiritTreeSapling.SPIRIT.seedId))
        assertEquals(CompostBinType.SUPERCOMPOST, CompostBinType.lookup(CalquatSapling.CALQUAT.produce.id))
        assertTrue(CalquatSapling.CALQUAT.produce.id in CropNoting.produceIds)
    }

    @Test
    fun aLongListOfTreesTurnsPages() {
        fun options(amount: Int, from: Int = 0) =
            SpiritTrees.destinationOptions((1..amount).map { "Tree $it" to Position(3200, 3200) }, from).size
        assertEquals(listOf(3, 4, 5), listOf(3, 4, 5).map { options(it) })
        assertEquals(5, options(6))
        assertEquals(3, options(6, 4))
    }
}
