package game.bot.scripts

import api.predef.*
import game.bot.scripts.ClockTowerBotScript.ClockTowerData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<ClockTowerData>(ClockTowerBotScript::class) { bot, data ->
        ClockTowerBotScript(bot, data)
    }
}
