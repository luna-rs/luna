package engine.combat.status.hooks

import api.predef.ext.ticks
import com.google.gson.JsonObject
import engine.combat.status.StatusEffect
import engine.combat.status.StatusEffectType
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill

/**
 * Disease weakens a random skill, sparing hitpoints. Remaining severity survives logout.
 *
 * @author lare96
 */
class DiseaseStatusEffect(player: Player, private var severity: Int = 0) :
    StatusEffect<Player>(player, 30.ticks, StatusEffectType.DISEASED, true) {

    override fun startEffect(restored: Boolean) {
        if (!restored) mob.sendMessage("You have become diseased!")
    }

    override fun run(): Boolean {
        if (severity <= 0) return true
        val skill = (Skill.ATTACK..Skill.RUNECRAFTING).filter { it != Skill.HITPOINTS }.random()
        mob.skill(skill).adjustLevel(-(1..5).random())
        mob.sendMessage("Disease has drained your stats.")
        return --severity <= 0
    }

    override fun load(obj: JsonObject?) {
        severity = obj?.get("severity")?.asInt ?: 0
    }

    override fun save() = JsonObject().apply { addProperty("severity", severity) }
}
