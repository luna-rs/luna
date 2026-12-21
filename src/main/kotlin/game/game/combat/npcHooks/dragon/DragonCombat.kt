package game.combat.npcHooks.dragon

import api.attr.Attr
import api.combat.npc.dsl.NpcAttackCombatHookReceiver
import io.luna.game.model.Direction
import io.luna.game.model.EntityType
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.combat.CombatAction
import io.luna.game.model.mob.combat.PursuitAction
import io.luna.game.model.mob.combat.attack.CombatAttack
import io.luna.game.model.mob.combat.damage.CombatDamage
import io.luna.game.model.mob.combat.damage.CombatDamageAction
import io.luna.game.model.mob.combat.damage.CombatDamageRequest
import io.luna.game.model.mob.combat.damage.CombatDamageType
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.path.route.LineOfSight
import java.lang.ref.WeakReference
import java.util.Random
import java.util.concurrent.ThreadLocalRandom

/**
 * Adult chromatic and metal dragon approach/operation modes from Lost City's `npc/scripts/dragon.rs2`.
 * Reach checks follow the current mode without consuming attack rolls. A launch chooses its attack and next mode
 * only after pursuit reaches the required tile, including the first attack reached during post-movement processing.
 * The reference describes these adult mode transitions as a reconstruction; these rules follow that supplied source.
 *
 * @author lare96
 */
object DragonCombat {
    private val firePolicy = InteractionPolicy(InteractionType.LINE_OF_SIGHT, 5)

    /**
     * The source's operation mode, which pursues melee reach, and approach mode, which breathes from five tiles.
     *
     * @author lare96
     */
    internal enum class Mode { MELEE, FIRE }

    /**
     * The attack to deliver now and the mode that will govern its next launch.
     *
     * @author lare96
     */
    internal data class Choice(val fire: Boolean, val nextMode: Mode)

    /**
     * One combat action's mode. Both target and action are weak: a finished action may still reference its previous
     * pursuit target. Only encounters already owned by a live action are cached; attack inspection without an action
     * cannot prepare state that a later hunt would inherit.
     *
     * @author lare96
     */
    private class Encounter(target: Mob, combatAction: CombatAction?, var mode: Mode) {
        val target = WeakReference(target)
        val action = WeakReference(combatAction)
    }

    /**
     * Transient encounter ownership is reset with the NPC's other attributes on respawn.
     */
    private var Npc.encounter by Attr.nullableObj(Encounter::class)

    /**
     * Starts the supplied mode only after native retaliation accepts its target and action. Failed
     * attempts cannot prepare state, and ordinary hits in an already engaged encounter retain their current mode.
     */
    internal fun retaliate(npc: Npc, attacker: Mob, action: CombatAction, mode: Mode = Mode.MELEE) {
        npc.encounter = Encounter(attacker, action, mode)
    }

    /**
     * Green dragons begin in melee pursuit and only enter distant fire mode after launching an attack.
     * A terrain proof that excludes all footprint contact also excludes their close dragonfire.
     */
    internal fun canSafespotGreenDragon(npc: Npc, target: Mob): Boolean {
        if (npc.id != 941 || npc.combat.target?.let { it !== target } == true) return false
        val action = npc.actions.first(CombatAction::class.java)
        val previous = npc.encounter
        return action == null || previous == null || previous.action.get() !== action ||
                previous.target.get() !== target || previous.mode == Mode.MELEE
    }

    /**
     * Fire mode still delivers fire when it switches to operation mode. Chromatic dragons may make that switch at
     * a distance when there is a direct walking line; metal dragons also require the source's coordinate distance
     * to be below two. Operation mode independently rolls its next mode and its current one-in-four breath attack.
     */
    internal fun choose(mode: Mode, metal: Boolean, adjacent: Boolean, lineOfWalk: Boolean,
                        random: Random = ThreadLocalRandom.current()): Choice {
        if (mode == Mode.FIRE) {
            val melee = (!metal || adjacent) && random.nextInt(2) == 0 && lineOfWalk
            return Choice(true, if (melee) Mode.MELEE else Mode.FIRE)
        }
        val next = if (random.nextInt(8) == 0) Mode.FIRE else Mode.MELEE
        return Choice(random.nextInt(4) == 0, next)
    }

    /**
     * Initializes the source hunt mode only for a new encounter: metal dragons hunt in approach mode, while the
     * chromatic cowardly hunt mode selects operation mode. Calls outside an active combat action remain uncached.
     */
    private fun encounter(npc: Npc, target: Mob, metal: Boolean): Encounter {
        val action = npc.actions.first(CombatAction::class.java)
        val previous = npc.encounter
        if (action != null && previous != null && previous.target.get() === target && previous.action.get() === action) {
            return previous
        }
        return Encounter(target, action, if (metal) Mode.FIRE else Mode.MELEE).also {
            npc.encounter = if (action == null) null else it
        }
    }

    /**
     * Supplies one mixed native attack without selecting an outcome or changing the mode during cooldown/pursuit.
     */
    internal fun attack(receiver: NpcAttackCombatHookReceiver, metal: Boolean,
                        random: Random = ThreadLocalRandom.current(), elvarg: Boolean = false): CombatAttack<out Npc> = with(receiver) {
        val encounter = encounter(npc, other, metal)
        // A target touching only a corner is outside melee reach but can still be hit by close dragonfire.
        if (!metal && !elvarg && encounter.mode == Mode.MELEE && canBreatheAtCorner(npc, other)) {
            return DragonFireCombatAttack(npc, other)
        }
        val mode = if (elvarg && encounter.mode == Mode.MELEE && meleePursuitBlocked(npc, other)) Mode.FIRE else encounter.mode
        Attack(npc, other, metal, encounter, mode, random, elvarg)
    }

    private fun canBreatheAtCorner(npc: Npc, target: Mob): Boolean {
        val from = npc.position
        val to = target.position
        val sourceSize = npc.size()
        val targetSize = target.size()
        val xGap = maxOf(to.x - from.x - sourceSize + 1, from.x - to.x - targetSize + 1)
        val yGap = maxOf(to.y - from.y - sourceSize + 1, from.y - to.y - targetSize + 1)
        return xGap == 1 && yGap == 1 &&
            npc.world.collisionManager.reachedLineOfSight(from, to, sourceSize, targetSize, 1)
    }

    /**
     * Allows Elvarg to breathe across an obstacle if her normal melee pursuit has no step and the target is in sight.
     * This also covers a target she was already hunting when the first hit landed.
     */
    private fun meleePursuitBlocked(npc: Npc, target: Mob): Boolean {
        val collision = npc.world.collisionManager
        if (npc.position == target.position || collision.reached(npc, target, InteractionPolicy.STANDARD_SIZE) ||
            !collision.reached(npc, target, firePolicy)) return false
        return PursuitAction.nextStep(npc.position, target.position, 1, false) { direction ->
            collision.traversable(npc.position, EntityType.NPC, direction, npc.size(), npc.routeStrategy)
        } == Direction.NONE
    }

    /**
     * A single committed dragon turn. Fire reuses the ordinary dragonfire implementation; melee returns a real melee
     * damage payload and queues the native NPC melee hit through the same attack instance. The shared apply pipeline
     * runs once, so attack timers, launch metadata, poison handling, history and MonsterStyles retain one source.
     *
     * @author lare96
     */
    private class Attack(npc: Npc, victim: Mob, private val metal: Boolean,
                         private val encounter: Encounter, private val mode: Mode, private val random: Random,
                         elvarg: Boolean) :
        DragonFireCombatAttack(npc, victim, range = if (elvarg && mode == Mode.MELEE) 1 else 5,
            elvarg = elvarg, distantElvargFire = elvarg && mode == Mode.FIRE) {

        /**
         * The current attack is captured during damage preparation; its next mode is committed by onAttack.
         */
        private var choice = Choice(false, mode)

        override fun getInteractionPolicy(): InteractionPolicy =
            if (mode == Mode.FIRE) firePolicy
            else InteractionPolicy.STANDARD_SIZE

        override fun calculateDamage(other: Mob): CombatDamage {
            val from = attacker.position
            val to = other.position
            val walk = from.z == to.z && LineOfSight.hasLineOfWalk(attacker.world.collisionManager.view(false),
                from.z, from.x, from.y, to.x, to.y, 1, 1, 1, 1, 0)
            choice = choose(mode, metal, from.computeLongestDistance(to) < 2, walk, random)
            return if (choice.fire) super.calculateDamage(other)
            else CombatDamageRequest.Builder(attacker, other, CombatDamageType.MELEE).build().resolve()
        }

        override fun onAttack(damage: CombatDamage?): CombatDamage? {
            if (damage != null) encounter.mode = choice.nextMode
            return super.onAttack(damage)
        }

        override fun getNpcAttackSound(): Int = if (choice.fire) -1 else attacker.combatDef().attackSound

        override fun attack() {
            if (choice.fire) {
                super.attack()
            } else {
                attacker.animation(Animation(if (random.nextBoolean()) 91 else 80, Animation.AnimationPriority.HIGH))
                victim.combat.impacts.schedule(0, {
                    victim.submitAction(CombatDamageAction(nextDamage, this, true))
                }, { interrupted -> onProjectileFinished(interrupted) })
            }
        }
    }
}
