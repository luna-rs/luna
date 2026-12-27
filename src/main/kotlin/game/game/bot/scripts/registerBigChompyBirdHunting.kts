package game.bot.scripts

import api.predef.*
import game.bot.scripts.BigChompyBirdHuntingBotScript.HuntData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<HuntData>(BigChompyBirdHuntingBotScript::class) { bot, data ->
        BigChompyBirdHuntingBotScript(bot, data)
    }
}
