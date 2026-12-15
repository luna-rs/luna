package game.content.seasonalEvents

import api.attr.Attr
import io.luna.game.model.mob.Player
import java.util.Locale

/**
 * Keeps each player's rare pickup count with their account for the current occurrence of each holiday.
 *
 * @author lare96
 */
internal object SeasonalPlayerPickups {

    /**
     * An immutable account save value for one holiday season.
     *
     * @author lare96
     */
    private data class SeasonPickups(val year: Int, val count: Int)

    private val attributes = SeasonalEvent.entries.associateWith { event ->
        Attr.nullableObj(SeasonPickups::class).persist("seasonal_${event.name.lowercase(Locale.ROOT)}_pickups")
    }

    fun count(player: Player, event: SeasonalEvent, year: Int): Int {
        val attribute = attributes.getValue(event)
        val playerAttributes = player.attributes()
        if (!playerAttributes.has(attribute)) return 0
        val pickups = playerAttributes.get(attribute)
        return if (pickups?.year == year) pickups.count else 0
    }

    fun record(player: Player, event: SeasonalEvent, year: Int) {
        val attribute = attributes.getValue(event)
        val playerAttributes = player.attributes()
        val previous = playerAttributes.get(attribute)
        if (previous != null && previous.year > year) return
        val count = if (previous?.year == year) previous.count else 0
        playerAttributes.set(attribute, SeasonPickups(year, count + 1))
    }
}
