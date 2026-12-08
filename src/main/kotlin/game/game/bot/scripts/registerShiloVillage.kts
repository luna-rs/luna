package game.bot.scripts

import api.predef.*
import game.bot.scripts.ShiloVillageBotScript.Data
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<Data>(ShiloVillageBotScript::class) { bot, data ->
        ShiloVillageBotScript(bot, data)
    }
}
