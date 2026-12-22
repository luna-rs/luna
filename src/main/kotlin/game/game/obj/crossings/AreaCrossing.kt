package game.obj.crossings

import api.predef.*
import api.predef.ext.*
import game.skill.agility.AgilityApproach
import game.skill.agility.shortcut.ShortcutMoves
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.`object`.GameObject
import kotlin.math.abs

/**
 * The gates, barriers and other ways through the imported areas that are not doors, ladders or stairs. A click on one
 * takes the player from the end they stand nearer to the other end of the same lane.
 *
 * The rules follow Old School RuneScape, without the quests that Luna does not have, see [CrossingRule].
 *
 * @param objects The Old School numbers of the objects that are clicked, see [ImportedObjects].
 * @param lanes The ways through, from outside to inside.
 * @param rule What it asks of the player.
 * @param move How the player gets across.
 * @param xp The Agility experience for crossing.
 * @param distance How near an object a player must come, in tiles, before a click on it counts. Many are across a gap,
 * or on tiles that nobody can stand beside.
 * @param option The menu option that crosses, from 1.
 * @author cbartram
 */
internal enum class AreaCrossing(private val objects: Set<Int>,
                                 val lanes: List<Lane>,
                                 val rule: CrossingRule = CrossingRule.FREE,
                                 val move: CrossingMove = CrossingMove.WALK,
                                 val xp: Double = 0.0,
                                 distance: Int = 3,
                                 val option: Int = 1) {

    // TODO Once Song of the Elves is added, only players who have finished it may enter Prifddinas.
    PRIFDDINAS_GATES(setOf(36522, 36523),
                     (2238..2241).map { Lane(Position(it, 3269), Position(it, 3272)) } +
                         (2238..2241).map { Lane(Position(it, 3386), Position(it, 3383)) } +
                         (3326..3329).map { Lane(Position(2181, it), Position(2184, it)) } +
                         (3326..3329).map { Lane(Position(2298, it), Position(2295, it)) }),

    // TODO Once Sins of the Father is added, these need the quest, and the castle gates the one after it.
    CASTLE_DRAKAN_GATES(setOf(29613, 39313), (3357..3359).map { Lane(Position(3591, it), Position(3588, it)) }),
    DARKMEYER_CRACKED_WALL(setOf(39170), listOf(Lane(Position(3627, 3328), Position(3627, 3332))),
                           move = CrossingMove.CRAWL),

    // TODO Once Beneath Cursed Sands is added, Menaphos and the way to the Necropolis need it.
    MENAPHOS_GATES(setOf(44049), (2784..2785).map { Lane(Position(3184, it), Position(3186, it)) } +
        (3243..3244).map { Lane(Position(it, 2812), Position(it, 2810)) }),
    NECROPOLIS_RUBBLE(setOf(44003), listOf(Lane(Position(3347, 2759), Position(3349, 2759))),
                      move = CrossingMove.RUBBLE),

    // A stone leads south to a patch of shore, and two more lead west from there to the island with the fairy ring.
    NECROPOLIS_ISLAND_STONES(setOf(43989), listOf(Lane(Position(3295, 2700), Position(3289, 2700))),
                             CrossingRule.agilityToEnter(62), CrossingMove.STONES),
    NECROPOLIS_STONE(setOf(43990), listOf(Lane(Position(3295, 2708), Position(3295, 2704))),
                     CrossingRule.agilityToEnter(62), CrossingMove.STONES),

    UNKAH_PASSES(setOf(41326), (3167..3168).map { Lane(Position(it, 2819), Position(it, 2816)) } +
        (2842..2843).map { Lane(Position(3193, it), Position(3196, it)) }, CrossingRule.SHANTAY_PASS),

    // TODO Once Dragon Slayer II is added, only players who have finished it may enter the guild.
    MYTHS_GUILD_BARRIER(setOf(31616), (2456..2458).map { Lane(Position(it, 2862), Position(it, 2860)) }),

    // The ground between the barrier and the town is closed to walking on the 377 map.
    // TODO Once Ghosts Ahoy is added, players who have not finished it pay two ecto-tokens to enter, here and at the two
    //  barriers of PortPhasmatysBarrier.
    PORT_PHASMATYS_SOUTH_BARRIER(setOf(57723),
                                 (3669..3670).map { Lane(Position(it, 3452), Position(it, 3460)) },
                                 distance = 7, option = 4),

    CORSAIR_COVE_ROCKS(setOf(31757), listOf(Lane(Position(2546, 2873), Position(2546, 2871))),
                       CrossingRule.agilityToEnter(10), CrossingMove.ROCKS, 1.0),
    RESOURCE_AREA_ROCKS(setOf(31758, 31759), listOf(Lane(Position(2489, 2898), Position(2485, 2898))),
                        CrossingRule.RESOURCE_AREA, CrossingMove.ROCKS, 2.0),

    GANGPLANKS(setOf(31756, 34948, 34949),
               listOf(Lane(Position(2578, 2840), Position(2578, 2837, 1)),
                      Lane(Position(2589, 2851), Position(2592, 2851, 1)),
                      Lane(Position(2157, 3330), Position(2157, 3333, 1))),
               move = CrossingMove.BOARD),

    // Meiyerditch, from the boat over the city wall and through the houses.
    // TODO Once Darkness of Hallowvale is added, its loose walls, table, ladder and floor start out closed.
    MEIYERDITCH_SHORE(setOf(17958, 17959, 17960), listOf(Lane(Position(3605, 3161, 1), Position(3601, 3163, 1))),
                      move = CrossingMove.ROCKS),
    MEIYERDITCH_WALL_HOLE(setOf(18034, 18036), listOf(Lane(Position(3590, 3173, 1), Position(3588, 3173))),
                          move = CrossingMove.CLIMB),
    MEIYERDITCH_RUBBLE(setOf(18037, 18038), listOf(Lane(Position(3588, 3180), Position(3592, 3180))),
                       move = CrossingMove.RUBBLE),
    MEIYERDITCH_FLOORBOARDS(setOf(18070, 18071, 18072, 18073, 18089, 18090, 18093, 18094, 18097, 18098, 18109, 18110,
                                  18111, 18112, 18113, 18114, 18117, 18118),
                            listOf(Lane(Position(3598, 3203, 1), Position(3598, 3201, 1)),
                                   Lane(Position(3599, 3200, 1), Position(3601, 3200, 1)),
                                   Lane(Position(3598, 3222, 1), Position(3601, 3222, 1)),
                                   Lane(Position(3615, 3218, 1), Position(3615, 3216, 1)),
                                   Lane(Position(3613, 3208, 3), Position(3613, 3205, 3)),
                                   Lane(Position(3623, 3223, 1), Position(3623, 3226, 1)),
                                   Lane(Position(3622, 3230, 1), Position(3622, 3232, 1)),
                                   Lane(Position(3624, 3240, 1), Position(3626, 3240, 1)),
                                   Lane(Position(3633, 3256, 1), Position(3636, 3256, 1))),
                            CrossingRule.MEIYERDITCH, CrossingMove.JUMP),
    MEIYERDITCH_FALLEN_WALLS(setOf(18076, 18077, 18081, 18082, 18103, 18104),
                             listOf(Lane(Position(3605, 3203, 1), Position(3605, 3206, 1)),
                                    Lane(Position(3601, 3214, 1), Position(3604, 3214, 1)),
                                    Lane(Position(3623, 3207, 1), Position(3623, 3210, 1))),
                             CrossingRule.MEIYERDITCH),
    MEIYERDITCH_CRAWL(setOf(18078, 18088), listOf(Lane(Position(3606, 3207, 1), Position(3606, 3208, 1)),
                                                 Lane(Position(3596, 3223, 1), Position(3597, 3223, 1))),
                      CrossingRule.MEIYERDITCH, CrossingMove.CRAWL),
    MEIYERDITCH_TUNNEL(setOf(18061, 18085), listOf(Lane(Position(3598, 3215), Position(3598, 3220))),
                       CrossingRule.MEIYERDITCH, CrossingMove.CRAWL),
    MEIYERDITCH_SHELVES(setOf(18086, 18087, 18095, 18096, 18105, 18106, 18107, 18108),
                        listOf(Lane(Position(3594, 3223), Position(3593, 3223, 1)),
                               Lane(Position(3615, 3210, 1), Position(3614, 3210, 2)),
                               Lane(Position(3623, 3217, 1), Position(3623, 3218, 2)),
                               Lane(Position(3626, 3221, 1), Position(3625, 3221, 2))),
                        CrossingRule.MEIYERDITCH, CrossingMove.CLIMB),
    MEIYERDITCH_WASHING_LINE(setOf(18099, 18100), listOf(Lane(Position(3616, 3202, 2), Position(3622, 3202, 2))),
                             CrossingRule.MEIYERDITCH, CrossingMove.BALANCE),
    MEIYERDITCH_HIDDEN_DOOR(setOf(17980), listOf(Lane(Position(3640, 3253), Position(3640, 3252)))),
    MEIYERDITCH_CITY_WALL(setOf(39172, 39173), listOf(Lane(Position(3595, 3310, 1), Position(3595, 3312))),
                          move = CrossingMove.CLIMB);

    /**
     * A way through, with the tiles a player stands on before and after.
     */
    class Lane(val outside: Position, val inside: Position)

    /**
     * When a click on one of the objects counts.
     */
    val policy = InteractionPolicy(InteractionType.DISTANCE, distance)

    /**
     * How far from the end of a lane, in tiles, a click still leads through it.
     */
    private val reach = distance + 2

    /**
     * The numbers in the cache of the objects that are clicked.
     */
    val ids: Set<Int> by lazy { objects.map(ImportedObjects::number).toSet() }

    /**
     * The lane and the end of it that a player on [position] starts from, or `null` if none is near on their floor.
     * Ends as near as each other go by steps, so a player beside a wall starts from their own side of it.
     */
    fun nearest(position: Position): Pair<Position, Position>? =
        lanes.flatMap { listOf(it.outside to it.inside, it.inside to it.outside) }
            .filter { (from, _) -> from.z == position.z && from.computeLongestDistance(position) <= reach }
            .minWithOrNull(compareBy({ (from, _) -> from.computeLongestDistance(position) },
                                     { (from, _) -> abs(from.x - position.x) + abs(from.y - position.y) }))

    /**
     * Whether going from [from] to [to] leads in.
     */
    private fun isEntering(from: Position, to: Position) = lanes.any { it.outside == from && it.inside == to }

    /**
     * Takes [plr] across, after walking them to the end of the lane they stand nearer to.
     */
    fun use(plr: Player, obj: GameObject) {
        if (!ShortcutMoves.ready(plr) || obj.state != EntityState.ACTIVE) {
            return
        }
        val (from, to) = nearest(plr.position) ?: return
        val begin = {
            if (ShortcutMoves.ready(plr) && plr.position == from && obj.state == EntityState.ACTIVE &&
                rule.admit(plr, isEntering(from, to))) {
                val action = move.start(plr, from, to)
                action.onSuccess = {
                    if (xp > 0) {
                        plr.agility.addExperience(xp)
                    }
                }
                plr.submitAction(action)
            }
        }
        if (plr.position == from) begin() else plr.submitAction(AgilityApproach(plr, from) { begin() })
    }
}
