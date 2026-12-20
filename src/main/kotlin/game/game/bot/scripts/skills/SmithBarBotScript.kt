package game.bot.scripts.skills

import api.bot.Suspendable.naturalDelay
import api.bot.script.InventoryBotScript
import engine.bot.speech.BotConversationPool.ConversationSpeech
import api.bot.script.InventoryBotScript.Companion.InventoryScriptData
import api.bot.script.ZonedBotScript.Companion.ZonedBotScriptData
import api.bot.zone.SubZone
import io.luna.game.model.Position
import api.bot.zone.ProductionZones
import api.predef.*
import api.predef.ext.*
import engine.bot.coordinator.skill.ProductionGathering
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.skill.smithing.BarType
import game.skill.smithing.Smithing
import game.skill.smithing.Smithing.HAMMER
import game.skill.smithing.smithBar.SmithingInterface
import game.skill.smithing.smithBar.SmithingItem
import game.skill.smithing.smithBar.SmithingTable
import io.luna.game.action.ActionType
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.`object`.GameObject
import kotlin.time.Duration

/**
 * Smiths bars into finished smithing items at an anvil.
 *
 * If [selectedItems] is supplied, this script attempts to smith that specific item when the bot has the required level
 * and enough bars. Otherwise, it chooses a smithable item from the bot's available bars and smithing level.
 *
 * The script withdraws a hammer and a full inventory of the required bar type, travels to an anvil, opens the smithing
 * interface, and clicks the matching smithing-table slot.
 *
 * @param bot The bot running this script.
 * @param selectedItems The specific item to smith, or `null` to choose from available bars.
 * @param duration How long this script should run before completing normally.
 * @param zones Native anvil workshops; saved sessions retain their original destinations.
 * @author lare96
 */
class SmithBarBotScript(
    bot: Bot,
    val selectedItems: MutableList<SmithingItem> = mutableListOf(),
    duration: Duration,
    zones: MutableList<SubZone> = ProductionZones.ANVILS.toMutableList()
) : InventoryBotScript(bot, duration, zones) {
    override val ambientProductionTopic = ConversationSpeech.SMITHING


    /**
     * Recreates a smithing script from saved zone and duration data. Newer snapshots also restore retry counters
     * and retired work sites; older zone-only snapshots retain their original defaults.
     *
     * A finite production goal restores its exact native output. Legacy sessions without a goal continue choosing
     * a smithable item from the bot's available bars.
     *
     * @param bot The bot running this script.
     * @param data The saved zone and duration data.
     */
    constructor(bot: Bot, data: ZonedBotScriptData) : this(bot, mutableListOf(), data.duration, data.zones) {
        if (data is InventoryScriptData) {
            restoreInventoryState(data)
            data.productionPlan?.let { plan ->
                val output = plan.recipe.products.keys.singleOrNull()
                val fixed = output?.let { id -> SmithingTable.ID_TO_TABLE[id]?.items?.firstOrNull { it.item.id == id } }
                require(fixed != null) { "A saved smithing goal must retain its native recipe." }
                selectedItems += fixed
            }
        }
    }

    /**
     * One of the zone's anvils, so the bot arrives beside it.
     */
    override suspend fun arrivalFocus(zone: SubZone): Position? = world.locator
        .findObjects(zone.area.centerPosition, zone.area.tileRadius) {
            it.position in zone.area && it.id in Smithing.ANVIL_OBJECTS
        }
        .randomOrNull()?.position

    /**
     * The cached anvil object used by this script.
     *
     * This avoids scanning the active zone every cycle once a usable anvil has been found.
     */
    private var anvilObject: GameObject? = null

    /**
     * The item selected for the current smithing session.
     *
     * This is resolved by [withdraw] from either [selectedItems] or the bot's available bars.
     */
    private var smithingItem: SmithingItem? = null

    override fun bankWithdraw(): List<Item> = withdraw()

    override fun withdraw(): List<Item> {
        // Resolve smithing bar type and item type.
        selectedItems.removeIf {
            bot.smithing.staticLevel < it.level || bot.itemTracker.count(it.barType.id) < SmithingTable.ID_TO_TABLE[it.item.id]!!.bars
        }
        if (selectedItems.isEmpty()) {
            if (productionPlan != null) {
                bot.log("The planned smithing recipe is no longer available.")
                stop()
                return emptyList()
            }
            // Use the highest unlocked metal that has a usable recipe and owned bars.
            var smithingBar: BarType? = null
            for (bar in BarType.VALUES.reversed()) {
                if (SmithingTable.BAR_TO_ITEM[bar].any {
                        bot.smithing.staticLevel >= it.level &&
                            bot.itemTracker.count(bar.id) >= SmithingTable.ID_TO_TABLE[it.item.id]!!.bars
                    }) {
                    smithingBar = bar
                    break
                }
            }
            if (smithingBar == null) {
                bot.log("No smithing bar types could be found in the bank.")
                ProductionGathering.forSkill(bot, SKILL_SMITHING, bot.smithing.staticLevel, duration)
                    ?.let { bot.scriptStack.pushTail(it, 2) }
                stop()
                return listOf()
            }
            for (item in SmithingTable.BAR_TO_ITEM[smithingBar]) {
                if (bot.smithing.staticLevel >= item.level &&
                    bot.itemTracker.count(item.barType.id) >= SmithingTable.ID_TO_TABLE[item.item.id]!!.bars) {
                    selectedItems += item
                }
            }
            if (selectedItems.isEmpty()) {
                bot.log("No smithing item types can be created with $smithingBar.")
                stop()
                return listOf()
            }
            smithingItem = selectedItems.random()
        } else {
            smithingItem = selectedItems.random()
        }

        val item = smithingItem
        if (item == null) {
            bot.log("Could not resolve smithing item.")
            return listOf()
        }
        return listOf(Item(HAMMER), Item(item.barType.id, bot.itemTracker.count(item.barType.id).coerceAtMost(27)))
    }

    override suspend fun onExecuteInZone(): Boolean {
        val zone = activeZone!!
        val item = smithingItem
        if (item == null) {
            bot.log("No smithing item configured.")
            stop()
            return true
        }

        val id = item.item.id
        val table = SmithingTable.ID_TO_TABLE[id]!!
        val bar = item.barType
        if (!bot.inventory.contains(Item(bar.id, table.bars)) && bot.actions.size(ActionType.WEAK) == 0) {
            bot.log("Not enough bars to continue smithing, forcing a bank run.")
            bankFor()
            return true
        }

        if (anvilObject?.let { it.position in zone.area } != true) {
            anvilObject = world.locator
                .findObjects(zone.area.centerPosition, zone.area.tileRadius) {
                    it.position in zone.area && it.id in Smithing.ANVIL_OBJECTS
                }
                .firstOrNull()
        }

        bot.log("Attempting to interact with anvil.")
        val anvil = anvilObject
        if (anvil == null) {
            bot.log("No anvil object found in zone area.")
            return false
        }

        attemptProduction(bar.id, outputId = id) {
            if (!handler.inventory.useItem(bar.id).onObject(anvil)) return@attemptProduction false
            bot.naturalDelay()
            if (SmithingInterface::class !in bot.overlays) return@attemptProduction false
            bot.log("Smithing item: ${itemDef(id).name}")
            output.sendItemWidgetClick(2, table.slotId, table.widgetId, id)
            true
        }

        if (selectedItems.size > 1) {
            smithingItem = selectedItems.filter { it.barType == bar }.random()
        }
        return true
    }

    override suspend fun onInventoryBankRequested(): Boolean {
        return forceBanking || !(smithingItem?.let {
                bot.inventory.contains(Item(it.barType.id, SmithingTable.ID_TO_TABLE[it.item.id]!!.bars))
            } == true)
    }

    override fun snapshot(): InventoryScriptData = InventoryScriptData().also { saveInventoryState(it) }

    override fun onPaused() {
        anvilObject = null
    }
}
