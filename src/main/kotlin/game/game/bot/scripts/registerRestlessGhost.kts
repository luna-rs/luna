package game.bot.scripts

import api.predef.*
import game.bot.scripts.RestlessGhostBotScript.RestlessGhostData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<RestlessGhostData>(RestlessGhostBotScript::class) { bot, data ->
        RestlessGhostBotScript(bot, data)
    }
}
