package game.bot.scripts

import api.predef.*
import game.bot.scripts.PlagueCityBotScript.PlagueCityData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<PlagueCityData>(PlagueCityBotScript::class) { bot, data ->
        PlagueCityBotScript(bot, data)
    }
}
