package api.bot.action

import io.luna.game.model.def.CombatSpellDefinition
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.CombatSpell
import kotlin.math.pow

/**
 * Prices native damage spells for distinct training, splashing, profit and PK purposes.
 *
 * @author lare96
 */
internal object MagicSpellPolicy {
    fun castCost(bot: Bot, spell: CombatSpellDefinition, weapon: Int?): Double =
        CombatLoadout.runeCosts(spell, weapon).entries.sumOf { (id, count) ->
            bot.world.economy.getPrice(id).coerceAtLeast(1).toDouble() * count
        }.coerceAtLeast(1.0)

    fun trainingScore(bot: Bot, spell: CombatSpellDefinition, weapon: Int?, splash: Boolean = false): Double {
        val experience = spell.exp + if (splash) 0.0 else spell.maxHit.toDouble()
        if (bot.personality.isDextrous) return experience
        val costWeight = 0.10 + 0.45 * (1.0 - bot.personality.dexterity.coerceIn(0.0, 1.0))
        return experience / castCost(bot, spell, weapon).pow(costWeight)
    }

    /**
     * Ordinary profit camps prefer cheap spells that can deal meaningful damage for their readiness.
     * Exceptionally strong camps can justify a higher-tier spell.
     */
    fun profitMinimumHit(readiness: Int): Int = when {
        readiness >= 110 -> 18
        readiness >= 85 -> 15
        readiness >= 65 -> 10
        readiness >= 35 -> 8
        readiness >= 15 -> 6
        else -> 2
    }

    fun profitMaximumHit(readiness: Int): Int =
        if (readiness >= 85) Int.MAX_VALUE else CombatSpell.FIRE_BOLT.def.maxHit

    fun profitScore(bot: Bot, spell: CombatSpellDefinition, weapon: Int?): Double =
        1.0 / castCost(bot, spell, weapon)

    /**
     * Planned PK kits reserve at least bolt-tier damage; low-level mages train before preparing a trip.
     */
    fun pkMinimumHit(level: Int): Int = when {
        level >= CombatSpell.FIRE_BOLT.def.level -> CombatSpell.FIRE_BOLT.def.maxHit
        else -> CombatSpell.WIND_BOLT.def.maxHit
    }
}
