package api.bot.boss

import api.bot.action.CombatLoadout
import api.bot.bank.Supplies
import api.bot.bank.Supply
import api.bot.bank.Supply.WhenNone
import api.bot.zone.SubZone
import api.predef.*
import engine.bot.gear.BotGearPurpose
import engine.combat.prayer.CombatPrayer
import io.luna.game.model.EntityState
import io.luna.game.model.def.CombatStyleDefinition
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot

/**
 * How a bot fights the Kalphite Queen: when it may start and stay, what it attacks, and how it eats, drinks and prays.
 * What the trip needs is in [KalphiteQueenTrip].
 *
 * @property bot The bot in the fight.
 * @property group Whether other bots share the fight, which lowers what each of them needs.
 * @author lare96
 */
internal class KalphiteQueenFight(private val bot: Bot, private val group: Boolean) : BossFight {

    companion object {
        private const val FIRST_FORM = 1158
        private const val SECOND_FORM = 1160
        private const val EAT_AT = 65
        private const val PRAYER_FLOOR = 31
    }

    /**
     * Whether the bot is in the Queen's own chamber rather than the tunnels above it.
     */
    val inChamber: Boolean get() = bot.position.z == 0 && SubZone.KALPHITE_QUEEN.area.contains(bot)

    override fun canStart(loadout: CombatLoadout, purpose: BotGearPurpose, resumed: Boolean): Boolean =
        purpose == BotGearPurpose.MELEE && KalphiteQueenTrip.levelsReady(bot, group) &&
            KalphiteQueenTrip.gearReady(loadout.gear) && (resumed || KalphiteQueenTrip.ready(bot, loadout, group))

    override fun supplies(): List<Supply> = KalphiteQueenTrip.supplies.map { (id, amount) ->
        Supplies.item(id, fill = amount, least = amount, whenNone = WhenNone.Want(amount), worn = false)
    }

    override fun canContinue(): Boolean = KalphiteQueenTrip.canContinue(bot, group)

    override fun canHelp(loadout: CombatLoadout): Boolean = KalphiteQueenTrip.canContinue(bot, group = true)

    override fun canAttack(npc: Npc): Boolean = (npc.id == FIRST_FORM || npc.id == SECOND_FORM) && canContinue()

    /**
     * She is away between her first form's death and her second form, which isn't a finished kill.
     */
    override fun isAway(focus: Npc?): Boolean =
        focus != null && focus.id == FIRST_FORM && focus.state == EntityState.ACTIVE && !focus.isAlive

    /**
     * Eats if the bot is hurt.
     *
     * @return `false` if the bot needs to leave.
     */
    suspend fun attend(): Boolean {
        eatIfHurt()
        return canContinue()
    }

    /**
     * Eats and drinks before the bot looks for its next target.
     *
     * @return `false` if the bot needs to leave, or has no room left for her drops.
     */
    suspend fun beforeWork(): Boolean {
        eatIfHurt()
        bot.actionHandler.potions.drink(fighting = bot.combat.inCombat(), dragons = false, prayerBelow = PRAYER_FLOOR)
        return canContinue() && !bot.inventory.isFull
    }

    private suspend fun eatIfHurt() {
        if (bot.health <= EAT_AT) BossFood.eat(bot, BossTarget.KALPHITE_QUEEN, group)
    }

    fun pray() = bot.combat.prayers.activateIfOff(CombatPrayer.PROTECT_FROM_MAGIC)

    fun stopPraying() = bot.combat.prayers.deactivateAll()

    /**
     * Picks the style the bot's weapon is strongest in, whatever the bot would rather train.
     */
    fun bestStyle(styles: List<CombatStyleDefinition>): CombatStyleDefinition {
        val weapon = bot.equipment.weapon?.id?.let(::equipDef)
        return styles.maxBy { weapon?.getBonus(it.bonus.index) ?: 0 }
    }
}
