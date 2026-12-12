package game.bot.scripts.quests

import api.predef.*
import game.bot.scripts.quests.FishingContestBotScript.FishingContestData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<FishingContestData>(FishingContestBotScript::class) { bot, _ ->
        FishingContestBotScript(bot)
    }
}