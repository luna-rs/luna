package game.bot.scripts.quests

import api.predef.*
import game.bot.scripts.quests.RecruitmentDriveBotScript
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<QuestAttemptData>(RecruitmentDriveBotScript::class) { bot, data ->
        RecruitmentDriveBotScript(bot, data)
    }
}