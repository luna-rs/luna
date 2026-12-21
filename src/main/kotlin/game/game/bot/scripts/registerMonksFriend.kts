package game.bot.scripts

import api.predef.*
import game.bot.scripts.MonksFriendBotScript.MonksFriendData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<MonksFriendData>(MonksFriendBotScript::class) { bot, _ ->
        MonksFriendBotScript(bot)
    }
}
