package engine.bot.speech

import api.bot.isRealBot
import api.bot.social.BotFriendships
import api.predef.*
import io.luna.game.event.EventPriority
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.PrivacyListChangeEvent.AddFriendEvent
import io.luna.game.event.impl.PrivacyListChangeEvent.RemoveFriendEvent

on(LoginEvent::class, EventPriority.LOW) {
    val player = plr
    if (player.isRealBot()) BotFriendships.prune(player) else BotFriendMessages.live.onLogin(player)
}

/**
 * A bot does not stay the friend of a real player who takes it off their list.
 */
on(RemoveFriendEvent::class, EventPriority.LOW) {
    if (!plr.isBot) {
        world.getPlayer(name).ifPresent { if (it.isRealBot()) BotFriendships.left(it, plr) }
    }
}

/**
 * A bot adds a real player back who adds it, if it likes them.
 */
on(AddFriendEvent::class, EventPriority.LOW) {
    if (!plr.isBot) {
        world.getPlayer(name).ifPresent { if (it.isRealBot()) BotFriendships.review(it, plr) }
    }
}
