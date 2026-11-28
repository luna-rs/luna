package game.content.fremennikTrials

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.schedule
import engine.obj.LadderDestination
import game.content.fremennikTrials.FremennikTrials.Trial
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.EntityType
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatRestriction
import io.luna.game.model.mob.movement.wandering.WanderingFrequency

/**
 * Sigli's talisman tracks an individual Draugen and stores proof that its owner defeated it.
 *
 * @author lare96
 */
object DraugenHunt {
    const val SIGLI = 1281
    const val DRAUGEN = 1279
    const val EMPTY = 3697
    const val CHARGED = 3696
    const val OFFER = "Ask about the Huntsman's trial"
    const val ACCEPT = "Yes, I'll hunt the Draugen."
    const val TRACK_PREFIX = "The talisman guides you "
    const val FOUND = "The Draugen is here! Beware!"
    private const val BUTTERFLY = 1280
    internal const val WANDER_RADIUS = 20
    // Saved area numbers are one-based; keep these entries in order.
    internal val trackingAreas = listOf(Position(2688, 3572), Position(2720, 3616), Position(2656, 3616),
        Position(2720, 3680))
    private var Player.trailArea by Attr.int().persist("fremennik_trials_draugen_area")
    private var Player.butterfly by Attr.nullableObj(Butterfly::class)
    private var Player.prey by Attr.nullableObj(Draugen::class)

    fun offer(player: Player) {
        val stage = FremennikTrials.trialStage(player, Trial.SIGLI)
        val dialogue = player.newDialogue()
        when (stage) {
            0 -> dialogue.npc(SIGLI, "I will vote for you if you track and defeat the Draugen.",
                "My talisman can find it and absorb its essence.")
                .options(ACCEPT, { provide(it, 0) }, "No, thank you.", { it.overlays.closeWindows() })
            1 -> if (owns(player, EMPTY)) {
                dialogue.npc(SIGLI, "Follow the directions from your talisman to find the Draugen.")
            } else {
                dialogue.npc(SIGLI, "You've lost your talisman? Here, take another.").then { provide(it, 1) }
            }
            2 -> when {
                player.inventory.contains(CHARGED) -> dialogue.npc(SIGLI, "Your talisman holds the Draugen's essence.",
                    "I'll vouch for you at the council.")
                    .then {
                        if (it.inventory.contains(CHARGED) &&
                            FremennikTrials.advanceTrial(it, Trial.SIGLI, 2, Trial.SIGLI.passed)) it.inventory.remove(CHARGED)
                    }
                owns(player, CHARGED) -> dialogue.npc(SIGLI, "Bring me the charged talisman from your bank.")
                else -> dialogue.npc(SIGLI, "Without the talisman there is no proof.",
                    "Take another and track the Draugen again.").then { provide(it, 2) }
            }
            else -> dialogue.npc(SIGLI, "You have my vote, outerlander.")
        }
        dialogue.open()
    }

    private fun provide(player: Player, stage: Int) {
        if (!FremennikTrials.active(player) || owns(player, EMPTY) ||
            FremennikTrials.trialStage(player, Trial.SIGLI) != stage) return
        if (!player.inventory.hasSpaceFor(Item(EMPTY))) {
            player.sendMessage("You need a free inventory space for Sigli's talisman.")
            return
        }
        if (stage == 1 || FremennikTrials.changeTrial(player, Trial.SIGLI, stage, 1)) player.inventory.add(EMPTY)
    }

    fun track(player: Player) {
        if (!hunting(player) || player.z != 0) return
        val current = player.prey
        if (current != null) {
            if (current.canFight(player)) {
                player.sendMessage(FOUND)
                return
            }
            player.prey = null
            if (current.state == EntityState.ACTIVE && current.isAlive) player.world.npcs.remove(current)
        }
        val butterfly = player.butterfly?.takeIf { it.state == EntityState.ACTIVE }
            ?: startTrail(player) ?: return
        val trail = butterfly.position
        if (player.position.isWithinDistance(trail, 3)) {
            val spawn = Direction.NESW.firstNotNullOfOrNull { direction ->
                player.position.translate(1, direction).takeIf { tile ->
                    LadderDestination.canLand(tile) &&
                        player.world.collisionManager.traversable(player.position, EntityType.PLAYER, direction)
                }
            } ?: return
            val draugen = Draugen(player, spawn)
            if (player.world.npcs.add(draugen)) {
                player.prey = draugen
                clearTrail(player)
                player.sendMessage(FOUND)
                draugen.combat.attack(player)
            }
            return
        }
        val northSouth = when (trail.y.compareTo(player.y)) {
            -1 -> "south"
            1 -> "north"
            else -> ""
        }
        val eastWest = when (trail.x.compareTo(player.x)) {
            -1 -> "west"
            1 -> "east"
            else -> ""
        }
        player.sendMessage("$TRACK_PREFIX${listOf(northSouth, eastWest).filter(String::isNotEmpty).joinToString("-")}.")
    }

    private fun hunting(player: Player): Boolean = player.state == EntityState.ACTIVE && player.isAlive &&
        FremennikTrials.active(player) &&
        FremennikTrials.trialStage(player, Trial.SIGLI) == 1 && player.inventory.contains(EMPTY)

    private fun startTrail(player: Player): Butterfly? {
        if (player.trailArea !in 1..trackingAreas.size) player.trailArea = (1..trackingAreas.size).random()
        val butterfly = Butterfly(player, trackingAreas[player.trailArea - 1])
        return butterfly.takeIf { player.world.npcs.add(it) }?.also { player.butterfly = it }
    }

    private fun clearTrail(player: Player) {
        val butterfly = player.butterfly
        player.butterfly = null
        if (butterfly?.state == EntityState.ACTIVE) player.world.npcs.remove(butterfly)
    }

    fun logout(player: Player) {
        clearTrail(player)
        val prey = player.prey
        player.prey = null
        if (prey?.state == EntityState.ACTIVE && prey.isAlive) player.world.npcs.remove(prey)
    }

    private fun owns(player: Player, id: Int): Boolean = player.inventory.contains(id) || player.bank.contains(id)

    /**
     * The visible trail wanders from its verified surface anchor and follows one hunter's attempt.
     *
     * @author lare96
     */
    private class Butterfly(private val owner: Player, anchor: Position) : Npc(owner.context, BUTTERFLY, anchor) {
        init {
            respawnTicks = -1
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun onSpawn() {
            startWandering(WANDER_RADIUS, WanderingFrequency.NORMAL)
            world.schedule(1) { task ->
                if (state != EntityState.ACTIVE) task.cancel()
                else if (!hunting(owner)) {
                    clearTrail(owner)
                    task.cancel()
                }
            }
        }
    }

    /**
     * This adversary belongs to one hunter and clears on logout, retreat or expiration.
     *
     * @author lare96
     */
    class Draugen(val owner: Player, spawn: Position) : Npc(owner.context, DRAUGEN, spawn), CombatRestriction {
        init {
            respawnTicks = -1
            combat.retreatPolicy = RetreatPolicy.NONE
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun canFight(opponent: Mob): Boolean = opponent === owner && state == EntityState.ACTIVE && isAlive &&
            hunting(owner) && owner.position.isWithinDistance(position, 15)

        override fun onSpawn() {
            var age = 0
            world.schedule(1) { task ->
                if (state != EntityState.ACTIVE || !isAlive) task.cancel()
                else if (!canFight(owner) || ++age >= 1000) {
                    if (owner.prey === this) owner.prey = null
                    world.npcs.remove(this)
                    task.cancel()
                }
            }
        }

        internal fun defeatedBy(attacker: Mob) {
            if (attacker !== owner || isAlive || !hunting(owner)) return
            val slot = owner.inventory.computeIndexForId(EMPTY)
            if (slot >= 0 && FremennikTrials.advanceTrial(owner, Trial.SIGLI, 1, 2)) {
                owner.inventory.set(slot, Item(CHARGED))
                owner.trailArea = 0
                owner.prey = null
                owner.sendMessage("The talisman absorbs the Draugen's essence.")
            }
        }
    }
}
