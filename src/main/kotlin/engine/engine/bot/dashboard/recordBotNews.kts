package engine.bot.dashboard

import api.predef.*
import io.luna.game.event.impl.SkillChangeEvent

// This runs for every experience drop, so whether it is a new level comes first.
on(SkillChangeEvent::class) {
    if (isLevelUp) BotNews.live.levelled(plr, id, oldStaticLvl)
}
