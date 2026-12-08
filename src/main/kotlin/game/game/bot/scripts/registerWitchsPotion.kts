package game.bot.scripts

import api.predef.*
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<WitchsPotionBotScript.Data>(WitchsPotionBotScript::class) { bot, data ->
        WitchsPotionBotScript(bot, data)
    }
}
