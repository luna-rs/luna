package game.bot.scripts

import api.predef.*
import game.bot.scripts.FamilyCrestBotScript.CrestData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<CrestData>(FamilyCrestBotScript::class) { bot, data ->
        FamilyCrestBotScript(bot, data)
    }
}
