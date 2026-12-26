package game.bot.scripts

import api.predef.*
import game.bot.scripts.LostTribeBotScript.Data
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<Data>(LostTribeBotScript::class) { bot, data ->
        LostTribeBotScript(bot, data)
    }
}
