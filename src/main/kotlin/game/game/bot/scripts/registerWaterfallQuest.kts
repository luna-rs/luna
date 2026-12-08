package game.bot.scripts

import api.predef.*
import game.bot.scripts.WaterfallQuestBotScript.WaterfallData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<WaterfallData>(WaterfallQuestBotScript::class) { bot, data ->
        WaterfallQuestBotScript(bot, data)
    }
}
