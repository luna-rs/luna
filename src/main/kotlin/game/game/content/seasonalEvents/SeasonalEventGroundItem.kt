package game.content.seasonalEvents

import api.bot.isRealBot
import api.bot.action.trading.BotSeasonalItems
import api.predef.*
import api.predef.ext.*
import com.google.common.collect.HashMultimap
import io.luna.Luna
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.Region
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration.Companion.hours

/**
 * A globally visible ground item spawned as part of a [SeasonalEvent].
 *
 * Seasonal event items remain on the ground longer than standard global ground items. When a non-consumable
 * seasonal item is picked up by a real player, it counts toward the event quota and their seasonal pickup count.
 *
 * @property id The item ID.
 * @property amount The amount of the item on the ground.
 * @param position The world position where the item is spawned.
 * @property event The seasonal event that spawned this item.
 * @param seasonYear The year of the event wave, including for pickups after the month ends.
 *
 * @author lare96
 */
class SeasonalEventGroundItem(
    id: Int,
    amount: Int,
    position: Position,
    val event: SeasonalEvent,
    private val seasonYear: Int
) : GroundItem(ctx, id, amount, position, ChunkUpdatableView.globalView()) {

    companion object {

        /**
         * The amount of time seasonal event items remain globally visible before they can expire.
         */
        private val SEASONAL_ITEM_EXPIRE_TICKS = 4.hours.toTicks()
        private const val MAX_PURSUERS = 3
        private val activeByRegion = HashMultimap.create<Int, SeasonalEventGroundItem>()

        /**
         * Rare drops already registered, including those waiting for space on a full tile.
         */
        private val unclaimedRares = HashMultimap.create<SeasonalEvent, SeasonalEventGroundItem>()

        fun hasActiveDrops(): Boolean = !activeByRegion.isEmpty

        /**
         * Returns the drops that could be visible from this region and plane.
         */
        fun nearby(position: Position): Collection<SeasonalEventGroundItem> {
            if (activeByRegion.isEmpty) return emptyList()
            return activeByRegion.asMap()[position.regionId * 4 + position.z].orEmpty()
        }

        private inline fun forViewingRegions(position: Position, action: (Int) -> Unit) {
            val radius = Position.VIEWING_DISTANCE
            val west = (position.x - radius) / Region.SIZE
            val east = (position.x + radius) / Region.SIZE
            val south = (position.y - radius) / Region.SIZE
            val north = (position.y + radius) / Region.SIZE
            for (x in west..east) {
                for (y in south..north) {
                    action((x * 256 + y) * 4 + position.z)
                }
            }
        }
    }

    private val pursuers = HashSet<Bot>()
    private val countsTowardQuota = id !in event.consumables

    /**
     * Spawns this drop when its event has enough quota to cover another claim.
     */
    internal fun spawn(): Boolean {
        if (countsTowardQuota) {
            val issued = SeasonalEventPersistence.getPickups(event).toLong() + unclaimedRares.get(event).size
            if (issued >= Luna.settings().events().quota()) return false
        }
        if (!world.items.register(this)) return false
        if (countsTowardQuota) unclaimedRares.put(event, this)
        return true
    }

    fun canPursue(): Boolean = state == EntityState.ACTIVE && pursuers.size < MAX_PURSUERS

    fun startPursuit(bot: Bot): Boolean = canPursue() && canBePickedUpBy(bot) && pursuers.add(bot)

    fun finishPursuit(bot: Bot) {
        pursuers.remove(bot)
    }

    override fun onActive() {
        super.onActive()
        forViewingRegions(position) { activeByRegion.put(it, this) }
    }

    override fun onInactive() {
        unclaimedRares.remove(event, this)
        forViewingRegions(position) { activeByRegion.remove(it, this) }
        pursuers.clear()
        super.onInactive()
    }

    override fun globalLifetimeTicks(): Int = SEASONAL_ITEM_EXPIRE_TICKS

    override fun canPromoteFromQueue(): Boolean = SeasonalDropPlacement.hasEligiblePlayer(world)

    override fun canBePickedUpBy(player: Player): Boolean {
        if (!countsTowardQuota) return true
        if (player.isRealBot()) return !player.isTemporary && !player.isEventBot && !BotSeasonalItems.ownsRare(player)
        return !player.isEventBot && SeasonalEventPersistence.getPickups(event) < Luna.settings().events().quota()
    }

    override fun onPickedUp(player: Player) {
        if (countsTowardQuota && !player.isRealBot() && !player.isEventBot) {
            SeasonalEventPersistence.incrementPickups(event)
            SeasonalPlayerPickups.record(player, event, seasonYear)
        }
    }
}
