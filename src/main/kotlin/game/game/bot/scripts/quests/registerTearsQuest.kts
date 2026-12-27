package game.bot.scripts.quests

import api.predef.*
import game.bot.scripts.quests.TearsQuestBotScript.TearsQuestData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<TearsQuestData>(TearsQuestBotScript::class) { bot, _ ->
        TearsQuestBotScript(bot)
    }
}
