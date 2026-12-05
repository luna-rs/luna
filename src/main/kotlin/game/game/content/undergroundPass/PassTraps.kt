package game.content.undergroundPass

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import com.google.common.collect.ImmutableSet
import game.content.undergroundPass.UndergroundPass.pause
import game.content.undergroundPass.UndergroundPass.ready
import game.content.undergroundPass.UndergroundPass.scene
import game.content.undergroundPass.UndergroundPass.succeeds
import game.player.Sound
import game.skill.agility.AgilityStep
import game.skill.agility.AgilityWalk
import io.luna.game.model.Locatable
import io.luna.game.model.Position
import io.luna.game.model.Region
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.controller.PlayerAreaListener
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType
import java.util.WeakHashMap

/**
 * The pass's traps: the grid of trapdoors before the portcullis, the spears in the walls, the flat rocks that spring
 * stalagmites and the swinging log over the orb of light. Walking onto a trap sets it off; the spears and the log
 * can be disarmed, and a plank is laid over a flat rock.
 *
 * @author TheLining
 */
object PassTraps {

    const val PORTCULLIS_LEVER = 3337
    const val HAND_HOLDS = 3365
    const val SPEARS = 3234
    const val FLAT_ROCK = 3230
    const val LOG_TRAP_ROCK = 3339
    const val ORB = 3361

    private const val PULLED_LEVER = 3242
    private const val PORTCULLIS = 3303
    private const val STALAGMITES = 3232
    private const val LAID_PLANK = 3231
    private const val HANGING_LOG = 3338

    private const val PORTCULLIS_OPEN = 455
    private const val PORTCULLIS_CLOSE = 454
    private const val SPEARS_RELEASE = 459
    private const val STALAGMITES_RELEASE = 462
    private const val STALAGMITES_RESET = 463
    private const val LOG_RELEASE = 458
    private const val STUMBLE = 764
    private const val DEATH = 836
    private const val REACH_UP = 828
    private const val PICK = 881
    private const val PUT_DOWN = 827
    private const val BLOWN_BACK = 734
    private const val STUNNED = 848
    private const val STUNNED_BIRDS = 80

    /**
     * The grid's trapdoors: five rows of two tiles by five columns of two, with its first row at the south and its
     * first column at the east, where it is entered.
     */
    private val GRID_X = 2467..2476
    private val GRID_Y = 9673..9682

    /**
     * The spike pit under the grid and the grid's east edge, where its hand holds lead back to.
     */
    private val PIT = Position(2395, 9559)
    private val GRID_EDGE = Position(2477, 9677)

    private val LEVER_START = Position(2466, 9673)
    private val PORTCULLIS_TILES = listOf(9674, 9676, 9678, 9680).map { Position(2465, it) }

    /**
     * Each tile in front of a set of spears, with the spears' own tile.
     */
    val SPEAR_TILES: Map<Position, Position> =
        listOf(Position(2430, 9675), Position(2432, 9675), Position(2435, 9675), Position(2440, 9677),
            Position(2443, 9677)).flatMap { listOf(it to it, it.translate(0, 1) to it) }.toMap()

    val FLAT_ROCKS = setOf(Position(2393, 9676), Position(2396, 9677), Position(2401, 9675), Position(2404, 9675),
        Position(2406, 9719), Position(2406, 9725), Position(2408, 9674), Position(2416, 9689), Position(2418, 9681),
        Position(2418, 9685))

    private val LOG_ROCK = Position(2382, 9668)
    private val LOG = Position(2380, 9667)

    /**
     * The safe row of each of the grid's three stretches, as three digits from 1 to 5. Every player has their own
     * path, set the first time they come to the grid.
     */
    private var Player.gridPath by Attr.int().persist("underground_pass_grid")

    /**
     * The safe rows of [plr]'s path: neighbouring stretches are at most a row apart, so the path can be walked.
     */
    private fun path(plr: Player): List<Int> {
        if (plr.gridPath == 0) {
            val first = rand(1, 5)
            val second = rand(maxOf(first - 1, 1), minOf(first + 1, 5))
            val third = rand(maxOf(second - 1, 1), minOf(second + 1, 5))
            plr.gridPath = first * 100 + second * 10 + third
        }
        return listOf(plr.gridPath / 100, plr.gridPath / 10 % 10, plr.gridPath % 10)
    }

    /**
     * Whether [position] is on a trapdoor of [plr]'s grid. The first stretch is safe from the entry strip to the
     * second column, the second from the second column to the fourth and the third from the fourth to the last.
     */
    fun onTrapdoor(plr: Player, position: Position): Boolean {
        if (position.z != 0 || position.x !in GRID_X || position.y !in GRID_Y) return false
        val row = (position.y - GRID_Y.first) / 2 + 1
        val rows = path(plr)
        return !(position.x in 2473..2478 && row == rows[0] || position.x in 2469..2474 && row == rows[1] ||
            position.x in 2467..2470 && row == rows[2])
    }

    /**
     * The spear or rock tile each player last set off, so a trap goes off once for each time it is stepped on.
     */
    private val sprung = WeakHashMap<Player, Position>()

    /**
     * Sets off whatever trap [plr] has walked onto.
     */
    fun process(plr: Player) {
        if (!ready(plr)) return
        val here = plr.position
        if (onTrapdoor(plr, here)) {
            fallThroughGrid(plr)
            return
        }
        if (here !in SPEAR_TILES && here !in FLAT_ROCKS) {
            sprung.remove(plr)
            return
        }
        if (sprung.put(plr, here) == here) return
        when {
            here in SPEAR_TILES -> spear(plr, SPEAR_TILES.getValue(here))
            else -> {
                listOf(here.translate(-1, 0), here.translate(0, -1))
                    .firstNotNullOfOrNull { UndergroundPass.objectAt(it, STALAGMITES) }?.let { stalagmites ->
                        stalagmites.animate(STALAGMITES_RELEASE)
                        world.scheduleOnce(2) { stalagmites.animate(STALAGMITES_RESET) }
                    }
                plr.speak("Ouch!")
                plr.damage(plr.hitpoints.staticLevel * 8 / 100 + 1)
            }
        }
    }

    /**
     * Drops [plr] through a trapdoor onto the spikes below the grid for 15 damage.
     */
    private fun fallThroughGrid(plr: Player) {
        plr.walking.clear()
        val pit = PIT.translate(rand(0, 1), rand(0, 1))
        scene(plr, listOf(
            AgilityStep(pit, 1, jump = true, animation = STUMBLE),
            AgilityStep(pit, 1, jump = true, animation = DEATH, message = "You fall onto the spikes.")),
            "It's a trap!") {
            plr.animation(Animation(-1))
            plr.speak("Ouch!")
            plr.damage(15)
        }
    }

    /**
     * Climbs the hand holds out of the spike pit, back to the grid's edge.
     */
    fun climbOutOfPit(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(pause(plr, 1, animation = REACH_UP), AgilityStep(GRID_EDGE, 1, jump = true))) {
            plr.sendMessage("You crawl out of the pit.")
        }
    }

    /**
     * Pulls the lever beyond the grid, which raises the portcullis while the player walks out under it.
     */
    fun pullPortcullisLever(plr: Player, lever: GameObject) {
        if (!ready(plr)) return
        UndergroundPass.from(plr, LEVER_START) {
            scene(plr, listOf(
                pause(plr, 2, begin = {
                    plr.playSound(Sound.LEVER)
                    UndergroundPass.swap(lever, PULLED_LEVER, 15)
                }),
                AgilityStep(Position(2466, 9675), 2, walkingAnimation = AgilityWalk.NORMAL,
                    message = "The portcullis opens.", begin = { movePortcullis(PORTCULLIS_OPEN) }),
                AgilityStep(Position(2464, 9676), 2, walkingAnimation = AgilityWalk.NORMAL),
                AgilityStep(Position(2464, 9677), 1, walkingAnimation = AgilityWalk.NORMAL)), "You pull the lever...") {
                plr.sendMessage("The portcullis closes.")
                movePortcullis(PORTCULLIS_CLOSE)
            }
        }
    }

    private fun movePortcullis(animation: Int) =
        PORTCULLIS_TILES.forEach { UndergroundPass.objectAt(it, PORTCULLIS)?.animate(animation) }

    /**
     * The spears at [trap] stab [plr] for a tenth of their health and 1.
     */
    private fun spear(plr: Player, trap: Position) {
        UndergroundPass.objectAt(trap, SPEARS)?.animate(SPEARS_RELEASE)
        plr.speak("Ouch!")
        plr.damage(plr.health * 10 / 100 + 1)
    }

    /**
     * Looks over the odd markings and offers to disarm the spears behind them.
     */
    fun searchSpears(plr: Player, trap: GameObject) {
        plr.newDialogue().text("The markings appear to be holes in the wall...", "It's a trap!")
            .options("Yes, I'll give it a go.", { disarmSpears(it, trap) }, "No thanks, I'll leave it alone.", { })
            .title("Do you want to try and disarm it?").open()
    }

    /**
     * Tries the spears' catch: a success walks the player two tiles past them, a failure sets them off.
     */
    private fun disarmSpears(plr: Player, trap: GameObject) {
        plr.overlays.closeWindows()
        if (!ready(plr)) return
        val pick = pause(plr, 2, animation = PICK, begin = { plr.playSound(Sound.LOCKEDDOOR) })
        val message = "You try to disarm the trap..."
        if (!succeeds(plr.thieving.level, 110, 320)) {
            scene(plr, listOf(pick), message) {
                plr.sendMessage("...and fail, activating the trap!")
                spear(plr, trap.position)
            }
            return
        }
        val past = plr.position.translate(if (plr.position.x > trap.position.x) -2 else 2, 0)
        scene(plr, listOf(pick, AgilityStep(past, 2, walkingAnimation = AgilityWalk.NORMAL,
            message = "...and succeed, you quickly walk past.")), message)
    }

    /**
     * Looks over a flat rock, which can't be disarmed.
     */
    fun searchFlatRock(plr: Player) {
        plr.newDialogue().text("The rock appears to move slightly as you touch it...", "It's a trap!",
            "You don't see any way to disarm it,", "maybe you can find a way to cross over it...").open()
    }

    /**
     * Lays a plank over a flat rock and walks across it to the far side. The plank is picked up again.
     */
    fun plankFlatRock(plr: Player, rock: GameObject) {
        if (!ready(plr)) return
        val across = when {
            plr.position.y > rock.position.y -> rock.position.translate(0, -1)
            plr.position.y < rock.position.y -> rock.position.translate(0, 1)
            plr.position.x > rock.position.x -> rock.position.translate(-1, 0)
            else -> rock.position.translate(1, 0)
        }
        val sideways = across.y == rock.position.y
        scene(plr, listOf(
            pause(plr, 2, animation = PUT_DOWN, begin = { plr.playSound(Sound.PUT_DOWN) }),
            AgilityStep(across, maxOf(1, plr.position.computeLongestDistance(across)),
                walkingAnimation = AgilityWalk.NORMAL, message = "...and quickly walk over.", begin = {
                    UndergroundPass.swap(rock, LAID_PLANK, 5, ObjectType.GROUND_DECORATION,
                        if (sideways) ObjectDirection.NORTH else ObjectDirection.WEST)
                })), "You place the plank across the flat rock...")
    }

    /**
     * Looks over the flat rock under the hanging log and offers to disarm it.
     */
    fun searchLogTrap(plr: Player) {
        plr.newDialogue().text("The rock appears to move slightly as you touch it...", "It's a trap!")
            .options("Yes, I'll give it a go.", { disarmLogTrap(it) }, "No thanks, I'll leave it alone.", { })
            .title("Do you want to try and disarm it?").open()
    }

    /**
     * Tries the log trap's catch and retrieves the first orb while it is still needed for the story.
     */
    private fun disarmLogTrap(plr: Player) {
        plr.overlays.closeWindows()
        if (!ready(plr)) return
        val pick = pause(plr, 2, animation = PICK, begin = { plr.playSound(Sound.LOCKEDDOOR) })
        val message = "You try to disarm the trap..."
        if (succeeds(plr.thieving.level, 110, 320)) {
            scene(plr, listOf(pick), message) {
                val quest = UndergroundPassQuest
                val orb = PassObstacles.ORBS.first
                if (quest.stage(plr) == quest.BRIDGE_CROSSED && !quest.has(plr, quest.orbFlag(orb)) &&
                    quest.give(plr, orb)) {
                    plr.sendMessage("...and succeed long enough to take the orb.")
                } else {
                    plr.sendMessage("...and succeed, you hear it resetting after a few seconds.")
                }
            }
        } else {
            scene(plr, listOf(pick) + logSwing(plr, "...and fail, activating the trap!"), message) { stun(plr) }
        }
    }

    /**
     * Reaching for the orb of light sets the log trap off.
     */
    fun swingLog(plr: Player) {
        if (ready(plr)) scene(plr, logSwing(plr, null)) { stun(plr) }
    }

    /**
     * The hanging log swings into [plr] beside its rock, throwing them five tiles east.
     */
    private fun logSwing(plr: Player, message: String?): List<AgilityStep> {
        val start = LOG_ROCK.translate(1, 0)
        val distance = plr.position.computeLongestDistance(start)
        val walk = if (distance == 0) pause(plr, 1, message)
        else AgilityStep(start, distance, walkingAnimation = AgilityWalk.NORMAL, message = message)
        return listOf(walk, AgilityStep(start.translate(5, 0), 3, animation = BLOWN_BACK, moveStart = 20, moveEnd = 80,
            begin = { UndergroundPass.objectAt(LOG, HANGING_LOG)?.animate(LOG_RELEASE) }))
    }

    /**
     * Leaves [plr] stunned where the log threw them, for 5 damage, or a fifth of their health if that is less.
     */
    private fun stun(plr: Player) {
        plr.animation(Animation(STUNNED))
        plr.graphic(Graphic(STUNNED_BIRDS, 124))
        plr.playSound(Sound.STUNNED)
        plr.damage(minOf(5, plr.health * 20 / 100))
    }
}

/**
 * Sets off the traps a player walks onto in the pass's first caves.
 *
 * @author TheLining
 */
object PassAreaListener : PlayerAreaListener() {
    override fun computeLocatables(): ImmutableSet<Locatable> =
        ImmutableSet.of(Region(38, 151), Region(37, 151), Region(33, 72), Region(36, 153), Region(36, 154))
    override fun enter(plr: Player) {}
    override fun exit(plr: Player) {}
    override fun process(plr: Player) {
        PassTraps.process(plr)
        PassQuestScenes.tick(plr)
        val quest = UndergroundPassQuest
        if (quest.stage(plr) == quest.CAVERN_ENTERED && !quest.has(plr, quest.KOFTIK_INSANE) &&
            (plr.position == Position(2336, 9794) || plr.position == Position(2305, 9915))) {
            quest.mark(plr, quest.KOFTIK_INSANE)
            plr.newDialogue().npc(975, "Is that you? The voices won't leave me alone.",
                "The dwarves are camped here. Perhaps they can help.").open()
        }
    }
}
