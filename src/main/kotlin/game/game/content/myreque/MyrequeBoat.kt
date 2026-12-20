package game.content.myreque

import api.predef.*
import game.content.myreque.MyrequeQuest as Quest
import io.luna.game.action.impl.LockedAction
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.WidgetAnimationMessageWriter

/**
 * The ordinary two-way swamp boat. A successful Mort'ton departure also records the story journey when due.
 *
 * @author lare96
 */
object MyrequeBoat {
    val hollowsBoat = Position(3498, 3377)
    val morttonBoat = Position(3523, 3284)
    val hollowsLanding = Position(3500, 3380)
    val morttonLanding = Position(3522, 3285)

    fun board(player: Player, fromMortton: Boolean) {
        if (fromMortton && player.inventory.computeAmountForId(995) < 10) {
            player.sendMessage("You need 10 coins to board the swamp boat.")
            return
        }
        player.submitAction(object : LockedAction(player) {
            private val boat = StandardInterface(11902)

            override fun onLock() {
                mob.walking.clear()
                mob.overlays.open(boat)
                mob.queue(WidgetAnimationMessageWriter(11905, if (fromMortton) 1491 else 1492))
            }

            override fun run(): Boolean {
                if (!mob.isAlive) return true
                if (executions < 13) return false
                if (fromMortton && !mob.inventory.remove(Item(995, 10))) return true
                mob.move(if (fromMortton) hollowsLanding else morttonLanding)
                if (fromMortton) Quest.advance(mob, Quest.BOAT_REPAIRED, Quest.HOLLOWS)
                mob.sendMessage(if (fromMortton) "You arrive at the Hollows." else "You arrive in Mort'ton.")
                return true
            }

            override fun onUnlock() {
                if (mob.overlays.getOverlay(StandardInterface::class.java) === boat) mob.overlays.closeWindows()
            }
        })
    }
}
