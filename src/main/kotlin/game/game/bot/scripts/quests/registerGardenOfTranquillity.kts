package game.bot.scripts.quests

import api.predef.*
import game.bot.scripts.quests.GardenOfTranquillityBotScript.GardenOfTranquillityData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<GardenOfTranquillityData>(GardenOfTranquillityBotScript::class) { bot, data ->
        GardenOfTranquillityBotScript(bot, data)
    }
}
