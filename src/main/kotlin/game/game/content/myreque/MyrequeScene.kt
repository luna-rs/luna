package game.content.myreque

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.*
import game.content.myreque.MyrequeQuest as Quest
import game.obj.entrances.Entrances
import game.player.Sound
import io.luna.game.action.impl.LockedAction
import io.luna.game.model.EntityState
import io.luna.game.model.LocalProjectile
import io.luna.game.model.Locatable
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.combat.CombatRestriction

/**
 * Player-specific tavern appearances and ambush actors in the cache's existing hideout copies.
 *
 * @author lare96
 */
object MyrequeScene {
    private var Player.tavernActor by Attr.nullableObj(SceneNpc::class)
    private var Player.hellhound by Attr.nullableObj(SceneNpc::class)
    private val Player.cast by Attr.obj { mutableListOf<SceneNpc>() }

    fun owns(player: Player, npc: Npc) = npc is SceneNpc && npc.owner === player && npc.state == EntityState.ACTIVE

    private fun nearHideout(player: Player) =
        player.z == 0 && player.position.isWithinDistance(Quest.hideout, 15)

    fun update(player: Player) {
        if (!player.isAlive || player.state != EntityState.ACTIVE) {
            remove(player)
            return
        }
        val stage = Quest.stage(player)
        val tavernId = if (stage >= Quest.AMBUSH) Quest.STRANGER else Quest.VANSTROM
        if (player.position.isWithinDistance(Quest.tavern, 12)) {
            if (player.tavernActor?.let { it.id == tavernId && it.state == EntityState.ACTIVE } != true) {
                removeActor(player.tavernActor)
                player.tavernActor = spawn(player, tavernId, Quest.tavern)
            }
        } else {
            removeActor(player.tavernActor)
            player.tavernActor = null
        }
        if (stage == Quest.AMBUSH && nearHideout(player)) {
            if (player.hellhound?.state != EntityState.ACTIVE) {
                val beast = spawn(player, Quest.HELLHOUND, Quest.hound) ?: return
                player.hellhound = beast
                beast.animation(Animation(1498))
                player.playSound(Sound.SUMMON_SKELETALHOUND)
                player.sendMessage("The skeletal hellhound attacks!")
                beast.combat.attack(player)
            }
        } else if (player.hellhound?.isAlive == true) {
            removeActor(player.hellhound)
            player.hellhound = null
        }
    }

    fun enter(player: Player) {
        val stage = Quest.stage(player)
        val destination = if (stage in Quest.UNDERGROUND..Quest.WEAPONS_DELIVERED)
            Position(Quest.hideout.x, Quest.hideout.y, 3) else Quest.hideout
        Entrances.travel(player, destination, arriveDelay = true) { update(it) }
    }

    fun ambush(player: Player) {
        if (Quest.stage(player) != Quest.WEAPONS_DELIVERED || player.z != 3 ||
            !player.position.isWithinDistance(Position(Quest.veliaf.x, Quest.veliaf.y, 3), 12)) return
        val origin = player.position
        // The north-eastern second-floor copy is used by the original cutscene.
        val centre = Position(3506, 9837, 2)
        player.submitAction(object : LockedAction(player) {
            private var completed = false
            private var vanstrom: SceneNpc? = null
            private var sani: SceneNpc? = null
            private var harold: SceneNpc? = null
            private var veliaf: SceneNpc? = null

            override fun onLock() {
                mob.walking.clear()
                mob.move(Position(origin.x, origin.y, 2))
                fun actor(id: Int, tile: Position): SceneNpc? = spawn(mob, id, tile)?.also { mob.cast += it }
                veliaf = actor(Quest.VELIAF, centre.translate(0, 1))
                sani = actor(Quest.SANI, centre.translate(2, 0))
                harold = actor(Quest.HAROLD, centre.translate(-2, 0))
                for ((id, tile) in Quest.members) {
                    if (id != Quest.SANI && id != Quest.HAROLD) actor(id, Position(tile.x, tile.y, 2))
                }
                vanstrom = actor(Quest.MIST, centre.translate(0, -1))
                veliaf?.speak("Team! There's a vampire in the room!")
                mob.playSound(Sound.MIST_APPEARS)
                mob.sendMessage("A shifting mist enters the room.")
            }

            override fun run(): Boolean {
                if (!mob.isAlive || Quest.stage(mob) != Quest.WEAPONS_DELIVERED) return true
                when (executions) {
                    3 -> {
                        vanstrom?.transform(Quest.VANSTROM_STANDING)
                        mob.playSound(Sound.VANSTROM_APPEARS)
                        vanstrom?.speak("Ha! You took me straight to them!")
                    }
                    7 -> {
                        sani?.speak("It's Vanstrom! We're dead!")
                        vanstrom?.face(sani?.position ?: centre)
                    }
                    10 -> {
                        throwKnife(mob, vanstrom, sani)
                        sani?.animation(Animation(836))
                        mob.sendMessage("Vanstrom murders Sani Piliu.")
                    }
                    13 -> {
                        removeActor(sani)
                        vanstrom?.face(harold?.position ?: centre)
                        vanstrom?.speak("Sorry, Harold, you too!")
                    }
                    16 -> {
                        throwKnife(mob, vanstrom, harold)
                        harold?.animation(Animation(836))
                        mob.sendMessage("Vanstrom murders Harold Evans.")
                    }
                    19 -> {
                        removeActor(harold)
                        vanstrom?.transform(1580)
                        vanstrom?.animation(Animation(1499))
                        vanstrom?.speak("My pet will finish you off!")
                        mob.playSound(Sound.VANSTROM_WINGS)
                    }
                    22 -> vanstrom?.transform(Quest.VAMPIRE)
                    25 -> {
                        removeActor(vanstrom)
                        mob.playSound(Sound.VANSTROM_DISAPPEARS)
                        completed = Quest.advance(mob, Quest.WEAPONS_DELIVERED, Quest.AMBUSH)
                        mob.move(Quest.hideout)
                        return true
                    }
                }
                return false
            }

            override fun onUnlock() {
                clearCast(mob)
                if (!completed && mob.isAlive && mob.z == 2) mob.move(origin)
                if (completed) update(mob)
            }

            override fun getPersistencePosition() = if (completed) mob.position else origin
        })
    }

    private fun throwKnife(player: Player, attacker: SceneNpc?, target: SceneNpc?) {
        if (attacker == null || target == null) return
        attacker.animation(Animation(385))
        LocalProjectile.followPath(player.context).setSourcePosition(attacker.position).setTargetPosition(target.position)
            .setId(214).setStartHeight(40).setEndHeight(36).setTicksToStart(0).setTicksToEnd(32)
            .setInitialSlope(11).setView(ChunkUpdatableView.localView(player)).build().display()
    }

    fun defeated(npc: Npc, source: Mob?) {
        if (npc !is SceneNpc || npc.id != Quest.HELLHOUND || source !== npc.owner) return
        val player = npc.owner
        if (Quest.advance(player, Quest.AMBUSH, Quest.SAVED_MYREQUE)) {
            val tile = npc.position
            for ((dx, dy) in listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1)) {
                npc.world.addItem(532, position = tile.translate(dx, dy), plr = player)
            }
            for ((dx, dy) in listOf(2 to 0, 2 to -1)) {
                npc.world.addItem(1619, position = tile.translate(dx, dy), plr = player)
            }
        }
        removeActor(npc)
        if (player.hellhound === npc) player.hellhound = null
    }

    fun remove(player: Player) {
        removeActor(player.tavernActor)
        player.tavernActor = null
        removeActor(player.hellhound)
        player.hellhound = null
        clearCast(player)
    }

    private fun clearCast(player: Player) {
        player.cast.forEach(::removeActor)
        player.cast.clear()
    }

    private fun removeActor(actor: SceneNpc?) {
        if (actor?.state == EntityState.ACTIVE) actor.world.npcs.remove(actor)
    }

    private fun spawn(player: Player, id: Int, tile: Position): SceneNpc? {
        val actor = SceneNpc(player, id, tile)
        return actor.takeIf { player.world.npcs.add(it) }
    }

    /**
     * Only its owner may see or fight a temporary quest participant.
     *
     * @author lare96
     */
    class SceneNpc(val owner: Player, id: Int, tile: Position) : Npc(owner.context, id, tile), CombatRestriction {
        init {
            respawnTicks = -1
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null
        override fun isViewableFrom(other: Locatable) = other === owner && super.isViewableFrom(other)
        override fun canFight(opponent: Mob) =
            id == Quest.HELLHOUND && opponent === owner && Quest.stage(owner) == Quest.AMBUSH
    }
}
