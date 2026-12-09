package game.skill.magic.lowHighAlch

import game.skill.magic.Rune
import game.skill.magic.RuneRequirement
import game.skill.magic.SpellRequirement
import io.luna.game.model.def.ItemDefinition

/**
 * Represents the two different alchemy types.
 *
 * @author lare96
 */
enum class AlchemyType(
    val spellId: Int,
    val level: Int,
    val xp: Double,
    val valueMultiplier: Double,
    val requirements: List<SpellRequirement>
) {
    LOW(
        spellId = 1162,
        level = 21,
        xp = 31.0,
        valueMultiplier = 0.4,
        requirements = listOf(
            RuneRequirement(Rune.NATURE, 1),
            RuneRequirement(Rune.FIRE, 3)
        )
    ),

    HIGH(
        spellId = 1178,
        level = 55,
        xp = 65.0,
        valueMultiplier = 0.6,
        requirements = listOf(
            RuneRequirement(Rune.NATURE, 1),
            RuneRequirement(Rune.FIRE, 5)
        )
    );

    /**
     * Returns the coin payout for one item, or zero if the spell cannot convert it.
     */
    fun coinPayout(definition: ItemDefinition): Int {
        if (definition.id() == 995 || !definition.isTradeable || definition.value == 0) return 0
        return (definition.value * valueMultiplier).toInt().coerceAtLeast(1)
    }
}