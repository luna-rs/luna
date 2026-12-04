package game.content.seasonalEvents

import java.time.Instant
import java.time.Month
import java.time.ZoneId

/**
 * The annual December 5 observance uses Luna's Toronto calendar.
 *
 * @author lare96
 */
internal object NationalLunaVotersDay {
    private val zone = ZoneId.of("America/Toronto")

    fun isActive(at: Instant): Boolean {
        val date = at.atZone(zone).toLocalDate()
        return date.month == Month.DECEMBER && date.dayOfMonth == 5
    }
}
