package game.bot.scripts

import api.predef.*
import game.bot.scripts.JunglePotionBotScript.Data
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<Data>(JunglePotionBotScript::class) { bot, data ->
        JunglePotionBotScript(bot, data)
    }
}
