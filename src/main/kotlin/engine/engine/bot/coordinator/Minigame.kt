package engine.bot.coordinator

import api.bot.script.BotScript
import game.bot.scripts.CastleWarsBotScript
import game.bot.scripts.DuelArenaBotScript
import game.bot.scripts.FightPitBotScript
import game.bot.scripts.FishingTrawlerBotScript
import game.bot.scripts.GnomeBallBotScript
import game.bot.scripts.PestControlBotScript
import game.content.castleWars.CastleWars
import game.content.castleWars.CastleWarsGame
import game.content.duelArena.DuelArena
import game.content.fightPit.FightPit
import game.content.fightPit.FightPitController
import game.content.fishingTrawler.FishingTrawler
import game.content.gnomeBall.GnomeBall
import game.content.pestControl.PestControl
import game.content.pestControl.PestControlRound
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot

/**
 * Group outings with dedicated bot regulars. Each target is the desired number of concurrent outings at
 * 1,850 online bots, including eligible regulars on their way to the venue.
 *
 * @author lare96
 */
enum class Minigame(
    private val fullTarget: Int,
    private val scriptType: Class<out BotScript>,
    private val gatheringFloor: Int,
    private val gatheringAnchor: () -> Position,
    internal val atVenue: (Bot) -> Boolean,
    internal val select: (Bot) -> BotScript?
) {
    PEST_CONTROL(20, PestControlBotScript::class.java, PestControlRound.MIN_PLAYERS, { PestControl.DOCK },
        { PestControl.round.playing(it) || it in PestControl.round.waiting() },
        { if (PestControlBotScript.eligible(it)) PestControlBotScript(it) else null }),
    CASTLE_WARS(60, CastleWarsBotScript::class.java, 2, { CastleWarsGame.LOBBY },
        { CastleWars.game.match.team(it) != null },
        { if (CastleWarsBotScript.eligible(it)) CastleWarsBotScript(it) else null }),
    DUEL_ARENA(15, DuelArenaBotScript::class.java, 2, { DuelArena.LOBBY },
        { DuelArena.inside(it.position) },
        { if (DuelArenaBotScript.eligible(it)) DuelArenaBotScript(it) else null }),
    FIGHT_PIT(15, FightPitBotScript::class.java, 2, { FightPit.OUTSIDE },
        {
            val controller = it.controllers.primary as? FightPitController
            controller != null && !controller.viewing && !controller.withdrawing && FightPit.inside(it.position)
        },
        { if (FightPitBotScript.eligible(it)) FightPitBotScript(it) else null }),
    FISHING_TRAWLER(10, FishingTrawlerBotScript::class.java, 3, { FishingTrawler.DOCK },
        { FishingTrawler.waitingToSail(it) || FishingTrawler.onVoyage(it) },
        {
            if (FishingTrawler.acceptingPassengers() && FishingTrawlerBotScript.eligible(it))
                FishingTrawlerBotScript(it) else null
        }),
    GNOME_BALL(5, GnomeBallBotScript::class.java, 1, { GnomeBall.EXIT },
        { GnomeBall.inside(it.position) && GnomeBall.session(it) != null },
        { if (GnomeBallBotScript.eligible(it)) GnomeBallBotScript(it) else null });

    /**
     * Resolves the meeting point after native content is ready.
     */
    internal val gathering: Position get() = gatheringAnchor()

    /**
     * Scales the target with the online bot population. Group floors give smaller worlds enough participants
     * to gather when their population can support a group.
     */
    internal fun target(online: Int): Int {
        val scaled = PkCoverage.scaled(online, fullTarget)
        val floor = if (online >= gatheringFloor * 30) gatheringFloor else 0
        return maxOf(scaled, floor)
    }

    /**
     * Identifies a native outing by its owning script.
     */
    internal fun matches(script: BotScript): Boolean = scriptType.isInstance(script)

    companion object {
        /**
         * Recognizes outings that should stay together until their scripts finish.
         */
        internal fun isOuting(script: BotScript): Boolean = entries.any { it.matches(script) }

        /**
         * Reads a saved favorite while allowing legacy accounts and removed entries.
         */
        @JvmStatic
        fun fromSave(name: String?): Minigame? = entries.firstOrNull { it.name == name }
    }
}
