package game.bot.scripts

import api.predef.*
import game.bot.scripts.KnightsSwordBotScript.Data
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<Data>(KnightsSwordBotScript::class) { bot, data ->
        KnightsSwordBotScript(bot, data)
    }
}
