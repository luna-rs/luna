package game.bot.scripts.quests

import api.predef.*
import game.bot.scripts.quests.DesertTreasureBotScript.Data
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<Data>(DesertTreasureBotScript::class) { bot, data ->
        DesertTreasureBotScript(bot, data)
    }
}
