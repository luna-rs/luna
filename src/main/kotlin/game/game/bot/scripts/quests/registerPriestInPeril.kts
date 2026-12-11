package game.bot.scripts.quests

import api.predef.*
import game.bot.scripts.quests.PriestInPerilBotScript.PriestInPerilData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<PriestInPerilData>(PriestInPerilBotScript::class) { bot, data ->
        PriestInPerilBotScript(bot, data)
    }
}
