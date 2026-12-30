package engine.bot.coordinator.skill

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatActionHandler
import api.bot.webwalk.model.SpecialTeleport
import engine.bot.economy.BotProductionMetrics
import engine.bot.economy.BotProductionMetrics.PrayerStage
import game.bot.scripts.RechargeTeleportSuppliesBotScript
import game.bot.scripts.skills.PrayerOuting
import game.item.teleport.EctophialTeleport
import kotlin.time.Duration.Companion.minutes
import api.bot.action.trading.BotMarketPreference
import api.bot.script.BotScript
import api.bot.script.DynamicBotScript
import api.bot.script.VoidBotScript
import api.bot.zone.SubZone
import api.predef.*
import engine.bot.coordinator.CombatCoordinator
import game.bot.scripts.skills.BuryBoneBotScript
import game.bot.scripts.skills.PrayerBoneStock
import game.bot.scripts.skills.PrayerPurchaseBotScript
import game.bot.scripts.skills.EctofuntusBotScript
import game.bot.scripts.skills.MorttonPrayerBotScript
import game.content.ectofuntus.EctofuntusBone
import game.skill.prayer.Bone
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * Chooses Prayer supplies by personality and prefers worship when a native Ectofuntus trip is feasible.
 *
 * @author lare96
 */
object PrayerScriptFactory : SkillingScriptFactory(SKILL_PRAYER) {
    private var Bot.prayerTravelRetryAt by Attr.long()

    override fun getTrainingScript(bot: Bot, level: Int, zones: MutableList<SubZone>): BotScript =
        getProductionScript(bot) ?: VoidBotScript(bot)

    override fun getProfitScript(bot: Bot, level: Int, zones: MutableList<SubZone>): BotScript =
        object : DynamicBotScript(bot) {
            override suspend fun run() = true
        }

    internal fun getProductionScript(bot: Bot, duration: Duration = getDuration(bot, skillId),
                                     gatheringBudget: Duration? = null): BotScript? {
        if (!BotCombatActionHandler.wantsToTrain(bot, skillId)) return null
        EctofuntusBotScript.recover(bot, duration)?.let { return it }
        MorttonPrayerBotScript.select(bot, duration)?.let { return it }
        if (PrayerBoneStock.hasNotes(bot)) return PrayerPurchaseBotScript(bot, duration)
        val preferred = PrayerBoneStock.batch(bot)?.first?.let { Bone.ID_TO_BONE[it] }
        val ready = Bone.entries.filter { PrayerBoneStock.owned(bot, it.id) >= 28 }
        if (ready.isNotEmpty()) return ownedTraining(bot, duration, preferred?.takeIf { it in ready })

        PrayerBonePurchases.select(bot)?.let { order ->
            BotProductionMetrics.recordPrayer(PrayerStage.BATCH_ORDER)
            return PrayerPurchaseBotScript(bot, duration, order)
        }
        // A few leftovers should not consume the only long Prayer selection of a session.
        val canGather = (gatheringBudget ?: duration) >= 10.minutes
        if (canGather) CombatCoordinator.prayerBoneGatheringScript(bot, duration, gatheringBudget)?.let {
            BotProductionMetrics.recordPrayer(PrayerStage.BATCH_HUNT)
            return it
        }
        return ownedTraining(bot, duration, preferred)
    }

    internal fun ownedTraining(bot: Bot, duration: Duration, preferred: Bone? = null,
                               allowPreparation: Boolean = true): BotScript? {
        if (!BotCombatActionHandler.wantsToTrain(bot, skillId)) return null
        val owned = Bone.entries.associateWith { PrayerBoneStock.owned(bot, it.id) }.filterValues { it > 0 }
        val options = owned.filterValues { it >= 28 }.keys.ifEmpty { owned.keys }
        val merchant = BotMarketPreference.profitSeeking(bot)
        val bone = preferred?.takeIf { it in options } ?: if (bot.personality.isDextrous) {
            options.maxByOrNull { it.exp }
        } else {
            options.minByOrNull {
                val guide = bot.world.economy.getPrice(it.id).takeIf { price -> price > 0 } ?: Long.MAX_VALUE
                if (merchant) guide.toDouble() else guide / it.exp
            }
        }
        val reliable = PrayerOuting.reliableAccess(bot)
        if (bone != null) {
            val count = owned.getValue(bone)
            PrayerBoneStock.earmark(bot, bone.id, count.coerceAtMost(500))
            BotProductionMetrics.recordPrayer(if (count >= 28) PrayerStage.BATCH_READY else PrayerStage.PARTIAL_BATCH)
        }
        if (bone == null) return EctofuntusBotScript.select(bot, duration, preferWorship = reliable)
        val recipe = EctofuntusBone.forBone(bone.id)
        if (allowPreparation && recipe != null && !reliable && owned.getValue(bone) >= 28 && duration >= 10.minutes &&
            bot.prayerTravelRetryAt <= System.currentTimeMillis() &&
            EctofuntusBotScript.canSupplyVisit(bot, recipe, duration - 3.minutes)) {
            val travelTime = minOf(3.minutes, duration / 4)
            val travel = prepareTravel(bot, travelTime)
            bot.prayerTravelRetryAt = System.currentTimeMillis() + (if (travel == null) 5L else 30L) * 60_000L
            if (travel != null) {
                BotProductionMetrics.recordPrayer(PrayerStage.TRAVEL_PREP)
                if (travel is RechargeTeleportSuppliesBotScript) travel.resumePrayer(duration - travelTime)
                return travel
            }
        }
        return recipe?.let { EctofuntusBotScript.select(bot, duration, it, preferWorship = reliable) }
            ?: BuryBoneBotScript(bot, bone, duration, ownedOuting = true)
    }

    private fun prepareTravel(bot: Bot, duration: Duration): BotScript? {
        if (bot.inventory.contains(EctophialTeleport.EMPTY) || bot.bank.contains(EctophialTeleport.EMPTY)) {
            val refill = RechargeTeleportSuppliesBotScript(bot, SpecialTeleport.ECTOPHIAL, duration)
            if (refill.isEligible()) {
                BotProductionMetrics.recordPrayer(PrayerStage.REFILL)
                return refill
            }
        }
        return null
    }
}
