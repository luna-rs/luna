package game.content.natureSpirit

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.*
import game.content.natureSpirit.NatureSpirit as Quest
import game.obj.entrances.Entrance
import game.obj.entrances.Entrances
import game.player.Sound
import io.luna.game.model.EntityState
import io.luna.game.model.LocalGraphic
import io.luna.game.model.LocalProjectile
import io.luna.game.model.Locatable
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation

/**
 * Keeps each player's apparition and transformation separate in the shared grotto.
 *
 * @author lare96
 */
object NatureSpiritScene {
    private var Player.fillimanActor by Attr.nullableObj(Filliman::class)
    private const val CAST = 811
    private const val STAR = 268
    private const val TRANSFORM = 266

    fun enter(player: Player) {
        Entrances.use(player, Entrance.GROTTO_IN) {
            Quest.advance(it, Quest.RITUAL, Quest.ENTERED_GROTTO)
            update(it)
        }
    }

    fun update(player: Player) {
        val stage = Quest.stage(player)
        val inCamp = Quest.entrance.isWithinDistance(player.position, 6)
        if (inCamp && stage == Quest.STARTED) Quest.enteredSwamp(player)
        val indoors = Quest.interior.isWithinDistance(player.position, 10)
        val id = when {
            inCamp && stage in Quest.STARTED..Quest.RITUAL -> Quest.FILLIMAN
            indoors && stage == Quest.ENTERED_GROTTO -> Quest.FILLIMAN
            indoors && stage in Quest.TRANSFORMED..Quest.COMPLETE -> Quest.SPIRIT
            else -> 0
        }
        val actor = player.fillimanActor
        if (actor != null && actor.state == EntityState.ACTIVE) {
            if (actor.id == id && (actor.position.z == player.z)) return
            remove(player)
        }
        if (id == 0 || !player.isAlive || player.state != EntityState.ACTIVE) return
        val npc = Filliman(player, id, if (indoors) Quest.interior else Quest.filliman)
        if (player.world.npcs.add(npc)) {
            player.fillimanActor = npc
            player.playSound(Sound.GHAST_APPEAR)
        }
    }

    fun remove(player: Player) {
        player.fillimanActor?.let { if (it.state == EntityState.ACTIVE) player.world.npcs.remove(it) }
        player.fillimanActor = null
    }

    fun owns(player: Player, npc: Npc) = npc is Filliman && npc.owner === player && npc.state == EntityState.ACTIVE

    fun magic(player: Player, npc: Npc, sources: List<Position>) {
        npc.animation(Animation(CAST))
        val view = ChunkUpdatableView.localView(player)
        sources.forEach { source ->
            LocalProjectile.followPath(player.context).setSourcePosition(source).setTargetPosition(npc.position)
                .setId(STAR).setStartHeight(40).setEndHeight(30).setTicksToStart(0).setTicksToEnd(42)
                .setInitialSlope(10).setView(view).build().display()
        }
        for ((height, delay) in listOf(0 to 30, 64 to 35, 128 to 40)) {
            LocalGraphic(player.context, TRANSFORM, height, delay, npc.position, view).display()
        }
    }

    /**
     * A non-combat apparition visible only to the player progressing through the quest.
     *
     * @author lare96
     */
    class Filliman(val owner: Player, id: Int, tile: Position) : Npc(owner.context, id, tile) {
        init {
            respawnTicks = -1
        }

        override fun isViewableFrom(other: Locatable) = other === owner && super.isViewableFrom(other)
    }
}