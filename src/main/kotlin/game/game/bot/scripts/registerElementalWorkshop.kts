package game.bot.scripts

import api.predef.*
import game.bot.scripts.ElementalWorkshopBotScript.WorkshopData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<WorkshopData>(ElementalWorkshopBotScript::class) { bot, data ->
        ElementalWorkshopBotScript(bot, data)
    }
}
