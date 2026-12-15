package game.content.seasonalEvents

import api.bot.isRealBot
import api.predef.rand
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.collision.CollisionManager
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerRights
import io.luna.util.RandomUtils
import java.util.random.RandomGenerator
import kotlin.math.abs

/**
 * Gives public holiday drops a chance to spawn within walking distance of a human with few seasonal pickups.
 *
 * @author lare96
 */
internal object SeasonalDropPlacement {

    private val nearbyChances = intArrayOf(75, 25, 20, 15, 10, 5, 0)
    private const val MIN_DISTANCE = 4
    private const val MAX_DISTANCE = 10
    private const val MAX_TILE_ATTEMPTS = 4
    private const val MAX_WORLD_COORDINATE = 16383

    fun hasEligiblePlayer(world: World): Boolean = world.players.any(::isEligiblePlayer)

    fun isEligiblePlayer(player: Player): Boolean =
        !player.isRealBot() && !player.isEventBot && player.state == EntityState.ACTIVE &&
                player.client?.isPendingLogout == false && player.rights < PlayerRights.ADMINISTRATOR

    fun targets(players: Iterable<Player>, event: SeasonalEvent, year: Int): List<Player> =
        players.filter { canTarget(it) && chanceForPickups(SeasonalPlayerPickups.count(it, event, year)) > 0 }

    fun chanceForPickups(count: Int): Int = nearbyChances[count.coerceIn(0, nearbyChances.lastIndex)]

    /**
     * Samples one player per consumable and checks current eligibility because wave batches span several ticks.
     * A missed roll or exhausted tile attempts lets the scheduler use its usual random placement.
     */
    fun nearbyPosition(
        targets: List<Player>,
        event: SeasonalEvent,
        year: Int,
        collision: CollisionManager,
        random: RandomGenerator = rand()
    ): Position? {
        if (targets.isEmpty()) return null
        val player = targets[random.nextInt(targets.size)]
        if (!canTarget(player)) return null
        val chance = chanceForPickups(SeasonalPlayerPickups.count(player, event, year))
        if (random.nextInt(100) >= chance) return null

        return nearbyTile(player.position, collision, random)
    }

    /**
     * Selects a currently eligible player after the wave's rare placement roll has succeeded.
     * Pickup counts weight the choice of player.
     */
    fun rareNearbyPosition(
        players: Iterable<Player>,
        event: SeasonalEvent,
        year: Int,
        collision: CollisionManager
    ): Position? {
        val weights = players.filter(::canTarget).associateWith {
            chanceForPickups(SeasonalPlayerPickups.count(it, event, year)).toDouble()
        }
        val player = RandomUtils.weightedRoll(weights) ?: return null
        return nearbyTile(player.position, collision, rand())
    }

    private fun nearbyTile(origin: Position, collision: CollisionManager, random: RandomGenerator): Position? {
        repeat(MAX_TILE_ATTEMPTS) {
            val dx = random.nextInt(-MAX_DISTANCE, MAX_DISTANCE + 1)
            val dy = random.nextInt(-MAX_DISTANCE, MAX_DISTANCE + 1)
            if (maxOf(abs(dx), abs(dy)) < MIN_DISTANCE) return@repeat
            val tile = origin.translate(dx, dy)
            if (tile.x in 0..MAX_WORLD_COORDINATE && tile.y in 0..MAX_WORLD_COORDINATE &&
                collision.hasClearWalkLine(origin, tile)) return tile
        }
        return null
    }

    private fun canTarget(player: Player): Boolean = isEligiblePlayer(player) && player.isAlive && player.dynamicMap == null
}
