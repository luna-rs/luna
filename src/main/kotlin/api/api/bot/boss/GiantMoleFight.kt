package api.bot.boss

import api.bot.action.CombatLoadout
import api.bot.zone.SubZone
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
 * @author lare96
 */
internal class GiantMoleFight(private val bot: Bot) : BossFight {

    override val sharedCamp: Boolean get() = true

    override fun canStart(loadout: CombatLoadout, purpose: BotGearPurpose): Boolean = GiantMoleTrip.suppliesOwned(bot)

    override fun canHelp(loadout: CombatLoadout): Boolean = toolsCarried()

    override fun canAttack(npc: Npc, zone: SubZone?): Boolean = npc.id == GiantMole.ID && !npc.burrowing

    override fun isAway(focus: Npc?): Boolean = focus != null && focus.id == GiantMole.ID && focus.burrowing

    override fun toolsCarried(): Boolean = GiantMoleTrip.carried(bot)

    override suspend fun collectTools(): Boolean = GiantMoleTrip.collect(bot)

    override suspend fun readyTools(): Boolean = GiantMoleTrip.ensureLit(bot)
}
