// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.legendsQuest

import api.predef.agility
import api.predef.crafting
import api.predef.hitpoints
import api.predef.ext.addItem
import api.predef.ext.addObject
import api.predef.ext.removeObject
import api.predef.ext.scheduleOnce
import api.predef.rand
import game.content.legendsQuest.LegendsQuest as Quest
import game.obj.entrances.Entrances
import game.skill.Skills
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject

/**
 * The public bravery, winch, ledge and heart crystal trials in the Viyeldi caves.
 *
 * @author lare96
 */
object ViyeldiCaves {
    const val SNAKE_WEED = 1526
    const val ARDRIGAL = 1528
    const val SNAKEWEED_MIXTURE = 737
    const val ARDRIGAL_MIXTURE = 738
    const val BRAVERY_POTION = 739
    const val BLUE_HAT = 740
    const val HEART = 744
    const val GLOWING_HEART = 745
    const val ROPE = 954
    const val WINCH = 2934
    const val WINCH_ROPE = 2935
    const val ROPE_UP = 2958
    const val MOSSY_ROCK = 2965
    const val FURNACE = 2966
    const val RECESS = 2969
    const val FILLED_RECESS = 2970
    const val BARRIER = 2971
    const val BOULDER = 939
    const val DESCEND = "Yes, I'll shimmy down the rope into possible doom."
    const val DRINK = "Yes, I'll bravely drink the bravery potion."
    const val LEDGE = "Yes, I can think of nothing more exciting!"
    const val CLIMB_ROCKS = "Yes, I want to climb over the rocks."
    val lowerCave = Area.of(2368, 4672, 2431, 4735, 0)
    val pieces = mapOf(936 to 741, 937 to 742, 938 to 743)
    private val lowerLanding = Position(2377, 4712)
    private const val TIED_ROPE = 1 shl 24
    private const val BRAVE = 1 shl 25
    private const val PIECE_SHIFT = 26
    private const val ALL_PIECES = 7 shl PIECE_SHIFT
    private const val HEART_PLACED = Int.MIN_VALUE

    fun hasRope(player: Player) = Quest.flags(player) and TIED_ROPE != 0

    fun brave(player: Player) = Quest.flags(player) and BRAVE != 0

    fun crystalPlaced(player: Player) = Quest.flags(player) and HEART_PLACED != 0

    fun piecePlaced(player: Player, item: Int) = Quest.flags(player) and (1 shl (PIECE_SHIFT + item - 741)) != 0

    fun mix(player: Player, herb: Int, mixture: Int, result: Int) {
        if (player.inventory.updateAll(listOf(Item(result)), listOf(Item(herb), Item(mixture)))) {
            player.animation(Animation(363))
            player.sendMessage(if (result == BRAVERY_POTION) "You brew a pungent bravery potion."
                               else "You mix the herb into the water.")
        }
    }

    fun drink(player: Player) {
        player.newDialogue().text("The bravery potion bubbles and smells of burnt oranges.")
            .options(DRINK, {
                if (LegendsWater.replace(it, BRAVERY_POTION, LegendsWater.VIAL)) {
                    Quest.flags(it, Quest.flags(it) or BRAVE)
                    it.sendMessage("You bravely drink the potion and wait. You feel quite well.")
                }
            }, "I'll wait a little longer.", {}).open()
    }

    fun tieRope(player: Player, winch: GameObject) {
        if (!hasRope(player)) {
            if (!player.inventory.remove(Item(ROPE))) return
            Quest.flags(player, Quest.flags(player) or TIED_ROPE)
            player.sendMessage("You fasten a rope to the winch.")
        }
        if (winch.id == WINCH) Entrances.replace(winch, WINCH_ROPE, 30)
    }

    fun searchWinch(player: Player, winch: GameObject) {
        if (hasRope(player)) tieRope(player, winch) else player.sendMessage("A rope would make the winch usable.")
    }

    fun descend(player: Player) {
        player.newDialogue().text("The rope leads into a very dark hole.")
            .options(DESCEND, {
                when {
                    !hasRope(it) -> it.sendMessage("You need to tie your own rope to the winch.")
                    !brave(it) -> it.sendMessage("Fear grips you as you approach the hole. You cannot climb down.")
                    else -> Entrances.travel(it, lowerLanding,
                        "You prepare to climb down the rope.", delay = 3, animation = 828) { p ->
                        if (!Skills.success(120, 250, p.agility.level)) {
                            p.sendMessage("You lose your grip and tumble onto the ledge.")
                            p.damage(p.hitpoints.staticLevel / 3)
                        }
                        if (p.isAlive) {
                            Quest.advance(p, Quest.LEARNED_ABOUT_SOURCE, Quest.ENTERED_LOWER_CAVE)
                            if (crystalPlaced(p) && Quest.advance(p, Quest.ENTERED_LOWER_CAVE, Quest.ASSEMBLED_CRYSTAL))
                                Quest.advance(p, Quest.ASSEMBLED_CRYSTAL, Quest.PLACED_CRYSTAL)
                        }
                    }
                }
            }, "No, I've had second thoughts.", {}).open()
    }

    fun climb(player: Player, rock: GameObject) {
        val at = rock.position
        val here = player.position
        val id = rock.id
        val forward = when (id) {
            2959, 2960, 2962 -> here.x <= at.x && here.y <= at.y
            2961 -> here.y <= at.y
            2963, 2964 -> here.y >= at.y
            else -> return
        }
        val destination = when (id) {
            2959 -> at.translate(if (forward) 1 else -1, 0)
            2960 -> at.translate(if (forward) 1 else 0, if (forward) 0 else -1)
            2961 -> at.translate(0, if (forward) 1 else -1)
            2962 -> at.translate(if (forward) 1 else 0, if (forward) 0 else -1)
            else -> at.translate(0, if (forward) -1 else 1)
        }
        val risky = when (id) {
            2959 -> !forward
            else -> forward
        }
        fun cross(plr: Player) {
            if (plr.position != here || rock.state != EntityState.ACTIVE) return
            if (risky && !Skills.success(110, 250, plr.agility.level)) {
                plr.sendMessage("You slip and hurt yourself on the rocks.")
                plr.damage(rand(1, 10))
            } else Entrances.travel(plr, destination, "You climb carefully over the rocks.", delay = 1)
        }
        if (!risky) {
            cross(player)
        } else {
            val answer = if (id >= 2962) CLIMB_ROCKS else LEDGE
            player.newDialogue().text("The path is narrow, with a steep drop beside it.")
                .options(answer, ::cross, "No, I've changed my mind.", {}).open()
        }
    }

    fun takePiece(player: Player, npc: Npc) {
        val piece = pieces[npc.id] ?: return
        if (npc.position !in lowerCave || crystalPlaced(player) || piecePlaced(player, piece) ||
            listOf(piece, HEART, GLOWING_HEART).any { Quest.owns(player, it) }) return
        if (!player.inventory.add(Item(piece))) {
            player.world.addItem(piece, position = npc.position, plr = player)
        }
        player.sendMessage("A piece of a heart crystal appears as the ancient warrior falls.")
    }

    fun placePiece(player: Player, id: Int) {
        if (player.crafting.level < 50) {
            player.sendMessage("You need level 50 Crafting to use the furnace.")
            return
        }
        if (id !in pieces.values || crystalPlaced(player) || piecePlaced(player, id) ||
            Quest.owns(player, HEART) || Quest.owns(player, GLOWING_HEART)) return
        val updated = Quest.flags(player) or (1 shl (PIECE_SHIFT + id - 741))
        val complete = updated and ALL_PIECES == ALL_PIECES
        val result = if (complete) listOf(Item(HEART)) else emptyList()
        if (player.inventory.updateAll(result, listOf(Item(id)))) {
            Quest.flags(player, if (complete) updated and ALL_PIECES.inv() else updated)
            player.animation(Animation(899))
            player.sendMessage(if (complete) "The furnace fuses the pieces into a heart crystal."
                               else "You set a piece into the furnace's compartment.")
            if (complete) Quest.advance(player, Quest.ENTERED_LOWER_CAVE, Quest.ASSEMBLED_CRYSTAL)
        }
    }

    fun glow(player: Player) {
        if (LegendsWater.replace(player, HEART, GLOWING_HEART)) player.sendMessage("The crystal begins to glow.")
    }

    fun recess(player: Player, obj: GameObject) {
        if (crystalPlaced(player)) return
        if (player.inventory.remove(Item(GLOWING_HEART))) {
            Quest.flags(player, Quest.flags(player) or HEART_PLACED)
            Quest.advance(player, Quest.ASSEMBLED_CRYSTAL, Quest.PLACED_CRYSTAL)
            Entrances.replace(obj, FILLED_RECESS, 15)
            player.sendMessage("The glowing crystal slots into the recess. You hear a snap from the barrier.")
        }
    }

    fun passBarrier(player: Player, obj: GameObject) {
        if (!crystalPlaced(player)) {
            player.sendMessage("A magical force holds you back. There is a recess beside the barrier.")
            return
        }
        val destination = Position(2421, if (player.position.y > obj.position.y) 4690 else 4691)
        Entrances.travel(player, destination, "You step through the shimmering field.", delay = 1)
    }

    fun revealSpring(player: Player, boulder: Npc) {
        val spring = player.world.addObject(LegendsWater.SPRING, boulder.position, plr = player)
        player.world.scheduleOnce(30) { player.world.removeObject(spring) }
        player.animation(Animation(810))
        player.sendMessage("You push the boulder aside and reveal a spring of sacred water.")
    }
}
