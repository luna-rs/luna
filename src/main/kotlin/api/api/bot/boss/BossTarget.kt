package api.bot.boss

import api.bot.zone.SubZone

/**
 * Supported shared boss destinations and their separate solo and group admission thresholds.
 * Readiness supplements real equipment, Hitpoints and supplies rather than replacing those checks.
 *
 * @property zone Native encounter footprint used for travel and local attendance.
 * @property soloReadiness Minimum combat readiness for an independent outing, or `null` if bots only go in a party.
 * @property groupReadiness Minimum combat readiness for an outing supported by nearby bots.
 * @property companions How many other bots a party needs beside its host.
 * @property bossNpcNames Exact configured NPC names for the encounter.
 * @author lare96
 */
enum class BossTarget(val zone: SubZone, val soloReadiness: Int?, val groupReadiness: Int, val companions: Int,
                      val bossNpcNames: Set<String>) {
    MOLE(SubZone.GIANT_MOLE_LAIR, 100, 65, 3, setOf("Giant Mole")),
    KBD(SubZone.KBD_LAIR, null, 80, 3, setOf("King black dragon")),
    CHAOS_ELEMENTAL(SubZone.CHAOS_ELEMENTAL_WILDERNESS, null, 80, 3, setOf("Chaos Elemental")),
    KALPHITE_QUEEN(SubZone.KALPHITE_QUEEN, null, 95, 4, setOf("Kalphite Queen"))
}
