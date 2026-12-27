package game.bot.scripts.quests

import api.predef.*
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<FightArenaBotScript.Data>(FightArenaBotScript::class) { bot, data ->
        FightArenaBotScript(bot, data)
    }
}
