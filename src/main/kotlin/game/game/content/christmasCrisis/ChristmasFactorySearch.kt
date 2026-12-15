package game.content.christmasCrisis

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import game.content.seasonalEvents.SeasonalEvent
import game.obj.doors.AntiSantaGates
import io.luna.game.action.impl.LockedAction
import io.luna.game.event.impl.ObjectClickEvent.ObjectFirstClickEvent
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionActionListener
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.`object`.GameObject
import io.luna.net.msg.out.DialogueInterfaceMessageWriter

/**
 * Searches the marked factory props and dispenses the two keys and the present room reward.
 *
 * @author lare96
 */
internal object ChristmasFactorySearch {
    private const val TREE = 14988
    private const val PRESENT_ROOM_PILE = 15004
    internal const val JOURNAL_SPOT_COUNT = 7
    private const val NO_REWARD = 0
    private const val REWARD_CLAIMED = -1

    private var Player.factoryKeyLocation by Attr.int().persist("christmas_factory_key_location")
    private var Player.factoryJournalLocation by Attr.int().persist("christmas_factory_journal_location")
    private var Player.factoryPresentReward by Attr.int().persist("christmas_factory_present_reward")

    // Order is part of the save format. Additions belong at the end.
    internal val hidingSpots = listOf(
        365 to Position(3719, 4448),
        357 to Position(3722, 4450),
        365 to Position(3723, 4449),
        358 to Position(3723, 4450),
        14993 to Position(3724, 4451),
        14993 to Position(3727, 4451),
        14993 to Position(3730, 4451),
        14994 to Position(3732, 4447),
        14987 to Position(3734, 4446),
        14986 to Position(3719, 4439)
    )

    fun assignLocation(player: Player) {
        if (player.factoryKeyLocation == 0) player.factoryKeyLocation = (1..hidingSpots.size).random()
        if (player.factoryJournalLocation == 0) {
            player.factoryJournalLocation = journalLocations(player.factoryKeyLocation).random()
        }
    }

    internal fun journalLocations(keyLocation: Int): List<Int> =
        (1..JOURNAL_SPOT_COUNT).filter { it != keyLocation }

    fun wrapSearch(event: ObjectFirstClickEvent, normal: List<InteractionActionListener>):
        List<InteractionActionListener> {
        val player = event.plr
        val obj = event.gameObject
        val site = ChristmasFactory.realTile(player, obj.position)
        val action = obj.def().actions.firstOrNull()
        if (!ChristmasFactory.isPublicFactory(site) || (action != "Search" && action != "Investigate")) {
            return normal
        }
        return listOf(InteractionActionListener(InteractionPolicy.STANDARD_SIZE) {
            if (ChristmasFactory.canSearch(player)) player.submitAction(SearchAction(player, obj, site))
        })
    }

    private fun searchResult(player: Player, obj: GameObject, site: Position) {
        val stage = ChristmasCrisis.stage(player)
        when {
            obj.id == TREE && site == Position(3759, 4446) ->
                giveKey(player, AntiSantaGates.PRESENT_ROOM_KEY, "You find a present room key!")
            obj.id == PRESENT_ROOM_PILE && site == Position(3756, 4458) ->
                givePresent(player)
            (stage == ChristmasCrisis.Stage.EXPLORE_FACTORY || stage == ChristmasCrisis.Stage.DEFEATED_ANTI_SANTA) &&
                hidingSpots.getOrNull(player.factoryKeyLocation - 1) == (obj.id to site) -> {
                if (giveKey(player, AntiSantaGates.FACTORY_KEY, "You find a factory key!")) {
                    ChristmasFactory.onKeyFound(player)
                }
            }
            hidingSpots.getOrNull(player.factoryJournalLocation - 1) == (obj.id to site) ->
                BatteredJournal.find(player)
            else -> player.newDialogue().text("You don't find anything.").open()
        }
    }

    private fun giveKey(player: Player, id: Int, found: String): Boolean {
        if (player.inventory.contains(id)) {
            player.newDialogue().text("You already have that key.").open()
            return false
        }
        val key = Item(id)
        if (!player.inventory.add(key)) {
            player.newDialogue().text("You find a key, but your inventory is full.").open()
            return false
        }
        if (id == AntiSantaGates.FACTORY_KEY) player.sendMessage(found)
        player.newDialogue().give(key, if (id == AntiSantaGates.FACTORY_KEY) "You find a key!" else found, false).open()
        return true
    }

    private fun givePresent(player: Player) {
        if (player.factoryPresentReward == REWARD_CLAIMED) {
            player.newDialogue().text("You don't find anything.").open()
            return
        }
        val reward = if (player.factoryPresentReward == NO_REWARD) {
            val rolled = SeasonalEvent.CHRISTMAS.table.roll(player, null).randomOrNull() ?: return
            player.factoryPresentReward = rolled.id
            rolled
        } else {
            Item(player.factoryPresentReward)
        }
        if (!player.inventory.add(reward)) {
            player.newDialogue().text("You find a present, but your inventory is full.").open()
            return
        }
        player.factoryPresentReward = REWARD_CLAIMED
        player.newDialogue().give(reward, "You find a present!", false).open()
    }

    /**
     * A two-tick search holds the player still while the progress text is displayed.
     *
     * @author lare96
     */
    private class SearchAction(player: Player, private val obj: GameObject, private val site: Position) :
        LockedAction(player, false, 2) {
        private val progress = SearchProgress(obj.def().name.lowercase())
        private var finished = false

        override fun beforeLock() = mob.isAlive && ChristmasFactory.canSearch(mob)

        override fun onLock() {
            mob.walking.clear()
            mob.interact(obj)
            mob.overlays.open(progress)
        }

        override fun run(): Boolean {
            finished = mob.isAlive && ChristmasFactory.canSearch(mob)
            return true
        }

        override fun onUnlock() {
            if (mob.overlays.getOverlay(SearchProgress::class.java) === progress) mob.overlays.closeWindows()
            if (finished && ChristmasFactory.connected(mob)) searchResult(mob, obj, site)
        }
    }

    /**
     * A chatbox message with the continue label removed and no dialogue continuation to invoke.
     *
     * @author lare96
     */
    private class SearchProgress(private val targetName: String) : StandardInterface(356) {
        override fun open(player: Player) {
            player.sendText("You search the $targetName...", 357)
            player.sendText("", 358)
            player.queue(DialogueInterfaceMessageWriter(id))
        }

        override fun onClose(player: Player) {
            player.sendText("Click here to continue", 358)
        }
    }
}
