package game.content.undergroundPass

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.undergroundPass.UndergroundPassQuest as Quest
import game.content.undergroundPass.UndergroundPass.pause
import game.content.undergroundPass.UndergroundPass.ready
import game.content.undergroundPass.UndergroundPass.scene
import game.obj.doors.DoorPassageAction
import game.obj.doors.DoorType
import game.player.Sound
import game.skill.agility.AgilityStep
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.`object`.GameObject

/**
 * The pass's cages and the things that are only searched or read: the slaves' cage doors, the unicorn's cage, the
 * food crate, the stone tablets, the well of blood's inscription, the soulless cages, Iban's tomb, the sealed chest
 * and the way out past Koftik.
 *
 * @author TheLining
 */
object PassScenery {

    const val CAGE_DOOR = 3266
    const val UNICORN_CAGE = 3267
    const val LOCKED_CAGE_DOOR = 3268
    const val SMASHED_CAGE = 3308
    const val FOOD_CRATE = 3360
    const val WELL_OF_BLOOD = 3305
    const val SOULLESS_CAGE = 3351
    const val SOULLESS_CAGE_2 = 3352
    const val TOMB_LEFT = 3353
    const val TOMB_RIGHT = 3354
    const val SEALED_CHEST = 3274
    const val LAST_EXIT = 3224
    const val BOULDER = 986
    const val KOFTIK_AT_GRID = 974
    const val KOFTIK_AT_EXIT = 976

    private const val OPEN_CAGE_DOOR = 3269
    private const val CLAW = 187
    private const val STONE = 3023
    private const val SCROLL = 1136

    private val ENTRANCE_CAVE = Position(2481, 9717)

    /**
     * Whether a player has taken the food from the crate under the well.
     */
    private var Player.searchedFoodCrate by Attr.boolean().persist("underground_pass_food_crate")

    /**
     * Each stone tablet's verse.
     */
    val TABLETS = mapOf(
        3295 to listOf("All those who thirst for knowledge,", "Bow down to the lord.",
            "All you that crave eternal life,", "Come and meet your god.", "For no man nor beast", "can cast a spell",
            "against the wake of eternal hell."),
        3296 to listOf("Most men do live in fear of death", "that it might steal their soul.", "Some work and pray,",
            "to shield their life", "from the ravages of the cold.", "But only those who embrace the end",
            "can truly make their life extend.", "And when all hope begins to fade", "look above and use nature",
            "as your aid."),
        3297 to listOf("And now our God has given us", "one who is from our own.", "A saviour who once sat upon",
            "his father's glorious throne.", "It is in your name that we", "will lead the attack,",
            "Iban, Son of Zamorak!"),
        3298 to listOf("Here lies the sacred well,", "entrance to Iban's hell.", "He blesses all his disciples keen.",
            "'We bathe in pure evil' they yell.", "The force of darkness is strong,",
            "the wait for morning forever long.", "If a light should break the night",
            "the dark will rise to win the fight."),
        3299 to listOf("Leave this battered corpse be,", "for now he lives as spirit alone.",
            "Turn and leave, run and flee", "before the Soulless writhe and moan.", "It is the soil that shall rise",
            "to turn away the mites and flies.", "Only as flesh becomes ash,", "and wood becomes dust,",
            "will Iban's corpse embrace", "nature's eternal lust."))

    private val INSCRIPTION = listOf("", "While I sense the beating of a", "good heart I will not open.",
        "Feed me three crests of the blessed", "and the creature's remains,", "throw them to me as an offering...",
        "a gift of hatred, a token.", "Then finally rejoice as all goodness", "dies in my flames.....")

    /**
     * Picks a cage door's lock and steps through it; the door swings shut again behind the player.
     */
    private class PickLock(plr: Player, door: GameObject, private val level: Int) :
        DoorPassageAction(plr, door, DoorType(door.id, OPEN_CAGE_DOOR, null, Sound.LOCKEDDOOR, null, 3)) {

        override fun checkAccess(entering: Boolean): Boolean {
            if (mob.thieving.level < level) {
                mob.sendMessage("You need a Thieving level of $level to pick this lock.")
                return false
            }
            mob.sendMessage("You attempt to pick the lock...")
            if (rand(0, 1) == 0) {
                mob.sendMessage("You fail to pick the lock.")
                return false
            }
            mob.sendMessage("You manage to pick the lock.")
            return true
        }

        override fun onPassage(entering: Boolean) {
            mob.thieving.addExperience(3.0)
            mob.sendMessage("You walk through.")
            mob.sendMessage("The cage slams shut behind you.")
            mob.playSound(Sound.GRATE_CLOSE, 2)
        }
    }

    /**
     * Tries the lock on a cage door: any thief can try the slaves' cages, the two by the swamp need 50 Thieving.
     */
    fun pickLock(plr: Player, door: GameObject) {
        if (!ready(plr)) return
        plr.submitAction(PickLock(plr, door, if (door.id == LOCKED_CAGE_DOOR) 50 else 1))
    }

    fun searchBars(plr: Player) {
        plr.sendMessage("You search the bars...")
        plr.sendMessage("...The cage has been locked.")
    }

    /**
     * Searches the unicorn's cage for the loose railing.
     */
    fun searchUnicornCage(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(pause(plr, 3)), "You search the cage...") {
            if (plr.inventory.contains(UndergroundPass.RAILING) || !plr.inventory.add(Item(UndergroundPass.RAILING))) {
                plr.sendMessage("But find nothing.")
            } else {
                plr.sendMessage("You find a loose railing lying on the floor.")
            }
        }
    }

    fun searchSmashedCage(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(pause(plr, 3)), "You search the cage remains...") { PassQuestScenes.takeHorn(plr) }
    }

    /**
     * Searches the crate under the well, which holds food the first time.
     */
    fun searchFoodCrate(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(pause(plr, 3)), "You search the crate...") {
            if (plr.searchedFoodCrate) {
                plr.sendMessage("...but you find nothing.")
                return@scene
            }
            val food = listOf(Item(329, 2), Item(2327, 2))
            if (!plr.inventory.hasSpaceForAll(food)) {
                plr.sendMessage("You need more room in your inventory to take the food.")
                return@scene
            }
            plr.inventory.addAll(food)
            plr.searchedFoodCrate = true
            plr.sendMessage("...inside you find some food.")
        }
    }

    fun talkToBoulder(plr: Player) {
        plr.newDialogue().player("It's too heavy to move with just my hands.").open()
    }

    /**
     * Reads a stone tablet.
     */
    fun readTablet(plr: Player, tablet: GameObject) {
        val verse = TABLETS[tablet.id] ?: return
        if (!ready(plr)) return
        scene(plr, listOf(pause(plr, 2, "into the rock with bare hands, it reads...")),
            "The writing seems to have been scratched") { show(plr, STONE, STONE + 3, verse) }
    }

    /**
     * Reads the inscription on the well of blood.
     */
    fun searchWellOfBlood(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(pause(plr, 1), pause(plr, 2, "On the side you find an old inscription,",
            begin = { plr.sendMessage("It reads...") })), "You search the stone structure...") {
            if (Quest.stage(plr) == Quest.UNICORN_CRUSHED) Quest.mark(plr, Quest.INSCRIPTION_READ)
            show(plr, SCROLL, SCROLL + 3, INSCRIPTION)
        }
    }

    /**
     * Opens [window] with [lines] on its twelve lines of text, the first of them [first].
     */
    private fun show(plr: Player, window: Int, first: Int, lines: List<String>) {
        for (line in 0 until 12) plr.sendText(lines.getOrElse(line) { "" }, first + line)
        plr.overlays.open(StandardInterface(window))
    }

    /**
     * Searches a soulless prisoner's cage, and is bitten for it unless Klank's gauntlets are worn.
     */
    fun searchSoullessCage(plr: Player, cage: Int) {
        if (!ready(plr)) return
        val guarded = plr.equipment[Equipment.HANDS]?.id == PassServices.GAUNTLETS
        val steps = mutableListOf(
            pause(plr, 2),
            pause(plr, 2, "You search through the bottom of the cage..."),
            pause(plr, 2, begin = {
                plr.sendMessage(if (PassDoll.findDove(plr, cage)) "You find Iban's dove." else "...But you find nothing.")
            }))
        if (guarded) steps += pause(plr, 2, "The soulless being bites into your arm.")
        scene(plr, steps, "The man seems to be entranced.") {
            if (guarded) {
                plr.sendMessage("Klank's gauntlets protect you.")
            } else {
                plr.sendMessage("The soulless being bites into your arm.")
                plr.speak("Aaarrgghh!")
                plr.damage(10)
            }
        }
    }

    /**
     * Tries the lid of Iban's tomb, and is clawed for it.
     */
    fun searchTomb(plr: Player) {
        if (!ready(plr)) return
        scene(plr, listOf(
            pause(plr, 1),
            pause(plr, 1, "But it refuses to open."),
            pause(plr, 1, "You hear a noise from below."),
            pause(plr, 3, "Leave me be!"),
            pause(plr, 1, begin = { plr.graphic(Graphic(CLAW, 96)) })), "You try to open the lid of the tomb.") {
            plr.speak("Aaarrgghhh")
            plr.damage(10)
        }
    }

    fun openSealedChest(plr: Player) {
        plr.sendMessage("You attempt to open the chest...")
        if (!PassDoll.takeShadow(plr)) plr.sendMessage("But it's magically sealed.")
    }

    fun talkToKoftikAtGrid(plr: Player) {
        plr.newDialogue().player("Hello Koftik.").npc(KOFTIK_AT_GRID, "Hello, how's things?")
            .player("Not bad, yourself?").npc(KOFTIK_AT_GRID, "I'm good... just keeping an eye out.").open()
    }

    /**
     * Koftik leads the player from the foot of the temple platform back up to the cave by the entrance.
     */
    fun leaveWithKoftik(plr: Player) {
        if (!ready(plr)) return
        val dialogue = plr.newDialogue()
        if (Quest.stage(plr) == Quest.IBAN_DEFEATED) {
            dialogue.npc(KOFTIK_AT_EXIT, "Traveller, where am I? I can't remember a thing!")
            .player("We were losing you to Iban's influence...")
            .npc(KOFTIK_AT_EXIT, "What?..of course, the voices. ...But they've", "stopped. What happened?")
            .player("Iban's dead, I destroyed him.")
            .npc(KOFTIK_AT_EXIT, "You've done well, now we must inform the King.",
                "He'll have to send in some high mages to", "resurrect the Well of Voyage. Follow me, I'll lead",
                "you out.")
                .player("At last! I've had enough of caves.")
        } else {
            dialogue.npc(KOFTIK_AT_EXIT, "Follow me. I'll lead you back to the entrance.")
        }
        dialogue.then {
                it.overlays.closeWindows()
                if (ready(it)) {
                    scene(it, listOf(AgilityStep(ENTRANCE_CAVE, 3, jump = true)),
                        "Koftik leads you back up through the winding caverns...") {
                        it.sendMessage("...and back to the cave entrance.")
                    }
                }
            }.open()
    }
}
