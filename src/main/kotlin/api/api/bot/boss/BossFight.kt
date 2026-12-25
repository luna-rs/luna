package api.bot.boss

import api.bot.action.CombatLoadout
import api.bot.bank.Supply
import api.bot.zone.SubZone
import engine.bot.gear.BotGearPurpose
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot

/**
 * One boss's own rules for a trip to fight it: what it takes to start, what to bring, and what to attack and when.
 * A combat session asks the boss of its trip, so that it needn't know each one.
 *
 * @author lare96
 */
internal interface BossFight {

    companion object {

        /**
         * The rules of the boss that a trip to [zones] is for, or `null` for any other trip.
         *
         * @param group Whether other bots share the fight, which lowers what each of them needs.
         */
        fun of(bot: Bot, zones: Collection<SubZone>, group: Boolean): BossFight? = when {
            SubZone.KALPHITE_QUEEN in zones -> KalphiteQueenFight(bot, group)
            SubZone.GIANT_MOLE_LAIR in zones -> GiantMoleFight(bot)
            SubZone.CHAOS_ELEMENTAL_WILDERNESS in zones -> ChaosElementalFight(bot)
            SubZone.KBD_LAIR in zones -> KingBlackDragonFight(bot, group)
            else -> null
        }
    }

    /**
     * Whether the bot attacks nothing but the boss, even when something else attacks it.
     */
    val onlyBoss: Boolean get() = true

    /**
     * Whether the bot works the lair like an ordinary camp, sharing it with others and chatting.
     */
    val sharedCamp: Boolean get() = false

    /**
     * Whether the boss takes gear off the bot, which then dresses again where it stands ([redress]). The trip kit lists
     * the whole outfit.
     */
    val disarms: Boolean get() = false

    /**
     * Whether the bot stops to bury the bones it picks up.
     */
    val buriesBones: Boolean get() = true

    /**
     * Whether the bot is up to the trip, fresh or resumed. [BossReadiness] has already checked the full stock that a
     * fresh one needs, and a resumed trip has used some of it.
     */
    fun canStart(loadout: CombatLoadout, purpose: BotGearPurpose): Boolean = true

    /**
     * What the trip kit lists for this boss, besides the bot's gear and food. Nothing in it is also a travel tool,
     * since a kit lists no item twice.
     */
    fun supplies(): List<Supply> = emptyList()

    /**
     * Whether the bot still has what it needs to stay in the fight.
     */
    fun canContinue(): Boolean = true

    /**
     * Whether the bot is fit to count towards the company that others want beside them in a group fight.
     */
    fun canHelp(loadout: CombatLoadout): Boolean

    /**
     * Whether the bot may attack [npc], or `null` when that's up to the rules of an ordinary camp.
     *
     * @param zone The camp the bot is in, or `null` while it's on its way.
     */
    fun canAttack(npc: Npc, zone: SubZone?): Boolean?

    /**
     * Whether [focus] is the boss while nobody can fight it for a moment. The bot waits and keeps it as its target.
     */
    fun isAway(focus: Npc?): Boolean = false

    /**
     * Whether the bot carries the tools that the fight can't go on without.
     */
    fun toolsCarried(): Boolean = true

    /**
     * Withdraws those tools at an open bank.
     *
     * @return `false` if the trip can't be made.
     */
    suspend fun collectTools(): Boolean = true

    /**
     * Gets the collected tools ready for use once the bank is closed.
     *
     * @return `false` if the trip can't be made.
     */
    suspend fun readyTools(): Boolean = true

    /**
     * Whether the bot has lost gear that the boss took off it, so that only the bank can dress it again.
     */
    fun gearLost(loadout: CombatLoadout): Boolean = false

    /**
     * Puts back on what the boss took off.
     *
     * @param allowed Whether the bot may still act, asked before each piece.
     * @return Whether the bot has all its gear on.
     */
    suspend fun redress(loadout: CombatLoadout, allowed: () -> Boolean): Boolean = true
}
