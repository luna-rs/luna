package game.bot.scripts

import io.luna.game.model.mob.bot.memory.BotPlacesMemory
import api.bot.script.TargetingZonedBotScript
import api.bot.script.ZonedBotScript.Companion.ZonedBotScriptData
import api.bot.action.trading.BotMarketCooldown
import api.bot.action.trading.BotMarketplace
import api.bot.action.trading.BotTradeManager
import api.bot.action.trading.BotTradePrice
import api.bot.action.trading.BotTradePurpose
import api.bot.webwalk.plan.BankAccess
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.totalItemAmount
import com.google.gson.JsonObject
import engine.controllers.Controllers.inWilderness
import engine.spawn.PersistentGroundItem
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.bot.Bot
import game.bot.scripts.trading.TradeBotScript
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Collects existing ground resources without combat, using ordinary pickups and the shared zone/bank lifecycle.
 * Native visibility and inventory rules apply; disappearing drops only count when carried stock increases.
 * An empty or repeatedly unreachable field is abandoned through the inherited search timeout.
 *
 * The goal counts inventory, equipment and bank stock rather than adding another batch on every visit.
 * Collection never creates supplies, drops belongings for space, or attacks an NPC. Reaching the stock goal requests
 * a bank visit before completion. Cowhide preparation uses this runner when the permanent build disallows combat.
 * Cowhide visits stop when the bot reaches the early-combat cutoff, including after a saved script is restored.
 * Limited world-spawn outings can start with existing inventory space.
 *
 * @property stockTargets The desired total owned quantity for each unnoted resource.
 * @property sellOnCompletion Advertise collected surplus when this is a profit outing.
 * @property persistentOnly Restrict pickups to world spawns.
 * @author lare96
 */
class CollectGroundItemBotScript(
    bot: Bot,
    val stockTargets: Map<Int, Int>,
    duration: Duration,
    zones: MutableList<SubZone>,
    val sellOnCompletion: Boolean = false,
    private val persistentOnly: Boolean = false
) : TargetingZonedBotScript<GroundItem>(bot, duration, zones) {

    constructor(
        bot: Bot, itemId: Int, stockTarget: Int, duration: Duration, zones: MutableList<SubZone>,
        sellOnCompletion: Boolean = false, persistentOnly: Boolean = false
    ) : this(bot, mapOf(itemId to stockTarget), duration, zones, sellOnCompletion, persistentOnly)

    /**
     * Serializable resource goal and inherited zone/session data; live ground references are never saved.
     *
     * @author lare96
     */
    class CollectionData : ZonedBotScriptData() {
        /**
         * Total owned stock goals, retained across pauses and reloads.
         */
        var stockTargets: Map<Int, Int> = emptyMap()

        /**
         * Whether this outing should offer its collected item at a marketplace when complete.
         */
        var sellOnCompletion = false
        var persistentOnly = false

        override fun load(data: JsonObject) {
            super.load(data)
            stockTargets = data.getAsJsonObject("stock_targets")?.entrySet()
                ?.associate { (id, target) -> id.toInt() to target.asInt }
                ?: mapOf((data.get("item_id")?.asInt ?: -1) to (data.get("stock_target")?.asInt ?: 0))
            sellOnCompletion = data.get("sell_on_completion")?.asBoolean ?: false
            persistentOnly = data.get("persistentOnly")?.asBoolean ?: false
        }

        override fun save(data: JsonObject) {
            super.save(data)
            val single = stockTargets.entries.singleOrNull()
            if (single != null) {
                data.addProperty("item_id", single.key)
                data.addProperty("stock_target", single.value)
            } else {
                val targets = JsonObject()
                stockTargets.forEach { (id, target) -> targets.addProperty(id.toString(), target) }
                data.add("stock_targets", targets)
            }
            data.addProperty("sell_on_completion", sellOnCompletion)
            if (persistentOnly) data.addProperty("persistentOnly", true)
        }
    }

    /**
     * Restores the same owned-stock goal and candidate fields after persistence.
     */
    constructor(bot: Bot, data: CollectionData) : this(bot, data.stockTargets, data.duration,
        data.zones, data.sellOnCompletion, data.persistentOnly)

    private val lavaMazeTrip = SubZone.LAVA_MAZE_STEEL_PLATEBODY in zones
    override val targetSearchTimeout = if (lavaMazeTrip) 20.seconds else 2.minutes
    override val resource = BotPlacesMemory.Resource.GROUND_ITEMS

    override fun wildernessNotingItems(): Set<Int> = stockTargets.keys

    /**
     * Checks current ownership so other pickups and banking cannot restart or inflate the collection goal.
     */
    private fun needs(itemId: Int): Boolean =
        stockTargets[itemId]?.let { bot.totalItemAmount(itemId) < it } ?: false

    private fun goalReached(): Boolean = stockTargets.keys.none(::needs)

    /**
     * A completed collection still deposits carried notes before handing over to the next activity.
     */
    private fun carryingResource(): Boolean = stockTargets.keys.any {
        val notedId = itemDef(it).notedId
        it in bot.inventory || (notedId.isPresent && notedId.asInt in bot.inventory)
    }

    override suspend fun onInit(resumed: Boolean): Boolean =
        stockTargets.isNotEmpty() && stockTargets.all { (id, target) -> ItemDefinition.isIdValid(id) && target > 0 } &&
            (!goalReached() || carryingResource())

    override suspend fun equipment() = null

    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean = when (zone) {
        SubZone.LAVA_MAZE_STEEL_PLATEBODY -> handler.webWalkTo(zone, bank = BankAccess.NONE, fallback = false)
        SubZone.WATERBIRTH_SNAPE_GRASS -> handler.webWalkTo(zone, bank = bank, fallback = false)
        else -> super.travelToWorkZone(zone, bank)
    }

    override suspend fun beforeLeavingZone(): Boolean =
        !lavaMazeTrip || !bot.inWilderness() || handler.combat.fleeWilderness()

    override suspend fun onBankRequestedTargeting(initial: Boolean): Boolean =
        !initial || !persistentOnly || bot.inventory.isFull || goalReached()

    override fun allowsLoot(item: GroundItem): Boolean =
        needs(item.id) && (!persistentOnly ||
            item is PersistentGroundItem && activeZone?.area?.contains(item.position) == true)

    override suspend fun beforeZoneWork(): Boolean {
        if (!goalReached()) return false
        if (carryingResource()) {
            forceBanking = true
            return false
        }
        queueSale()
        stop()
        return true
    }

    override suspend fun onBankOpen(initial: Boolean) {
        if (goalReached()) {
            queueSale()
            stop()
        }
    }

    override suspend fun find(searchBase: Position, searchRadius: Int): MutableCollection<GroundItem> {
        val zone = activeZone ?: return mutableListOf()
        return world.locator.findItems(searchBase, searchRadius) {
            it.state == EntityState.ACTIVE && it.position in zone.area && it.isVisibleTo(bot) && allowsLoot(it)
        }
    }

    override suspend fun onAssignFocus(newFocus: GroundItem): Boolean {
        if (bot.inventory.isFull || goalReached()) {
            if (goalReached()) forceBanking = true
            return false
        }
        return newFocus.position in activeZone!!.area && handler.loot.canPickup(newFocus)
    }

    override suspend fun interactWithTarget(option: Int, target: GroundItem): Boolean {
        val zone = activeZone ?: return false
        return handler.loot.pickup(target) {
            isActionSafe() && activeZone == zone && allowsLoot(target) && profitGatheringReady() &&
                target.position in zone.area
        }
    }

    override suspend fun refocus(): Boolean = true

    override suspend fun completed() {
        queueSale()
    }

    private fun queueSale() {
        if (!sellOnCompletion || !BotMarketCooldown.ready(bot, BotTradePurpose.SELL)) return
        val itemId = stockTargets.keys.singleOrNull() ?: return
        val quote = BotTradeManager.computeTargetedSaleItem(bot, BotTradePrice.computePriceStrategy(bot), itemId)
        if (quote != null && quote.totalPrice().toLong() >= BotTradeManager.MINIMUM_OFFER_VALUE) {
            bot.scriptStack.softPushHead(TradeBotScript(bot, BotTradePurpose.SELL,
                BotMarketplace.select(bot), saleTarget = itemId))
        }
    }

    override fun snapshot(): CollectionData = CollectionData().also {
        it.stockTargets = stockTargets
        it.sellOnCompletion = sellOnCompletion
        it.persistentOnly = persistentOnly
        it.duration = duration
        it.zones = originalZones.toMutableList()
    }
}
