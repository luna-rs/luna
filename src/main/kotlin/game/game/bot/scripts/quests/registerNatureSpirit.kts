package game.bot.scripts.quests

import api.predef.*
import game.bot.scripts.quests.NatureSpiritBotScript.NatureSpiritData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<NatureSpiritData>(NatureSpiritBotScript::class) { bot, data ->
        NatureSpiritBotScript(bot, data)
    }
}