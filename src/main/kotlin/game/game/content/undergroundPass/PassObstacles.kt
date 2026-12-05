package game.content.undergroundPass

import api.predef.*
import api.predef.ext.*
import game.content.undergroundPass.UndergroundPass.from
import game.content.undergroundPass.UndergroundPass.pause
import game.content.undergroundPass.UndergroundPass.ready
import game.content.undergroundPass.UndergroundPass.scene
import game.content.undergroundPass.UndergroundPass.succeeds
import game.player.Sound
import game.skill.agility.AgilitySound
import game.skill.agility.AgilityStep
import game.skill.agility.AgilityWalk
import game.skill.agility.shortcut.AgilityShortcut
import game.skill.agility.shortcut.ShortcutMoves
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection

/**
 * The obstacles a player climbs, crosses and crawls through on the way down the pass: rockslides, the swamp, the
 * well, the pipes, the ledge over the rat pit, the stone bridges over the spikes, the mud tunnel, the tunnels between
 * the lower caves and the cavern's broken bridges. None of them needs a level; the Agility ones can be failed.
 *
 * @author TheLining
 */
object PassObstacles {

    const val ROCKSLIDE = 3309
    const val SWAMP = 3263
    const val PILE_OF_ROCKS = 3265
    const val WELL = 3264
    const val WELL_ROCKPILE = 3307
    const val TUNNEL_RIGHT = 3218
    const val TUNNEL_LEFT = 3219
    const val GRATED_PIPE = 3235
    const val GRILLED_PIPE = 3236
    const val CAVE_PIPE = 3237
    const val UNICORN_PIPE_CHOICE = "Squeeze into the unicorn cave."
    const val WESTERN_PIPE_CHOICE = "Squeeze into the western cave."
    const val LEDGE = 3238
    const val STONE_BRIDGE = 3276
    const val BRIDGE = 3254
    const val BRIDGE_2 = 3255
    const val MUD = 3216
    const val MUD_CAVE = 3217

    val ORBS = 1481..1484

    /**
     * How near a player must come to the ledge or a pipe before a click starts it: their ends are a step away from
     * the object's own tiles.
     */
    val NEARBY = InteractionPolicy(InteractionType.DISTANCE, 5)

    private const val STUMBLE_BACK = 846
    private const val CLIMB_OVER = 839
    private const val DROWNING = 765
    private const val REACH_UP = 828
    private const val PIPE_SQUEEZE = 749
    private const val INTO_SIDESTEP = 752
    private const val INTO_SIDESTEP_LEFT = 753
    private const val OUT_OF_SIDESTEP = 758
    private const val OUT_OF_SIDESTEP_LEFT = 759
    private const val STUMBLE = 764
    private const val DIG = 830

    /**
     * Each rockslide's tile with the pairs of tiles it is climbed between. A slide in a corner can be climbed both
     * ways.
     */
    val ROCKSLIDES: Map<Position, List<Pair<Position, Position>>> = listOf(
        slide(2458, 9712, northSouth = true), slide(2460, 9720, northSouth = true),
        slide(2467, 9723, eastWest = true), slide(2471, 9706, eastWest = true),
        slide(2478, 9721, northSouth = true, eastWest = true), slide(2478, 9724, eastWest = true),
        slide(2480, 9713, northSouth = true), slide(2482, 9679, eastWest = true),
        slide(2485, 9721, northSouth = true), slide(2491, 9691, northSouth = true),
        slide(2448, 9650, eastWest = true), slide(2455, 9647, eastWest = true),
        slide(2456, 9633, eastWest = true), slide(2467, 9646, eastWest = true),
        slide(2479, 9629, eastWest = true)).toMap()

    private fun slide(x: Int, y: Int, northSouth: Boolean = false, eastWest: Boolean = false) =
        Position(x, y) to buildList {
            if (northSouth) add(Position(x, y + 1) to Position(x, y - 1))
            if (eastWest) add(Position(x + 1, y) to Position(x - 1, y))
        }

    /**
     * The three broken bridges the shortcut list already crosses.
     */
    private fun isListedBridge(obj: GameObject) =
        AgilityShortcut.values().any { shortcut ->
            shortcut.objects.any { it.first == obj.id && it.second == obj.position }
        }

    /**
     * The ledge's ends: the mud tunnel's mouth at the north and the walkways at the south. It runs along x 2374 with
     * the rat pit on its west side.
     */
    val LEDGE_NORTH = Position(2375, 9644)
    val LEDGE_SOUTH = Position(2374, 9638)
    private val LEDGE_MIDDLE = Position(2374, 9642)

    /**
     * The stone bridges a fall drops north of; the others drop south.
     */
    private val FALLS_NORTH = setOf(Position(2399, 9632, 1), Position(2406, 9632, 1))

    /**
     * Where the well, the pile of rocks and the tunnels lead.
     */
    private val WELL_BOTTOM = Position(2423, 9660)
    private val WELL_TOP = Position(2418, 9674)
    private val SWAMP_SURFACE = Position(2482, 9715)
    private val TUNNEL_NORTH = Position(2371, 9666)
    private val TUNNEL_SOUTH = Position(2376, 9610)
    private val MUD_TUNNEL_END = Position(2392, 9646)
    private val MUD_CELL = Position(2393, 9651)

    /**
     * The tick each pipe is free again.
     */
    private var gratedPipeFree = 0L
    private var cavePipeFree = 0L

    /**
     * Climbs over a rockslide from the side [plr] is nearer. A slip leaves them where they were, 3 damage worse off.
     */
    fun climbRockslide(plr: Player, obj: GameObject) {
        val crossings = ROCKSLIDES[obj.position] ?: return
        if (!ready(plr)) return
        val (start, end) = crossings.flatMap { listOf(it, it.second to it.first) }
            .minBy { plr.position.computeLongestDistance(it.first) }
        if (plr.position.computeLongestDistance(start) > 3) return
        from(plr, start) {
            plr.face(obj.position)
            if (!succeeds(plr.agility.level, 95, 305)) {
                // A slip stays put: a forced move of no tiles has no direction and breaks the player's update.
                scene(plr, listOf(pause(plr, 1, animation = STUMBLE_BACK)), "You climb onto the rock...") {
                    plr.sendMessage("...but you slip back down.")
                    plr.damage(3)
                }
                return@from
            }
            scene(plr, listOf(AgilityStep(end, 2, animation = CLIMB_OVER,
                sounds = listOf(AgilitySound(Sound.CLIMBING_LOOP, loops = 3, delayCycles = 4)))),
                "You climb onto the rock...") { plr.sendMessage("...and step down the other side.") }
        }
    }

    /**
     * Wades into the swamp, which drags the player under and drops them at the foot of the crevasse.
     */
    fun crossSwamp(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(
            pause(plr, 1),
            pause(plr, 1, "The swamp seems to cling to your legs."),
            AgilityStep(UndergroundPass.CREVASSE, 3, jump = true, animation = DROWNING,
                message = "You feel yourself being slowly dragged below...", begin = { plr.speak("Gulp!") })),
            "You try to cross the swamp...") {
            plr.animation(Animation(-1))
            plr.sendMessage("You tumble deep into the crevasse.")
            plr.sendMessage("You land battered and bruised at the base.")
            plr.speak("Aargh!")
            plr.damage(plr.health * 15 / 100)
        }
    }

    /**
     * Climbs the pile of rocks out of the crevasse, back up beside the swamp.
     */
    fun climbPileOfRocks(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(AgilityStep(SWAMP_SURFACE, 4, jump = true)), "You climb up the pile of mud...") {
            plr.sendMessage("It leads into darkness, the stench is unbearable.")
            plr.sendMessage("You surface by the swamp, covered in muck.")
        }
    }

    /**
     * Climbs into the well, which drags the player down to the caves below.
     */
    fun climbDownWell(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(
            pause(plr, 1, animation = REACH_UP),
            AgilityStep(WELL_BOTTOM, 1, jump = true, message = "You feel the grip of icy hands all around you...")),
            "You climb into the well...") {
            plr.sendMessage("... slowly dragging you further down into the caverns.")
            if (UndergroundPassQuest.has(plr, UndergroundPassQuest.ORBS)) {
                UndergroundPassQuest.advance(plr, UndergroundPassQuest.BRIDGE_CROSSED, UndergroundPassQuest.WELL_DESCENDED)
            }
        }
    }

    /**
     * Drops an orb of light in the well, which throws it back.
     */
    fun orbOnWell(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(pause(plr, 3)), "You place the orb in the well...") {
            plr.sendMessage("A mystical force blasts the orb back out.")
            plr.damage(3)
        }
    }

    /**
     * Climbs the rockpile under the well, back up and out of it.
     */
    fun climbOutOfWell(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(AgilityStep(WELL_TOP, 1, jump = true, animation = REACH_UP)),
            "You climb up in to the pipe...") { plr.sendMessage("...and out of the well.") }
    }

    /**
     * Passes through a tunnel between the cave of the smashed cage and the cave of the flat rocks north of it.
     */
    fun passTunnel(plr: Player, obj: GameObject) {
        if (!ready(plr)) return
        plr.walking.clear()
        plr.move(if (obj.position.y < 9664) TUNNEL_NORTH else TUNNEL_SOUTH)
    }

    /**
     * Opens the grating on the pipe out of the furnace cave and crawls north through it. It can't be opened from its
     * far end.
     */
    fun squeezeThroughGratedPipe(plr: Player, obj: GameObject) {
        if (!ready(plr)) return
        val start = obj.position.translate(0, -1)
        from(plr, start) {
            if (gratedPipeFree >= world.currentTick) {
                plr.sendMessage("The pipe is being used")
                return@from
            }
            gratedPipeFree = world.currentTick + 12
            scene(plr, listOf(
                pause(plr, 1, begin = { UndergroundPass.swap(obj, GRILLED_PIPE, 10) }),
                crawl(start.translate(0, 3)),
                AgilityStep(start.translate(0, 3), 1, jump = true, message = "You crawl through the pipe."),
                crawl(start.translate(0, 6))), "You open the grating.") {
                plr.sendMessage("You hear the grating slam shut behind you.")
                plr.playSound(Sound.GRATE_CLOSE)
                plr.agility.addExperience(3.0)
            }
        }
    }

    /**
     * The eastern pipe offers both original westbound routes. Each western opening returns to the east cave.
     */
    fun squeezeThroughCavePipe(plr: Player, obj: GameObject) {
        if (!ready(plr)) return
        when (obj.position.x) {
            2417 -> plr.newDialogue().options(UNICORN_PIPE_CHOICE, {
                it.overlays.closeWindows()
                crawlCavePipe(it, obj, 1)
            }, WESTERN_PIPE_CHOICE, {
                it.overlays.closeWindows()
                crawlCavePipe(it, obj, 26)
            }).title("Where do you want to go?").open()
            2413 -> crawlCavePipe(plr, obj, 1)
            2388 -> crawlCavePipe(plr, obj, 26)
        }
    }

    private fun crawlCavePipe(plr: Player, obj: GameObject, skip: Int) {
        if (!ready(plr)) return
        val east = obj.position.x < 2415
        val step = if (east) 1 else -1
        val start = obj.position.translate(if (east) -1 else 2, 0)
        if (plr.position.computeLongestDistance(start) > 5) return
        from(plr, start) {
            if (cavePipeFree >= world.currentTick) {
                plr.sendMessage("The pipe is being used")
                return@from
            }
            cavePipeFree = world.currentTick + 14
            val inside = start.translate(3 * step, 0)
            val through = inside.translate(skip * step, 0)
            scene(plr, listOf(
                pause(plr, 1),
                crawl(inside),
                AgilityStep(through, 1, jump = true, message = "You crawl through the pipe."),
                AgilityStep(through, 1, jump = true),
                crawl(through.translate(3 * step, 0)))) { plr.agility.addExperience(3.0) }
        }
    }

    /**
     * One half of a crawl: three tiles on hands and knees.
     */
    private fun crawl(to: Position) = AgilityStep(to, 5, animation = PIPE_SQUEEZE, moveStart = 30, moveEnd = 126,
        sounds = listOf(AgilitySound(Sound.SQUEEZE_IN)))

    /**
     * Edges along the ledge from the end [plr] is nearer. A slip halfway drops them a tile west into the rat pit for
     * 5 damage.
     */
    fun crossLedge(plr: Player) {
        if (!ready(plr)) return
        if (plr.position.x < LEDGE_SOUTH.x) {
            plr.sendMessage("You can't do that from here.")
            return
        }
        val south = plr.position.computeLongestDistance(LEDGE_NORTH) <= plr.position.computeLongestDistance(LEDGE_SOUTH)
        val start = if (south) LEDGE_NORTH else LEDGE_SOUTH
        if (plr.position.computeLongestDistance(start) > 6) return
        from(plr, start) {
            val walk = (if (south) AgilityWalk.SIDESTEP else AgilityWalk.SIDESTEP_LEFT).walk
            val message = "You put your foot on the ledge and try to edge across..."
            val out = if (south) listOf(
                AgilityStep(Position(2374, 9643), 1, walkingAnimation = walk, animation = INTO_SIDESTEP),
                AgilityStep(LEDGE_MIDDLE, 1, walkingAnimation = walk))
            else listOf(AgilityStep(LEDGE_MIDDLE, 4, walkingAnimation = walk, animation = INTO_SIDESTEP_LEFT))
            if (!succeeds(plr.agility.level, 90, 300)) {
                scene(plr, out + AgilityStep(LEDGE_MIDDLE.translate(-1, 0), 1, animation = STUMBLE, moveStart = 18,
                    message = "You fall in to the rat pit."), message) { plr.damage(5) }
                return@from
            }
            val rest = if (south) listOf(AgilityStep(LEDGE_SOUTH, 4, walkingAnimation = walk))
            else listOf(AgilityStep(Position(2374, 9643), 1, walkingAnimation = walk),
                AgilityStep(LEDGE_NORTH, 1, walkingAnimation = walk))
            scene(plr, out + rest, message) {
                plr.animation(Animation(if (south) OUT_OF_SIDESTEP else OUT_OF_SIDESTEP_LEFT))
            }
        }
    }

    /**
     * Balances across a narrow stone bridge from the side [plr] is on. A slip on it drops them onto the tile beside
     * it for 5 damage.
     */
    fun crossStoneBridge(plr: Player, obj: GameObject) {
        if (!ready(plr)) return
        val bridge = obj.position
        val middle = Position(bridge.x, bridge.y)
        val west = plr.position.x > bridge.x
        val start = middle.translate(if (west) 1 else -1, 0)
        val end = middle.translate(if (west) -1 else 1, 0)
        if (plr.position.computeLongestDistance(start) > 3) return
        from(plr, start) {
            val walk = AgilityWalk.BALANCE.walk
            val onto = AgilityStep(middle, 1, walkingAnimation = walk,
                sounds = listOf(AgilitySound(Sound.LOG_BALANCE, loops = 2)))
            val message = "You start to cross the rock bridge..."
            if (succeeds(plr.agility.level, 90, 300)) {
                scene(plr, listOf(onto, AgilityStep(end, 1, walkingAnimation = walk, message = "...and make it.")),
                    message)
                return@from
            }
            val pit = middle.translate(0, if (bridge in FALLS_NORTH) 1 else -1)
            scene(plr, listOf(onto,
                AgilityStep(pit, 2, animation = STUMBLE, moveStart = 30, moveEnd = 45, message = "...and fall off it.",
                    sounds = listOf(AgilitySound(Sound.STUMBLE_LOOP, loops = 5, delayCycles = 10))),
                AgilityStep(pit, 2, jump = true)), message) { plr.damage(5) }
        }
    }

    /**
     * Crosses one of the cavern's broken bridges from the end [plr] is nearer. The three bridges on the shortcut list
     * are left to it.
     */
    fun crossBrokenBridge(plr: Player, obj: GameObject) {
        if (!ready(plr) || isListedBridge(obj)) return
        val lengthwise = obj.direction == ObjectDirection.WEST || obj.direction == ObjectDirection.EAST
        val ends = if (lengthwise) listOf(obj.position.translate(0, -1), obj.position.translate(0, 3))
        else listOf(obj.position.translate(-1, 0), obj.position.translate(3, 0))
        val start = ends.minBy { plr.position.computeLongestDistance(it) }
        if (plr.position.computeLongestDistance(start) > 3) return
        val end = ends.first { it != start }
        from(plr, start) { plr.submitAction(ShortcutMoves.undergroundPassBridge(plr, start, end)) }
    }

    /**
     * Digs out the mud in the corner cell with a spade and pushes through the tunnel behind it to the ledge.
     */
    fun digMud(plr: Player, obj: GameObject) {
        if (!ready(plr)) return
        scene(plr, listOf(
            pause(plr, 2, "...and find it's a filled in tunnel!", animation = DIG),
            AgilityStep(MUD_TUNNEL_END, 1, jump = true, message = "You push your way through the tunnel.",
                begin = { UndergroundPass.swap(obj, TUNNEL_RIGHT, 3) })), "You dig into the pile of mud...")
    }

    /**
     * Crawls back through the mud tunnel into the corner cell.
     */
    fun enterMudCave(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(AgilityStep(MUD_CELL, 1, jump = true)), "You push your way through the tunnel.")
    }
}
