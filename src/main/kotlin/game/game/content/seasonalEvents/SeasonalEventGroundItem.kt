package game.content.seasonalEvents

import api.predef.*
import api.predef.ext.*
import com.google.common.collect.HashMultimap
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.Region
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.GroundItemList
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import kotlin.math.floor
import kotlin.time.Duration.Companion.minutes

/**
 * A globally visible ground item spawned as part of a [SeasonalEvent].
 *
 * Seasonal event items remain on the ground longer than standard global ground items. When a non-consumable
 * seasonal item is picked up, the pickup count for its associated [event] is incremented.
 *
 * @property id The item ID.
 * @property amount The amount of the item on the ground.
 * @param position The world position where the item is spawned.
 * @property event The seasonal event that spawned this item.
 *
 * @author lare96
 */
class SeasonalEventGroundItem(
    id: Int,
    amount: Int,
    position: Position,
    val event: SeasonalEvent
) : GroundItem(ctx, id, amount, position, ChunkUpdatableView.globalView()) {

    companion object {

        /**
         * The amount of time seasonal event items remain globally visible before they can expire.
         */
        private val SEASONAL_ITEM_EXPIRE_TICKS = 30.minutes.toTicks()
        private const val MAX_PURSUERS = 3
        private val activeByRegion = HashMultimap.create<Int, SeasonalEventGroundItem>()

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

    /**
     * The number of normal global expiration intervals that must pass before this item is allowed to expire.
     */
    private var skip = floor(SEASONAL_ITEM_EXPIRE_TICKS.toDouble() / GroundItemList.GLOBAL_TICKS).toInt()

    fun canPursue(): Boolean = state == EntityState.ACTIVE && pursuers.size < MAX_PURSUERS

    fun startPursuit(bot: Bot): Boolean = canPursue() && pursuers.add(bot)

    fun finishPursuit(bot: Bot) {
        pursuers.remove(bot)
    }

    override fun onActive() {
        super.onActive()
        forViewingRegions(position) { activeByRegion.put(it, this) }
    }

    override fun onInactive() {
        forViewingRegions(position) { activeByRegion.remove(it, this) }
        pursuers.clear()
        super.onInactive()
    }

    override fun onGlobalExpiration(): Boolean {
        // Skip expiration if needed. Seasonal ground items persist longer than regular ones.
        return --skip <= 0
    }

    override fun onPickedUp(player: Player) {
        if (id !in SeasonalEvent.CONSUMABLES) {
            // Increment seasonal event quota when picked up by a player.
            SeasonalEventPersistence.incrementPickups(event)
        }
    }
}
