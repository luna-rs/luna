package engine.bot.speech;

import api.predef.*
import api.predef.ext.*
import api.bot.social.CombatCampBehavior
import api.bot.boss.BossRecruitment
import api.bot.boss.BossOutingSpeechPool
import api.bot.action.trading.PlayerTradeAdvertisementMarket
import game.bot.scripts.PlayerRuneRunning
import io.luna.game.event.impl.ChatEvent
import io.luna.game.event.impl.CombatDamageReceivedEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerReadyEvent

// Load the reaction speech pool.
on(ServerLaunchEvent::class) {
    taskPool.execute {
        BotReactionSpeechPool.load()
        BotPkingSpeechPool.load()
        BotPriceCheckSpeechPool.load()
        BotCampSpeechPool.load()
        BotCastleWarsSpeechPool.load()
        BotMiningSpeechPool.load()
        BotMiningArgumentPool.load()
        BotRuneRunningSpeechPool.load()
        BossOutingSpeechPool.load()
    }
}

// Register context injector for OTHER_LEVEL_UP reactions.
BotReactions.reactToOtherLevelUp()

// Bots answer price checks in public chat, and ask them at the markets. Questions about monsters come first, as
// "how much do hill giants hit" starts like a price check. Questions about a bot's past come before them too, as
// "whats ur best drop" starts like one as well.
BotChatRouter.add(PlayerRuneRunning)
BotChatRouter.add(PlayerTradeAdvertisementMarket.live)
BotChatRouter.add(BotMonsterQuestions)
BotChatRouter.add(BotSelfQuestions)
BotChatRouter.add(BotPriceChecks)
BotChatRouter.add(BotGoalQuestions)
BotChatRouter.add(BotMoodQuestions)
BotChatRouter.add(CombatCampBehavior)
BotChatRouter.add(BossRecruitment)
BotChatRouter.add(BotGreetings)
on(ChatEvent::class) { BotChatRouter.route(this) }
on(CombatDamageReceivedEvent::class) {
    CombatCampBehavior.nearDeath(plr, damage.rawAmount)
}
on(ServerReadyEvent::class) {
    world.schedule(10) { BotPriceChecks.askAtMarkets() }
}
