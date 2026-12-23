package api.bot.boss

import api.bot.action.CombatLoadout
import engine.bot.gear.BotGearPurpose
import game.combat.npcHooks.chaosElemental.ChaosElementalAttack
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot

/**
 * How a bot fights the Chaos Elemental, whose Madness takes its gear off: it dresses again where it stands and fights
 * on. It is out in the deep Wilderness, so the bot also fights back when something else attacks it. What the trip needs
 * is in [ChaosElementalTrip].
 *
 * @property bot The bot in the fight.
 * @property group Whether other bots share the fight, which lowers what each of them needs.
 * @author lare96
 */
internal class ChaosElementalFight(private val bot: Bot, private val group: Boolean) : BossFight {

    /**
     * The tick on which the bot dresses again, or `null` while it has all its gear on.
     */
    private var redressAt: Long? = null

    override val onlyBoss: Boolean get() = false

    override val disarms: Boolean get() = true

    override fun canStart(loadout: CombatLoadout, purpose: BotGearPurpose, resumed: Boolean): Boolean =
        resumed || ChaosElementalTrip.ready(bot, group)

    override fun canHelp(loadout: CombatLoadout): Boolean = slotsOff(loadout).isEmpty()

    override fun canAttack(npc: Npc): Boolean = npc.id == ChaosElementalAttack.CHAOS_ELEMENTAL

    override fun gearLost(loadout: CombatLoadout): Boolean =
        slotsOff(loadout).any { slot -> loadout.gear[slot]?.let { it !in bot.inventory } == true }

    /**
     * The bot takes as long to notice as it does to switch gear against a player.
     */
    override suspend fun redress(loadout: CombatLoadout, allowed: () -> Boolean): Boolean {
        val slots = slotsOff(loadout)
        if (slots.isEmpty()) {
            redressAt = null
            return true
        }
        val handler = bot.actionHandler
        val now = bot.world.currentTick
        val ready = redressAt ?: (now + handler.combat.pkSwitchDelay().inWholeMilliseconds / 600)
            .also { redressAt = it }
        if (now < ready) return false
        for (slot in slots) {
            val id = loadout.gear[slot] ?: continue
            if (!allowed() || !handler.equipment.equip(id) || bot.equipment[slot]?.id != id) return false
        }
        redressAt = null
        return true
    }

    private fun slotsOff(loadout: CombatLoadout): List<Int> = loadout.gear.indices.filter { slot ->
        loadout.gear[slot]?.let { bot.equipment[slot]?.id != it } == true
    }
}
