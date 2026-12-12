package game.content.templeOfIkov

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.rand
import api.predef.ext.*
import game.obj.doors.QuestDoors
import game.obj.entrances.Entrances
import game.player.Sound
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.`object`.GameObject

/**
 * The temple's chests, levers, and Fire Warrior encounter.
 *
 * @author lare96
 */
object IkovDungeon {
    const val ICE_ARROW = 78
    const val LEVER = 83
    const val SHINY_KEY = 85
    const val BRACKET = 86
    const val REPAIRED_LEVER = 87
    const val TRAP_LEVER = 91
    const val WARRIOR_DOOR = 93
    const val SHINY_KEY_DOOR = 99
    const val CLOSED_CHEST = 103
    const val OPEN_CHEST = 104
    const val SECRET_WALL = 1586

    val bracket = Position(2671, 9804)
    val trapLever = Position(2665, 9855)
    val warriorDoor = Position(2646, 9870)
    val warriorSpawn = Position(2646, 9866)
    val shinyKeyDoor = Position(2657, 3496)
    val eastLadder = Position(2677, 3405)
    val backLadder = Position(2659, 9892)
    val secretWall = Position(2643, 9892)
    val staffSpawn = Position(2638, 9906)
    val arrowChests = listOf(Position(2710, 9850), Position(2719, 9838), Position(2729, 9850),
        Position(2747, 9848), Position(2738, 9835), Position(2745, 9821))

    private val trapPit = Position(2682, 9854)
    private var Player.ikovTrapDisarmed by Attr.boolean().persist("ikov_trap_disarmed")

    internal fun searchChest(player: Player, chest: GameObject) {
        if (chest.position !in arrowChests) return
        val varps = player.varpManager
        val selected = varps.getValue(PersistentVarp.IKOV_ARROW_CHEST).takeIf { it in 1..arrowChests.size }
            ?: selectChest(player)
        if (chest.position != arrowChests[selected - 1]) {
            player.sendMessage("You search the chest, but find nothing.")
            return
        }
        val amount = rand(1, 5)
        val arrows = Item(ICE_ARROW, amount)
        if (!player.inventory.hasSpaceForAll(listOf(arrows)) || !player.inventory.add(arrows)) {
            player.sendMessage("You need room in your inventory to take the ice arrows.")
            return
        }
        selectChest(player)
        player.playSound(Sound.FOUND_ICE_ARROWS)
        Entrances.itemBox(player, ICE_ARROW, if (amount == 1) "You found an ice arrow!" else "You found some ice arrows!")
    }

    private fun selectChest(player: Player): Int = rand(1, arrowChests.size).also {
        player.varpManager.setValue(PersistentVarp.IKOV_ARROW_CHEST, it)
    }

    internal fun fitLever(player: Player, obj: GameObject, slot: Int) {
        if (obj.position != bracket || !player.inventory.contains(slot, LEVER)) return
        if (Entrances.replace(obj, REPAIRED_LEVER, 200)) {
            player.inventory.remove(slot, Item(LEVER))
            player.newDialogue().text("You fit the lever into the bracket.").open()
        }
    }

    internal fun pullRepairedLever(player: Player) {
        player.animation(Animation(834))
        player.playSound(Sound.LEVER)
        player.newDialogue().text("You hear the clunking of some hidden machinery.").open()
    }

    internal fun searchTrap(player: Player) {
        player.animation(Animation(834))
        if (player.skill(Skill.THIEVING).level < TempleOfIkov.THIEVING_LEVEL ||
            TempleOfIkov.stage(player) >= TempleOfIkov.WARRIOR_DEFEATED) {
            player.newDialogue().text("You find nothing.").open()
            return
        }
        player.ikovTrapDisarmed = true
        TempleOfIkov.advance(player, TempleOfIkov.STARTED, TempleOfIkov.TRAP_DISABLED)
        player.newDialogue().text("You find a trap on the lever and disable it.").open()
    }

    internal fun pullTrapLever(player: Player, lever: GameObject) {
        if (!Entrances.replace(lever, 88, 6)) return
        player.animation(Animation(834))
        player.playSound(Sound.LEVER)
        if (player.ikovTrapDisarmed || TempleOfIkov.stage(player) >= TempleOfIkov.TRAP_DISABLED) {
            TempleOfIkov.advance(player, TempleOfIkov.TRAP_DISABLED, TempleOfIkov.LEVER_PULLED)
            return
        }
        Entrances.travel(player, trapPit, "The trapdoor opens beneath you!", delay = 2, animation = 768,
            arrival = "You fall into the pit.") { it.damage(20) }
    }

    internal fun crossWarriorDoor(player: Player, door: GameObject) {
        if (door.position == warriorDoor && TempleOfIkov.stage(player) < TempleOfIkov.WARRIOR_DEFEATED) {
            summonWarrior(player)
        }
        QuestDoors.cross(player, door)
    }

    /**
     * Nearby Guardians defend the original staff spawn from anyone attempting to take it.
     */
    fun guardStaff(player: Player, staff: GroundItem): Boolean {
        if (staff.id != TempleOfIkov.STAFF || staff.position != staffSpawn || !staff.isGlobal) return false
        if (IkovDialogue.owns(player, TempleOfIkov.STAFF)) {
            player.sendMessage("You already have the Staff of Armadyl.")
            return true
        }
        val guard = player.world.locator.findNpcs(staffSpawn, 5) {
            (it.id == TempleOfIkov.GUARDIAN_MALE || it.id == TempleOfIkov.GUARDIAN_FEMALE) && it.isAlive &&
                player.world.collisionManager.reachedLineOfSight(staffSpawn, it.position, 1, it.size(), 5)
        }.firstOrNull() ?: return false
        guard.speak("That is not thine to take!")
        guard.combat.attack(player)
        return true
    }

    private fun summonWarrior(player: Player) {
        val world = player.world
        if (world.locator.findNpcs(warriorSpawn, 8) { it.id == TempleOfIkov.FIRE_WARRIOR && it.isAlive }.any()) return
        val warrior = Npc(player.context, TempleOfIkov.FIRE_WARRIOR, warriorSpawn)
        warrior.respawnTicks = -1
        if (!world.npcs.add(warrior)) return
        warrior.graphic(Graphic(86))
        warrior.speak("You will not pass!")
        world.scheduleOnce(1000) {
            if (warrior.state == EntityState.ACTIVE && warrior.isAlive) world.npcs.remove(warrior)
        }
    }
}
