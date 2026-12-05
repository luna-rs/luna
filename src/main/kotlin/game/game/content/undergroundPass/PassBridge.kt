package game.content.undergroundPass

import api.predef.*
import api.predef.ext.*
import game.content.undergroundPass.UndergroundPass.pause
import game.content.undergroundPass.UndergroundPass.ready
import game.content.undergroundPass.UndergroundPass.scene
import game.content.undergroundPass.UndergroundPass.succeeds
import game.player.Sound
import game.skill.agility.AgilitySound
import game.skill.agility.AgilityStep
import game.skill.agility.AgilityWalk
import io.luna.game.model.LocalProjectile
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.`object`.GameObject

/**
 * The raised bridge near the entrance and the rope swing over the pit beyond it. The bridge drops for a burning arrow
 * shot through its guide rope from the north chamber, and for the lever on its far side; the pit is swung across on a
 * rope tied to the rock, and swung back over on the rope that hangs there.
 *
 * @author TheLining
 */
object PassBridge {

    const val GUIDE_ROPE = 3340
    const val LEVER = 3241
    const val FIRE = 2732
    const val ROPE_ROCK = 2276
    const val ROPE_ROCK_END = 2275
    const val ROPE_SWING = 2274
    const val KOFTIK = 973

    private const val RAISED_BRIDGE = 3239
    private const val FALLING_BRIDGE = 3240
    private const val PULLED_LEVER = 3242
    private const val TIED_ROCK = 2273

    private const val FIRE_BOW = 426
    private const val PULL_LEVER = 798
    private const val THROW_ROPE = 775
    private const val SWING = 751
    private const val SWINGING_ROPE = 497
    private const val BURNING_ARROW = 17

    /**
     * Each arrow with its cloth-wrapped and its burning form.
     */
    val ARROWS = mapOf(882 to 598, 884 to 2532, 886 to 2534, 888 to 2536, 890 to 2538, 892 to 2540)
    val LIT = mapOf(598 to 942, 2532 to 2533, 2534 to 2535, 2536 to 2537, 2538 to 2539, 2540 to 2541)

    /**
     * How far off the guide rope can be shot at: it hangs across the chasm from the chamber it is shot from.
     */
    val IN_RANGE = InteractionPolicy(InteractionType.DISTANCE, 9)

    private val BRIDGE = Position(2443, 9716)
    private val BRIDGE_EAST = Position(2447, 9716)
    private val BRIDGE_WEST = Position(2442, 9716)

    /**
     * The run from the north chamber round to the bridge's east end.
     */
    private val RUN_TO_BRIDGE = listOf(Position(2454, 9723), Position(2455, 9723), Position(2455, 9717),
        Position(2454, 9716), BRIDGE_EAST)

    /**
     * The rock's start tile and both landings: east over the pit from the rock, west back over it on the swing.
     */
    private val ROCK_START = Position(2462, 9699)
    private val ROCK_LANDING = Position(2466, 9699)
    private val SWING_START = Position(2465, 9692)
    private val SWING_LANDING = Position(2460, 9692)

    private var rockFree = 0L
    private var swingFree = 0L

    /**
     * Wraps the damp cloth round one of [arrow].
     */
    fun wrapArrow(plr: Player, arrow: Int) {
        val wrapped = ARROWS[arrow] ?: return
        if (!plr.inventory.contains(wrapped) && plr.inventory.computeRemainingSize() == 0 &&
            plr.inventory.computeAmountForId(arrow) > 1) {
            plr.sendMessage("You don't have space to do that.")
            return
        }
        if (!plr.inventory.remove(Item(UndergroundPass.DAMP_CLOTH)) || !plr.inventory.remove(Item(arrow))) return
        plr.inventory.add(Item(wrapped))
        plr.sendMessage("You wrap the damp cloth around the arrow head.")
    }

    /**
     * Lights one cloth-wrapped [arrow] at a fire.
     */
    fun lightArrow(plr: Player, arrow: Int) {
        val lit = LIT[arrow] ?: return
        if (!plr.inventory.contains(lit) && plr.inventory.computeRemainingSize() == 0 &&
            plr.inventory.computeAmountForId(arrow) > 1) return
        if (!plr.inventory.remove(Item(arrow))) return
        plr.inventory.add(Item(lit))
        plr.sendMessage("You light the cloth wrapped arrow head.")
    }

    /**
     * Koftik hands over the damp cloth he found by the bridge to anyone not carrying one.
     */
    fun talkToKoftik(plr: Player) {
        val talk = plr.newDialogue().player("Hi Koftik.")
        if (!plr.inventory.contains(UndergroundPass.DAMP_CLOTH)) {
            talk.npc(KOFTIK, "Hi - I found this cloth amongst the charred",
                "remains of some arrows, perhaps you need it?")
                .give(Item(UndergroundPass.DAMP_CLOTH), "Koftik gives you a damp cloth.", true)
        }
        talk.open()
    }

    /**
     * Fires the wielded bow's burning arrow at the guide rope. A hit drops the bridge, and the player runs round and
     * across it.
     */
    fun fireAtRope(plr: Player, rope: GameObject) {
        if (!ready(plr)) return
        if (plr.position.x < rope.position.x) {
            plr.sendMessage("You don't need to shoot the bridge from this side.")
            return
        }
        if (plr.position.y < 9720) {
            plr.sendMessage("You can't get a clear shot from here.")
            return
        }
        val bow = plr.equipment[Equipment.WEAPON]?.itemDef?.name?.lowercase()
        if (bow == null || !bow.contains("bow") || bow.contains("crossbow")) {
            plr.sendMessage("You'll need to equip a bow before you can fire arrows at the rope.")
            return
        }
        val arrow = plr.equipment[Equipment.AMMUNITION]
        if (arrow == null || arrow.id !in LIT.values) {
            plr.sendMessage("You need something to fire that will make the bridge drop.")
            return
        }
        plr.walking.clear()
        plr.face(rope.position)
        val shot = pause(plr, 2, animation = FIRE_BOW, begin = {
            plr.equipment.remove(Item(arrow.id))
            LocalProjectile.followPath(world.context).setSourcePosition(plr.position).setTargetPosition(rope.position)
                .setId(BURNING_ARROW).setStartHeight(40).setEndHeight(36).setTiming(41, 71).setInitialSlope(15)
                .build().display()
        })
        val message = "You fire your arrow at the rope supporting the bridge..."
        if (!succeeds(plr.ranged.level, 90, 300)) {
            scene(plr, listOf(shot), message) { plr.sendMessage("The arrow just misses the rope.") }
            return
        }
        val steps = mutableListOf(shot)
        var here = plr.position
        RUN_TO_BRIDGE.forEachIndexed { index, tile ->
            val ticks = here.computeLongestDistance(tile)
            if (ticks > 0) {
                steps += AgilityStep(tile, ticks, walkingAnimation = AgilityWalk.NORMAL,
                    message = if (index == 0) "The arrow impales the rope support." else null)
            }
            here = tile
        }
        steps += AgilityStep(BRIDGE_WEST, 4, jump = true, message = "The bridge falls.", begin = {
            plr.sendMessage("You rush across the bridge.")
            lowerBridge(8)
        })
        scene(plr, steps, message) {
            UndergroundPassQuest.advance(plr, UndergroundPassQuest.KOFTIK_MET, UndergroundPassQuest.BRIDGE_CROSSED)
        }
    }

    /**
     * Pulls the lever on the bridge's far side, which lowers it for the walk back over.
     */
    fun pullLever(plr: Player, lever: GameObject) {
        if (!ready(plr)) return
        plr.walking.clear()
        val wait = Position(2439, 9715)
        val edge = Position(2440, 9716)
        scene(plr, listOf(
            pause(plr, 1, animation = PULL_LEVER, begin = {
                plr.playSound(Sound.LEVER)
                UndergroundPass.swap(lever, PULLED_LEVER, 4)
            }),
            AgilityStep(wait, maxOf(1, plr.position.computeLongestDistance(wait)),
                walkingAnimation = AgilityWalk.NORMAL),
            AgilityStep(wait, 2, jump = true),
            AgilityStep(edge, 1, walkingAnimation = AgilityWalk.NORMAL),
            AgilityStep(edge, 1, jump = true, begin = { lowerBridge(5) }),
            AgilityStep(BRIDGE_WEST, 2, walkingAnimation = AgilityWalk.NORMAL),
            AgilityStep(BRIDGE_EAST, 1, jump = true)), "You pull the old lever...") {
            plr.sendMessage("You cross the lowered bridge.")
        }
    }

    /**
     * Stands the falling bridge in the raised one's place for [ticks].
     */
    private fun lowerBridge(ticks: Int) {
        UndergroundPass.objectAt(BRIDGE, RAISED_BRIDGE)?.let { UndergroundPass.swap(it, FALLING_BRIDGE, ticks) }
    }

    /**
     * Ties a rope to the rock and swings east over the pit. The rope is lost either way, and a miss drops the player
     * into the crevasse.
     */
    fun swingFromRock(plr: Player) {
        if (!ready(plr) || !plr.inventory.contains(UndergroundPass.ROPE)) return
        val rock = UndergroundPass.objectAt(Position(2460, 9699), ROPE_ROCK) ?: return
        if (plr.position.computeLongestDistance(ROCK_START) > 6) return
        UndergroundPass.from(plr, ROCK_START) {
            if (rockFree >= world.currentTick) {
                plr.newDialogue().text("The rock is being used.").open()
                return@from
            }
            if (!plr.inventory.remove(Item(UndergroundPass.ROPE))) return@from
            rockFree = world.currentTick + 6
            plr.face(ROCK_LANDING)
            var tied: GameObject? = null
            val tie = pause(plr, 3, animation = THROW_ROPE, begin = { tied = UndergroundPass.swap(rock, TIED_ROCK, 6) })
            val message = "You tie the rope to the rock..."
            if (!succeeds(plr.agility.level, 100, 410)) {
                scene(plr, listOf(tie, AgilityStep(UndergroundPass.CREVASSE, 2, jump = true,
                    message = "You try to swing but fall in to the darkness.")), message) {
                    plr.speak("Aargh!")
                    plr.damage(plr.health * 15 / 100 + 1)
                    plr.sendMessage("You've lost your rope.")
                }
                return@from
            }
            scene(plr, listOf(tie,
                AgilityStep(ROCK_LANDING, 3, animation = SWING, moveStart = 45, moveEnd = 70,
                    sounds = listOf(AgilitySound(Sound.SWING_ACROSS)), begin = { tied?.animate(SWINGING_ROPE) }),
                AgilityStep(ROCK_LANDING, 2, jump = true, message = "You skillfully swing across.",
                    begin = { plr.sendMessage("The rope gets tangled in some stalagmites.") })), message) {
                plr.sendMessage("You've lost your rope.")
            }
        }
    }

    /**
     * Swings back west over the pit on the rope left hanging on its far side.
     */
    fun swingBack(plr: Player, swing: GameObject) {
        if (!ready(plr)) return
        if (plr.position.x < SWING_START.x - 1) {
            plr.sendMessage("You cannot do that from here.")
            return
        }
        UndergroundPass.from(plr, SWING_START) {
            if (swingFree >= world.currentTick) {
                plr.newDialogue().text("The rope swing is being used").open()
                return@from
            }
            swingFree = world.currentTick + 4
            plr.face(SWING_LANDING)
            scene(plr, listOf(
                pause(plr, 1),
                AgilityStep(SWING_LANDING, 3, animation = SWING, moveStart = 45, moveEnd = 70,
                    sounds = listOf(AgilitySound(Sound.SWING_ACROSS)), begin = { swing.animate(SWINGING_ROPE) }))) {
                plr.sendMessage("You skillfully swing across.")
            }
        }
    }
}
