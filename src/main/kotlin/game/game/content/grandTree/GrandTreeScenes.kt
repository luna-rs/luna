package game.content.grandTree

import api.attr.Attr
import api.attr.getValue
import api.predef.ext.*
import game.content.grandTree.GrandTree as Quest
import game.content.grandTree.GrandTree.shipyardOffice
import game.content.grandTree.GrandTree.shipyardPassword
import io.luna.game.model.EntityState
import io.luna.game.model.Locatable
import io.luna.game.model.Position
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatRestriction

/**
 * Restores the quest's temporary participants and confines each demon encounter to its owner.
 *
 * @author lare96
 */
object GrandTreeScenes {
    private val Player.cast by Attr.obj { mutableMapOf<Int, SceneNpc>() }

    fun restore(player: Player) {
        val stage = Quest.stage(player)
        if (stage in Quest.PRISONER_FOUND..Quest.PLANS_FOUND) spawn(player, Quest.CHARLIE, Quest.prisoner)
        if (stage in Quest.RELEASED..Quest.ORDER_FOUND && player.shipyardOffice &&
            player.position.isWithinDistance(Quest.foremanOffice, 10)) {
            spawn(player, Quest.FOREMAN, Quest.foremanOffice)
        }
        if (stage == Quest.TRAPDOOR_SOLVED && player.position.isWithinDistance(Quest.tunnelLanding, 8)) {
            tunnelEntry(player)
        }
    }

    fun tunnelEntry(player: Player) {
        if (Quest.stage(player) != Quest.TRAPDOOR_SOLVED || actor(player, Quest.DEMON) != null) return
        val glough = spawn(player, Quest.GLOUGH, Quest.tunnelGlough) ?: return
        player.sendMessage("You can hear footsteps approaching.")
        challenge(player, glough)
    }

    fun challenge(player: Player, glough: SceneNpc) {
        if (Quest.stage(player) != Quest.TRAPDOOR_SOLVED || actor(player, Quest.DEMON) != null ||
            !player.position.isWithinDistance(glough.position, 8)) return
        player.newDialogue().npc(Quest.GLOUGH, "You were right, human. Soon this tree will be thirty battleships!")
            .npc(Quest.GLOUGH, "You won't live to tell the King. Meet my little friend!")
            .then {
                if (Quest.stage(it) == Quest.TRAPDOOR_SOLVED && it.isAlive && glough.state == EntityState.ACTIVE &&
                    it.position.isWithinDistance(glough.position, 8)) {
                    val demon = spawn(it, Quest.DEMON, Quest.demonSpawn) ?: return@then
                    it.world.npcs.remove(glough)
                    demon.combat.attack(it)
                }
            }.open()
    }

    fun owns(player: Player, npc: Npc) = npc !is SceneNpc || npc.owner === player

    fun actor(player: Player, id: Int) = player.cast[id]?.takeIf { it.state == EntityState.ACTIVE }

    private fun spawn(player: Player, id: Int, position: Position): SceneNpc? {
        actor(player, id)?.let { return it }
        if (player.state != EntityState.ACTIVE || !player.isAlive) return null
        val npc = SceneNpc(player, id, position)
        if (!player.world.npcs.add(npc)) return null
        player.cast[id] = npc
        return npc
    }

    private fun needed(player: Player, npc: SceneNpc): Boolean {
        if (player.state != EntityState.ACTIVE || !player.isAlive) return false
        val stage = Quest.stage(player)
        return when (npc.id) {
            Quest.CHARLIE -> stage in Quest.PRISONER_FOUND..Quest.PLANS_FOUND
            Quest.FOREMAN -> stage in Quest.RELEASED..Quest.ORDER_FOUND && player.shipyardPassword &&
                player.position.isWithinDistance(npc.basePosition, 18)
            Quest.GLOUGH -> stage == Quest.TRAPDOOR_SOLVED && player.position.isWithinDistance(npc.basePosition, 17)
            Quest.DEMON -> stage == Quest.TRAPDOOR_SOLVED && player.position.isWithinDistance(npc.position, 17)
            else -> false
        }
    }

    /**
     * A private NPC in the shared map. The combat target is checked even for attacks sent directly by a client.
     *
     * @author lare96
     */
    class SceneNpc(val owner: Player, id: Int, position: Position) : Npc(owner.context, id, position), CombatRestriction {
        init {
            respawnTicks = -1
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun isViewableFrom(other: Locatable) = other === owner && super.isViewableFrom(other)

        override fun canFight(opponent: Mob) = (id == Quest.DEMON || id == Quest.FOREMAN) &&
            opponent === owner && state == EntityState.ACTIVE && needed(owner, this)

        override fun onSpawn() {
            val spawned = world.currentTick
            world.schedule(1) { task ->
                if (state != EntityState.ACTIVE) {
                    task.cancel()
                } else if (isAlive && (!needed(owner, this) || id == Quest.DEMON && world.currentTick - spawned >= 1000)) {
                    world.npcs.remove(this)
                    task.cancel()
                }
            }
        }

        override fun onInactive() {
            if (owner.cast[id] === this) owner.cast.remove(id)
        }
    }
}
