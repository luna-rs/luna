package game.content.undergroundPass

import api.predef.*
import api.predef.ext.*
import game.content.undergroundPass.UndergroundPass.pause
import game.content.undergroundPass.UndergroundPass.ready
import game.content.undergroundPass.UndergroundPass.scene
import game.content.undergroundPass.UndergroundPassQuest as Quest
import game.obj.entrances.Entrance
import game.obj.entrances.Entrances
import game.player.Sound
import game.skill.agility.AgilityStep
import io.luna.game.model.LocalGraphic
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject

/**
 * The unicorn, blood well and Iban encounters from the Underground Pass quest.
 *
 * @author lare96
 */
object PassQuestScenes {
    const val FURNACE = 3294
    const val HORN = 1487
    const val IBAN = 1003
    const val ALTAR = 3359
    const val ROBE_BOTTOM = 1033
    const val ROBE_TOP = 1035

    val paladinBadges = mapOf(988 to 1488, 989 to 1489, 990 to 1490)
    val offerings = mapOf(HORN to Quest.HORN_OFFERING, 1488 to Quest.JERRO_OFFERING,
        1489 to Quest.CARL_OFFERING, 1490 to Quest.HARRY_OFFERING)
    private val smashedSide = Position(2371, 9595)
    private val templeExit = Position(2482, 9607)
    private val throne = Position(2133, 4647, 1)
    private val collapseTiles = listOf(Position(2137, 4646, 1), Position(2139, 4651, 1),
        Position(2135, 4652, 1), Position(2140, 4644, 1))

    fun burnOrb(player: Player, slot: Int, orb: Int) {
        if (Quest.stage(player) != Quest.BRIDGE_CROSSED || Quest.has(player, Quest.orbFlag(orb))) {
            player.sendMessage("The orb has no effect here.")
            return
        }
        if (!consume(player, slot, orb)) return
        Quest.mark(player, Quest.orbFlag(orb))
        player.sendMessage("You throw the orb into the furnace. Its light dims and dies.")
    }

    fun crushUnicorn(player: Player, boulder: Npc, slot: Int) {
        if (!ready(player) || Quest.stage(player) != Quest.WELL_DESCENDED) return
        scene(player, listOf(pause(player, 2, animation = 810)), "You lever the boulder with the loose railing.") {
            if (!Quest.near(player, boulder) || !consume(player, slot, UndergroundPass.RAILING)) return@scene
            if (Quest.advance(player, Quest.WELL_DESCENDED, Quest.UNICORN_CRUSHED)) {
                player.move(smashedSide)
                player.sendMessage("The boulder crashes down. You hear the cage break.")
            }
        }
    }

    fun takeHorn(player: Player) {
        if (Quest.stage(player) == Quest.UNICORN_CRUSHED && !Quest.has(player, Quest.HORN_OFFERING) &&
            Quest.give(player, HORN)) {
            player.sendMessage("You find a damaged unicorn horn in the wreckage.")
        } else {
            player.sendMessage("But find nothing.")
        }
    }

    fun offer(player: Player, slot: Int, item: Int) {
        val flag = offerings.getValue(item)
        if (Quest.stage(player) != Quest.UNICORN_CRUSHED || Quest.has(player, flag) ||
            !consume(player, slot, item)) return
        Quest.mark(player, flag)
        player.sendMessage("You cast the offering into the flames.")
        if (Quest.has(player, Quest.OFFERINGS)) {
            player.sendMessage("You hear a click from the skull above the door.")
            player.playSound(Sound.LOCKEDDOOR)
        }
    }

    fun useSkullDoor(player: Player, entrance: Entrance) {
        val enterCavern = player.y > 6400
        Entrances.use(player, entrance) {
            if (enterCavern && Quest.has(it, Quest.OFFERINGS)) {
                Quest.advance(it, Quest.UNICORN_CRUSHED, Quest.CAVERN_ENTERED)
            }
        }
    }

    fun useTempleDoor(player: Player, door: GameObject, entrance: Entrance) {
        val outside = player.x >= 2144 && door.position.x == 2143
        val stage = Quest.stage(player)
        if (outside && stage in Quest.DOLL_FOUND..Quest.IBAN_CONFRONTED &&
            Quest.has(player, Quest.DOLL_COMPONENTS) && player.inventory.contains(Quest.DOLL) && disguised(player)) {
            Entrances.travel(player, door.position.translate(-1, 0), "You enter Iban's temple.", delay = 1) {
                if (Quest.advance(it, Quest.DOLL_FOUND, Quest.IBAN_CONFRONTED)) {
                    it.sendMessage("Iban senses the witch's magic. Lightning gathers around his throne.")
                }
            }
        } else if (door.position.x == 2143 && inTemple(player.position)) {
            Entrances.travel(player, door.position.translate(2, 0), "You leave Iban's temple.", delay = 1)
        } else {
            Entrances.use(player, entrance)
        }
    }

    private fun disguised(player: Player) = player.equipment[Equipment.CHEST]?.id == ROBE_TOP &&
        player.equipment[Equipment.LEGS]?.id == ROBE_BOTTOM && player.equipment.filterNotNull().size == 2

    fun inTemple(position: Position) = position.z == 1 && position.x in 2128..2143 && position.y in 4639..4655

    fun tick(player: Player) {
        if (Quest.stage(player) != Quest.IBAN_CONFRONTED || !inTemple(player.position) || !ready(player)) return
        val tick = world.currentTick % 14
        if (tick >= 8) return
        if (tick == 0L) {
            lordIban()?.let {
                it.animation(Animation(347))
                it.speak("Begone from my temple!")
            }
        }
        val view = ChunkUpdatableView.localView(player)
        val tiles = List(25) { Position(rand(2136, 2141), rand(4639, 4650), 1) }.toSet()
        for (tile in tiles) LocalGraphic(player.context, 83, 0, 0, tile, view).display()
        if (player.position in tiles) player.damage(rand(5, 10))
    }

    private fun lordIban() = world.locator.findNpcs(throne, 7) { it.id == IBAN && it.isAlive }.firstOrNull()

    fun defeatIban(player: Player, slot: Int, well: GameObject) {
        if (!ready(player) || well.position != Position(2136, 4647, 1) || !inTemple(player.position) ||
            Quest.stage(player) != Quest.IBAN_CONFRONTED) return
        if (!Quest.has(player, Quest.DOLL_COMPONENTS)) {
            player.sendMessage("The doll is still incomplete.")
            return
        }
        val iban = lordIban() ?: return
        scene(player, listOf(
            pause(player, 2, begin = { iban.speak("What have you done?") }),
            pause(player, 2, "Iban slumps to the floor. The temple walls begin to collapse.", begin = {
                val view = ChunkUpdatableView.localView(player)
                collapseTiles.forEach { LocalGraphic(player.context, 60, 0, 0, it, view).display() }
            })), "You throw Iban's doll into the Well of the Damned.") {
            if (!consume(player, slot, Quest.DOLL)) return@scene
            if (Quest.advance(player, Quest.IBAN_CONFRONTED, Quest.IBAN_DEFEATED)) {
                player.move(templeExit)
                player.sendMessage("The collapsing temple throws you from the platform.")
            }
        }
    }

    internal fun consume(player: Player, slot: Int, item: Int): Boolean =
        player.isAlive && player.inventory[slot]?.id == item && player.inventory.remove(slot, Item(item))
}
