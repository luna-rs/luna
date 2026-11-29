package game.bot.scripts

import api.predef.*
import game.bot.scripts.MurderMysteryBotScript.Data
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<Data>(MurderMysteryBotScript::class) { bot, data ->
        MurderMysteryBotScript(bot, data)
    }
}
