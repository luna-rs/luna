package game.npc.spawn.whiteWolfMountain

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.quests.Quest
import game.content.quests.QuestGates
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.PlayerTickEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression
import io.luna.game.model.mob.varp.Varbit

val ROHAK_SPAWN = 3401
val ROHAK = 3403
val ROHAK_NAME_VARBIT = 1890

// TODO Recipe for Disaster: unlock this when Freeing the Mountain Dwarf is complete.
fun canBuy(plr: Player) = QuestGates.passes(plr, Quest.RECIPE_FOR_DISASTER)

on(LoginEvent::class) {
    plr.sendVarbit(Varbit(ROHAK_NAME_VARBIT, if (canBuy(plr)) 1 else 0))
}

on(PlayerTickEvent::class) { DwarvenRockCake.checkCooling(plr) }

npc1(ROHAK_SPAWN) {
    if (canBuy(plr)) {
        plr.newDialogue()
            .npc(ROHAK, Expression.DEFAULT, "Would you like a rock cake?", "It'll cost you ${DwarvenRockCake.PRICE} coins.")
            .options("Yes, please.", { if (canBuy(it)) DwarvenRockCake.buy(it) }, "No thanks.", { })
            .open()
    } else {
        plr.sendMessage("You must free the Mountain Dwarf before you can buy a rock cake.")
    }
}

item1(DwarvenRockCake.HOT) { DwarvenRockCake.eat(plr, index) }
item1(DwarvenRockCake.COOLED) { DwarvenRockCake.eat(plr, index) }

DeathHookHandler.addNpcHook(3406) {
    death { (source as? Player)?.let(DwarvenRockCake::coolAfterIcefiend) }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}
