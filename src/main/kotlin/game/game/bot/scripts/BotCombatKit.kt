package game.bot.scripts

import api.bot.bank.Supplies
import api.bot.bank.Supply
import api.bot.bank.Supply.WhenNone
import api.bot.boss.BossReadiness
import api.bot.boss.KalphiteQueenTrip
import api.predef.itemDef
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.combat.npcHooks.mogre.Mogres
import game.obj.entrances.EvilChickenLair
import io.luna.game.model.mob.bot.Bot

/**
 * What a combat bot takes from the bank for its trip: the anti-dragon shield among dragons, the tools that get it into
 * its camp, a slayer task's finishing items and the gear its task or camp needs worn, a cure for the King Black
 * Dragon's poison and the Kalphite Queen's supplies ([fixed]), an antipoison for a poisonous task or camp
 * ([antipoison]), the weapon and ranged ammunition it fights with ([weapon], [ammunition]), or the whole outfit of a
 * Chaos Elemental trip ([chaosGear]), and the runes of its spell ([runes]). The trip kit tops these up after
 * [NpcCombatScript.beforeKitTopUp] and before [NpcCombatScript.onBankOpen], which still takes the antifire and the
 * spare runes of other spells. The food of an ordinary trip is on the kit too ([food]), so the bot keeps it at the
 * bank; the hook tops it up, and takes the food of a boss trip or Mort'ton its own way.
 *
 * How bot banking fits together: see [api.bot.bank.BankTrip].
 *
 * @author TheLining
 */
internal object BotCombatKit {

    /**
     * Ranged ammunition, or thrown weapons, carried out of the bank.
     */
    const val AMMO_STOCK = 500

    /**
     * Casts of the selected spell carried out of the bank.
     */
    const val RUNE_CASTS = 500

    /**
     * Pieces of strong food a camp that needs it is fought with.
     */
    const val STRONG_FOOD = 20

    /**
     * The least a piece of strong food heals.
     */
    const val STRONG_FOOD_HEAL = 16

    /**
     * The anti-dragon shield.
     */
    private const val ANTI_DRAGON_SHIELD = 1540

    /**
     * Finishing items that each kill uses up: salt, ice coolers and fishing explosives. They are stocked for the kills
     * left on the task, up to 50 of one that stacks or 3 of one that doesn't, and never more than the bot owns.
     */
    private val USED_UP = setOf(4161, 6696, Mogres.EXPLOSIVE)

    /**
     * Travel tools that each way in uses up: the raw chicken offered at the Chicken Shrine.
     */
    private val USED_UP_TOOLS = setOf(EvilChickenLair.RAW_CHICKEN)

    /**
     * How many of a used-up item a bot wants to own once its bank has none, so that it buys a stock for many kills or
     * ways in, not one at a time.
     */
    private const val USED_UP_WANT = 50

    /**
     * @param bot The bot, whose owned stock caps the finishing items.
     * @param shield Whether the trip goes among dragons, where the bot wears an anti-dragon shield.
     * @param tools The tools for getting into its camps ([NpcCombatScript.travelTools]). They must be in the inventory:
     * the gear the bot fights in may take the place of one it wields.
     * @param slayerItems The finishing items of the task, each with the least the bot fights with.
     * @param killsLeft The kills left on the task, or `null` without one.
     * @param gear What the task or the camp needs worn, such as earmuffs or climbing boots.
     * @param kbdCure Whether the trip is to the King Black Dragon and the bot isn't already safe from poison.
     * @param queen Whether the trip is to the Kalphite Queen ([KalphiteQueenTrip.supplies]).
     * @return The supplies, in the order the bank hook used to take them. No trip lists an item twice: a Queen trip is
     * one zone, so none of its travel tools is the Queen's rope.
     */
    fun fixed(bot: Bot, shield: Boolean, tools: List<Int>, slayerItems: Map<Int, Int>, killsLeft: Int?,
              gear: Collection<Int>, kbdCure: Boolean, queen: Boolean): List<Supply> =
        buildList {
            if (shield) add(Supplies.item(ANTI_DRAGON_SHIELD, whenNone = WhenNone.Want(1)))
            for (tool in tools) {
                val want = if (tool in USED_UP_TOOLS) USED_UP_WANT else 1
                add(Supplies.item(tool, whenNone = WhenNone.Want(want), worn = false))
            }
            for ((id, least) in slayerItems) {
                val usedUp = id in USED_UP
                val stock = if (!usedUp) least else
                    minOf(if (itemDef(id).isStackable) 50 else 3, killsLeft ?: 1, bot.itemTracker.count(id))
                val want = if (usedUp) USED_UP_WANT else 1
                add(Supplies.item(id, fill = stock, least = least, whenNone = WhenNone.Want(want), worn = false))
            }
            for (id in gear) add(Supplies.item(id))
            if (kbdCure) add(Supplies.item(BossReadiness.poisonCures, worn = false))
            if (queen) for ((id, amount) in KalphiteQueenTrip.supplies) {
                add(Supplies.item(id, fill = amount, least = amount, whenNone = WhenNone.Want(amount), worn = false))
            }
        }

    /**
     * One antipoison dose for a poisonous task or camp, any of [Supplies.ANTIPOISONS]. While the bot is safe from
     * poison it keeps one it carries and takes none. Otherwise it takes one, and when the bank holds none it ends the
     * trip at the bank, or leaves for the bank when it finds out where it fights ([WhenNone.Retreat]). No trip that
     * lists it lists the King Black Dragon's cure.
     *
     * @param safe Whether the bot is safe from poison now.
     */
    fun antipoison(safe: Boolean): Supply =
        if (safe) Supplies.carried(Supplies.ANTIPOISONS, required = false, whenNone = WhenNone.Retreat())
        else Supplies.item(Supplies.ANTIPOISONS, whenNone = WhenNone.Retreat(), worn = false)

    /**
     * The weapon, worn or carried. The bot wants one when the bank holds none.
     *
     * @param id The weapon the bot takes from the bank, which may be a poisoned form of the loadout's.
     * @param ammunition The trip's ranged ammunition: a thrown weapon is only that entry ([ammunition]).
     * @param listed The items already on the kit. A weapon that is also a travel tool, as a pickaxe, is only the tool's
     * entry, which keeps it in the inventory.
     * @return The entry, or `null` when another entry covers the weapon.
     */
    fun weapon(id: Int, ammunition: Int?, listed: Set<Int>): Supply? =
        if (id == ammunition || id in listed) null else Supplies.item(id, whenNone = WhenNone.Want(1))

    /**
     * Ranged ammunition, or a thrown weapon, worn or carried and stocked to [AMMO_STOCK]. The bot goes on with any it
     * has. With none, and none in the bank, it wants a thousand at the bank, or leaves for the bank when it finds out
     * where it fights ([WhenNone.Retreat]).
     */
    fun ammunition(id: Int, fill: Int = AMMO_STOCK): Supply = Supplies.item(id, fill = fill, whenNone = WhenNone.Retreat(want = 1000))

    /**
     * The food of an ordinary trip, which the bot keeps at the bank instead of putting it away and taking it out
     * again. The bank hook tops it up itself ([NpcCombatScript.onBankOpen]), after the antifire and the spare runes
     * have had their room, and decides there whether the bot can fight without it.
     *
     * @param strong Whether a camp of the trip needs strong food: [STRONG_FOOD] pieces that heal [STRONG_FOOD_HEAL] or
     * more each, without which the bot doesn't go.
     * @param pieces How many pieces of any food the bot takes otherwise.
     */
    fun food(strong: Boolean, pieces: Int): Supply =
        if (strong) Supply.Food(fill = STRONG_FOOD, minimumHeal = STRONG_FOOD_HEAL, least = STRONG_FOOD,
            required = false, whenNone = WhenNone.Stop, mode = Supply.Mode.CARRIED)
        else Supply.Food(fill = pieces, required = false, whenNone = WhenNone.Stop, mode = Supply.Mode.CARRIED)

    /**
     * The runes of the selected spell, in the inventory: one cast at least, topped up to [RUNE_CASTS] casts. With less
     * than one cast of a rune, and none in the bank, the bot wants a thousand at the bank, or leaves for the bank when
     * it finds out where it fights ([WhenNone.Retreat]).
     *
     * @param costs How many of each rune one cast takes, without the runes the staff stands in for.
     */
    fun runes(costs: Map<Int, Int>): List<Supply> = costs.map { (id, cost) ->
        Supplies.item(id, fill = cost * RUNE_CASTS, least = cost, whenNone = WhenNone.Retreat(want = 1000),
            worn = false)
    }

    /**
     * A Chaos Elemental trip's outfit: one of each item of its loadout, in slot order, worn or carried. Armour taken at
     * the bank is put on in the Wilderness. The bot wants one of any it can't get.
     *
     * @param gear The loadout's gear, by equipment slot.
     * @param ammunition The ranged ammunition, which is the weapon for a thrown weapon, or `null` when the bot doesn't
     * fight with ranged. It is stocked to [AMMO_STOCK], and the bot asks for it in the Wilderness when it runs out
     * ([WhenNone.Retreat]), so it leaves for the bank all the same.
     */
    fun chaosGear(gear: Array<Int?>, ammunition: Int?): List<Supply> = gear.filterNotNull().map { id ->
        if (id == ammunition) Supplies.item(id, fill = AMMO_STOCK, whenNone = WhenNone.Retreat(want = 3))
        else Supplies.item(id, whenNone = WhenNone.Want(1))
    }
}
