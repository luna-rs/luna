
package game.bot.scripts

import api.predef.*
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

on(ServerLaunchEvent::class) {
    world.botManager.scriptManager.addScript<BiohazardBotScript.Data>(BiohazardBotScript::class) { bot, data ->
        BiohazardBotScript(bot, data)
    }
}
