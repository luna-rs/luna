package engine.bot

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.isRealBot
import com.google.common.cache.CacheBuilder
import com.google.common.collect.EvictingQueue
import com.google.common.collect.ImmutableList
import com.google.common.collect.Queues
import engine.trade.ConfirmTradeInterface
import game.content.treasureTrails.TrailRewards
import game.content.treasureTrails.TrailTier
import io.luna.game.model.EntityState
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.item.ItemContainerListener
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.interact.InteractionAction
import io.luna.util.logging.LoggingSettings.FileOutputType
import org.apache.logging.log4j.LogManager
import java.time.Instant
import java.util.BitSet
import java.util.Queue

/**
 * Observes notable item gains without changing the functions that award or transfer items.
 * Equipment, rare clue rewards and items worth at least 10,000 intrinsic GP are included.
 * The synchronous callback captures the actual awarding call site; available interaction details
 * supplement it. A pickup without retained origin information is explicitly marked unknown.
 * The last [RECENT_CAPACITY] gains of each bot are kept in memory, whether or not the acquisition file is enabled.
 *
 * @author lare96
 */
class BotItemAcquisitionLog private constructor(private val bot: Bot) : ItemContainerListener {
    companion object {
        private const val TRAIL = 1
        private const val TRADE = 2
        private const val PICKUP = 3
        private const val SHOP = 4

        /**
         * The most gains kept in memory for one bot.
         */
        const val RECENT_CAPACITY = 50
        private var Bot.acquisitionLog by Attr.nullableObj(BotItemAcquisitionLog::class)
        private val walker = StackWalker.getInstance()
        private val logger = LogManager.getLogger(BotItemAcquisitionLog::class.java)
        private val acquisitionLogger = FileOutputType.ITEM_ACQUISITION.logger
        private val acquisitionLevel = FileOutputType.ITEM_ACQUISITION.level
        private val clueRares by lazy {
            BitSet().apply { TrailTier.entries.forEach { tier -> TrailRewards.rare(tier).forEach { set(it.id) } } }
        }
        private val containerClass = ItemContainer::class.java.name
        private val transfers = setOf("io.luna.game.model.item.Bank", "io.luna.game.model.item.Equipment")
        private val arrangements = setOf("load", "swap", "insert", "swapOperation", "clearSpaces")
        private val callSites = CacheBuilder.newBuilder().maximumSize(512).build<StackTraceElement, CallSite>()

        /**
         * Registers one observer after login while preserving every existing container listener.
         */
        fun attach(player: Player) {
            if (!player.isRealBot() || player.isEventBot || player.acquisitionLog != null) return
            val observer = BotItemAcquisitionLog(player)
            player.inventory.addListener(observer)
            player.bank.addListener(observer)
            player.equipment.addListener(observer)
            player.acquisitionLog = observer
        }

        /**
         * Copies the bot's most recent notable gains, oldest first. Empty for a bot that is not observed. Game thread
         * only.
         */
        fun recent(bot: Bot): List<Acquisition> = bot.acquisitionLog?.let { ImmutableList.copyOf(it.recent) } ?: emptyList()

        private fun field(value: String) = value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
    }

    /**
     * One notable item gain.
     *
     * @property itemId The item's id as it arrived, so a noted item keeps its noted id.
     * @property source Where it came from, in the words of the acquisition file, such as `TRADE partner=bob`.
     * @author cbartram
     */
    data class Acquisition(val timestamp: Instant, val itemId: Int, val amount: Int, val source: String)

    /**
     * The most recent gains. Drops the oldest when full, and is safe to use from any thread.
     */
    private val recent: Queue<Acquisition> = Queues.synchronizedQueue(EvictingQueue.create(RECENT_CAPACITY))

    override fun onSingleUpdate(index: Int, items: ItemContainer, oldItem: Item?, newItem: Item?) {
        observe(items, oldItem, newItem)
    }

    override fun onBulkUpdate(index: Int, items: ItemContainer, oldItem: Item?, newItem: Item?) {
        observe(items, oldItem, newItem)
    }

    /**
     * Records positive slot deltas at their original call site. Ordinary container moves and refunds
     * are excluded using their native call paths, so they do not masquerade as new acquisitions.
     */
    private fun observe(items: ItemContainer, old: Item?, item: Item?) {
        if (item == null || bot.state != EntityState.ACTIVE || !bot.isBot) return
        val gained = item.amount - if (old?.id == item.id) old.amount else 0
        if (gained <= 0 || item.id == 995) return
        try {
            val definition = item.itemDef
            val base = definition.unnotedId.orElse(item.id)
            if (definition.value < 10_000 && !clueRares[base] && EquipmentDefinition.ALL.get(base).isEmpty) return
            val origin = origin() ?: return
            val source = when (origin.kind) {
                TRAIL -> "TREASURE_TRAIL"
                TRADE -> {
                    val partner = bot.overlays.getOverlay(ConfirmTradeInterface::class.java)?.offer?.other?.username
                    "TRADE partner=${partner ?: "unknown"}"
                }
                PICKUP -> pickupSource(item.id)
                SHOP -> {
                    val shop = bot.overlays.getOverlay(ShopInterface::class.java)?.shop?.name
                    "SHOP name=${shop ?: "unknown"}"
                }
                else -> origin.caller.source
            }
            recent.add(Acquisition(Instant.now(), item.id, gained, source))
            if (!acquisitionLogger.isEnabled(acquisitionLevel)) return
            val destination = when (items) { bot.inventory -> "inventory"; bot.bank -> "bank"; else -> "equipment" }
            val tile = bot.position
            acquisitionLogger.log(acquisitionLevel,
                "bot=\"{}\" item=\"{}\" id={} amount={} source=\"{}\" caller=\"{}\" destination={} position={},{},{}",
                field(bot.username), field(definition.name), item.id, gained, field(source), origin.caller.description,
                destination, tile.x, tile.y, tile.z)
        } catch (failure: RuntimeException) {
            logger.warn("Could not record an item acquisition for {}.", bot.username, failure)
        }
    }

    /**
     * Retains only the selected caller and source category from a bounded stack walk.
     *
     * @author lare96
     */
    private data class Origin(val caller: CallSite, val kind: Int)

    /**
     * Immutable formatting for one source location. No bot, item or interaction state is cached.
     *
     * @author lare96
     */
    private class CallSite(val source: String, val description: String)

    /**
     * Stops immediately on excluded moves and reads each remaining frame once. Only the final caller
     * is converted to a stack-trace element; unused frames need no file or line-number materialization.
     */
    private fun origin(): Origin? = walker.walk { stream ->
        val frames = stream.iterator()
        // This new helper is outside the original observe() frame window.
        if (frames.hasNext()) frames.next()
        var caller: StackWalker.StackFrame? = null
        var fallback: StackWalker.StackFrame? = null
        var kind = 0
        var visited = 0
        while (visited++ < 32 && frames.hasNext()) {
            val frame = frames.next()
            val name = frame.className
            if (name in transfers ||
                name == containerClass && frame.methodName in arrangements ||
                name == "engine.trade.OfferTradeInterface" && frame.methodName == "onClose" ||
                name == "game.content.partyRoom.dropParty.DropPartyOption" && frame.methodName == "returnOffers") {
                return@walk null
            }
            if (caller == null && (name.startsWith("game.") || name.startsWith("engine.")) &&
                !name.startsWith(BotItemAcquisitionLog::class.java.name)) caller = frame
            if (fallback == null && name.startsWith("io.luna.game.") && name != containerClass) fallback = frame
            val category = when {
                name == "game.content.treasureTrails.TreasureTrails" -> TRAIL
                name == ConfirmTradeInterface::class.java.name -> TRADE
                name.startsWith("engine.widget.PickupItem") -> PICKUP
                name == Shop::class.java.name && frame.methodName == "buy" -> SHOP
                else -> 0
            }
            if (category != 0 && (kind == 0 || category < kind)) kind = category
        }
        val frame = (caller ?: fallback)?.toStackTraceElement() ?: return@walk null
        val site = callSites.getIfPresent(frame) ?: CallSite("${frame.className}.${frame.methodName}", field(frame.toString()))
            .also { callSites.put(frame, it) }
        Origin(site, kind)
    }

    /**
     * Reads the active pickup target without modifying ground items or claiming unretained provenance.
     */
    private fun pickupSource(id: Int): String {
        val target = bot.actions.first(InteractionAction::class.java)?.target as? GroundItem
        val origin = (target?.takeIf { it.id == id } as? DeathGroundItem)?.origin
        return when (origin) {
            is Npc -> "GROUND_PICKUP npc=${origin.id} name=${origin.def().name}"
            is Player -> "GROUND_PICKUP player_death=${origin.username}"
            else -> "GROUND_PICKUP origin=unknown"
        }
    }
}
