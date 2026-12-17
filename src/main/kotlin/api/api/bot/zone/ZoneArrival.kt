package api.bot.zone

import api.predef.world
import io.luna.game.model.Direction
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.EntityType
import kotlin.math.exp
import kotlin.random.Random

/**
 * Picks the tile a bot walks to when it arrives at a zone to work, the way players turn up near what they came for
 * without standing on the same tile every time.
 *
 * The bot's script names a focus: what it works at, such as a guard, an anvil or a firemaking lane. Around it, every
 * tile the bot can stand on and walk to from the focus without leaving the zone or the zone's [SubZone.arrivalSpread]
 * is a candidate, so a tile behind a wall or inside a building next door is never picked. Each candidate is weighted by
 * how close it is to the focus, a bell curve as wide as half the spread, and less where other players already stand.
 * One tile is then drawn at random by weight: a Monte Carlo draw, so arrivals spread around the work like players' do
 * and still land beside it most of the time.
 *
 * @author TheLining
 */
object ZoneArrival {

    /**
     * The weight of a tile another player stands on, against an empty one.
     */
    private const val TAKEN = 0.1

    /**
     * The weight of a tile next to another player, against an empty one.
     */
    private const val CROWDED = 0.5

    /**
     * The directions the search steps in.
     */
    private val STEPS = listOf(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)

    /**
     * Draws the tile a bot arrives on.
     *
     * @param bot The bot, whose own tile doesn't count as taken, or `null`.
     * @param zone The zone it arrives at, with an [SubZone.arrivalSpread] above 0.
     * @param focus What it comes to work at.
     * @param exclude Tiles already tried that the bot couldn't reach.
     * @return The tile, or `null` if no tile near [focus] can be stood on.
     */
    fun pick(bot: Bot?, zone: SubZone, focus: Position, exclude: Set<Position> = emptySet(),
             random: Random = Random.Default): Position? {
        val weights = weigh(bot, zone, focus).filterKeys { it !in exclude }
        val total = weights.values.sum()
        if (total <= 0.0) return null
        var roll = random.nextDouble() * total
        for ((tile, weight) in weights) {
            roll -= weight
            if (roll <= 0.0) return tile
        }
        return weights.keys.last()
    }

    /**
     * Weighs every tile a bot could arrive on near [focus].
     *
     * @return Each candidate tile and its weight.
     */
    fun weigh(bot: Bot?, zone: SubZone, focus: Position): Map<Position, Double> {
        val spread = zone.arrivalSpread
        if (spread <= 0 || focus.z != zone.arrival.z) return emptyMap()
        val arrivalWorld = bot?.world ?: world
        val sigma = spread / 2.0
        val others = arrivalWorld.locator.findPlayers(focus, spread + 1) { it !== bot }.map { it.position }
        return reachable(arrivalWorld, zone, focus, spread).associateWith { tile ->
            val distance = tile.computeLongestDistance(focus).toDouble()
            var weight = exp(-(distance * distance) / (2 * sigma * sigma))
            if (others.any { it == tile }) weight *= TAKEN
            else if (others.any { it.computeLongestDistance(tile) == 1 }) weight *= CROWDED
            weight
        }
    }

    /**
     * Finds the tiles within [spread] of [focus], inside [zone], that can be walked to from beside it. The search
     * starts on the open tiles next to the focus, since the focus may be an anvil or another object that can't be
     * stood on, and steps only where a player can.
     */
    private fun reachable(world: World, zone: SubZone, focus: Position, spread: Int): Set<Position> {
        fun open(tile: Position) = tile in zone.area && tile.computeLongestDistance(focus) <= spread &&
            !world.collisionManager.isBlocked(tile, false)
        val seen = LinkedHashSet<Position>()
        val queue = ArrayDeque<Position>()
        val starts = if (open(focus)) listOf(focus) else STEPS.map { focus.translate(1, it) }.filter(::open)
        for (start in starts) {
            if (seen.add(start)) queue.add(start)
        }
        while (queue.isNotEmpty()) {
            val tile = queue.removeFirst()
            for (step in STEPS) {
                val next = tile.translate(1, step)
                if (next in seen || !open(next) ||
                    !world.collisionManager.traversable(tile, EntityType.PLAYER, step, false)) continue
                seen.add(next)
                queue.add(next)
            }
        }
        return seen
    }
}
