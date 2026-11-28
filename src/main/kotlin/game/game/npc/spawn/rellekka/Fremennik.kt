package game.npc.spawn.rellekka

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import io.luna.game.model.mob.Player

/**
 * Shared access checks for Rellekka's ordinary services and the name granted by Brundt at the council.
 */
object Fremennik {
    private val nameStarts = listOf("Rak", "Bal", "Bar", "Dal", "Dar", "Den", "Dok", "Jar", "Jik", "Lar", "Ral",
        "Ril", "Sig", "Tal", "Thor", "Ton")
    private val nameEnds = listOf("lak", "dar", "dor", "dur", "kal", "kar", "kir", "kur", "lah", "lim", "lor",
        "rak", "tin", "ton", "tor", "vald")
    private var Player.fremennikName by Attr.string().persist("fremennik_name")

    /**
     * Ordinary Fremennik services are available at every quest stage.
     */
    fun isFremennik(plr: Player): Boolean {
        return true
    }

    /**
     * Reads the existing name, including names assigned before the trials were implemented.
     */
    fun nameOf(player: Player): String = player.fremennikName

    /**
     * Gives the player a permanent Fremennik name the first time the council accepts them.
     */
    fun grantName(player: Player): String {
        if (player.fremennikName.isEmpty()) player.fremennikName = nameStarts.random() + nameEnds.random()
        return player.fremennikName
    }
}
