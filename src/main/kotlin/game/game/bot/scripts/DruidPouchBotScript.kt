package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.bank.BankFetch
import api.bot.bank.BankFood
import api.bot.script.DynamicBotScript
import api.bot.webwalk.plan.BankAccess
import api.predef.ext.totalItemAmount
import api.predef.prayer
import game.bot.scripts.combat.npc.MorttonSlayerSupplies
import game.content.mortMyre.MortMyre
import game.content.mortMyre.MortMyre.BLESSED_SICKLE
import game.content.mortMyre.MortMyre.Blossom
import game.content.mortMyre.MortMyre.DRUID_POUCH
import game.content.mortMyre.MortMyre.EMPTY_POUCH
import game.content.mortMyre.MortMyre.NORTH_BRIDGE
import game.content.mortMyre.MortMyre.SILVER_SICKLE
import game.content.mortMyre.MortMyre.SOUTH_BRIDGE
import game.obj.entrances.Entrance
import game.skill.slayer.Slayer.activeSlayerTask
import game.skill.slayer.SlayerTaskType
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.path.Pathfinders
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Collects the Nature Grotto pouch, then uses native Bloom, picking and filling to stock ghast protection.
 * The errand retains any supplies already collected if an interaction or route fails.
 *
 * @author lare96
 */
internal class DruidPouchBotScript private constructor(bot: Bot, duration: Duration) : DynamicBotScript(bot) {

    companion object {
        private const val STOCK_TARGET = 8
        private val POUCH_SPAWN = Position(3440, 9740, 1)
        private val ALTAR = Position(3441, 9740, 1)
        private val EXIT = Position(3442, 9733, 1)
        private val ENTRANCE = Position(3440, 3337)
        private val BLOOMS = Position(3430, 3330)
        private val TRAVEL_FOOD = BankFood.Budget(7, 28)
        private val SICKLES = listOf(BLESSED_SICKLE, SILVER_SICKLE)
        private val POUCH_TOOLS = SICKLES + EMPTY_POUCH + DRUID_POUCH
        private val BLOSSOM_OBJECTS = Blossom.entries.flatMap { listOf(it.rotting, it.bloomed) }.toSet()
        private var Bot.nextPouchErrand by Attr.long().persist("next_druid_pouch_errand")

        fun select(bot: Bot, duration: Duration = 8.minutes): DruidPouchBotScript? {
            if (duration < 1.minutes || bot.isTemporary || !ActionSafety.NON_COMBAT.allows(bot) ||
                System.currentTimeMillis() < bot.nextPouchErrand || MorttonSlayerSupplies.hasPouchCharges(bot)) return null
            val interested = bot.activeSlayerTask?.task == SlayerTaskType.SHADE ||
                POUCH_TOOLS.any { bot.totalItemAmount(it) > 0 }
            if (!interested || (!canFillAtBank(bot) &&
                    BankFood.plan(BankFood.stock(bot.inventory, bot.bank), TRAVEL_FOOD) == null)) return null
            return DruidPouchBotScript(bot, minOf(duration, 8.minutes))
        }

        private fun canFillAtBank(bot: Bot): Boolean =
            (bot.totalItemAmount(EMPTY_POUCH) > 0 || bot.totalItemAmount(DRUID_POUCH) > 0) &&
                Blossom.entries.sumOf { bot.totalItemAmount(it.item).coerceAtMost(3) } >= 3
    }

    private val deadline = System.currentTimeMillis() + duration.inWholeMilliseconds
    private var packed = false

    override suspend fun run(): Boolean {
        val remaining = (deadline - System.currentTimeMillis()).milliseconds
        if (remaining <= Duration.ZERO) return true
        bot.nextPouchErrand = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        val stocked = withTimeoutOrNull(remaining) {
            if (!packed) {
                if (MorttonSlayerSupplies.hasPouchCharges(bot) || !pack()) return@withTimeoutOrNull false
                packed = true
            }
            stockPouch()
        } == true
        if (!stocked) bot.log("Druid pouch errand ended before banking its charge target.")
        return true
    }

    private suspend fun pack(): Boolean {
        if (!returnToSwamp()) return false
        val fillAtBank = canFillAtBank(bot)
        if (!fillAtBank && SICKLES.none { bot.totalItemAmount(it) > 0 } &&
            !handler.shop.obtainWantedItem(SILVER_SICKLE)) return false
        val sickle = SICKLES.firstOrNull { bot.totalItemAmount(it) > 0 }
        if (!fillAtBank && sickle == null) return false
        if (sickle != null && sickle in bot.equipment && !handler.retrieve(sickle)) return false
        fun owned(id: Int) = bot.bank.computeAmountForId(id) + bot.inventory.computeAmountForId(id)
        val items = mutableListOf<Item>()
        if (sickle != null) items += Item(sickle)
        when {
            owned(DRUID_POUCH) > 0 -> items += Item(DRUID_POUCH, owned(DRUID_POUCH))
            owned(EMPTY_POUCH) > 0 -> items += Item(EMPTY_POUCH)
        }
        var slots = 9
        for (blossom in Blossom.entries.asReversed()) {
            val amount = minOf(slots, owned(blossom.item))
            if (amount == 0) continue
            items += Item(blossom.item, amount)
            slots -= amount
        }
        val result = BankFetch.fetch(bot, BankFetch.Route.OrHome) {
            take(items)
            if (sickle != null) healing(TRAVEL_FOOD)
            bankRest()
        }
        // Without travel food, a filled pouch can still be made at the bank.
        return result.fetched && sickle != null ||
            (result.fetched || result == BankFetch.Result.NoFood) && hasPouch() && blossomCount() >= 3
    }

    private suspend fun stockPouch(): Boolean {
        if (!hasPouch() && (!enterGrotto() || !collectPouch())) return false

        repeat(3) {
            if (charges() >= STOCK_TARGET) return bankPouch()
            while (blossomCount() < 3) {
                if (BankFood.carriedHealing(bot, TRAVEL_FOOD) == 0 ||
                    SICKLES.none { it in bot.inventory }) return bankPouch()
                if (BLESSED_SICKLE !in bot.inventory && (!enterGrotto() || !blessSickle())) return false
                if (bot.prayer.level == 0 && !restorePrayer()) return false
                if (!returnToSwamp() || !gatherBlossom()) return false
            }
            val before = charges()
            val pouch = if (before == 0) EMPTY_POUCH else DRUID_POUCH
            if (!clickItem(1, pouch) || !waitFor(4.seconds) { charges() > before }) return false
        }
        return charges() >= STOCK_TARGET && bankPouch()
    }

    private suspend fun bankPouch(): Boolean =
        returnToSwamp() && BankFetch.depositAll(bot).fetched && MorttonSlayerSupplies.hasPouchCharges(bot)

    private suspend fun collectPouch(): Boolean {
        if (hasPouch()) return true
        fun spawnedPouch() = bot.world.locator.findNearestItem(bot, 12) {
            it.id == EMPTY_POUCH && it.position == POUCH_SPAWN && handler.loot.canPickup(it)
        }
        if (!waitFor(25.seconds) { spawnedPouch() != null }) return false
        val pouch = spawnedPouch() ?: return false
        return handler.loot.pickup(pouch, ::canWork) && hasPouch()
    }

    private suspend fun blessSickle(): Boolean {
        if (BLESSED_SICKLE in bot.inventory) return true
        val altar = findObject(ALTAR, MortMyre.NATURE_ALTAR) ?: return false
        return handler.inventory.useItem(SILVER_SICKLE).onObject(altar, ::canWork) &&
            waitFor(4.seconds) { BLESSED_SICKLE in bot.inventory }
    }

    private suspend fun restorePrayer(): Boolean {
        if (!enterGrotto()) return false
        val altar = findObject(ALTAR, MortMyre.NATURE_ALTAR) ?: return false
        return handler.interactions.interact(1, altar, ::canWork) &&
            waitFor(4.seconds) { bot.prayer.level > 0 }
    }

    private suspend fun gatherBlossom(): Boolean {
        val plants = bot.world.locator.findObjects(BLOOMS, 6) { it.id in BLOSSOM_OBJECTS && it.position.z == 0 }
            .sortedBy { it.position.computeLongestDistance(bot.position) }
        for (plant in plants.take(8)) {
            if (!handler.interactions.approach(plant, timeout = 12.seconds, canContinue = ::canWork)) continue
            if (!plant.position.isWithinDistance(bot.position, 1)) continue
            val bloom = Blossom.entries.first { plant.id == it.rotting || plant.id == it.bloomed }
            if (plant.id == bloom.rotting && findObject(plant.position, bloom.bloomed) == null &&
                (bot.prayer.level == 0 || !clickItem(3, BLESSED_SICKLE))) continue
            if (!waitFor(3.seconds) { findObject(plant.position, bloom.bloomed) != null }) continue
            val grown = findObject(plant.position, bloom.bloomed) ?: continue
            val before = blossomCount()
            if (handler.interactions.interact(2, grown, ::canWork) &&
                waitFor(4.seconds) { blossomCount() > before }) return true
            if (bot.prayer.level == 0) break
        }
        return false
    }

    private suspend fun enterGrotto(): Boolean {
        if (inGrotto()) return true
        if (!onIsland() && (!approachBridge() || !jumpBridge(SOUTH_BRIDGE, northbound = true))) return false
        val entrance = findObject(ENTRANCE, Entrance.GROTTO_IN.id) ?: return false
        return clickCrossing(entrance) && waitFor(6.seconds, ::inGrotto)
    }

    /**
     * The south approach can wind well past the length of an ordinary walk leg. If the web stalls nearby,
     * follow the local collision route in shorter legs.
     */
    private suspend fun approachBridge(): Boolean {
        if (handler.webWalkTo(SOUTH_BRIDGE, radius = 2, bank = BankAccess.COINS, fallback = false)) return true
        val origin = bot.position
        if (!origin.isWithinDistance(SOUTH_BRIDGE, 48) || !canWork()) return false
        val path = bot.navigator.findPath(origin, SOUTH_BRIDGE, Pathfinders.localForPlayer(bot), true).await()
            ?: return false
        if (bot.position != origin || path.lastOrNull() != SOUTH_BRIDGE) return false
        return path.chunked(12).all { canWork() && handler.webWalkTo(it.last(), bank = BankAccess.NONE, fallback = false) }
    }

    private suspend fun returnToSwamp(): Boolean {
        if (inGrotto()) {
            val exit = findObject(EXIT, Entrance.GROTTO_OUT_2.id) ?: return false
            if (!clickCrossing(exit) || !waitFor(6.seconds) { !inGrotto() }) return false
        }
        return !onIsland() || jumpBridge(NORTH_BRIDGE, northbound = false)
    }

    /**
     * Lets the native jump resolve, including a fall that swims to the intended bank.
     */
    private suspend fun jumpBridge(position: Position, northbound: Boolean): Boolean {
        val bridge = findObject(position, MortMyre.BRIDGE) ?: return false
        return clickCrossing(bridge) && waitFor(12.seconds) { !bot.isLocked && onIsland() == northbound }
    }

    private suspend fun clickCrossing(target: GameObject): Boolean =
        handler.interactions.approach(target, timeout = 12.seconds, canContinue = ::canWork) &&
            canWork() && output.sendObjectInteraction(1, target)

    private fun onIsland(): Boolean =
        bot.z == 0 && bot.x in 3436..3444 && bot.y in 3331..3341

    private fun clickItem(option: Int, id: Int): Boolean {
        val index = bot.inventory.computeIndexForId(id)
        return index >= 0 && canWork() && output.sendInventoryItemClick(option, index, id)
    }

    private fun findObject(position: Position, id: Int): GameObject? =
        bot.world.objects.findAll(position).filter { it.id == id && it.isVisibleTo(bot) }.findFirst().orElse(null)

    private fun inGrotto(): Boolean = POUCH_SPAWN.isWithinDistance(bot.position, 14)

    private fun hasPouch(): Boolean = charges() > 0 || EMPTY_POUCH in bot.inventory

    private fun charges(): Int = bot.inventory.computeAmountForId(DRUID_POUCH)

    private fun blossomCount(): Int = Blossom.entries.sumOf { bot.inventory.computeAmountForId(it.item) }

    private fun canWork(): Boolean = isActionSafe() && !isPaused() && !isTerminated()
}
