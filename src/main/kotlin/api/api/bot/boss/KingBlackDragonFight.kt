package api.bot.boss

import api.bot.action.CombatLoadout
import api.bot.bank.Supplies
import api.bot.bank.Supply
import api.bot.zone.SubZone
import api.predef.*
import game.content.dragonSlayer.DragonSlayer
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot

/**
 * How a bot fights the King Black Dragon: behind an anti-dragon shield, with food and a cure for his poison. The way to
 * his lair crosses the Wilderness, so the bot also fights back when something else attacks it. What the trip needs is
 * in [BossReadiness].
 *
 * @property bot The bot in the fight.
 * @property group Whether other bots share the fight, which lowers what each of them needs.
 * @author lare96
 */
internal class KingBlackDragonFight(private val bot: Bot, private val group: Boolean) : BossFight {

    companion object {
        const val KING_BLACK_DRAGON = 50
    }

    private val shielded: Boolean get() = bot.equipment.shield?.id == DragonSlayer.ANTI_DRAGON_SHIELD

    override val onlyBoss: Boolean get() = false

    override val buriesBones: Boolean get() = false

    /**
     * A cure, unless the bot is safe from poison already.
     */
    override fun supplies(): List<Supply> =
        if (bot.status.isAntiPoison()) emptyList()
        else listOf(Supplies.item(BossReadiness.poisonCures, worn = false))

    override fun canContinue(): Boolean =
        shielded && BossFood.carriedHealing(bot, BossTarget.KBD, group) > 0

    override fun canHelp(loadout: CombatLoadout): Boolean = shielded

    /**
     * Only his lair has him, and anything else there or on the way is fought like at any camp.
     */
    override fun canAttack(npc: Npc, zone: SubZone?): Boolean? =
        if (npc.id != KING_BLACK_DRAGON) null
        else zone == SubZone.KBD_LAIR && bot.equipment.weapon != null &&
            BossReadiness.levelsReady(bot, BossTarget.KBD, group) && canContinue()
}
