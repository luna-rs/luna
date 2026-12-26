package game.bot.scripts.quests

import api.predef.*
import game.bot.scripts.quests.FenkenstrainBotScript.Attempt
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<Attempt>(FenkenstrainBotScript::class) { bot, data ->
        FenkenstrainBotScript(bot, data)
    }
}
