package api.bot.action

import api.bot.bank.BankFetch
import api.bot.webwalk.plan.BankAccess
import api.bot.webwalk.walk.WebWalker
import api.bot.zone.SubZone
import api.bot.zone.Zone
import api.predef.ext.totalItemAmount
import game.npc.spawn.shantayPass.ShantayPass
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot

/**
 * Routes bots through the pyramid's native entrances and supplies a paid Shantay pass when the web needs one.
 *
 * @author lare96
 */
internal object BotPyramidTravel {
    val altarPosition = Position(3232, 9311)
    val altarStand = Position(3232, 9312)
    const val ALTAR = 6552
    const val PASS_BUDGET = 10
    private const val COINS = 995

    /**
     * The first row of tiles south of the Shantay pass gate.
     */
    private const val GATE_SOUTH_Y = 3115
    private const val SHOP = "Shantay Pass Shop"

    /**
     * Whether [zone] is in the desert beyond the Shantay pass, and the bot is still outside of it.
     */
    fun leadsThroughPass(bot: Bot, zone: SubZone): Boolean =
        zone.parent(bot) == Zone.KHARIDIAN_DESERT && !isBeyondPass(bot)

    /**
     * Whether the bot is on the desert's side of the gate, in one of its zones or on the open ground between them.
     */
    private fun isBeyondPass(bot: Bot): Boolean {
        if (bot.subZones.any { it.parent(bot) == Zone.KHARIDIAN_DESERT }) return true
        val position = bot.position
        return position.y <= GATE_SOUTH_Y && Zone.of(position) == Zone.KHARIDIAN_DESERT
    }

    /**
     * Checks if the bot can bring a ticket or pay for one before booking a hunt.
     */
    fun canSupplyPass(bot: Bot): Boolean = bot.totalItemAmount(ShantayPass.PASS) > 0 ||
        bot.totalItemAmount(COINS) >= PASS_BUDGET

    /**
     * Prepares owned travel supplies at an already open bank, before equipment trips leave for the pyramid.
     */
    suspend fun withdrawPassOrFare(bot: Bot, handler: BotActionHandler, allowed: () -> Boolean): Boolean {
        if (ShantayPass.PASS in bot.inventory) return true
        if (ShantayPass.PASS in bot.bank) {
            return handler.banking.withdrawUnnoted(Item(ShantayPass.PASS), allowed)
        }
        val missing = PASS_BUDGET - bot.inventory.computeAmountForId(COINS)
        return missing <= 0 || handler.banking.withdrawUnnoted(Item(COINS, missing), allowed)
    }

    /**
     * Takes the carried or bank-assisted route if there is one. If a pass is missing, buys one through Shantay's native
     * shop. Without a pass the route is only planned at first, so that a trip that cannot work is not walked or retried.
     * A bounded equipment trip carries funding from its own bank visit and uses no additional bank detour.
     *
     * @param radius How close to [destination], in tiles, is close enough.
     */
    suspend fun travel(bot: Bot, handler: BotActionHandler, destination: Position, bank: BankAccess,
                       radius: Int = 0, allowed: () -> Boolean): Boolean {
        if (!allowed()) return false
        val routed = ShantayPass.PASS in bot.inventory ||
            WebWalker.hasTrip(bot, destination, bank)
        if (!allowed()) return false
        if (routed && handler.webWalkTo(destination, radius, attempts = 2, bank = bank, fallback = false)) return allowed()
        if (!allowed() || ShantayPass.PASS in bot.inventory) return false
        if (bank != BankAccess.NONE && (ShantayPass.PASS in bot.bank ||
                bot.inventory.computeAmountForId(COINS) < PASS_BUDGET)) {
            if (!canSupplyPass(bot)) return false
            val fare = if (ShantayPass.PASS in bot.bank) Item(ShantayPass.PASS) else Item(COINS, PASS_BUDGET)
            if (!BankFetch.fetch(bot, BankFetch.Route.OrHome, allowed = allowed) { take(fare) }.fetched) return false
        }
        if (ShantayPass.PASS !in bot.inventory) {
            val shop = bot.world.shops.lookup(SHOP).orElse(null) ?: return false
            if (bot.inventory.computeAmountForId(COINS) < PASS_BUDGET ||
                handler.shop.travelToShop(shop, allowed) == null) return false
            try {
                if (!allowed() || !handler.shop.buyQuoted(shop, ShantayPass.PASS, 1, PASS_BUDGET)) return false
            } finally {
                handler.widgets.clickCloseInterface()
            }
        }
        return allowed() && handler.webWalkTo(destination, radius, attempts = 2, bank = bank, fallback = false) && allowed()
    }
}
