package game.content.undergroundPass

import api.combat.death.DeathHookHandler
import api.predef.*
import io.luna.game.model.mob.Player

npc1(PassServices.DARK_MAGE) { PassServices.talkToDarkMage(plr, targetNpc) }
npc1(PassServices.KLANK) { PassServices.talkToKlank(plr, targetNpc) }

DeathHookHandler.addNpcHook(PassServices.DISCIPLE) {
    death {
        val killer = source as? Player ?: return@death
        PassServices.dropBrokenStaff(killer, victim)
    }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}
