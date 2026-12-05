package game.bot.scripts

import api.predef.*
import game.bot.scripts.WitchsHouseBotScript.WitchsHouseData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<WitchsHouseData>(WitchsHouseBotScript::class) { bot, data ->
        WitchsHouseBotScript(bot, data)
    }
}
