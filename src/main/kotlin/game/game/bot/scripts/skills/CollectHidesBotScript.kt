package game.bot.scripts.skills

import api.bot.bank.Supplies
import api.bot.bank.TripKit
import api.bot.zone.SubZone
import com.google.common.collect.ImmutableSetMultimap
import com.google.common.collect.SetMultimap
import com.google.gson.JsonObject
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.bot.scripts.NpcCombatScript
import game.bot.scripts.NpcCombatScript.Companion.NpcCombatData
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Kills cows and banks the cowhides they drop, so the bot can tan them later. The script ends once the bot owns
 * [hideTarget] cowhides.
 *
 * The bot ignores the raw beef and bones cows drop. When [pickUpHides] is `false` it leaves the hides on the ground too,
 * so it looks like it's training combat on cows.
 *
 * @param bot The bot running this script.
 * @param duration How long this script should run before completing normally.
 * @param zones The cow fields the bot may use.
 * @param pickUpHides If the bot picks up cowhides.
 * @param stockTarget Optional smaller owned-stock goal for a production batch.
 * @author TheLining
 */
class CollectHidesBotScript(bot: Bot, duration: Duration, zones: MutableList<SubZone>, val pickUpHides: Boolean,
                            val stockTarget: Int? = null) :
    NpcCombatScript(bot, duration, zones, cows(zones)) {

    override val ownedCombatSuppliesOnly = stockTarget != null

    companion object {

        /**
         * The cowhide item id.
         */
        const val COWHIDE = 1739

        /**
         * Serializable script data for [CollectHidesBotScript].
         */
        class CollectHidesData : NpcCombatData() {

            /**
             * If the bot picks up cowhides.
             */
            var pickUpHides = true
            var stockTarget: Int? = null

            override fun load(data: JsonObject) {
                super.load(data)
                pickUpHides = data.get("pickUpHides").asBoolean
                stockTarget = data.get("stock_target")?.asInt?.takeIf { it > 0 }
            }

            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("pickUpHides", pickUpHides)
                stockTarget?.let { data.addProperty("stock_target", it) }
            }
        }

        /**
         * How many cowhides [bot] collects before it moves on to tanning, between 100 and 200.
         *
         * Derived from the username so it stays the same across sessions without being saved.
         *
         * @param bot The bot collecting hides.
         * @return The number of cowhides to own before tanning.
         */
        fun hideTarget(bot: Bot): Int {
            return 100 + Math.floorMod(bot.username.hashCode(), 101)
        }

        /**
         * Restricts the bot to cows and calves in every zone.
         */
        private fun cows(zones: List<SubZone>): SetMultimap<SubZone, String> {
            val names = ImmutableSetMultimap.builder<SubZone, String>()
            zones.forEach { names.putAll(it, "Cow", "Cow calf") }
            return names.build()
        }
    }

    /**
     * Recreates a hide-collecting script from saved script data.
     *
     * @param bot The bot running this script.
     * @param data The saved script data.
     */
    constructor(bot: Bot, data: CollectHidesData) :
        this(bot, data.duration, data.zones, data.pickUpHides, data.stockTarget)

    // Picking up hides between fights counts towards this, and other bots can leave minutes' worth on the ground.
    override val targetSearchTimeout: Duration = 10.minutes

    override fun isLoot(item: GroundItem): Boolean {
        return when {
            item.id == COWHIDE -> pickUpHides && (stockTarget == null || !goalReached())
            // Raw beef and bones would only take inventory space from hides.
            item is DeathGroundItem && item.origin is Npc -> false
            else -> super.isLoot(item)
        }
    }

    override suspend fun onAssignFocus(newFocus: Npc): Boolean {
        if (bot.inventory.isFull) {
            // Bank before attacking another cow. A fight started now cancels the walk out of the field.
            bankToUnload()
            return false
        }
        return super.onAssignFocus(newFocus)
    }

    private fun goalReached() = bot.itemTracker.count(COWHIDE) >= (stockTarget ?: hideTarget(bot))

    override suspend fun withdrawBoundedFood(): Boolean = !tactics.needsFood()

    /**
     * A bot collecting towards a stock target fights on its own supplies and takes a little food along, at most five
     * pieces. It fights without when the bank has none. The combat hook restocks more than the kit lists.
     */
    override fun tripKit(): TripKit? {
        val kit = super.tripKit()
        val target = stockTarget ?: return kit
        val food = Supplies.food(fill = minOf(target, 5), required = false)
        return TripKit(kit?.supplies.orEmpty() + food, coversRestock = false)
    }

    override suspend fun beforeZoneWork(): Boolean {
        if (stockTarget != null && goalReached()) bankToUnload()
        return super.beforeZoneWork()
    }

    override suspend fun beforeKitTopUp(initial: Boolean): Boolean {
        if (pickUpHides && goalReached()) {
            bot.log("Collected ${stockTarget ?: hideTarget(bot)} cowhides. Ending script.")
            stop()
            return false
        }
        return super.beforeKitTopUp(initial)
    }

    override suspend fun onBankRequestedTargeting(initial: Boolean): Boolean {
        return super.onBankRequestedTargeting(initial)
    }

    override fun snapshot(): CollectHidesData {
        val data = CollectHidesData()
        data.duration = duration
        data.zones = originalZones.toMutableList()
        data.pickUpHides = pickUpHides
        data.stockTarget = stockTarget
        return data
    }
}
