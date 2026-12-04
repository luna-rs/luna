package game.content.seasonalEvents

import api.predef.ext.addObject
import api.predef.ext.removeObject
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.def.GameObjectDefinition
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType
import org.apache.logging.log4j.LogManager
import java.time.Instant

/**
 * Owns the temporary decorations behind staffed bank counters on National Luna Voters Day.
 *
 * @author lare96
 */
internal class VotersDayFlags(private val world: World) {
    private val placed = mutableListOf<GameObject>()
    private var active = false

    /**
     * Reconciles the decorations with the calendar on the game thread.
     */
    fun refresh(now: Instant) {
        val today = NationalLunaVotersDay.isActive(now)
        if (today == active) return
        active = today
        if (today) {
            putUpFlags()
        } else {
            placed.filter { it.state == EntityState.ACTIVE }.forEach { world.removeObject(it) }
            placed.clear()
        }
    }

    private fun putUpFlags() {
        val definition = GameObjectDefinition.ALL.get(FLAG_ID).orElse(null)
        if (definition == null || definition.name != "Luna voting flag" || definition.isSolid ||
            definition.isImpenetrable || definition.isInteractive || definition.animationId.orElse(-1) != FLAG_SEQUENCE) {
            logger.warn("National Luna Voters Day flags require the seasonal flag cache definition.")
            return
        }
        for ((position, direction) in sites) {
            if (world.objects.findAll(position).anyMatch { it.objectType.group == ObjectType.DEFAULT.group }) {
                logger.warn("The Voters Day flag position {} is already occupied.", position)
                continue
            }
            val flag = world.addObject(FLAG_ID, position, ObjectType.DEFAULT, direction)
            if (flag.state == EntityState.ACTIVE) placed += flag
        }
    }

    private companion object {
        const val FLAG_ID = 14974
        const val FLAG_SEQUENCE = 3997
        val logger = LogManager.getLogger(VotersDayFlags::class.java)

        fun site(x: Int, y: Int, plane: Int, rotation: Int) =
            Position(x, y, plane) to ObjectDirection.ALL.getValue(rotation)

        val sites = listOf(
            site(2353, 3167, 0, 0), // Lletya
            site(2386, 4461, 0, 0), // Zanaris
            site(2443, 3425, 1, 3), // Grand Tree west counter
            site(2448, 3426, 1, 1), // Grand Tree east counter
            site(2440, 3487, 1, 2), // Gnome Stronghold west
            site(2450, 3479, 1, 2), // Gnome Stronghold east
            site(2616, 3092, 0, 1), // Yanille
            site(2617, 3330, 0, 2), // Ardougne north
            site(2583, 3419, 0, 3), // Fishing Guild
            site(2620, 3896, 0, 0), // Miscellania
            site(2658, 3283, 0, 1), // Ardougne south
            site(2733, 3381, 2, 0), // Tower bank
            site(2725, 3496, 0, 0), // Seers' Village
            site(2810, 3444, 0, 0), // Catherby
            site(2836, 10204, 0, 2), // Underground bank
            site(2854, 2955, 0, 1), // Shilo Village
            site(2947, 3365, 0, 2), // Falador west
            site(3016, 3353, 0, 2), // Falador east
            site(3122, 3126, 0, 0), // Tutorial Island
            site(3089, 3243, 0, 3), // Draynor
            site(3097, 3491, 0, 1), // Edgeville
            site(3188, 3440, 0, 1), // Varrock west
            site(3253, 3417, 0, 2), // Varrock east
            site(3266, 3166, 0, 3), // Al Kharid
            site(3424, 2891, 0, 3), // Nardah
            site(3515, 3481, 0, 1), // Canifis
            site(3683, 2983, 0, 1), // Mos Le'Harmless
            site(3689, 3463, 0, 2), // Port Phasmatys
            site(3207, 3222, 2, 0), // Lumbridge Castle
            site(3042, 4973, 1, 0), // Rogues' Den
            site(2444, 5181, 0, 0), // TzHaar City
            site(2329, 3692, 0, 0) // Piscatoris
        )
    }
}
