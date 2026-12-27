package engine.controllers

import engine.controllers.WildernessLocatableController.wildernessLevel
import game.content.fishingTrawler.TrawlerAreaListener
import game.content.gamesRoom.GamesRoomAreaListener
import game.content.duelArena.DuelAreaListener
import game.content.gnomeBall.GnomeBallAreaListener
import game.content.brimhavenArena.ArenaAreaListener
import game.content.darkness.DarknessAreaListener
import game.content.desertHeat.DesertHeat
import game.content.barrows.BarrowsAreaListener
import game.content.monkeyMadness.ApeAtollAreaListener
import game.content.undergroundPass.PassAreaListener
import game.content.templeOfIkov.IkovBridge
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc


object Controllers {

    /**
     * An immutable list of location listeners tracked by all players.
     */
    val GLOBAL_LOCATABLE_CONTROLLERS = listOf(
        MultiCombatAreaListener,
        WildernessLocatableController,
        TrawlerAreaListener,
        GamesRoomAreaListener,
        DuelAreaListener,
        GnomeBallAreaListener,
        ArenaAreaListener,
        DarknessAreaListener,
        DesertHeat,
        BarrowsAreaListener,
        PassAreaListener,
        IkovBridge,
        ApeAtollAreaListener
    )

    /**
     * Determines if a [Mob] has a [MultiCombatAreaListener] registered.
     */
    fun Mob.inMultiArea(): Boolean {
        return if (this is Npc) MultiCombatAreaListener.inside(position) else
            asPlr().controllers.contains(MultiCombatAreaListener)
    }

    /**
     * Determines if a [Mob] has a [WildernessLocatableController] registered.
     */
    fun Mob.inWilderness(): Boolean {
        return if (this is Npc) WildernessLocatableController.inside(position) else asPlr().wildernessLevel > 0

    }
}
