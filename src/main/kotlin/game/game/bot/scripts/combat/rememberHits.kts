package game.bot.scripts.combat

import api.bot.action.BotJungleCure
import api.bot.action.eating.MonsterMemory.Companion.monsterMemory
import api.bot.action.food.BotFood
import api.bot.action.prayer.MonsterStyles
import api.predef.*
import io.luna.game.event.impl.CombatDamageReceivedEvent
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot

// Every attack a monster makes on a player shows how that monster fights. Bots also remember the attacks they take,
// so they learn how hard each kind of monster hits, how it attacks and when their hitpoints dropped. A poisonous
// monster that hurts a bot in Karamja teaches it to bring a cure there, and a hit that leaves a bot at half its
// hitpoints with no food on it teaches it to keep some.
on(CombatDamageReceivedEvent::class) {
    val npc = damage.attacker as? Npc
    if (npc != null) {
        MonsterStyles.record(npc, damage.type)
    }
    val bot = plr as? Bot ?: return@on
    bot.monsterMemory.remember(npc, damage.type, damage.rawAmount, world.currentTick)
    if (npc != null) {
        BotJungleCure.learnFrom(bot, npc, damage.rawAmount)
        BotFood.learnFromHit(bot, npc, damage.rawAmount)
    }
}
