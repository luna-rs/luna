package game.bot.scripts

import api.predef.*
import game.bot.scripts.PiratesTreasureBotScript.PiratesTreasureData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<PiratesTreasureData>(PiratesTreasureBotScript::class) { bot, _ ->
        PiratesTreasureBotScript(bot)
    }
}
