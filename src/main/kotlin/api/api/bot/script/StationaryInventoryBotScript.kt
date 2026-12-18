package api.bot.script

import api.bot.action.trading.BotMarketplace
import api.bot.zone.ProductionZones
import api.bot.zone.SubZone

/**
 * The shared zone lists for stationary inventory-processing scripts, such as stringing bows or cutting gems near a
 * bank or in a safe hub area.
 *
 * @author lare96
 */
object StationaryInventoryBotScript {

    /**
     * The default safe zones used by stationary inventory scripts.
     */
    val DEFAULT_ZONES = BotMarketplace.entries.map { it.activityZone }.toSet() +
        SubZone.DRAYNOR_MAIN + ProductionZones.PORTABLE

    /**
     * Bank-only production destinations matching a skill's market theme, plus the existing Draynor hub.
     * Facility recipes supply their own zones and do not use this portable-production selection.
     */
    fun zonesForSkill(skill: Int): MutableList<SubZone> = ProductionZones.portableForSkill(skill)
}
