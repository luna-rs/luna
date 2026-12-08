package game.content.shiloVillage

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.addItem
import api.predef.ext.removeItem
import api.predef.ext.schedule
import api.predef.ext.scheduleOnce
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatRestriction
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.mob.NpcAggressionProfile
import game.content.shiloVillage.ShiloVillage as Quest

/**
 * The three successive forms of Nazastarool. Each hunter's fight and recovery are independent.
 *
 * @author lare96
 */
object Nazastarool {
    val ids = listOf(507, 508, 509)
    private var Player.form by Attr.nullableObj(Form::class)
    private var Player.remainsDrop by Attr.nullableObj(GroundItem::class)

    fun search(player: Player, at: Position) {
        if (Quest.complete(player)) {
            player.sendMessage("Rashiliyia's remains have been laid to rest.")
            return
        }
        if (Quest.stage(player) < Quest.OFFERED_BONES || !Quest.wearingBeads(player)) {
            player.sendMessage("The dolmen lies silent.")
            return
        }
        if (Quest.owns(player, Quest.REMAINS)) {
            player.sendMessage("There is nothing else on the dolmen.")
            return
        }
        if (Quest.hasClue(player, Quest.Clue.GHOST)) {
            if (takeRemains(player)) {
                player.remainsDrop?.let { player.world.removeItem(it) }
                player.remainsDrop = null
            }
            return
        }
        if (player.form?.let { it.state == EntityState.ACTIVE && it.isAlive } == true) return
        player.newDialogue().text("The ground shakes and a voice booms from the dolmen.")
            .then { summon(it, at) }.open()
    }

    private fun summon(player: Player, at: Position) {
        if (!player.isAlive || player.state != EntityState.ACTIVE || !player.position.isWithinDistance(at, 8) ||
            !Quest.wearingBeads(player) || Quest.complete(player) || Quest.owns(player, Quest.REMAINS) ||
            player.form?.let { it.state == EntityState.ACTIVE && it.isAlive } == true) return
        val next = Quest.forms.indexOfFirst { !Quest.hasClue(player, it) }
        if (next < 0) return
        val form = Form(player, next, player.position, at)
        if (!player.world.npcs.add(form)) return
        player.form = form
        form.speak(listOf("I am Nazastarool! Prepare to die!", "Your death will be swift.", "Soon you will serve Rashiliyia.")[next])
        form.combat.attack(player)
    }

    fun defeated(victim: Mob, killer: Mob?) {
        val form = victim as? Form ?: return
        val player = form.owner
        if (player !== killer || player.form !== form || !player.isAlive ||
            !player.position.isWithinDistance(form.dolmen, 12)) return
        player.form = null
        Quest.record(player, Quest.forms[form.formNumber])
        if (form.formNumber == ids.lastIndex) {
            player.sendMessage("Something appears on the dolmen as Nazastarool's voice fades.")
            player.remainsDrop = player.world.addItem(Quest.REMAINS, position = form.dolmen, plr = player)
        } else {
            val message = if (form.formNumber == 0) "The bones rise again and form a giant skeleton."
                          else "A vengeful ghost takes shape above the fallen skeleton."
            player.sendMessage(message)
            player.world.scheduleOnce(3) { summon(player, form.dolmen) }
        }
    }

    fun pickup(player: Player, item: GroundItem): Boolean {
        if (item.id != Quest.REMAINS || !ShiloTombs.inRashiliyia(item.position)) return false
        if (item.state == EntityState.ACTIVE && item.isVisibleTo(player) && player.remainsDrop === item &&
            takeRemains(player)) {
            player.world.removeItem(item)
            player.remainsDrop = null
        }
        return true
    }

    private fun takeRemains(player: Player): Boolean {
        if (Quest.stage(player) !in Quest.OFFERED_BONES..Quest.RETRIEVED_REMAINS ||
            !Quest.hasClue(player, Quest.Clue.GHOST)) return false
        if (!Quest.find(player, Quest.REMAINS, "You recover the mummified remains of Rashiliyia.")) return false
        Quest.advance(player, Quest.RETRIEVED_REMAINS)
        Quest.clearForms(player)
        return true
    }

    fun logout(player: Player) {
        player.form?.let { if (it.state == EntityState.ACTIVE && it.isAlive) player.world.npcs.remove(it) }
        player.form = null
        player.remainsDrop?.let { player.world.removeItem(it) }
        player.remainsDrop = null
    }

    /**
     * A native combat NPC that can fight only the player who summoned it.
     *
     * @author lare96
     */
    class Form(val owner: Player, val formNumber: Int, spawn: Position, val dolmen: Position) :
        Npc(owner.context, ids[formNumber], spawn), CombatRestriction {
        init {
            respawnTicks = -1
            combat.retreatPolicy = RetreatPolicy.NONE
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun canFight(opponent: Mob): Boolean =
            opponent === owner && owner.state == EntityState.ACTIVE && owner.isAlive && !Quest.complete(owner) &&
                owner.position.isWithinDistance(dolmen, 12)

        override fun onSpawn() {
            var age = 0
            world.schedule(1) { task ->
                if (state != EntityState.ACTIVE || !isAlive) task.cancel()
                else if (!canFight(owner) || ++age >= 500) {
                    if (owner.form === this) owner.form = null
                    world.npcs.remove(this)
                    task.cancel()
                }
            }
        }
    }
}
