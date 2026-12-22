package api.bot.boss

import api.bot.action.CombatLoadout
import engine.bot.gear.BotGearPurpose
import game.combat.npcHooks.giantMole.GiantMole
import game.combat.npcHooks.giantMole.GiantMole.burrowing
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot

/**
 * How a bot fights the Giant Mole: with a spade and a lit light on it at all times, waiting out each burrow. What the
 * trip needs is in [GiantMoleTrip].
 *
 * @property bot The bot in the fight.
 * @property group Whether other bots share the fight, which lowers what each of them needs.
 * @author lare96
 */
internal class GiantMoleFight(private val bot: Bot, private val group: Boolean) : BossFight {

    override val sharedCamp: Boolean get() = true

    override fun canStart(loadout: CombatLoadout, purpose: BotGearPurpose, resumed: Boolean): Boolean =
        GiantMoleTrip.suppliesOwned(bot) && (resumed || GiantMoleTrip.ready(bot, group))

    override fun canHelp(loadout: CombatLoadout): Boolean = toolsCarried()

    override fun canAttack(npc: Npc): Boolean = npc.id == GiantMole.ID && !npc.burrowing

    override fun isAway(focus: Npc?): Boolean = focus != null && focus.id == GiantMole.ID && focus.burrowing

    override fun toolsCarried(): Boolean = GiantMoleTrip.carried(bot)

    override suspend fun collectTools(): Boolean = GiantMoleTrip.collect(bot)

    override suspend fun readyTools(): Boolean = GiantMoleTrip.ensureLit(bot)
}
