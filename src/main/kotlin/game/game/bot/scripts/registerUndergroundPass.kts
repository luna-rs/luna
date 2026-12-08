package game.bot.scripts

import api.predef.*
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<UndergroundPassBotScript.Data>(UndergroundPassBotScript::class) { bot, data ->
        UndergroundPassBotScript(bot, data)
    }
}
