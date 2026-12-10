package game.content.piratesTreasure

import api.predef.ext.playJingle
import api.predef.ext.scheduleOnce
import api.quest.QuestProgress
import game.content.sailing.Sailing
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Pirate's Treasure stages, personal cargo, and quest interfaces.
 *
 * @author lare96
 */
object PiratesTreasure {
    const val FRANK = 375
    const val LUTHAS = 379
    const val WYDIN = 557
    const val WYSON = 36
    const val RUM = Sailing.KARAMJAN_RUM
    const val KEY = 432
    const val MESSAGE = 433
    const val APRON = 1005
    const val BANANA = 1963
    const val FILLED_TREE = 2073
    const val EMPTY_TREE = 2078
    const val EXPORT_CRATE = 2072
    const val GROCERY_CRATE = 2071
    const val CHEST = 2079
    const val OPEN_CHEST = 2080
    const val QUEST_BUTTON = 7341
    const val START_OPTION = "I'm in search of treasure."
    const val PRICE_QUESTION = "What sort of price?"
    const val RUM_REPLY = "Yes, I've got some."
    const val MESSAGE_WINDOW = 1136
    const val NOT_STARTED = 0
    const val FETCH_RUM = 1
    const val RECEIVED_KEY = 2
    const val READ_NOTE = 3
    const val COMPLETE = 4
    const val NO_RUM = 0
    const val PACKED = 1
    const val SHIPPED = 2
    const val CRATE_SIZE = 10

    val exportCrateTile = Position(2943, 3151)
    val groceryCrateTile = Position(3009, 3207)
    val chestTile = Position(3218, 3396, 1)
    val treasureTile = Position(2999, 3383)

    private const val TITLE = "Pirate's Treasure"
    private const val EMPLOYED = 2
    private const val EMERALD = 1605
    private val progress = QuestProgress(PersistentVarp.PIRATES_TREASURE, COMPLETE, 2)
    private val reward = listOf(Item(Sailing.COINS, 450), Item(1635), Item(EMERALD))
    private val clue = listOf("Visit the city of the White Knights. In the park,",
                              "Saradomin points to the X which marks the spot.")

    fun stage(player: Player) = progress.stage(player)
    fun shipment(player: Player) = player.varpManager.getValue(PersistentVarp.PIRATES_TREASURE_RUM)
    fun employed(player: Player) =
        player.varpManager.getValue(PersistentVarp.PIRATES_TREASURE_EMPLOYMENT) and EMPLOYED != 0

    fun start(player: Player) {
        if (progress.advance(player, FETCH_RUM)) refresh(player)
    }

    fun hire(player: Player): Boolean {
        if (stage(player) != FETCH_RUM || APRON !in player.inventory && APRON !in player.equipment) return false
        val varps = player.varpManager
        val flags = varps.getValue(PersistentVarp.PIRATES_TREASURE_EMPLOYMENT)
        varps.setValue(PersistentVarp.PIRATES_TREASURE_EMPLOYMENT, flags or EMPLOYED)
        return true
    }

    fun packRum(player: Player) {
        when {
            stage(player) != FETCH_RUM -> player.sendMessage("I see no reason to do that.")
            shipment(player) == SHIPPED -> player.sendMessage("Your rum is already at Wydin's store.")
            shipment(player) == PACKED -> player.sendMessage("There is already a bottle of rum in the crate.")
            player.inventory.remove(Item(RUM)) -> {
                setShipment(player, PACKED)
                player.newDialogue().text("You hide the rum in the crate.").open()
            }
        }
    }

    fun dispatchRum(player: Player) {
        if (shipment(player) == PACKED) setShipment(player, SHIPPED)
    }

    fun retrieveRum(player: Player) {
        if (stage(player) != FETCH_RUM || shipment(player) != SHIPPED) return
        when {
            !employed(player) -> player.sendMessage("Speak to Wydin about a job before collecting your shipment.")
            APRON !in player.equipment -> player.sendMessage("Put on your white apron before collecting your shipment.")
            player.inventory.add(Item(RUM)) -> {
                setShipment(player, NO_RUM)
                player.sendMessage("You find your bottle of rum under the bananas.")
            }
        }
    }

    private fun setShipment(player: Player, state: Int) {
        player.varpManager.setValue(PersistentVarp.PIRATES_TREASURE_RUM, state)
    }

    fun tradeRum(player: Player): Boolean {
        if (stage(player) != FETCH_RUM || !player.inventory.replace(RUM, KEY)) return false
        setShipment(player, NO_RUM)
        if (progress.advance(player, RECEIVED_KEY)) refresh(player)
        return true
    }

    fun readMessage(player: Player) {
        if (stage(player) == RECEIVED_KEY && progress.advance(player, READ_NOTE)) refresh(player)
        player.overlays.open(object : StandardInterface(MESSAGE_WINDOW) {
            override fun onOpen(plr: Player) {
                for (row in 1139..1150) {
                    plr.sendText(clue.getOrElse(row - 1142) { "" }, row)
                    plr.queue(WidgetColourMessageWriter(row, 0xffff00))
                }
            }
        })
    }

    fun dig(player: Player): Boolean {
        if (stage(player) != READ_NOTE || !player.position.isWithinDistance(treasureTile, 1)) return false
        if (player.inventory.computeRemainingSize() < slotsNeeded(player) ||
            player.inventory.computeAmountForId(Sailing.COINS) > Int.MAX_VALUE - reward.first().amount) {
            player.sendMessage("Make room for the treasure before digging again.")
            return true
        }
        val wyson = player.world.locator.findNpcs(player.position, 10) {
            it.id == WYSON && it.isAlive
        }.firstOrNull()
        if (wyson != null) {
            if (wyson.combat.target == null || wyson.combat.target === player) {
                wyson.speak("Hey, leave off my flowers!")
                wyson.combat.attack(player)
            } else {
                player.sendMessage("Wyson is still watching the flowerbed.")
            }
            return true
        }
        val tile = player.position
        player.sendMessage("You dig a hole in the ground...")
        player.world.scheduleOnce(4) {
            if (player.state != EntityState.ACTIVE || !player.isAlive || player.position != tile ||
                player.inventory.computeRemainingSize() < slotsNeeded(player) ||
                player.inventory.computeAmountForId(Sailing.COINS) > Int.MAX_VALUE - reward.first().amount ||
                !progress.complete(player, READ_NOTE)) return@scheduleOnce
            player.inventory.updateAll(reward, emptyList())
            player.sendMessage("You find a little bag of treasure.")
            refresh(player)
            player.playJingle(Jingles.QUEST_COMPLETE_1)
            player.overlays.open(object : StandardInterface(12140) {
                override fun onOpen(plr: Player) {
                    plr.sendText("You have completed the\\nPirate's Treasure Quest!", 12144)
                    plr.queue(WidgetItemModelMessageWriter(12145, 250, EMERALD))
                    plr.sendText("2 Quest Points", 12150)
                    plr.sendText("One-Eyed Hector's Treasure", 12151)
                    for (id in 12152..12155) plr.sendText("", id)
                }
            })
        }
        return true
    }

    private fun slotsNeeded(player: Player) = if (Sailing.COINS in player.inventory) 2 else 3

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(QUEST_BUTTON, colour))
    }

    fun journal(player: Player) {
        val journal = QuestJournalInterface(TITLE)
        val stage = stage(player)
        if (stage == NOT_STARTED) {
            journal.addLine("@dbl@Speak to @dre@Redbeard Frank@dbl@ at the docks in @dre@Port Sarim@dbl@.")
            journal.addLine("@dbl@There are no requirements for this quest.")
        } else {
            journal.addLine(if (stage >= RECEIVED_KEY) "@str@I traded Karamjan rum to Redbeard Frank for a key."
                            else "@dbl@Frank will tell me about the treasure in exchange for @dre@Karamjan rum@dbl@.")
            journal.newLine()
            when (stage) {
                FETCH_RUM -> when (shipment(player)) {
                    PACKED -> journal.addLine("@dbl@I hid the rum in Luthas's crate. Fill it with bananas and tell Luthas.")
                    SHIPPED -> {
                        journal.addLine("@str@Luthas shipped my rum to Port Sarim.")
                        journal.addLine(if (employed(player)) "@dbl@Wear a white apron and search Wydin's crate."
                                        else "@dbl@Ask @dre@Wydin@dbl@ for a job at his food shop.")
                    }
                    else -> if (RUM in player.inventory) {
                        journal.addLine("@dbl@Take the rum to Frank once it is off Karamja.")
                        journal.addLine("@dbl@Luthas's export crate can conceal rum from customs.")
                    } else journal.addLine("@dbl@Buy rum on @dre@Karamja@dbl@ and hide it in @dre@Luthas's@dbl@ export crate.")
                }
                RECEIVED_KEY -> {
                    journal.addLine("@dbl@Hector's chest is upstairs at the @dre@Blue Moon Inn@dbl@ in Varrock.")
                    journal.addLine(when {
                        MESSAGE in player.inventory -> "@dbl@Read the message from the chest."
                        KEY in player.inventory -> "@dbl@Use the chest key to open it."
                        else -> "@dbl@Ask Frank for another key if you have lost it."
                    })
                }
                READ_NOTE -> {
                    journal.addLine("@str@I found a message in Hector's chest.")
                    clue.forEach { journal.addLine("@dbl@$it") }
                }
                COMPLETE -> {
                    journal.addLine("@str@I followed the clue to Falador Park and found Hector's treasure.")
                    journal.newLine()
                    journal.addLine("@dre@QUEST COMPLETE!")
                }
            }
        }
        player.overlays.open(journal)
    }
}
