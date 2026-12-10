package game.bot.scripts

import api.predef.*
import game.bot.scripts.GertrudesCatBotScript.GertrudesCatData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<GertrudesCatData>(GertrudesCatBotScript::class) { bot, _ ->
        GertrudesCatBotScript(bot)
    }
}
