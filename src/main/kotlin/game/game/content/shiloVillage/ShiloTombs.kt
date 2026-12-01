package game.content.shiloVillage

import api.predef.agility
import api.predef.crafting

import api.predef.ext.addObject
import api.predef.ext.removeObject
import api.predef.ext.scheduleOnce
import game.obj.doors.QuestDoors
import game.obj.entrances.Entrances
import game.skill.Skills
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType
import game.content.shiloVillage.ShiloVillage as Quest

/**
 * Public passages through both tombs and the personal steps that qualify a player for Nazastarool.
 *
 * @author lare96
 */
object ShiloTombs {
    const val CAIRN_ROCKS = 2231
    const val BERVIRIUS_ROCKS = 2234
    const val BERVIRIUS_DOLMEN = 2235
    const val BERVIRIUS_EXIT = 2236
    const val PALM = 2237
    const val TOMB_ROCKS = 2257
    const val RASH_DOLMEN = 2258
    const val BROKEN_CART = 2216
    const val CROSS_CART = "Yes, I am very nimble and agile!"
    const val ENTER_BERVIRIUS = "Yes Please, I can think of nothing nicer!"
    const val OPEN_TOMB = "Open the tomb doors."

    val berviriusRocks = Position(2762, 2990)
    val berviriusDolmen = Position(2766, 9364)
    val berviriusExit = Position(2765, 9376)
    val cairnRock = Position(2794, 2979)
    val cairnReturn = Position(2792, 2979)
    val cairnLanding = Position(2790, 2979)
    val cairnMainland = Position(2796, 2979)
    val hiddenPalm = Position(2916, 3092)
    val hillsideDoor = Position(2917, 3090)
    val tombExit = Position(2929, 9527)
    val ancientGate = Position(2929, 9516)
    val upperRocks = Position(2928, 9515)
    val lowerRocks = Position(2929, 9511)
    val innerDoor = Position(2892, 9480)
    val dolmen = Position(2892, 9487)
    val otherDolmen = Position(2892, 9504)
    val hillsideDoors = 2240..2241
    val tombExitDoors = 2242..2243
    val skeletalDoors = 2246..2250
    val ancientGates = 2255..2256

    val outside = Position(2916, 3094)
    private val landing = Position(2929, 9525)
    private const val PAPYRUS = 970
    private const val CHARCOAL = 973

    fun inBervirius(position: Position) = position.x in 2752..2815 && position.y in 9344..9407
    fun inRashiliyia(position: Position) = position.x in 2880..2943 && position.y in 9472..9535

    fun climbCairn(player: Player, rock: GameObject) {
        if (player.x == rock.x) {
            player.sendMessage("You can't climb the rocks from here.")
            return
        }
        val climbingWest = player.x > rock.x
        if (climbingWest && player.agility.level < 15) {
            player.sendMessage("You need level 15 Agility to climb these rocks.")
            return
        }
        val landing = if (climbingWest) cairnLanding else cairnMainland
        val destination = landing.translate(0, rock.y - landing.y)
        Entrances.sequence(player, { player.animation(Animation(737)) }, null, {
            if (Skills.success(125, 250, player.agility.level)) {
                player.move(destination)
                player.agility.addExperience(1.0)
            } else {
                player.sendMessage("You fall and hurt yourself.")
                player.damage(2 * (player.health * 5 / 100 + 1))
            }
        })
    }

    fun enterBervirius(player: Player) {
        if (Quest.stage(player) == Quest.LEFT_TEMPLE && Quest.hasClue(player, Quest.Clue.TATTERED)) {
            Quest.advance(player, Quest.ENTERED_BERVIRIUS)
        }
    }

    fun searchBervirius(player: Player) {
        if (Quest.complete(player)) {
            player.sendMessage("There is nothing new about the dolmen.")
            return
        }
        val messages = ArrayList<String>()
        val inventory = player.inventory
        if (listOf(Quest.POMMEL, Quest.IVORY, Quest.BEADS).none { Quest.owns(player, it) } && inventory.add(Quest.POMMEL)) {
            messages += "You take an ivory pommel from a rusted sword."
        }
        if (!Quest.owns(player, Quest.CRYSTAL) && inventory.add(Quest.CRYSTAL)) {
            messages += "You find a crystal that glints in the lamplight."
        }
        if (!Quest.owns(player, Quest.NOTES)) {
            if (!Quest.hasClue(player, Quest.Clue.NOTES)) {
                if (inventory.add(Quest.NOTES)) {
                    Quest.record(player, Quest.Clue.NOTES)
                    messages += "You copy the markings on some scraps of papyrus beside the dolmen."
                }
            } else if (inventory.contains(PAPYRUS) && inventory.contains(CHARCOAL)) {
                inventory.remove(PAPYRUS)
                inventory.add(Quest.NOTES)
                messages += "You copy the markings again with your papyrus and charcoal."
            } else {
                messages += "You need papyrus and charcoal to make another copy of the inscription."
            }
        }
        if (messages.isEmpty()) messages += "Two crossed palm trees are carved into the dolmen."
        player.newDialogue().text(*messages.toTypedArray()).open()
    }

    fun revealDoor(player: Player) {
        val world = player.world
        val blockers = listOf(2244 to hillsideDoor, 2245 to hillsideDoor.translate(-1, 0)).mapNotNull { (id, tile) ->
            world.objects.findAll(tile).filter { it.id == id }.findFirst().orElse(null)
        }
        if (blockers.size != 2) {
            player.sendMessage("The palm trees have already been pulled apart.")
            return
        }
        val opened = ArrayList<GameObject>(2)
        for (blocker in blockers) {
            world.removeObject(blocker)
            opened += world.addObject(blocker.id - 4, blocker.position, blocker.objectType, blocker.direction)
        }
        world.scheduleOnce(50) {
            for ((door, blocker) in opened.zip(blockers)) {
                if (world.removeObject(door)) world.addObject(blocker.id, blocker.position, blocker.objectType, blocker.direction)
            }
        }
        player.sendMessage("You part the foliage and uncover an ancient doorway.")
    }

    fun inspectDoor(player: Player) {
        if (Quest.stage(player) == Quest.ENTERED_BERVIRIUS) Quest.record(player, Quest.Clue.DOOR)
        player.newDialogue().text("The doors are set into the hillside. Their lock is made of bone.").open()
    }

    fun enterRashiliyia(player: Player, withKey: Boolean) {
        if (withKey && player.inventory.contains(Quest.KEY) && Quest.stage(player) == Quest.ENTERED_BERVIRIUS) {
            Quest.advance(player, Quest.KEY_USED)
            player.sendMessage("You turn the bone key and the ancient doors creak open.")
        }
        player.move(landing)
        player.sendMessage("You enter a winding tunnel, with an ancient gate ahead.")
    }

    fun exitRashiliyia(player: Player) {
        player.move(outside)
        player.sendMessage("You step out into the warm jungle air.")
    }

    fun ancientGate(player: Player) {
        val fromNorth = player.y > ancientGate.y
        if (fromNorth && Quest.stage(player) == Quest.KEY_USED && Quest.wearingBeads(player)) {
            Quest.advance(player, Quest.ENTERED_WITH_BEADS)
            player.sendMessage("Your Beads of the Dead begin to glow.")
        }
        player.move(Position(2929, if (fromNorth) 9516 else 9518))
    }

    fun climbTombRocks(player: Player) {
        val down = player.y >= 9513
        val failed = !Skills.success(125, 250, player.agility.level)
        player.sendMessage(if (down) "You pick your way down the rocks." else "You clamber up the rocks.")
        player.animation(Animation(737))
        player.move(if (down || failed) Position(2928, 9511) else Position(2929, 9516))
        if (failed) player.damage(1) else player.agility.addExperience(1.0)
    }

    fun offerBone(player: Player, door: GameObject, slot: Int) {
        if (Quest.stage(player) != Quest.ENTERED_WITH_BEADS || !Quest.wearingBeads(player)) {
            player.sendMessage("You cannot fit a bone into the door right now.")
            return
        }
        val before = Quest.bonesOffered(player)
        if (before >= 3 || !player.inventory.contains(slot, Quest.BONES) ||
            !player.inventory.remove(slot, Item(Quest.BONES))) return
        player.animation(Animation(832))
        val count = before + 1
        Quest.setBonesOffered(player, count)
        when (count) {
            1 -> player.sendMessage("The bone fits. Two recesses remain.")
            2 -> player.sendMessage("The second bone fits. One recess remains.")
            else -> {
                Quest.advance(player, Quest.OFFERED_BONES)
                player.sendMessage("The last bone fits. The skeletal figures turn and push open the doors.")
                QuestDoors.cross(player, door)
            }
        }
    }

    fun brokenCart(player: Player, cart: GameObject, search: Boolean) {
        if (!search) {
            player.newDialogue().text("A broken cart has been placed across the road.").open()
        } else if (player.x <= cart.x) {
            player.sendMessage("You climb over the cart.")
            player.move(cart.position.translate(3, 1))
        } else {
            player.newDialogue().text("The cart blocks the road, but you could climb over it.")
                .options(CROSS_CART, {
                    it.overlays.closeWindows()
                    it.move(cart.position.translate(-1, 1))
                }, "I'll stay here.", { it.overlays.closeWindows() }).open()
        }
    }
}
