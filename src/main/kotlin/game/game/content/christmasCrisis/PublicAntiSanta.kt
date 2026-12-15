package game.content.christmasCrisis

import api.combat.magic.CombatSpellHandler
import api.predef.ext.schedule
import api.predef.ext.scheduleOnce
import io.luna.LunaContext
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.LocalGraphic
import io.luna.game.model.LocalProjectile
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.collision.CollisionFlag
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.combat.CombatRestriction
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.attack.CombatAttack
import io.luna.game.model.mob.combat.attack.RangedCombatAttack
import io.luna.game.model.mob.combat.damage.CombatDamageRequest
import io.luna.game.model.mob.combat.damage.CombatDamageType
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.path.route.LineOfSight

/**
 * The public Anti-Santa boss uses snowballs and spawns temporary helpers inside his workshop.
 *
 * @author lare96
 */
internal class PublicAntiSanta(context: LunaContext) : Npc(context, ID, Position(3753, 4445)), CombatRestriction {
    companion object {
        const val ID = 3859
        private const val MELEE_HELPER = 3858
        private const val MAX_HELPERS = 3
        private const val SNOWBALL = 678
        private const val SNOW_CLOUD = 679
        private const val SNARE_COOLDOWN = 30
        private const val MOB_BLOCKS = CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
        private const val SPAWN_BLOCKS = CollisionFlag.LOC or CollisionFlag.FLOOR_BLOCKED or MOB_BLOCKS
        private fun present(player: Player): Boolean = player.state == EntityState.ACTIVE &&
            player.isAlive && player.dynamicMap == null && ChristmasFactory.isPublicBossRoom(player.position) &&
            !player.client.isPendingLogout && (player.isBot || player.client.channel.isActive)
    }

    private val helpers = mutableListOf<Npc>()
    private var nextSnare = 0L

    override fun canFight(opponent: Mob): Boolean = opponent is Player && present(opponent)

    fun attackFor(target: Mob): CombatAttack<Npc> {
        if (combat.isAttackReady && world.currentTick >= nextSnare &&
            opponents().any { it.position.isWithinDistance(position, 2) }) {
            return Snare(this, target)
        }
        val boss = this
        return object : RangedCombatAttack<Npc>(boss, target, combatDef().attackAnimation, null, { source, victim ->
            LocalProjectile.followEntity(source.context).setSourceEntity(source).setTargetEntity(victim)
                .setId(SNOWBALL).setTiming(8, 30 + source.position.computeLongestDistance(victim.position) * 5)
                .setLaunchOffset(36).setStartHeight(38).setEndHeight(30).setInitialSlope(8).build()
        }, Graphic(SNOW_CLOUD, 72), combatDef().attackSpeed, 8) {
            override fun usesProjectileTiming() = true

            override fun calculateDamage(other: Mob) =
                CombatDamageRequest.builder(attacker, other, CombatDamageType.RANGED)
                    .setBaseMaxHit(minOf(boss.combatDef().maximumHit,
                        (320 + (boss.skill(Skill.RANGED).level + 8) * (64 + boss.combatDef().strengthBonus)) / 640))
            .build().resolve()
        }
    }

    private fun isOpponent(player: Player): Boolean =
        present(player) && (combat.target === player || player.combat.target === this ||
            player.combat.lastCombatWith === this && player.combat.inCombat())

    private fun opponents(): List<Player> = world.players.filter(::isOpponent)

    private fun castSnare() {
        nextSnare = world.currentTick + SNARE_COOLDOWN
        animation(Animation(710, Animation.AnimationPriority.HIGH))
        graphic(Graphic(177, 100))
        val targets = opponents()
        for (target in targets) {
            target.graphic(Graphic(180, 100))
            CombatSpellHandler.holdAtCast(this, target, CombatSpell.SNARE)
        }
        summonHelpers(targets)
        val origin = position
        val escapeTile = walkableAround(origin, 3)
            .filter { origin.computeLongestDistance(it) in 2..3 }
            .maxByOrNull { tile -> targets.minOfOrNull { it.position.computeLongestDistance(tile) } ?: 0 }
        if (escapeTile != null) navigator.navigate(escapeTile, false)
    }

    private fun walkableAround(origin: Position, radius: Int) =
        (-radius..radius).asSequence().flatMap { dx ->
            (-radius..radius).asSequence().map { dy -> origin.translate(dx, dy) }
        }.filter { it != origin && ChristmasFactory.isPublicBossRoom(it) && !world.collisionManager.isBlocked(it, true) }

    private fun helperLimit(playerCount: Int): Int =
        if (playerCount == 0) 0 else (playerCount / 2).coerceIn(1, MAX_HELPERS)

    private fun summonHelpers(targets: List<Player>) {
        helpers.removeAll { it.state == EntityState.INACTIVE }
        val vacancies = helperLimit(targets.size) - helpers.count { it.isAlive }
        if (vacancies <= 0) return
        val life = spawnCount
        val samples = walkableAround(position, 3).toList().shuffled()
        val reserved = mutableSetOf<Position>()
        repeat(vacancies) { index ->
            val sample = samples.getOrNull(index)
            val target = targets.minByOrNull { it.position.computeLongestDistance(sample ?: position) }
                ?: return@repeat
            val telegraphed = helperSpawnTile(sample, target, reserved) ?: return@repeat
            reserved += telegraphed
            showSummonCloud(telegraphed)
            world.scheduleOnce(2) {
                reserved -= telegraphed
                if (!isAlive || spawnCount != life) return@scheduleOnce
                val currentTargets = opponents()
                if (helpers.count { it.isAlive } >= helperLimit(currentTargets.size)) return@scheduleOnce
                val nearest = target.takeIf { it in currentTargets }
                    ?: currentTargets.minByOrNull { it.position.computeLongestDistance(telegraphed) }
                    ?: return@scheduleOnce
                val tile = helperSpawnTile(telegraphed, nearest, reserved) ?: return@scheduleOnce
                val helper = SummonedHelper(this, MELEE_HELPER, tile)
                if (world.npcs.add(helper)) {
                    helpers += helper
                    if (tile != telegraphed) showSummonCloud(tile)
                    helper.combat.attack(nearest)
                }
            }
        }
    }

    private fun helperSpawnTile(sample: Position?, target: Player, reserved: Set<Position>): Position? {
        val collision = world.collisionManager
        val view = collision.view(false)
        fun free(tile: Position): Boolean = ChristmasFactory.isPublicBossRoom(tile) && tile !in reserved &&
            view.get(tile.x, tile.y, tile.z) and SPAWN_BLOCKS == 0

        val adjacent = Direction.NESW.map { target.position.translate(1, it) }.filter {
            free(it) && collision.reached(it, target, InteractionPolicy.STANDARD_SIZE)
        }
        if (sample != null && free(sample) && adjacent.any {
                collision.hasClearWalkLine(sample, it) &&
                    LineOfSight.hasLineOfWalk(view, sample.z, sample.x, sample.y, it.x, it.y, 1, 1, 1, 1, MOB_BLOCKS)
            }) return sample
        return adjacent.firstOrNull()
    }

    private fun showSummonCloud(tile: Position) {
        LocalGraphic(context, SNOW_CLOUD, 0, 0, tile, ChunkUpdatableView.globalView()).display()
    }

    fun clearSummons() {
        helpers.toList().forEach(::removeHelper)
        nextSnare = 0
    }

    private fun removeHelper(helper: Npc) {
        helpers.remove(helper)
        if (world.npcs.contains(helper)) world.npcs.remove(helper)
    }

    /**
     * A room-bound helper that does not respawn on its own.
     *
     * @author lare96
     */
    internal class SummonedHelper(private val boss: PublicAntiSanta, id: Int, tile: Position) :
        Npc(boss.context, id, tile), CombatRestriction {
        init { respawnTicks = -1 }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun onSpawn() {
            world.schedule(2) { task ->
                if (state != EntityState.ACTIVE || !boss.isAlive) {
                    task.cancel()
                } else if (isAlive && !isLocked && combat.target == null) {
                    val opponent = world.locator.findViewablePlayers(this).asSequence()
                        .filter { boss.isOpponent(it) && combat.isWithinLeash(it) && combat.checkMultiCombat(it) }
                        .minByOrNull { position.computeLongestDistance(it.position) }
                    if (opponent != null) combat.attack(opponent)
                }
            }
        }

        override fun canFight(opponent: Mob): Boolean = opponent is Player && present(opponent)
    }

    /**
     * Holds all current opponents at once and signals the melee summon without adding a damage hit.
     *
     * @author lare96
     */
    private class Snare(boss: PublicAntiSanta, target: Mob) :
        CombatAttack<Npc>(boss, target, InteractionPolicy(InteractionType.LINE_OF_SIGHT, 8), boss.combatDef().attackSpeed) {
        override fun calculateDamage(other: Mob) =
            CombatDamageRequest.builder(attacker, other, CombatDamageType.MAGIC).disableDamage().build().resolve()

        override fun attack() = (attacker as PublicAntiSanta).castSnare()
    }
}
