package game.bot.scripts.quests

import api.predef.*
import game.bot.scripts.quests.ShadesOfMorttonBotScript.MorttonData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<MorttonData>(ShadesOfMorttonBotScript::class) { bot, data ->
        ShadesOfMorttonBotScript(bot, data)
    }
}
