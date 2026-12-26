package engine.combat.status

import com.google.common.collect.ImmutableList
import engine.combat.status.hooks.PoisonStatusEffect
import engine.combat.status.hooks.DiseaseStatusEffect
import engine.combat.status.hooks.SkullStatusEffect
import engine.combat.status.hooks.TeleBlockStatusEffect
import game.combat.specialAttacks.DragonScimitar
import game.combat.spells.ChargeStatusEffect
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Player
import api.predef.ext.ticks

/**
 * Registered combat status effect types.
 *
 * Each type can optionally define a [loadFunction] used to recreate a placeholder effect during player login. The
 * effect's saved data is loaded afterward, allowing constructors to use dummy values such as `Duration.ZERO`.
 *
 * Status effects without a [loadFunction] are not restored from saved player data.
 *
 * @property loadFunction Creates a placeholder status effect for a player during save restoration.
 * @property absoluteExpiry Whether this fixed-duration effect expires according to the world tick.
 * @author lare96
 */
enum class StatusEffectType(val loadFunction: (Player) -> StatusEffect<out Mob>? = { null },
                            val absoluteExpiry: Boolean = false) {

    /**
     * Periodic stat loss from the undead ogres of Jiggig.
     */
    DISEASED({ DiseaseStatusEffect(it) }),

    /**
     * Poison damage over time.
     */
    POISONED({ PoisonStatusEffect(it) }),

    /**
     * Prevents movement for a fixed duration.
     */
    IMMOBILIZED(absoluteExpiry = true),

    /**
     * Temporarily disables actions.
     */
    STUNNED(absoluteExpiry = true),

    /**
     * Prevents teleporting for a fixed duration.
     */
    TELEBLOCK({ TeleBlockStatusEffect(it) }),

    /**
     * Protects against poison damage while active.
     */
    ANTIPOISON({ PotionStatusEffect(it, ANTIPOISON) }),

    /**
     * Thirty ticks of Strange fruit poison resistance. Its saved countdown and silent expiration
     * remain independent of longer potion effects, which eating fruit must not shorten.
     */
    FRUIT_ANTIPOISON({ BasicStatusEffect(it, FRUIT_ANTIPOISON, 30.ticks, persistent = true, refreshable = true) }),

    /**
     * Protects against dragonfire-related damage checks while active.
     */
    ANTIFIRE({ PotionStatusEffect(it, ANTIFIRE) }),

    /**
     * Prevents protection prayer activation after an accurate dragon scimitar special attack.
     */
    DRAGON_SCIMITAR({ DragonScimitar.DragonScimitarStatusEffect(it) }),

    /**
     * Shows the white skull above the player for a fixed duration.
     */
    SKULLED({ SkullStatusEffect(it) }),

    /**
     * Raises matching god spell maximum hits while Charge is active.
     */
    CHARGED({ ChargeStatusEffect(it) });

    companion object {

        /**
         * Shared immutable list of all status effect types.
         */
        val ALL = ImmutableList.copyOf(values())
    }
}
