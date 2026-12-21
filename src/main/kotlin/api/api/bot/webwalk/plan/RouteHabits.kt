package api.bot.webwalk.plan

import api.bot.webwalk.model.EdgeType
import io.luna.game.model.Position
import java.util.Random
import java.util.SplittableRandom
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * How one bot likes to get about, so that bots going the same way don't all take the same route, and one bot mostly takes
 * its own route each time.
 *
 * Habits are a small hierarchical model, drawn from the top down:
 *
 * - **The population**, the [Prior]: how much bots differ from each other, and how much a bot differs from itself from one trip
 *   to the next.
 * - **The bot**: drawn once from the prior, with a seed from its name, so that a bot has the same habits after every login
 *   without anything being saved. How much its habits change its choice of route is scaled by [spread], which is
 *   `1 - intelligence`, but never below [Prior.minimumSpread]. The planner never lets habits make a trip cost more than an
 *   intelligent bot may take (see [WebWalkPlanner.planToNearest]), so the floor only breaks ties: a bot of intelligence `1.0`
 *   still takes the best trip, but which of several equally good trips is its own.
 * - **The trip**: each trip draws a [Mood] around the habits of the bot, which is smaller than the differences between bots, so
 *   that a bot sometimes goes another way but mostly goes its own.
 *
 * What is drawn:
 *
 * - **A liking for each part of the map.** A smooth random field over a lattice of [Prior.areaCell] tiles, which makes walks
 *   through the parts that a bot dislikes cost it more, so that it takes whole streets, bridges and gates that others don't.
 *   Noise on each edge on its own, which is what the planner used to vary routes with, evens out over a long trip. A field over
 *   the map doesn't, so it moves whole stretches of a route.
 * - **A taste for each kind of step**: doors, climbs, crossings, ships and teleports, and for each teleport, so that one bot
 *   reaches for its amulet of glory and another walks.
 * - **How it clicks**: how far ahead it usually clicks ([clickTiles]), and how far to the side of where it is heading a click
 *   lands ([wobble]), which is wider for a bot of low dexterity. See [WebWalkPlanner.refine].
 *
 * Habits only ever change what a step costs in the search, never what it is reported to cost, and they never change the
 * penalties for the wilderness or for ground that the bot avoids. The final choice still uses the normal cost tolerance.
 *
 * @property seed The seed of the bot, from which its liking for the map and its tastes are drawn.
 * @property spread How much habits change the choice of route, from [Prior.minimumSpread] to `1.0`.
 * @property clickTiles How far ahead, in tiles, the bot usually clicks.
 * @property wobble How far, in tiles, a click usually lands to the side of where the bot is heading.
 * @property prior The population that the habits were drawn from.
 *
 * @author TheLining
 */
data class RouteHabits(val seed: Long,
                       val spread: Double,
                       val clickTiles: Double,
                       val wobble: Double,
                       val prior: Prior = Prior()) {

    /**
     * How much bots differ from each other, and from themselves from trip to trip. The numbers are standard deviations of the
     * logarithm of a cost multiplier, before they are scaled by [spread], unless they say otherwise.
     *
     * @property areaCell The width and length, in tiles, of the lattice of the liking for the map. Parts of the map closer
     * than this are liked about as much as each other.
     * @property areaSigma How much bots like parts of the map differently.
     * @property tasteSigma How much bots like kinds of step differently.
     * @property teleportSigma How much bots like each teleport differently, on top of their taste for teleports.
     * @property moodSigma How much a bot's trips differ from its habits.
     * @property minimumSpread The least [spread], so that even a bot of intelligence `1.0` breaks ties its own way.
     * @property clickMedian How far ahead, in tiles, the median bot clicks.
     * @property clickSigma How much bots differ in how far ahead they click.
     * @property clickJitter How much one click differs from the next.
     * @property clickMinimum The nearest, in tiles, that a bot clicks.
     * @property clickMaximum The farthest, in tiles, that a bot clicks: about the edge of the minimap.
     * @property wobbleTiles How far to the side of where it is heading the median bot clicks, in tiles. It is half this for
     * a bot of dexterity `1.0`, and one and a half times this for one of `0.0`.
     * @property clickDetour How much longer than a straight run the walk to a click may be, as a multiple of it, before the
     * click is moved back onto the route.
     * @property clickSlack How much longer, as a fraction, the clicks of a stretch of walks may take than the shortened walks,
     * before they are clicked closer to the line, and in the end the walks are kept as they were.
     */
    data class Prior(val areaCell: Int = 48,
                     val areaSigma: Double = 0.6,
                     val tasteSigma: Double = 0.5,
                     val teleportSigma: Double = 0.4,
                     val moodSigma: Double = 0.2,
                     val minimumSpread: Double = 0.03,
                     val clickMedian: Double = 11.0,
                     val clickSigma: Double = 0.3,
                     val clickJitter: Double = 0.25,
                     val clickMinimum: Int = 5,
                     val clickMaximum: Int = 18,
                     val wobbleTiles: Double = 1.5,
                     val clickDetour: Double = 1.5,
                     val clickSlack: Double = 0.05)

    companion object {

        /**
         * The salt of the trip-to-trip field, so that it is drawn apart from the bot's own.
         */
        private const val MOOD_SALT = 0x5DEECE66DL

        /**
         * Draws the habits of a bot.
         *
         * @param name The name of the bot, which seeds its habits so that they are the same after every login.
         * @param intelligence How intelligent the bot is, from `0.0` to `1.0`.
         * @param dexterity How dextrous the bot is, from `0.0` to `1.0`.
         * @param prior The population to draw from.
         * @return The habits.
         */
        fun of(name: String, intelligence: Double, dexterity: Double, prior: Prior = Prior()): RouteHabits {
            val seed = mix(name.lowercase().hashCode().toLong() * -0x61c8864680b583ebL)
            val draws = SplittableRandom(seed)
            val spread = maxOf(prior.minimumSpread, 1.0 - clamp(intelligence))
            val clickTiles = (prior.clickMedian * exp(prior.clickSigma * draws.nextGaussian()))
                .coerceIn(prior.clickMinimum.toDouble(), prior.clickMaximum.toDouble())
            val wobble = prior.wobbleTiles * (1.5 - clamp(dexterity)) * exp(0.3 * draws.nextGaussian())
            return RouteHabits(seed, spread, clickTiles, wobble, prior)
        }

        /**
         * Clamps a trait to `0.0` to `1.0`, treating one that isn't a number as average.
         */
        private fun clamp(trait: Double) = if (trait.isNaN()) 0.5 else trait.coerceIn(0.0, 1.0)

        /**
         * Mixes the bits of a number, so that seeds that differ a little give draws that differ a lot (SplitMix64).
         */
        internal fun mix(value: Long): Long {
            var z = value + -0x61c8864680b583ebL
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            return z xor (z ushr 31)
        }

        /**
         * Draws a standard normal number that only depends on a seed and a key.
         */
        internal fun normal(seed: Long, key: Long): Double = SplittableRandom(mix(seed xor mix(key))).nextGaussian()

        /**
         * Draws a smooth random field at a position: standard normal numbers at the corners of a lattice of [cell] tiles,
         * blended between them. It is about as large as a standard normal number at the corners, and about half that midway
         * between them.
         */
        internal fun field(seed: Long, x: Double, y: Double, z: Int, cell: Int,
                           cache: NormalCache? = null): Double {
            val gx = x / cell
            val gy = y / cell
            val x0 = floor(gx).toLong()
            val y0 = floor(gy).toLong()
            val fx = smooth(gx - x0)
            val fy = smooth(gy - y0)
            fun corner(cx: Long, cy: Long): Double {
                val key = (cx * 73_856_093L) xor (cy * 19_349_663L) xor (z * 83_492_791L)
                return cache?.draw(key) ?: normal(seed, key)
            }
            val south = corner(x0, y0) * (1 - fx) + corner(x0 + 1, y0) * fx
            val north = corner(x0, y0 + 1) * (1 - fx) + corner(x0 + 1, y0 + 1) * fx
            return south * (1 - fy) + north * fy
        }

        /**
         * Eases a fraction, so that the field has no creases at the lines of the lattice.
         */
        private fun smooth(t: Double) = t * t * (3 - 2 * t)
    }

    /**
     * Small per-plan cache of deterministic Gaussian draws. A collision only means recalculating the exact same
     * draw, and the cache does not depend on search order or survive the plan.
     *
     * @author lare96
     */
    internal class NormalCache(private val seed: Long) {

        private val keys = LongArray(512)
        private val values = DoubleArray(keys.size) { Double.NaN }

        fun draw(key: Long): Double {
            val slot = mix(key).toInt() and (keys.size - 1)
            if (keys[slot] != key || values[slot].isNaN()) {
                keys[slot] = key
                values[slot] = normal(seed, key)
            }
            return values[slot]
        }
    }

    /**
     * The kinds of step that a bot has a taste for.
     */
    private enum class Kind { DOOR, CLIMB, CROSSING, SHIP, TELEPORT, FAIRY_RING }

    /**
     * Finds the kind of a step, or `null` for a walk, which the liking for the map is for instead.
     */
    private fun kindOf(type: EdgeType): Kind? = when (type) {
        EdgeType.WALK -> null
        EdgeType.DOOR, EdgeType.GATE, EdgeType.CURTAIN -> Kind.DOOR
        EdgeType.LADDER, EdgeType.STAIR, EdgeType.ENTRANCE, EdgeType.TRAPDOOR -> Kind.CLIMB
        EdgeType.CROSSING -> Kind.CROSSING
        EdgeType.SHIP -> Kind.SHIP
        EdgeType.TELEPORT -> Kind.TELEPORT
        EdgeType.FAIRY_RING -> Kind.FAIRY_RING
    }

    /**
     * Draws the mood of one trip.
     *
     * @param random Where the trip's variation comes from.
     * @return The mood.
     */
    fun mood(random: Random): Mood = Mood(mix(random.nextLong() xor MOOD_SALT), prior.moodSigma)

    /**
     * The habits of the bot, without a mood, which is the route it takes when nothing else sways it.
     */
    fun calm(): Mood = Mood(0, 0.0)

    /**
     * Draws how far ahead the next click is.
     *
     * @param random Where the variation comes from.
     * @return The distance, in tiles.
     */
    fun nextClick(random: Random): Double =
        (clickTiles * exp(prior.clickJitter * random.nextGaussian()))
            .coerceIn(prior.clickMinimum.toDouble(), prior.clickMaximum.toDouble())

    /**
     * Draws how far to the side of where the bot is heading the next click lands, to the left if it is below zero.
     *
     * @param random Where the variation comes from.
     * @return The distance, in tiles.
     */
    fun nextWobble(random: Random): Double = wobble * random.nextGaussian()

    /**
     * The habits of a bot for one trip.
     *
     * @property tripSeed The seed of the trip's own field and tastes.
     * @property tripSigma How much the trip differs from the habits.
     */
    inner class Mood internal constructor(private val tripSeed: Long, private val tripSigma: Double) {

        private val habitDraws = NormalCache(seed)
        private val tripDraws = if (tripSigma > 0) NormalCache(tripSeed) else null

        /**
         * Finds how much the bot dislikes walking between two positions, as a multiple of what it takes. It is measured at the
         * middle of the walk, because the walks of the web are short next to the lattice.
         */
        fun walk(from: Position, to: Position): Double {
            val x = (from.x + to.x) / 2.0
            val y = (from.y + to.y) / 2.0
            var log = prior.areaSigma * field(seed, x, y, from.z, prior.areaCell, habitDraws)
            if (tripSigma > 0) {
                log += tripSigma * field(tripSeed, x, y, from.z, prior.areaCell, tripDraws)
            }
            return exp(spread * log)
        }

        /**
         * Finds how much the bot dislikes a step other than a walk, as a multiple of what it takes and costs.
         *
         * @param type The type of the step.
         * @param teleport The id of the teleport or fairy ring, if it is one, for the bot's taste for that one in particular.
         */
        fun step(type: EdgeType, teleport: String? = null): Double {
            val kind = kindOf(type) ?: return 1.0
            var log = prior.tasteSigma * habitDraws.draw(kind.ordinal.toLong())
            if (teleport != null) {
                log += prior.teleportSigma * habitDraws.draw(teleport.hashCode().toLong() shl 8)
            }
            if (tripSigma > 0) {
                log += tripSigma * checkNotNull(tripDraws).draw(kind.ordinal.toLong())
            }
            return exp(spread * log)
        }
    }

    override fun toString(): String =
        "RouteHabits(spread=%.2f, clicks=%.1f tiles, wobble=%.1f tiles)".format(spread, clickTiles, wobble)
}

/**
 * Rounds a position that has been moved by fractions of a tile.
 */
internal fun tileAt(x: Double, y: Double, z: Int) = Position(x.roundToInt(), y.roundToInt(), z)
