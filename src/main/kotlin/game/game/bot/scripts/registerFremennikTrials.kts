package game.bot.scripts

import api.predef.*
import game.bot.scripts.FremennikTrialsBotScript.TrialsData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<TrialsData>(FremennikTrialsBotScript::class) { bot, data ->
        FremennikTrialsBotScript(bot, data)
    }
}
