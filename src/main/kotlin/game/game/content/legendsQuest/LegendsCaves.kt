// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.legendsQuest

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.agility
import api.predef.ext.addItem
import api.predef.ext.animation
import api.predef.ext.removeItem
import api.predef.ext.scheduleOnce
import api.predef.magic
import api.predef.mining
import api.predef.thieving
import game.content.legendsQuest.LegendsQuest as Quest
import game.obj.doors.QuestDoors
import game.obj.entrances.Entrances
import game.player.Animations
import game.player.book.BookInterface
import game.skill.Skills
import game.skill.magic.Magic
import game.skill.magic.chargeOrb.ChargeOrbType
import game.skill.mining.Pickaxe
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.net.client.ClientPacketValidator
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.`object`.GameObject

/**
 * Shaman cave passages, the marked wall and the Book of Binding puzzle.
 *
 * @author lare96
 */
object LegendsCaves {
    const val LOCKPICK = 1523
    const val MARKED_WALL = 2927
    const val GEM_ROCK = 2928
    const val ORB_GATE = 2930
    const val ORB_GATE_OPEN = 2931
    const val FLAME_STRAIGHT = 2908
    const val FLAME_DIAGONAL = 2909
    const val WALL = 2926
    val upperCave = Area.of(2752, 9280, 2815, 9343, 0)
    val runes = listOf(566, 558, 557, 563, 563)
    val gems = linkedMapOf(
        Position(2764, 9309) to 1609,
        Position(2771, 9303) to 1611,
        Position(2772, 9295) to 1613,
        Position(2781, 9291) to 1607,
        Position(2774, 9287) to 1601,
        Position(2767, 9289) to 1603,
        Position(2757, 9297) to 1605)
    val bookTile = Position(2765, 9297)
    private const val RUNE_SHIFT = 7
    private const val GEM_SHIFT = 12
    private const val ALL_GEMS = 127
    private var Player.bindingBook by Attr.nullableObj(GroundItem::class)

    fun runeCount(player: Player): Int = Integer.bitCount((Quest.flags(player) ushr RUNE_SHIFT) and 31)

    fun gemPlaced(player: Player, index: Int): Boolean = Quest.flags(player) and (1 shl (GEM_SHIFT + index)) != 0

    fun pickGate(player: Player, gate: GameObject) {
        if (player.thieving.level < 50 || !Quest.has(player, LOCKPICK)) {
            player.sendMessage("You need level 50 Thieving and a lockpick to pick this gate.")
            return
        }
        if (!Skills.success(0, 255, player.thieving.level)) {
            player.sendMessage("The lock resists your lockpick.")
            return
        }
        QuestDoors.cross(player, gate)
    }

    fun mineBoulder(player: Player, obj: GameObject) {
        val pickaxe = Pickaxe.computePickType(player)
        if (pickaxe == null || player.mining.level < 52) {
            player.sendMessage("You need level 52 Mining and a pickaxe to get through this rock.")
            return
        }
        val fromSouth = player.position.y < obj.position.y
        player.animation(pickaxe.animation)
        if (!Skills.success(90, 255, player.mining.level)) {
            player.mining.level -= 1
            player.sendMessage("You only succeed in scratching the rock.")
            return
        }
        if (player.inventory.add(Item(1480))) player.mining.addExperience(35.0)
        Entrances.travel(player, obj.position.translate(0, if (fromSouth) 2 else -1),
            "You smash the boulder and slip through the gap.", delay = 2)
    }

    fun jumpWall(player: Player) {
        if (player.agility.level < 50) {
            player.sendMessage("You need level 50 Agility to jump over the wall.")
            return
        }
        val destination = if (player.position.y > 9295) Position(2790, 9295) else Position(2789, 9296)
        Entrances.travel(player, destination, "You take a running jump over the jagged wall.", delay = 1) {
            if (!Skills.success(50, 200, it.agility.level)) it.damage(5)
        }
    }

    fun useWall(player: Player, wall: GameObject) {
        if (runeCount(player) != runes.size) {
            player.sendMessage("The wall is marked SMELL. Five shallow depressions surround the letters.")
            return
        }
        val to = if (wall.position.x == 2776) Position(2780, 9306) else Position(2774, 9301)
        Entrances.travel(player, to, "You pass through the doorway in the marked wall.", delay = 1)
    }

    fun rune(player: Player, wall: GameObject, id: Int) {
        val index = runeCount(player)
        if (index == runes.size) {
            useWall(player, wall)
            return
        }
        if (runes[index] != id) {
            player.sendMessage("The rune burns red hot in your hand.")
            player.damage(5)
            return
        }
        if (!player.inventory.remove(Item(id))) return
        Quest.flags(player, Quest.flags(player) or (1 shl (RUNE_SHIFT + index)))
        player.animation(Animation(832))
        player.sendMessage("The rune merges with the wall. The letter ${"SMELL"[index]} glows briefly.")
        if (index == runes.lastIndex) player.sendMessage("A doorway appears in the marked wall.")
    }

    fun placeGem(player: Player, rock: GameObject, itemId: Int) {
        val index = gems.keys.indexOf(rock.position)
        if (index < 0 || gems[rock.position] != itemId) {
            player.sendMessage("The gem doesn't fit the carved rock.")
            return
        }
        if (Quest.owns(player, LegendsWater.BOOK)) return
        val bits = (Quest.flags(player) ushr GEM_SHIFT) and ALL_GEMS
        if (bits == ALL_GEMS) {
            spawnBook(player, returnGems = false)
            return
        }
        if (gemPlaced(player, index) || !player.inventory.remove(Item(itemId))) return
        Quest.flags(player, Quest.flags(player) or (1 shl (GEM_SHIFT + index)))
        player.animation(Animation(832))
        player.sendMessage("You place the gem into the carved rock.")
        if (bits or (1 shl index) == ALL_GEMS) spawnBook(player, returnGems = true)
    }

    fun searchGem(player: Player) {
        if (((Quest.flags(player) ushr GEM_SHIFT) and ALL_GEMS) == ALL_GEMS) {
            if (!Quest.owns(player, LegendsWater.BOOK)) spawnBook(player, returnGems = false)
        } else {
            player.sendMessage("The rock has been carved to hold a cut gem.")
        }
    }

    private fun spawnBook(player: Player, returnGems: Boolean) {
        if (player.bindingBook?.state == EntityState.ACTIVE) return
        if (returnGems) {
            for ((position, item) in gems) {
                val gem = player.world.addItem(item, position = position, plr = player)
                player.world.scheduleOnce(30) { player.world.removeItem(gem) }
            }
        }
        val book = player.world.addItem(LegendsWater.BOOK, position = bookTile, plr = player)
        player.bindingBook = book
        player.world.scheduleOnce(500) {
            if (player.bindingBook === book) {
                player.world.removeItem(book)
                player.bindingBook = null
            }
        }
        player.sendMessage("Light fills the cave. A book appears in the middle of the room.")
    }

    fun readBook(player: Player) {
        player.overlays.open(BookInterface("Book of Binding", listOf(
            listOf("A treatise on demons\n\nHoly water changes\nthe appearance of\nthe possessed.\n\nUse an octagram\nof fire to confine\na demon.",
                "Hold open the book\nbefore the possessed.\n\nBe prepared to fight\nwhen the demon shows\nits true shape."),
            listOf("Enchant empty vials\nwith these words.\n\nThe spell takes some\nof your magic and\nprayer with each vial.",
                "Fill the enchanted\nvial with sacred water\nand seal it quickly.\n\nHoly water is a weapon\nagainst demons."))))
    }

    fun castOrb(player: Player, obj: GameObject, type: ChargeOrbType) {
        if (obj.id != ORB_GATE || !ClientPacketValidator.reaches(player, obj, InteractionPolicy.STANDARD_LINE_OF_SIGHT)) return
        val costs = Magic.checkRequirements(player, type.level, type.requirements, spellbook = Spellbook.REGULAR) ?: return
        if (!player.inventory.removeAll(costs)) return
        player.magic.addExperience(type.xp)
        player.animation(Animations.CHARGE_ORB)
        player.graphic(Graphic(type.graphic, 100))
        player.playSound(type.sound)
        Entrances.replace(obj, ORB_GATE_OPEN, 10)
        val destination = if (obj.position.y <= 9313) Position(2762, 9320) else Position(2762, 9312)
        Entrances.travel(player, destination, "The orb shatters and the ancient gate carries you through.", delay = 2)
    }
}
