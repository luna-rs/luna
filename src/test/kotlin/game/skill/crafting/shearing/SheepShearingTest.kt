package game.skill.crafting.shearing

import engine.bot.coordinator.skill.ScriptFixtures
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.*

/**
 * Verifies that a sheep stays in reach until the shears are done.
 *
 * @author cbartram
 */
class SheepShearingTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun fixtures() = ScriptFixtures.initialize()
    }

    private val player = mock(Player::class.java, RETURNS_DEEP_STUBS)
    private val sheep = mock(Npc::class.java, RETURNS_DEEP_STUBS)

    @Test
    fun sheepIsHeldUntilTheShearsAreDone() {
        val world = player.world
        `when`(sheep.world).thenReturn(world)
        `when`(sheep.id).thenReturn(43)
        `when`(sheep.isAlive).thenReturn(true)
        `when`(sheep.position).thenReturn(Position(3200, 3261))
        `when`(player.isAlive).thenReturn(true)
        `when`(player.position).thenReturn(Position(3200, 3260))
        `when`(world.collisionManager.reached(player, sheep, InteractionPolicy.STANDARD_SIZE)).thenReturn(true)
        `when`(player.inventory.contains(SheepShearing.SHEARS)).thenReturn(true)
        `when`(player.inventory.hasSpaceFor(any())).thenReturn(true)
        `when`(player.actions.first(SheepShearing.ShearAction::class.java)).thenReturn(null)

        // A sheep gets away from one attempt in four.
        repeat(100) { SheepShearing.shear(player, sheep) }

        val shears = ArgumentCaptor.forClass(SheepShearing.ShearAction::class.java)
        verify(player, atLeastOnce()).submitAction(shears.capture())
        val held = ArgumentCaptor.forClass(Int::class.java)
        verify(sheep, times(shears.allValues.size)).lock(held.capture())
        assertTrue(shears.allValues.size < 100, "Some sheep get away and are not held.")
        assertEquals(setOf(shears.value.delay + 1), held.allValues.toSet())
    }
}
