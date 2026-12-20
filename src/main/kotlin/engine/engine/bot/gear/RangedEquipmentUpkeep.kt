package engine.bot.gear

import api.bot.action.BotNpcDialogues
import api.bot.action.BotSupplyPurchase
import api.bot.action.BotSupplySources
import api.bot.action.trading.BotGearDemand
import api.bot.script.BotScript
import api.bot.script.DynamicBotScript
import api.bot.webwalk.plan.BankAccess
import api.predef.SKILL_RANGED
import api.predef.equipDef
import engine.controllers.Controllers.inWilderness
import game.content.quests.Quest
import game.content.quests.QuestGates
import game.content.tirannwn.CrystalElves
import game.content.tirannwn.CrystalElves.CrystalItem.BOW
import game.content.tirannwn.CrystalElves.chantPrice
import game.content.tirannwn.CrystalElves.crystalSeedChants
import game.item.degradable.combat.BarrowsRepair
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.item.marketplace.ItemMarketService
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/**
 * Schedules native Ranged repair and recharge errands between combat visits when their cost beats replacement.
 * A depleted Crystal bow can earn Ilfeen's future discounts on the first equal-price chant.
 *
 * @author lare96
 */
internal object RangedEquipmentUpkeep {
    private val karil = BotGearSet.KARILS.equipment
    private val crystalBows = WeaponBotGear.CRYSTAL_BOW.ids
    private val ilfeen = Position(2260, 3213)
    private val bob = Position(3232, 3203)

    private data class Job(val source: Int, val result: Int, val price: Int, val crystal: Boolean)

    internal fun worthwhile(price: Int, replacement: Long, wallet: Long, firstChant: Boolean = false): Boolean =
        price >= 0 && price <= wallet && (price.toLong() < replacement ||
            firstChant && price.toLong() == replacement)

    internal fun needsRepair(wear: Int, duration: Duration): Boolean =
        wear >= BarrowsRepair.BROKEN_WEAR ||
            (BarrowsRepair.BROKEN_WEAR - wear - 1L) * BarrowsRepair.TICKS_PER_CHARGE * 600L <
            duration.inWholeMilliseconds

    private fun replacementPrice(bot: Bot, id: Int): Long? {
        val market = BotSupplyPurchase(bot, bot.actionHandler).listedQuote(id, 1)?.let {
            ItemMarketService.botBuyCost(1, it.unitPrice.toInt())
        }
        val shop = BotSupplySources.reachableQuote(bot, id, 1)?.totalCoins
        val native = BOW.price.toLong().takeIf { id == BOW.id }
        return listOfNotNull(market, shop, native).minOrNull()
            ?: bot.world.economy.getPrice(id).takeIf { it > 0L }
    }

    private fun affordable(bot: Bot, job: Job): Boolean {
        val price = replacementPrice(bot, job.result) ?: return false
        return worthwhile(job.price, price, BotGearDemand.equipmentAllowance(bot).toLong(),
            job.crystal && bot.crystalSeedChants == 0)
    }

    fun select(bot: Bot, duration: Duration = Duration.ZERO): BotScript? {
        if (bot.isTemporary || bot.isEventBot || bot.preferences.isSkiller || bot.inWilderness() ||
            !BotScript.ActionSafety.NON_COMBAT.allows(bot) || bot.skill(SKILL_RANGED).staticLevel < 70) return null
        val owned = (bot.inventory.asSequence() + bot.bank.asSequence() + bot.equipment.asSequence())
            .filterNotNull().toList()
        val crystal = if (owned.any { it.id == CrystalElves.SEED } && owned.none { it.id in crystalBows } &&
            equipDef(BOW.id).meetsAllRequirements(bot) && QuestGates.passes(bot, Quest.ROVING_ELVES)) {
            Job(CrystalElves.SEED, BOW.id, bot.chantPrice(BOW), true).takeIf { affordable(bot, it) }
        } else null
        val repairs = owned.mapNotNull { item ->
            val repair = BarrowsRepair.repairOf(item) ?: return@mapNotNull null
            if (repair.fixedId !in karil || !equipDef(repair.fixedId).meetsAllRequirements(bot) ||
                !needsRepair(repair.wear, duration)) return@mapNotNull null
            if (owned.any { other -> other !== item && (other.id == repair.fixedId ||
                    BarrowsRepair.repairOf(other)?.let { it.fixedId == repair.fixedId &&
                        !needsRepair(it.wear, duration) } == true) }) return@mapNotNull null
            Job(item.id, repair.fixedId, repair.cost, false)
        }.sortedBy { it.price }
        val job = (listOfNotNull(crystal) + repairs).firstOrNull { affordable(bot, it) } ?: return null
        val deadline = BotGearDemand.acquisitionDeadline(bot, SKILL_RANGED) ?: return null
        return object : DynamicBotScript(bot) {
            override suspend fun run(): Boolean {
                var complete = false
                try {
                    complete = withTimeoutOrNull((deadline - System.currentTimeMillis()).coerceAtLeast(1L)) {
                        carryOut(job)
                    } == true
                } finally {
                    BotGearDemand.acquisitionFinished(bot, SKILL_RANGED, complete)
                }
                return true
            }

            private fun allowed() = !isPaused() && !isTerminated() && isActionSafe()

            private suspend fun carryOut(job: Job): Boolean {
                val worn = bot.equipment.indexOfFirst { it?.id == job.source }
                if (worn >= 0 && !bot.bank.contains(job.source) && !bot.inventory.contains(job.source)) {
                    if (bot.inventory.isFull && !handler.banking.travelToBankDepositAll()) return false
                    if (bot.bank.isOpen && !handler.widgets.clickCloseInterface()) return false
                    if (!allowed() || !handler.equipment.unequip(worn)) return false
                }
                if (!handler.banking.travelToBankDepositAll() || !allowed() ||
                    !handler.banking.withdrawUnnoted(Item(job.source), ::allowed)) return false
                val actual = bot.inventory.firstOrNull { it?.id == job.source } ?: return false
                val price = if (job.crystal) bot.chantPrice(BOW)
                    else BarrowsRepair.repairOf(actual)?.takeIf { it.fixedId == job.result }?.cost ?: return false
                if (!affordable(bot, job.copy(price = price))) return false
                if (price > 0 && !handler.banking.withdrawUnnoted(Item(995, price), ::allowed)) return false
                if (!handler.widgets.clickCloseInterface() || !allowed()) return false
                val location = if (job.crystal) ilfeen else bob
                val npcId = if (job.crystal) CrystalElves.ILFEEN else 519
                if (!handler.webWalkTo(location, Position.VIEWING_DISTANCE, bank = BankAccess.COINS,
                        fallback = false) || !allowed()) return false
                val npc = bot.world.locator.findNpcs(location, Position.VIEWING_DISTANCE, true) {
                    it.id == npcId
                }.firstOrNull() ?: return false
                val responses = if (job.crystal) listOf("How much is the bow?", "I'll take it.")
                    else listOf("Yes, please.")
                if (!affordable(bot, job.copy(price = price))) return false
                return BotNpcDialogues.respond(bot, npc, responses,
                    allowed = { allowed() && bot.inventory.computeAmountForId(995) >= price },
                    completed = { bot.inventory.contains(job.result) && !bot.inventory.contains(job.source) },
                    playerSpeech = if (job.crystal) setOf("It just happens I have a seed here, what can you do with it?",
                        "How much is the bow?", "I'll take it.") else emptySet(),
                    advanceSpeech = true) {
                    handler.inventory.useItem(job.source).onNpc(npc)
                }
            }
        }
    }
}
