package game.skill.magic.lowHighAlch

import api.bot.isRealBot
import api.predef.*
import api.predef.ext.*
import game.content.randomEvents.RandomEvents
import game.player.Animations
import game.player.Sound
import game.skill.magic.Magic
import game.skill.magic.Magic.castDelay
import game.bot.scripts.skills.AlchemyBotScript
import engine.bot.economy.BotProductionMetrics
import io.luna.game.action.impl.QueuedAction
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

/**
 * Casts low or high alchemy through the native queued action. Lost City's general random-event
 * offer follows a successful conversion, so the spell's coins, rune costs and experience apply first.
 *
 * @author lare96
 */
class AlchemyAction(plr: Player, private val type: AlchemyType, private val inventoryIndex: Int,
                    private val item: Item) :
    QueuedAction<Player>(plr, plr.castDelay, 5) {

    override fun execute() {
        if (mob.inventory[inventoryIndex] !== item) return
        val removeItems = Magic.checkRequirements(mob, type.level, type.requirements, spellbook = Spellbook.REGULAR)
        if (removeItems != null) {
            if (item.id == 995) {
                mob.sendMessage("Coins are already made of gold.")
                return
            }
            val lowAlch = type == AlchemyType.LOW
            val goldAmount = type.coinPayout(item.itemDef)
            if (goldAmount == 0) {
                mob.sendMessage("You cannot use alchemy on that item.")
                return
            }
            val bot = mob as? Bot
            val owner = if (bot != null && (bot.isRealBot() || bot.isAutomationActive)) {
                val script = bot.scriptStack.current() as? AlchemyBotScript
                if (script?.canCastNative(item.id, type) != true) return
                script
            } else null
            val prepared = mob.inventory.workingCopy()
            val target = if (item.isDynamic) item else item.withAmount(1)
            if (!prepared.removeExactly(inventoryIndex, target) ||
                !removeItems.all { prepared.removeExactly(it) }) return
            if (!prepared.addExactly(Item(995, goldAmount))) {
                mob.inventory.onCapacityExceeded()
                return
            }
            mob.inventory.replaceContents(prepared)
            owner?.recordCast(item.id)
            if (mob.isRealBot()) BotProductionMetrics.recordSink(item.id)
            mob.magic.addExperience(type.xp)
            mob.animation(if (lowAlch) Animations.LOW_ALCHEMY else Animations.HIGH_ALCHEMY)
            mob.graphic(if (lowAlch) Graphic(112, 75) else Graphic(113, 75))
            mob.playSound(if (lowAlch) Sound.LOW_ALCHEMY else Sound.HIGH_ALCHEMY)

            mob.tabs.show(TabIndex.MAGIC)
            RandomEvents.offerGeneral(mob)
        }
    }
}
