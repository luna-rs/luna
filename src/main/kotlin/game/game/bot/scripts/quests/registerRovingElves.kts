package game.bot.scripts.quests

import api.predef.*
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<RovingElvesBotScript.Data>(RovingElvesBotScript::class) { bot, data ->
        RovingElvesBotScript(bot, data)
    }
}
