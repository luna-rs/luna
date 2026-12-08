package game.bot.scripts

import api.predef.*
import game.bot.scripts.GrandTreeBotScript.GrandTreeData
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<GrandTreeData>(GrandTreeBotScript::class) { bot, data ->
        GrandTreeBotScript(bot, data)
    }
}
