package game.content.mortton

import api.predef.ext.*
import api.predef.firemaking
import api.predef.prayer
import game.content.mortton.ShadesOfMortton as Quest
import game.player.Animations
import game.player.Sound
import game.skill.Skills
import game.skill.firemaking.Firemaking
import io.luna.game.action.Action
import io.luna.game.action.ActionType
import io.luna.game.model.EntityState
import io.luna.game.model.LocalGraphic
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import java.util.WeakHashMap

/**
 * Funeral pyre preparation, timed ignition and the offering on the nearby stand.
 *
 * @author lare96
 */
object ShadePyres {
    const val EMPTY = 4093
    private const val SETUP_TICKS = 49
    private const val REWARD_TICKS = 50
    private const val PYRE_FIRE = 292
    private const val SMOKE = 188
    private const val SHADE_SPIRIT = 1242
    private val pyres = WeakHashMap<World, MutableMap<Position, Funeral>>()

    /**
     * The pyre occupies its tile until the setup expires or the ritual finishes.
     *
     * @author lare96
     */
    private class Funeral(val owner: Player, val base: GameObject, val logs: PyreLogs) {
        var current = base
        var remains: Int? = null
        var burning = false
    }

    fun makeLogs(player: Player, logs: PyreLogs, oilSlot: Int, woodSlot: Int, oil: Int) {
        val oilIndex = FlamtaerTemple.sacredOils.indexOf(oil)
        val doses = 4 - oilIndex
        if (oilIndex < 0 || player.inventory[oilSlot]?.id != oil || player.inventory[woodSlot]?.id != logs.wood) return
        if (doses < logs.doses) {
            player.sendMessage("You need " + logs.doses + " doses of sacred oil for those logs.")
            return
        }
        player.inventory[woodSlot] = Item(logs.item)
        val unused = doses - logs.doses
        player.inventory[oilSlot] = Item(if (unused == 0) MorttonSerum.VIAL else FlamtaerTemple.sacredOils[4 - unused])
        player.firemaking.addExperience(logs.mixXp)
        player.playSound(Sound.OIL_POUR)
        player.sendMessage("You pour sacred oil onto the logs.")
        Quest.advance(player, Quest.BLESSED_OIL, Quest.MADE_PYRE_LOGS)
    }

    fun load(player: Player, pyre: GameObject, logs: PyreLogs) {
        if (pyre.state != EntityState.ACTIVE) return
        if (player.firemaking.level < logs.level) {
            player.sendMessage("You need level " + logs.level + " Firemaking to use those pyre logs.")
            return
        }
        val active = pyres.getOrPut(player.world) { hashMapOf() }
        if (active.containsKey(pyre.position) || active.values.any { it.owner === player }) {
            player.sendMessage("You already have a funeral pyre prepared or this one is in use.")
            return
        }
        if (!player.inventory.remove(logs.item)) return
        val funeral = Funeral(player, pyre, logs)
        active[pyre.position] = funeral
        funeral.current = change(pyre, logs.loadedObject)
        player.animation(Animations.PICKPOCKET)
        player.playSound(Sound.LOG_DOWN)
        player.sendMessage("You place the logs on the pyre.")
        Quest.advance(player, Quest.MADE_PYRE_LOGS, Quest.LOADED_PYRE)
        expire(funeral)
    }

    fun place(player: Player, pyre: GameObject, remains: Int) {
        val funeral = owned(player, pyre) ?: return
        if (funeral.remains != null || remains !in ShadeRewards.remains || !player.inventory.remove(remains)) return
        funeral.remains = remains
        funeral.current = change(pyre, funeral.logs.readyObject)
        player.animation(Animations.PICKPOCKET)
        player.sendMessage("You place the shade's remains on the pyre.")
        expire(funeral)
    }

    fun light(player: Player, pyre: GameObject) {
        val funeral = owned(player, pyre) ?: return
        val remains = funeral.remains ?: return
        if (Firemaking.TINDERBOX !in player.inventory) {
            player.sendMessage("You need a tinderbox to light the funeral pyre.")
            return
        }
        player.animation(Animations.FIREMAKING)
        player.submitAction(object : Action<Player>(player, ActionType.WEAK, false, 3) {
            override fun run(): Boolean {
                if (owned(mob, pyre) !== funeral || mob.firemaking.level < funeral.logs.level ||
                    Firemaking.TINDERBOX !in mob.inventory || !world.collisionManager.reached(mob, pyre, InteractionPolicy.STANDARD_SIZE)) return true
                if (!Skills.success(funeral.logs.lightLow, funeral.logs.lightHigh, mob.firemaking.level.coerceIn(1, 99))) {
                    mob.animation(Animations.FIREMAKING)
                    return false
                }
                if (funeral.logs.heat < ShadeRewards.heatRequired(remains)) {
                    clear(funeral)
                    mob.sendMessage("The fire is not hot enough to cremate these remains.")
                    return true
                }
                burn(funeral, remains)
                return true
            }
        })
    }

    fun activePyre(player: Player): GameObject? =
        pyres[player.world]?.values?.firstOrNull { it.owner === player && !it.burning }?.current

    fun rewardPosition(pyre: GameObject): Position = when (pyre.direction) {
        ObjectDirection.NORTH -> pyre.position.translate(3, 0)
        ObjectDirection.SOUTH -> pyre.position.translate(-1, 0)
        ObjectDirection.EAST -> pyre.position.translate(0, -1)
        ObjectDirection.WEST -> pyre.position.translate(0, 3)
    }

    private fun burn(funeral: Funeral, remains: Int) {
        funeral.burning = true
        val player = funeral.owner
        val world = player.world
        val pyre = funeral.base
        val fire = when (pyre.direction) {
            ObjectDirection.NORTH, ObjectDirection.SOUTH -> pyre.position.translate(1, 0)
            ObjectDirection.EAST, ObjectDirection.WEST -> pyre.position.translate(0, 1)
        }
        val stand = rewardPosition(pyre)
        val logs = funeral.logs
        player.firemaking.addExperience(logs.burnXp)
        player.prayer.addExperience(ShadeRewards.prayerXp(remains) + logs.prayerBonus)
        Quest.advance(player, Quest.LOADED_PYRE, Quest.CREMATED)
        val view = ChunkUpdatableView.globalView()
        LocalGraphic(player.context, PYRE_FIRE, 0, 30, fire, view).display()
        player.playSound(Sound.FIRE_LIT)
        val spirit = Npc(player.context, SHADE_SPIRIT, fire)
        spirit.respawnTicks = -1
        if (world.npcs.add(spirit)) {
            spirit.face(stand)
            world.scheduleOnce(9) { if (spirit.state == EntityState.ACTIVE) world.npcs.remove(spirit) }
        }
        val reward = ShadeRewards.cremation(remains)
        world.scheduleOnce(2) {
            LocalGraphic(player.context, SMOKE, 96, 0, stand, view).display()
            player.playSound(Sound.SMOKEPUFF)
            val drop = world.addItem(reward, position = stand, plr = player)
            world.scheduleOnce(REWARD_TICKS) {
                if (drop.state == EntityState.ACTIVE) world.removeItem(drop)
            }
            clear(funeral)
            player.sendMessage("The shade is laid to rest. Look for the offering on the stand.")
        }
    }

    private fun expire(funeral: Funeral) {
        val current = funeral.current
        funeral.owner.world.scheduleOnce(SETUP_TICKS) {
            if (!funeral.burning && funeral.current === current) clear(funeral)
        }
    }

    private fun owned(player: Player, pyre: GameObject): Funeral? =
        pyres[player.world]?.get(pyre.position)?.takeIf {
            it.owner === player && !it.burning && it.current === pyre && pyre.state == EntityState.ACTIVE
        }

    private fun change(pyre: GameObject, id: Int): GameObject =
        pyre.world.addObject(id, pyre.position, pyre.objectType, pyre.direction)

    private fun clear(funeral: Funeral) {
        val world = funeral.owner.world
        val active = pyres[world] ?: return
        if (!active.remove(funeral.base.position, funeral)) return
        if (active.isEmpty()) pyres.remove(world)
        if (funeral.current.state == EntityState.ACTIVE && world.removeObject(funeral.current)) {
            val base = funeral.base
            world.addObject(base.id, base.position, base.objectType, base.direction)
        }
    }
}
