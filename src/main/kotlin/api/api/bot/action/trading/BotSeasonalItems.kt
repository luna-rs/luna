package api.bot.action.trading

import api.bot.isRealBot
import api.predef.ext.totalItemAmount
import com.google.common.collect.ImmutableSet
import engine.bot.gear.HeadBotGear
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.content.seasonalEvents.SeasonalEvent
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.ItemEconomyDefinition
import io.luna.game.model.def.WantedItemDefinition
import io.luna.game.model.def.WantedItemDefinition.WantedItemPriority
import io.luna.game.model.def.WantedItemDefinition.WantedItemTag
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import java.util.BitSet

/**
 * Values holiday items as a collection and keeps purchase demand within ordinary trade funding.
 * Seasonal wave pickups have a separate ownership limit.
 *
 * @author lare96
 */
object BotSeasonalItems {
    private val ids: Set<Int> by lazy {
        SeasonalEvent.entries.flatMap { event -> event.items.map { it.id } }.toSet() + HeadBotGear.PARTYHAT.ids
    }

    private val collectible = BitSet().apply { ids.forEach { set(it) } }

    /**
     * A tradeable holiday item with the seed and intrinsic price resolved once.
     *
     * @author lare96
     */
    private data class MarketItem(val id: Int, val seed: Long, val intrinsicPrice: Long)

    private val buyable by lazy {
        ids.mapNotNull { id ->
            val item = ItemDefinition.ALL.get(id).orElse(null) ?: return@mapNotNull null
            if (!item.isTradeable || item.isNoted) return@mapNotNull null
            val seed = seed(id)
            if (seed < 1L) return@mapNotNull null
            MarketItem(id, seed, item.value.toLong())
        }.sortedByDescending { maxOf(it.seed, it.intrinsicPrice) }
    }

    private val minimumSeed by lazy { buyable.minOfOrNull { maxOf(it.seed, 1L) } ?: Long.MAX_VALUE }

    fun isCollectible(id: Int): Boolean = id >= 0 && collectible[id]

    /**
     * Social personalities and bots that favour socialising are the most dedicated collectors.
     */
    fun isCollector(bot: Bot): Boolean =
        bot.personality.isSocial || bot.preferences.likesActivity(BotActivity.SOCIALIZING)

    /**
     * Keeps a personal copy, with a second copy for social collectors.
     */
    fun reserve(bot: Bot, id: Int): Int =
        if (isCollectible(id)) collectionSize(bot) else 0

    private fun collectionSize(bot: Bot): Int =
        if (!bot.isRealBot() || bot.isTemporary) 0 else if (isCollector(bot)) 2 else 1

    /**
     * Uses the higher of the live guide and the existing seed, with a collector's premium.
     */
    fun bid(bot: Bot, id: Int, guide: Long): Long = price(guide, seed(id), isCollector(bot))

    private val notedIds by lazy {
        ids.associateWith { ItemDefinition.ALL.get(it).orElse(null)?.notedId?.orElse(-1) ?: -1 }
    }

    /**
     * Includes noted and unnoted seasonal rewards across carried, equipped and banked items.
     */
    fun ownsRare(bot: Bot): Boolean {
        val tracker = bot.itemTracker
        return rareNotedIds.any { (id, note) -> tracker.count(id) > 0 || note >= 0 && tracker.count(note) > 0 }
    }

    private val rareNotedIds by lazy { notedIds.filterKeys { it !in SeasonalEvent.CONSUMABLES } }

    /**
     * Adds only items the bot owns. The sale checks also enforce the reserve for goods already in escrow.
     */
    internal fun reserveOwned(bot: Bot, retained: MutableMap<Int, Int>) {
        val target = collectionSize(bot)
        if (target == 0) return
        val tracker = bot.itemTracker
        for ((id, note) in notedIds) {
            if (tracker.count(id) > 0 || note >= 0 && tracker.count(note) > 0) retained.merge(id, target, ::maxOf)
        }
    }

    private fun seed(id: Int): Long =
        ItemEconomyDefinition.ALL.get(id).orElse(null)?.initialPrice?.toLong() ?: 0L

    private fun price(guide: Long, seed: Long, collector: Boolean): Long {
        val premium = if (collector) 1.75 else 1.25
        return (maxOf(guide, seed, 1L) * premium).toLong().coerceAtMost(Int.MAX_VALUE.toLong())
    }

    /**
     * Offers a few affordable collection goals for rewards with an established seed price.
     */
    fun purchases(bot: Bot): List<WantedItemDefinition> {
        val target = collectionSize(bot)
        if (target == 0) return emptyList()
        val funds = bot.totalItemAmount(995).toLong()
        if (funds < 1L || funds < price(minimumSeed, minimumSeed, target > 1)) return emptyList()
        val collector = target > 1
        val priority = if (collector) WantedItemPriority.HIGH else WantedItemPriority.STANDARD
        val limit = if (collector) 3 else 1
        val result = ArrayList<WantedItemDefinition>(limit)
        val observed = bot.world.economy.prices
        for (item in buyable) {
            if (price(item.seed, item.seed, collector) > funds) continue
            val guide = observed[item.id]?.price?.toLong() ?: item.intrinsicPrice
            if (price(guide, item.seed, collector) > funds || bot.totalItemAmount(item.id) >= target) continue
            result += WantedItemDefinition(item.id, -1, target, -1, -1, priority,
                ImmutableSet.of(WantedItemTag.COSMETIC_EQUIPMENT))
            if (result.size == limit) break
        }
        return result
    }
}
