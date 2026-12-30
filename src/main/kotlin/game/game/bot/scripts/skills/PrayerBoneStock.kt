package game.bot.scripts.skills

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import game.skill.prayer.Bone
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.mob.bot.Bot

/**
 * Tracks loose and noted bones and protects part of each bulk purchase from merchant sales.
 *
 * @author lare96
 */
internal object PrayerBoneStock {
    private var Bot.prayerBoneReserves by Attr.string().persist("bot_prayer_bone_reserves")

    private var Bot.prayerBatch by Attr.string().persist("bot_prayer_batch")

    /**
     * A single personal batch is protected from sale and incidental burial until consumed or timed out.
     * Counts are stock ceilings. They never create items or prevent the training script using real bones.
     */
    fun earmark(bot: Bot, id: Int, target: Int) {
        if (id !in Bone.ID_TO_BONE || target <= 0) return
        val amount = target.coerceAtMost(500)
        bot.prayerBatch = "$id,$amount,${bot.memory.now() + 6 * 60 * 60_000L}"
    }

    internal fun batch(bot: Bot): Pair<Int, Int>? {
        val saved = bot.prayerBatch
        if (saved.isNullOrEmpty()) return null
        val parts = saved.split(',', limit = 3)
        val id = parts.first().toIntOrNull()
        val target = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val until = parts.getOrNull(2)?.toLongOrNull() ?: 0L
        if (id == null || id !in Bone.ID_TO_BONE || target !in 1..500 || until <= bot.memory.now()) {
            bot.prayerBatch = ""
            return null
        }
        return id to target
    }

    fun releaseEmpty(bot: Bot, id: Int) {
        if (batch(bot)?.first == id && owned(bot, id) == 0) release(bot, id)
    }

    fun release(bot: Bot, id: Int) {
        if (batch(bot)?.first == id) bot.prayerBatch = ""
    }

    fun protectsCarried(bot: Bot, id: Int): Boolean {
        val (selected, target) = batch(bot) ?: return false
        return id == selected && owned(bot, id) <= target
    }

    private fun purchases(bot: Bot): Map<Int, Int> = bot.prayerBoneReserves.split(';').mapNotNull { entry ->
        val (id, amount) = entry.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        val bone = id.toIntOrNull()?.takeIf { it in Bone.ID_TO_BONE } ?: return@mapNotNull null
        val count = amount.toIntOrNull()?.takeIf { it in 1..50 } ?: return@mapNotNull null
        bone to count
    }.toMap()

    fun reserves(bot: Bot): Map<Int, Int> {
        val (id, target) = batch(bot) ?: return purchases(bot)
        val keep = purchases(bot).toMutableMap()
        keep[id] = maxOf(keep[id] ?: 0, target)
        return keep
    }

    fun reserve(bot: Bot, id: Int): Int = if (id in Bone.ID_TO_BONE) reserves(bot)[id] ?: 0 else 0

    fun retainPurchase(bot: Bot, id: Int, quantity: Int) {
        if (quantity < 100) return
        val reserves = purchases(bot).toMutableMap()
        reserves[id] = maxOf(reserves[id] ?: 0, minOf(50, quantity / 10))
        bot.prayerBoneReserves = reserves.entries.joinToString(";") { "${it.key}=${it.value}" }
    }

    fun owned(bot: Bot, id: Int): Int {
        val noted = ItemDefinition.ALL.get(id).map { it.notedId.orElse(-1) }.orElse(-1)
        val loose = bot.inventory.computeNonDynamicAmountForId(id).toLong() +
            bot.bank.computeNonDynamicAmountForId(id)
        val notes = if (noted >= 0 && noted != id) bot.inventory.computeNonDynamicAmountForId(noted) else 0
        return (loose + notes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun hasNotes(bot: Bot): Boolean = bot.inventory.any { item ->
        item != null && !item.isDynamic && item.itemDef.unnotedId.orElse(-1) in Bone.ID_TO_BONE
    }
}
