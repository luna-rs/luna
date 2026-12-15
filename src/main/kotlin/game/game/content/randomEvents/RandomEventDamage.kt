package game.content.randomEvents

import io.luna.game.model.mob.Mob

/**
 * Keeps damaging random events above zero HP, including hits that cross the protection threshold.
 *
 * @author lare96
 */
object RandomEventDamage {
    /**
     * Caps a hit against current HP, with a floor of 25% of base HP rounded down and at least one HP.
     */
    @JvmStatic
    fun cap(victim: Mob, damage: Int): Int {
        val floor = (victim.totalHealth / 4).coerceAtLeast(1)
        return damage.coerceIn(0, (victim.health - floor).coerceAtLeast(0))
    }
}
