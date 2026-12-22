package engine.spawn

import api.predef.*
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.movement.wandering.WanderingFrequency

/**
 * An [Npc] implementation that always respawns at some point after death.
 *
 * @param respawnAfter How many ticks after its death this spawn returns. `null` uses the time of its type from
 * `npc_combat.jsonc`, or [DEFAULT_RESPAWN_TICKS] for a type without one.
 * @author lare96
 */
class PersistentNpc(id: Int, position: Position,
                    private val respawnAfter: Int? = null,
                    val wanderingRadius: Int? = null,
                    private val wanderingFrequency: WanderingFrequency? = null) : Npc(ctx, id, position) {

    companion object {

        /**
         * How many ticks an NPC stays dead when neither its spawn nor its type sets a time, 30 seconds.
         */
        const val DEFAULT_RESPAWN_TICKS = 50

        /**
         * Returns how many ticks an NPC stays dead: the time of its spawn, else of its type, else the default.
         *
         * @param spawnTicks The time its spawn sets, or `null`.
         * @param typeTicks The time of its type, not positive without one.
         */
        internal fun respawnTicks(spawnTicks: Int?, typeTicks: Int): Int =
            spawnTicks ?: typeTicks.takeIf { it > 0 } ?: DEFAULT_RESPAWN_TICKS
    }

    override fun onSpawn() {
        if (wanderingRadius != null && wanderingFrequency != null) {
            startWandering(wanderingRadius, wanderingFrequency);
        } else if (def().name.equals("Imp")) {
            startWandering(1500, WanderingFrequency.NORMAL);
        }
        respawnTicks = respawnTicks(respawnAfter, respawnTicks)
    }
}