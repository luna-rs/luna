package game.content.piratesTreasure

import api.predef.ext.playJingle
import api.predef.ext.scheduleOnce
import api.quest.QuestProgress
import game.content.sailing.Sailing
import game.npc.spawn.karamja.bananaCrateBananas
import game.npc.spawn.karamja.bananaCrateJob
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
        val stage = stage(player)
        val workingAtStore = employed(player)
        val workingAtPlantation = player.bananaCrateJob
        val bananas = player.bananaCrateBananas
        val text = buildString {
            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest by speaking to @dre@Redbeard Frank@dbl@ who|@dbl@is at @dre@Port Sarim@dbl@.||")
                append("@dbl@There aren't any requirements for this quest.")
            } else if (stage == FETCH_RUM) {
                append("@dbl@I have spoken to @dre@Redbeard Frank@dbl@. He has agreed to tell me|@dbl@the location of some @dre@treasure@dbl@ for some @dre@Karamja Rum@dbl@.||")
                if (!workingAtStore && !workingAtPlantation && shipment(player) < SHIPPED) {
                    if (player.inventory.contains(RUM)) {
                        append("@dbl@I have the @dre@rum@dbl@, and now I need to find a way to get the rum|@dbl@off @dre@Karamja@dbl@. This might be tricky, as the @dre@Customs Officers|")
                        append("@dbl@are searching people for it.")
                    } else {
                        append("@dbl@I need to go to @dre@Karamja@dbl@ and buy some @dre@rum@dbl@. I hope it is not|@dbl@too expensive.")
                    }
                } else if (!workingAtStore && shipment(player) == SHIPPED) {
                    append("@str@I have taken employment on the banana plantation, as the|@str@Customs Officers might not notice the rum if it is covered in|@str@bananas.||")
                    append("@str@I have hidden my rum in the crate. I should fill it with|@str@bananas and speak to Luthas to have it shipped over.||")
                    append("@dbl@I have spoken to @dre@Luthas@dbl@, and the crate has been shipped|@dbl@to @dre@Wydin's store@dbl@ in @dre@Port Sarim@dbl@. Now all I have to do is|")
                    append("@dbl@get to it.")
                } else if (!workingAtStore) {
                    append("@dbl@I have taken employment on the @dre@banana plantation@dbl@, as the|@dre@Customs Officers@dbl@ might not notice the @dre@rum@dbl@ if it is covered|")
                    append("@dbl@in @dre@bananas@dbl@.||")
                    if (player.inventory.contains(RUM) && shipment(player) == NO_RUM) {
                        append("@dbl@I'm sure I will be able to hide my @dre@rum@dbl@ in the next crate|@dbl@destined for @dre@Wydin's store@dbl@.")
                    } else {
                        if (shipment(player) == PACKED) {
                            if (bananas < 10) {
                                append("@dbl@I have hidden my @dre@rum@dbl@ in the crate. I should fill it with|@dre@bananas@dbl@ and speak to @dre@Luthas@dbl@ and have it shipped over.")
                            } else {
                                append("@dbl@I have hidden my @dre@rum@dbl@ in the crate and filled it with|@dre@bananas@dbl@. I should speak to @dre@Luthas@dbl@ and have it shipped|")
                                append("@dbl@over.")
                            }
                        } else {
                            append("@dbl@Now all I need is some @dre@rum@dbl@ to hide in the next crate destined|@dbl@for @dre@Wydin's store@dbl@.")
                        }
                    }
                } else if (!workingAtPlantation) {
                    if (shipment(player) == SHIPPED) {
                        append("@str@I have taken employment on the banana plantation, as the|@str@Customs Officers might not notice the rum if it is covered in|@str@bananas.||")
                        append("@str@I have hidden my rum in the crate. I should fill it with|@str@bananas and speak to Luthas to have it shipped over.||")
                        append("@str@I have spoken to Luthas, and the crate has been shipped to|@str@to Wydin's store in Port Sarim. Now all I have to do is|")
                        append("@str@get to it.||")
                        append("@dbl@I have taken a job at @dre@Wydin's store@dbl@. I now have access to|@dbl@the back room of his shop where the @dre@rum@dbl@ is hidden.")
                    } else if (shipment(player) == NO_RUM) {
                        if (player.inventory.contains(RUM)) {
                            append("@dbl@I have the @dre@Karamja Rum@dbl@. I should take it to @dre@Redbeard|@dre@Frank@dbl@.")
                        } else {
                            append("@dbl@I had some @dre@rum@dbl@, but I seem to have lost it. I will need to|@dbl@smuggle some more off @dre@Karamja@dbl@.")
                        }
                    }
                } else {
                    if (shipment(player) == NO_RUM) {
                        if (player.inventory.contains(RUM)) {
                            append("@dbl@I have the @dre@Karamja Rum@dbl@. I should take it to @dre@Redbeard|@dre@Frank@dbl@.")
                        } else {
                            append("@dbl@I had some @dre@rum@dbl@, but I seem to have lost it. I will need to|@dbl@smuggle some more off @dre@Karamja@dbl@.")
                        }
                    } else {
                        append("@dbl@I have taken a job at @dre@Wydin's store@dbl@. I now have access to|@dbl@the back room of his shop where the @dre@rum@dbl@ is hidden.")
                    }
                }
            } else if (stage == RECEIVED_KEY) {
                append("@str@I have spoken to Redbeard Frank. He has agreed to tell me|@str@the location of some treasure for some Karamja Rum.||")
                append("@str@I have smuggled some rum off Karamja, and retrieved it|@str@from the back room of Wydin's shop.||")
                append("@dbl@I have given the rum to @dre@Redbeard Frank@dbl@. He has told me|@dbl@that the @dre@treasure@dbl@ is hidden in the chest in the upstairs|")
                append("@dbl@room of the @dre@Blue Moon Inn@dbl@ in @dre@Varrock@dbl@.||")
                if (player.inventory.contains(MESSAGE)) {
                    append("@dbl@I have opened the chest in the @dre@Blue Moon@dbl@, and found a|@dre@note @dbl@inside. I think it will tell me where to dig.")
                } else if (player.inventory.contains(KEY)) {
                    append("@dbl@I have a @dre@key@dbl@ that can be used to unlock the chest that|@dbl@hold the treasure.")
                } else {
                    append("@dbl@I have lost the @dre@key@dbl@ that @dre@Redbeard Frank@dbl@ gave me. I|@dbl@should see if he has another.")
                }
            } else if (stage == READ_NOTE) {
                append("@str@I have spoken to Redbeard Frank. He has agreed to tell me|@str@the location of some treasure for some Karamja Rum.||")
                append("@str@I have smuggled some rum off Karamja, and retrieved it|@str@from the back room of Wydin's shop.||")
                append("@str@I have given the rum to Redbeard Frank. He has told me|@str@that the treasure is hidden in the chest in the upstairs|")
                append("@str@room of the Blue Moon Inn in Varrock.||")
                append("@str@I have opened the chest in the Blue Moon, and found a|@str@note inside. I think it will tell me where to dig.||")
                append("@dbl@The note reads @dre@'Visit the city of the White Knights. In the|@dre@park, Saradomin points to the X which marks the spot.'")
            } else {
                append("@str@I have spoken to Redbeard Frank. He has agreed to tell me|@str@the location of some treasure for some Karamja Rum.||")
                append("@str@I have smuggled some rum off Karamja, and retrieved it|@str@from the back room of Wydin's shop.||")
                append("@str@I have given the rum to Redbeard Frank. He has told me|@str@that the treasure is hidden in the chest in the upstairs|")
                append("@str@room of the Blue Moon Inn in Varrock.||")
                append("@str@I have opened the chest in the Blue Moon, and found a|@str@note inside. I think it will tell me where to dig.||")
                append("@str@The note reads 'Visit the city of the White Knights. In the|@str@park, Saradomin points to the X which marks the spot.'||")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
