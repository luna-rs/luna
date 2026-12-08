package game.bot.scripts

import api.predef.*
import game.bot.scripts.DoricsQuestBotScript.DoricsQuestData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<DoricsQuestData>(DoricsQuestBotScript::class) { bot, _ ->
        DoricsQuestBotScript(bot)
    }
}
