package game.skill.runecrafting.craftRune

import engine.bot.economy.BotProductionMetrics
import api.bot.isRealBot

import api.predef.*
import game.bot.scripts.skills.CraftRuneBotScript
import game.player.Sound
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.bot.Bot

/**
 * The rune essence identifier.
 */
val runeEssence = 1436

/**
 * The pure essence identifier.
 */
val pureEssence = 7936

/**
 * The Runecrafting animation.
 */
val craftAnimation = Animation(791)

/**
 * The Runecrafting graphic.
 */
val craftGraphic = Graphic(186, 100)

/**
 * Attempts to craft [rune] for [plr].
 */
fun craft(plr: Player, rune: CraftableRune) {
    if (plr.runecrafting.level < rune.level) {
        plr.sendMessage("You need a Runecrafting level of ${rune.level} to craft these runes.")
        return
    }
    val owner = (plr as? Bot)?.scriptStack?.current() as? CraftRuneBotScript
    val fundedLimit = owner?.fundedRuneCraftLimit(rune)
    if (fundedLimit == 0) return
    val inv = plr.inventory

    // Calculate the essence type needed, and the amount of it we have.
    var essenceId = if (fundedLimit != null || rune.level > 20) pureEssence else runeEssence
    var essenceAmt = inv.computeAmountForId(essenceId)

    // We required rune essence, and we have 0 of it. Look for pure essence instead.
    if (essenceAmt == 0 && essenceId == runeEssence) {
        essenceId = pureEssence
        essenceAmt = inv.computeAmountForId(pureEssence)
    }

    if (fundedLimit != null) essenceAmt = minOf(essenceAmt, fundedLimit)

    // If amount is still have 0, we don't have the required essence.
    if (essenceAmt == 0) {
        plr.sendMessage("You need the proper essence to craft these runes.")
        return
    }

    // Now we can craft runes!
    val multiplier = rune.outputMultiplier(plr.runecrafting.level)
    val removeItem = Item(essenceId, essenceAmt)
    if (inv.remove(removeItem)) {
        inv.add(Item(rune.id, essenceAmt * multiplier))
        if (fundedLimit != null) owner?.settlePlannedProduction()

        plr.sendMessage("You bind the temple's power into ${itemName(rune.id)}s.")

        plr.animation(craftAnimation)
        plr.graphic(craftGraphic)
        plr.playSound(Sound.BIND_RUNES)
        plr.overlays.closeWindows()

        plr.runecrafting.addExperience(rune.exp * essenceAmt)
        if (plr.isRealBot()) {
            BotProductionMetrics.recordRunecrafting(BotProductionMetrics.RunecraftingStage.ALTAR_BATCH)
            BotProductionMetrics.recordRunecrafting(BotProductionMetrics.RunecraftingStage.ESSENCE_CONSUMED, essenceAmt.toLong())
        }
    }
}

/**
 * Intercept event and craft runes if object clicked was a Runecrafting altar.
 */
for(entry in CraftableRune.INSIDE_ALTAR_TO_RUNE) {
    object1(entry.key) {
        craft(plr, entry.value)
    }
}
