package engine.bot.dashboard

import api.bot.isRealBot
import api.predef.*
import io.luna.game.event.impl.LogoutEvent

on(LogoutEvent::class) {
    val bot = plr
    if (bot.isRealBot()) BotIndex.live.record(bot)
}
