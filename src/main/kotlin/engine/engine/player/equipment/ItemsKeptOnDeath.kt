package engine.player.equipment

import api.combat.death.DeathHookHandler
import api.combat.death.PlayerDeathItems
import engine.item.developerItem.DeveloperItemHandler
import game.player.QuestJournalInterface
import game.skill.runecrafting.essencePouch.EssencePouch
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.SkullIcon

/**
 * The "Items kept on death" screen of the equipment tab. It runs the default death hook's rules over what the player
 * carries, inventory first and then worn items, without changing anything.
 *
 * @author cbartram
 */
object ItemsKeptOnDeath {

    /**
     * The virtual button the client's equipment tab button sends.
     */
    const val BUTTON = 20050

    /**
     * What the player would keep and lose by dying now.
     *
     * @property keepsEverything The player's rank keeps every item, see [PlayerDeathItems.losesItems].
     * @property keepCount How many of the most valuable tradeable items are kept.
     * @property skulled Whether a skull takes the usual three away.
     * @property protectItem Whether Protect Item adds one.
     * @property kept Tradeable items the keep count protects, most valuable first.
     * @property untradeable Items that stay where they are: untradeables, and a bot's team cape.
     * @property lost Tradeable items dropped on death, most valuable first.
     * @property destroyed Items removed before the split: developer toys and essence pouches.
     * @property controllerRules Where the player is (a minigame, for example) has its own death hook, so the rest of
     * the preview only applies elsewhere.
     */
    data class Preview(val keepsEverything: Boolean,
                       val keepCount: Int,
                       val skulled: Boolean,
                       val protectItem: Boolean,
                       val kept: List<Item>,
                       val untradeable: List<Item>,
                       val lost: List<Item>,
                       val destroyed: List<Item>,
                       val controllerRules: Boolean)

    /**
     * Works out what [plr] would keep and lose by dying now under the default death hook. Where content has its own
     * death hook (minigames and other controllers) the preview says so, and still shows the default rules.
     *
     * @param betaMode Whether the world runs in beta mode, where every rank loses items.
     */
    fun preview(plr: Player, betaMode: Boolean): Preview {
        val carried = plr.inventory.filterNotNull() + plr.equipment.filterNotNull()
        val skulled = plr.skullIcon == SkullIcon.WHITE
        val keepCount = PlayerDeathItems.keepCount(plr)
        val protectItem = keepCount > (if (skulled) 0 else 3)
        val controllerRules = DeathHookHandler.hasControllerHook(plr)
        if (!PlayerDeathItems.losesItems(plr, betaMode)) {
            return Preview(true, keepCount, skulled, protectItem, emptyList(), carried, emptyList(), emptyList(),
                           controllerRules)
        }
        val destroyed = carried.filter { isDestroyedOnDeath(it) }
        val remaining = carried.filterNot { isDestroyedOnDeath(it) }
        val (tradeable, untradeable) = remaining.partition {
            it.itemDef.isTradeable && !PlayerDeathItems.isProtectedBotTeamCape(plr, it)
        }
        val selection = PlayerDeathItems.select(tradeable, keepCount)
        return Preview(false, keepCount, skulled, protectItem, selection.kept, untradeable, selection.lost, destroyed,
                       controllerRules)
    }

    /**
     * Items the death hook removes before choosing what to keep, so they are never kept.
     */
    fun isDestroyedOnDeath(item: Item): Boolean =
        item.id == DeveloperItemHandler.ITEM_ID || item.id in EssencePouch.ID_TO_POUCH

    /**
     * The journal lines for a preview: the keep rule, then each group of items, then the value at risk.
     *
     * @param price The guide value of an item stack.
     */
    fun lines(preview: Preview, rank: String, price: (Item) -> Long): List<String> {
        val lines = ArrayList<String>()
        if (preview.controllerRules) {
            lines += "@dre@This area has its own death rules."
            lines += "@dre@What follows applies elsewhere."
            lines += ""
        }
        if (preview.keepsEverything) {
            lines += "As $rank, you keep every item when you die."
            return lines
        }
        lines += rule(preview)
        lines += ""
        lines += "@dbl@Kept"
        if (preview.kept.isEmpty()) lines += "Nothing"
        preview.kept.forEach { lines += name(it) }
        if (preview.untradeable.isNotEmpty()) {
            lines += ""
            lines += "@dbl@Always kept (untradeable)"
            preview.untradeable.forEach { lines += name(it) }
        }
        lines += ""
        lines += "@dre@Lost"
        if (preview.lost.isEmpty()) lines += "Nothing"
        preview.lost.forEach { lines += "${name(it)}: ${PriceChecker.grouped(price(it))} gp" }
        if (preview.destroyed.isNotEmpty()) {
            lines += ""
            lines += "@dre@Destroyed"
            preview.destroyed.forEach { lines += name(it) }
        }
        if (preview.lost.isNotEmpty()) {
            lines += ""
            lines += "Value at risk: ${PriceChecker.grouped(preview.lost.sumOf(price))} gp"
        }
        return lines
    }

    /**
     * The journal that shows [plr] what they would keep and lose.
     */
    fun journal(plr: Player, betaMode: Boolean): QuestJournalInterface {
        val journal = QuestJournalInterface("Items kept on death")
        val rank = plr.rights.formattedName.let { if (it.first().lowercaseChar() in "aeiou") "an $it" else "a $it" }
        lines(preview(plr, betaMode), rank, PriceChecker::totalPrice).forEach { journal.addLine(it) }
        return journal
    }

    /**
     * Why the keep count is what it is, in one or two lines.
     */
    private fun rule(preview: Preview): List<String> {
        val count = preview.keepCount
        if (count == 0) return listOf("You are skulled, so you keep no items.")
        val kept = "You keep your ${if (count == 1) "most valuable item" else "$count most valuable items"}."
        val reason = when {
            preview.skulled -> "You are skulled, but Protect Item saves 1."
            preview.protectItem -> "That is 3, plus 1 for Protect Item."
            else -> "Pray Protect Item to keep 1 more."
        }
        return listOf(kept, reason)
    }

    /**
     * An item's name, with its amount when there is more than one and a note when it is noted.
     */
    private fun name(item: Item): String {
        val amount = if (item.amount > 1) " x${PriceChecker.grouped(item.amount.toLong())}" else ""
        val noted = if (item.itemDef.isNoted) " (noted)" else ""
        return "${item.itemDef.name}$amount$noted"
    }
}
