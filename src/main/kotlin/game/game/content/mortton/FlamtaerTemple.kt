package game.content.mortton

import api.attr.Attr
import api.predef.*
import api.predef.ext.*
import game.content.mortton.ShadesOfMortton as Quest
import game.player.Animations
import game.player.Sound
import game.skill.Skills
import game.skill.firemaking.Firemaking
import io.luna.game.action.Action
import io.luna.game.action.ActionType
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.overlay.WalkableInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.varp.Varp
import io.luna.game.model.`object`.GameObject
import java.util.WeakHashMap

/**
 * The shared Flamtaer structure, personal resources and Sanctity, and the sacred flame.
 *
 * @author lare96
 */
object FlamtaerTemple {
    const val HAMMER = 2347
    const val FLAMTAER_HAMMER = 3678
    const val CRAFTING_LEVEL = 20
    const val PLANK = 960
    const val LIMESTONE_BRICK = 3420
    const val PASTE_PER_REPAIR = 5
    const val BROKEN_ALTAR = 4092
    const val UNLIT_ALTAR = 4091
    const val FLAME = 4090
    val ALTAR_POSITION = Position(3506, 3316)
    val walls = 4068..4089
    val oliveOils = listOf(3422, 3424, 3426, 3428)
    val sacredOils = listOf(3430, 3432, 3434, 3436)

    private const val WALL_MAX = 10
    private const val BUILD_LIMIT = 17000
    private const val POOL_LIMIT = 15000
    private const val POOL_DEPOSIT = 800
    private const val RESOURCE_SHIFT = 14
    private const val RESOURCE_MASK = 0x3fff
    private const val SANCTITY_UNIT = 30
    private const val SANCTITY_CAP = 100 * SANCTITY_UNIT
    private const val FLAME_TICKS = 99
    private const val WALL_TICKS = 9000
    private val shadeGatheringPoint = Position(3502, 3318)
    private val materials = listOf(Item(PLANK), Item(LIMESTONE_BRICK),
        Item(ShadeRewards.SWAMP_PASTE, PASTE_PER_REPAIR))
    private val temples = WeakHashMap<World, Temple>()
    private var Player.sanctityPoints by Attr.int { 0 }
    private var Player.sanctityTick by Attr.long { 0L }

    /**
     * Shared wall replacements and build strength in one world.
     *
     * @author lare96
     */
    private class Temple(val altar: GameObject, val sections: List<Section>) {
        var fire = altar
        var fireUntil = 0L
        var build = 0
        var aggression = 0
        val attacks = mutableMapOf<Npc, WallAttack>()

        fun repairPercent(): Int {
            val complete = sections.count { wallLevel(it.current.id) == WALL_MAX }
            return if (complete == 0) minOf(25, build / 150) else 30 + (complete - 1) * 5
        }
    }

    /**
     * A wall segment and the last time its replacement was worked on.
     *
     * @author lare96
     */
    private class Section(val original: GameObject) {
        var current = original
        var expires = 0L
    }

    /**
     * A Loar Shade's three strikes on its current wall.
     *
     * @author lare96
     */
    private class WallAttack(val spawn: Int) {
        var remaining = 3
        var next = 0L
    }

    /**
     * The temple's revision-377 status overlay, driven by transient varps 343–345.
     *
     * @author lare96
     */
    private class TempleOverlay : WalkableInterface(4959)

    fun repairPercent(world: World): Int = temples[world]?.repairPercent() ?: 0

    fun wallLevel(id: Int): Int = if (id in walls) (id - walls.first) % 11 else -1

    fun resourcePool(player: Player): Int =
        (player.varpManager.getValue(PersistentVarp.MORTTON_FLAGS) ushr RESOURCE_SHIFT) and RESOURCE_MASK

    fun sanctity(player: Player): Int = currentSanctity(player) / SANCTITY_UNIT

    fun canWork(player: Player): Boolean = resourcePool(player) >= 100 || player.inventory.containsAll(materials)

    fun repair(player: Player, wall: GameObject) {
        if (wall.state != EntityState.ACTIVE) return
        if (player.crafting.level < CRAFTING_LEVEL) {
            player.sendMessage("You need level 20 Crafting to repair the temple.")
            return
        }
        if (!hasHammer(player)) {
            player.sendMessage("You need a hammer to repair the temple.")
            return
        }
        if (!canWork(player)) {
            player.sendMessage("Bring a plank, a limestone brick and five swamp paste to replenish your resources.")
            return
        }
        val temple = temples[player.world] ?: locateTemple(player.world)?.also { temples[player.world] = it } ?: return
        val section = temple.sections.firstOrNull { it.current === wall } ?: return
        player.submitAction(object : Action<Player>(player, ActionType.WEAK, false, 3) {
            override fun run(): Boolean {
                if (!mob.isAlive || !hasHammer(mob) || mob.crafting.level < CRAFTING_LEVEL ||
                    !world.collisionManager.reached(mob, section.current, InteractionPolicy.STANDARD_SIZE) || !canWork(mob)) return true
                val wasComplete = wallLevel(section.current.id) == WALL_MAX
                build(mob, temple, section)
                setDelay(4)
                return !wasComplete && wallLevel(section.current.id) == WALL_MAX
            }
        })
    }

    private fun locateTemple(world: World): Temple? {
        val altar = world.locator.findObjectsOnTile(ALTAR_POSITION) { it.id == BROKEN_ALTAR }.firstOrNull() ?: return null
        val sections = world.locator.findObjects(ALTAR_POSITION, 4) { it.id in walls && it.position.z == 0 }
            .sortedWith(compareBy({ it.position.x }, { it.position.y })).map(::Section)
        return Temple(altar, sections)
    }

    private fun build(player: Player, temple: Temple, section: Section) {
        var pool = resourcePool(player)
        if (pool <= POOL_LIMIT - POOL_DEPOSIT && player.inventory.removeAll(materials)) pool += POOL_DEPOSIT
        if (pool < 100) return
        val bonus = if (FLAMTAER_HAMMER in player.inventory) 40 else 0
        val boost = 80 * bonus / 98
        player.animation(Animations.CUT_LOG)
        player.playSound(Sound.HAMMER_AND_BUILD)
        Quest.advance(player, Quest.LEARNED_ABOUT_TEMPLE, Quest.REPAIRING)
        val level = player.crafting.level.coerceIn(CRAFTING_LEVEL, 99)
        if (Skills.success(130 + boost, 210 + boost, level)) {
            val spent = rand(7, (level + bonus + 2) / 2)
            pool -= spent
            temple.aggression = (temple.aggression + 1).coerceIn(5, 10)
            temple.build = (temple.build + spent * 5).coerceAtMost(BUILD_LIMIT)
            updateSanctity(player, currentSanctity(player) + spent)
            player.crafting.addExperience((spent / 2).toDouble())
            val wall = section.current
            val state = wallLevel(wall.id)
            if (state < WALL_MAX && temple.build > 300 + 400 * state) {
                section.current = replace(wall, wall.id + 1)
            }
            section.expires = player.world.currentTick + WALL_TICKS
        }
        setResourcePool(player, pool)
        updateAltar(temple)
        if (temple.repairPercent() == 100) Quest.advance(player, Quest.REPAIRING, Quest.CAN_LIGHT_ALTAR)
    }

    fun light(player: Player, altar: GameObject) {
        val temple = temples[player.world] ?: return
        if (temple.fire !== altar || altar.state != EntityState.ACTIVE || altar.id != UNLIT_ALTAR) return
        if (Firemaking.TINDERBOX !in player.inventory || sanctity(player) < 10) {
            player.sendMessage("You need a tinderbox and at least 10% Sanctity to light the altar.")
            return
        }
        player.submitAction(object : Action<Player>(player, ActionType.WEAK, false, 3) {
            override fun run(): Boolean {
                if (temple.fire !== altar || Firemaking.TINDERBOX !in mob.inventory ||
                    sanctity(mob) < 10 || !world.collisionManager.reached(mob, altar, InteractionPolicy.STANDARD_SIZE)) return true
                mob.animation(Animations.FIREMAKING)
                if (!Skills.success(100, 250, mob.firemaking.level.coerceIn(1, 99))) {
                    mob.sendMessage("The altar does not catch. You try again.")
                    return false
                }
                temple.fire = replace(altar, FLAME)
                temple.fireUntil = world.currentTick + FLAME_TICKS
                mob.playSound(Sound.FIRE_LIT)
                mob.firemaking.addExperience(160.0)
                mob.sendMessage("You light the sacred flame.")
                return true
            }
        })
    }

    fun bless(player: Player, altar: GameObject, slot: Int, oil: Int) {
        val index = oliveOils.indexOf(oil)
        if (index < 0 || !bless(player, altar, slot, oil, sacredOils[index], 300, 27 * (4 - index))) return
        Quest.advance(player, Quest.CAN_LIGHT_ALTAR, Quest.BLESSED_OIL)
    }

    fun blessSerum(player: Player, altar: GameObject, slot: Int, serum: Int) {
        val index = MorttonSerum.temporary.indexOf(serum)
        if (index >= 0) bless(player, altar, slot, serum, MorttonSerum.permanent[index], 600, 600)
    }

    private fun bless(player: Player, altar: GameObject, slot: Int, input: Int,
                      output: Int, minimum: Int, drain: Int): Boolean {
        if (player.inventory[slot]?.id != input || altar.state != EntityState.ACTIVE) return false
        val points = currentSanctity(player)
        if (altar.id != FLAME || points < minimum) {
            player.sendMessage("You need the sacred flame and at least " + (minimum / 30) + "% Sanctity.")
            return false
        }
        player.inventory[slot] = Item(output)
        updateSanctity(player, points - drain)
        player.animation(Animations.PICKPOCKET)
        player.playSound(Sound.OIL_POUR)
        player.sendMessage("You sanctify the vial in the sacred flame.")
        return true
    }

    fun pulse(player: Player) {
        val inside = player.z == 0 && player.x in 3492..3518 && player.y in 3308..3323
        val overlay = player.overlays.getOverlay(WalkableInterface::class.java)
        if (!inside) {
            if (overlay is TempleOverlay) player.overlays.closeWalkable()
            return
        }
        if (overlay == null) player.overlays.open(TempleOverlay())
        if (repairPercent(player.world) == 100) Quest.advance(player, Quest.REPAIRING, Quest.CAN_LIGHT_ALTAR)
        if (overlay == null || overlay is TempleOverlay) {
            player.sendVarp(Varp(343, repairPercent(player.world)))
            player.sendVarp(Varp(344, resourcePool(player) / 150))
            player.sendVarp(Varp(345, sanctity(player)))
        }
    }

    fun tick(world: World) {
        val temple = temples[world] ?: return
        val now = world.currentTick
        for (section in temple.sections) {
            if (wallLevel(section.current.id) > 0 && now >= section.expires) {
                section.current = replace(section.current, section.original.id)
            }
        }
        if (temple.sections.none { wallLevel(it.current.id) > 0 || now < it.expires }) temple.build = 0
        if (temple.build == 0) {
            temple.aggression = (temple.aggression - 1).coerceAtLeast(0)
            temple.attacks.clear()
        }
        if (temple.fire.id == FLAME && now >= temple.fireUntil) {
            temple.fire = replace(temple.fire, UNLIT_ALTAR)
        }
        updateAltar(temple)
    }

    /**
     * Idle Loars attack in bursts. The normal shade combat controller keeps priority for player fights.
     */
    fun attackWalls(npc: Npc): Boolean {
        val temple = temples[npc.world] ?: return false
        if (temple.build == 0 || npc.baseId != Quest.LOAR_SHADOW || npc.z != 0 ||
            !npc.position.isWithinDistance(shadeGatheringPoint, 60) || npc.combat.target != null ||
            npc.combat.inCombat() || npc.isLocked || npc.walking.isLocked || npc.status.isHeldBySpell()) {
            temple.attacks.remove(npc)
            return false
        }
        val now = npc.world.currentTick
        val state = temple.attacks.getOrPut(npc) { WallAttack(npc.spawnCount) }
        if (state.spawn != npc.spawnCount) {
            temple.attacks.remove(npc)
            return false
        }
        val wall = temple.sections.minByOrNull { it.current.position.computeLongestDistance(npc.position) }?.current
            ?: return false
        if (!npc.position.isWithinDistance(wall.position, 1)) {
            if (now % 4 == 0L && npc.walking.isEmpty && npc.navigator.currentPending == null) {
                npc.navigator.navigate(wall, false, false)
            }
            return false
        }
        if (temple.aggression == 0 || now < state.next) return true
        if (npc.id == Quest.LOAR_SHADOW) {
            npc.transformKeepingLevels(Quest.LOAR_SHADE)
            npc.animation(Animation(1288))
            state.next = now + 2
            return true
        }
        npc.face(wall.position)
        npc.animation(Animation(1284))
        temple.build = (temple.build - 20).coerceAtLeast(0)
        val supported = ((temple.build / 150 - 3) / 2).coerceIn(0, WALL_MAX)
        temple.sections.firstOrNull { wallLevel(it.current.id) > supported }?.let {
            it.current = replace(it.current, it.current.id - 1)
        }
        updateAltar(temple)
        if (--state.remaining == 0) {
            state.remaining = 3
            state.next = now + rand(1, 7)
        } else {
            state.next = now + rand(4, 6)
        }
        return true
    }

    fun defeatedNearTemple(player: Player) {
        if (player.z == 0 && player.x in 3492..3518 && player.y in 3308..3323) {
            updateSanctity(player, currentSanctity(player) + 60)
        }
    }

    private fun setResourcePool(player: Player, amount: Int) {
        val varps = player.varpManager
        val flags = varps.getValue(PersistentVarp.MORTTON_FLAGS)
        varps.setValue(PersistentVarp.MORTTON_FLAGS,
            (flags and (RESOURCE_MASK shl RESOURCE_SHIFT).inv()) or (amount shl RESOURCE_SHIFT))
    }

    private fun hasHammer(player: Player) = HAMMER in player.inventory || FLAMTAER_HAMMER in player.inventory

    private fun currentSanctity(player: Player): Int =
        (player.sanctityPoints - ((player.world.currentTick - player.sanctityTick) / 100).toInt() * SANCTITY_UNIT)
            .coerceAtLeast(0)

    private fun updateSanctity(player: Player, amount: Int) {
        player.sanctityPoints = amount.coerceIn(0, SANCTITY_CAP)
        player.sanctityTick = player.world.currentTick
    }

    private fun updateAltar(temple: Temple) {
        val id = when {
            temple.repairPercent() < 100 -> BROKEN_ALTAR
            temple.fire.id == BROKEN_ALTAR -> UNLIT_ALTAR
            else -> return
        }
        if (temple.fire.id != id) temple.fire = replace(temple.fire, id)
    }

    private fun replace(objectAt: GameObject, id: Int) =
        objectAt.world.addObject(id, objectAt.position, objectAt.objectType, objectAt.direction)
}
