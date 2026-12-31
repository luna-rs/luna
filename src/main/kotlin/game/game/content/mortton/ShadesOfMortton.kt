package game.content.mortton

import api.predef.crafting
import api.predef.ext.playJingle
import api.predef.herblore
import api.quest.QuestProgress
import game.obj.entrances.Entrances
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Saved story progress for the Mort'ton investigation. Ordinary village activities can run at any stage.
 *
 * @author lare96
 */
object ShadesOfMortton {
    const val TITLE = "Shades of Mort'ton"
    const val JOURNAL_BUTTON = 8969
    const val SHELF = 4062
    const val TABLE = 4064
    const val DIARY = 3395
    const val APOTHECARY = 638
    const val RAZMIRE_AFFLICTED = 1253
    const val RAZMIRE = 1254
    const val ULSQUIRE_AFFLICTED = 1251
    const val ULSQUIRE = 1252
    const val LOAR_SHADOW = 1240
    const val LOAR_SHADE = 1241

    const val UNSTARTED = 0
    const val READ_DIARY = 5
    const val MADE_SERUM = 10
    const val HUNTING = 15
    const val FIVE_SHADES = 40
    const val HELPED_RAZMIRE = 45
    const val HELPED_ULSQUIRE = 47
    const val LEARNED_ABOUT_TEMPLE = 50
    const val REPAIRING = 55
    const val CAN_LIGHT_ALTAR = 60
    const val BLESSED_OIL = 65
    const val MADE_PYRE_LOGS = 70
    const val LOADED_PYRE = 75
    const val CREMATED = 80
    const val COMPLETE = 85

    private const val SEARCHED_TABLE = 1 shl 8
    private val herbs = listOf(Item(203, 2), Item(1533))
    private val progress = QuestProgress(PersistentVarp.SHADES_OF_MORTTON, COMPLETE, 3)

    fun stage(player: Player) = progress.stage(player)

    fun advance(player: Player, expected: Int, next: Int): Boolean {
        if (!player.isAlive || stage(player) != expected || !progress.advance(player, next)) return false
        refresh(player)
        return true
    }

    fun searchShelf(player: Player) {
        if (DIARY in player.inventory || DIARY in player.bank) {
            player.sendMessage("You already have Herbi Flax's diary.")
        } else if (player.inventory.add(Item(DIARY))) {
            Entrances.itemBox(player, DIARY, "You find a diary among the supplies on the shelf.")
        } else {
            player.sendMessage("You need a free inventory space for the diary.")
        }
    }

    fun searchTable(player: Player) {
        if (hasFlag(player, SEARCHED_TABLE)) {
            player.sendMessage("There are no herbs left on the table.")
        } else if (player.inventory.computeRemainingSize() < 3 || !player.inventory.addAll(herbs)) {
            player.sendMessage("Make room for the three herbs on the table.")
        } else {
            setFlag(player, SEARCHED_TABLE)
            Entrances.itemBox(player, 203, "You find two tarromin herbs and some rogue's purse.")
        }
    }

    fun killedShade(player: Player) {
        val before = stage(player)
        if (before in HUNTING until FIVE_SHADES && advance(player, before, before + 5)) {
            player.sendMessage("You have defeated " + ((before + 5 - HUNTING) / 5) + " of the five Loar Shades.")
        }
    }

    fun finish(player: Player) {
        if (!player.isAlive || !progress.complete(player, CREMATED)) return
        player.crafting.addExperience(2000.0)
        player.herblore.addExperience(2000.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("'Shades of Mort'ton' Quest Complete!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, 3469))
                plr.sendText("3 Quest Points", 12150)
                plr.sendText("2,000 Crafting XP", 12151)
                plr.sendText("2,000 Herblore XP", 12152)
                for (line in 12153..12155) plr.sendText("", line)
            }
        })
    }

    fun refresh(player: Player) {
        val color = when (stage(player)) {
            UNSTARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, color))
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == UNSTARTED) {
                append("@dbl@I can start this quest by exploring the town of @dre@Mort'ton@dbl@ which is accessible from the southern edge of @dre@Mort Myre@dbl@.")
                return@buildString
            } else if (stage == COMPLETE) {
                append("@str@I travelled to the town of Mort'ton where the people had an|@str@affliction. I found the diary of 'Herbi Flax' and managed to|@str@work out the ingredients for a special serum. The serum|@str@worked on the afflicted and I was able to speak to several|@str@villagers.|@str@After slaying five shades and helping to rebuild a sacred|@str@temple, I was able to put the shades spirits to rest. The|@str@town has pretty much returned to normal, except for all the|@str@shade activity, but now I have a way to put the shades|@str@spirits to rest and gain access to their treasure filled lairs!|")
                append("@red@QUEST COMPLETE!")
                return@buildString
            }

            if (stage >= READ_DIARY) {
                append("@str@I can start this quest by exploring the town of Mort'ton|@str@which is accessible from the southern edge of Mort Myre.|")
            }

            if (stage >= MADE_SERUM) {
                append("@str@I made my way down through Mort Myre and found the town|@str@of Mort'ton. I discovered a diary which had some notes on|@str@a special serum in it. I made the serum.|")
            }

            if (stage >= HUNTING) {
                append("@str@I made serum 207 from tarromin, water and ashes by using|@str@Herbi Flax's diary. I wonder what the serum is used for?|")
                append("@str@I used the serum on a local NPC and I've been able to ask|@str@a few questions about the place.|")
                if (stage == HUNTING) {
                    append("@dbl@I talked to @dre@Razmire Keelgan@dbl@ and he asked me to kill @dre@five shades@dbl@ for him. He seems to hate them!|")
                } else {
                    append("@str@I talked to Razmire Keelgan and he asked me to kill five|@str@shades for him. He seems to hate them!|")
                }
            }

            if (stage >= HELPED_RAZMIRE) {
                append("@str@I've killed five shades and showed the remains to Razmire.|")
                append("@str@Razmire told me to show the remains to Ulsquire.|")
            }

            if (stage >= HELPED_ULSQUIRE) {
                append("@str@I showed Ulsquire the shade remains and he gave me some|@str@information which may be useful.|")
            }

            if (stage >= REPAIRING) {
                append("@str@Ulsquire seems to know a lot about this area, he's quite|@str@interested in 'Flaemtaer temple' and wishes he could|@str@rebuild it.|")
            }

            if (stage >= CAN_LIGHT_ALTAR) {
                append("@str@I helped rebuild the temple using limestone bricks, wooden|@str@planks and nails.|")
            }

            if (stage >= BLESSED_OIL) {
                append("@str@When all of the temple walls were rebuilt, a fire altar|@str@appeared. The flame from the altar was sacred.|@str@I placed a flask of olive oil in the flame and it became|@str@sacred oil.|")
            }

            if (stage >= MADE_PYRE_LOGS) {
                append("@str@I used sacred oil on logs turning them into pyre logs.|")
            }

            if (stage >= LOADED_PYRE) {
                append("@str@I placed some pyre logs onto a funeral pyre.|")
            }

            if (stage >= CREMATED) {
                append("@str@I placed the shade remains on the pyre and set it on fire in|@str@order to put the Shades to rest.|")
            }

            if (stage == READ_DIARY) {
                append("@dbl@I made my way down through @dre@Mort Myre@dbl@ and I found the town of @dre@Mort'ton@dbl@. ")
                if (DIARY !in player.inventory && DIARY !in player.bank) {
                    append("I discovered a @dre@diary@dbl@ which had some interesting @dre@notes@dbl@ in it. @dbl@Maybe it was important?")
                } else if (DIARY in player.bank) {
                    append("I discovered a @dre@diary@dbl@ which had some interesting @dre@notes@dbl@ in it, I placed the book in my @dre@bank@dbl@.")
                } else {
                    append("I've found a @dre@diary@dbl@ which has some interesting @dre@notes@dbl@ in it. Perhaps this can help me?")
                }
            }

            if (stage == MADE_SERUM) {
                if (MorttonSerum.cured(player, true) || MorttonSerum.cured(player, false)) {
                    append("@str@I made serum 207 from tarromin, water and ashes by|@str@using Herbi Flax's diary. I wonder what the serum is used|@str@for?|")
                    append("@dbl@I used the @dre@serum@dbl@ on a local NPC and I've been able to ask a few questions about the place.")
                } else {
                    append("@dbl@I made @dre@serum 207@dbl@ from tarromin, water and ashes by using @dre@Herbi Flax's@dbl@ diary. I wonder what the @dre@serum@dbl@ is used for?")
                }
            }

            if (stage == HUNTING) {
                append("@dbl@I have to kill @dre@five@dbl@ shades.")
            } else if (stage == 20) {
                append("@dbl@I've killed @dre@one@dbl@ shade, I need to kill another @dre@four@dbl@.")
            } else if (stage == 25) {
                append("@dbl@I've killed @dre@two@dbl@ shades, I need to kill another @dre@three@dbl@.")
            } else if (stage == 30) {
                append("@dbl@I've killed @dre@three@dbl@ shades, I need to kill another @dre@two@dbl@.")
            } else if (stage == 35) {
                append("@dbl@I've killed @dre@four@dbl@ shades, I need to kill another @dre@one@dbl@.")
            } else if (stage == FIVE_SHADES) {
                append("@dbl@I've killed all @dre@five shades@dbl@, I should return to @dre@Razmire@dbl@ now.")
            }

            if (stage == HELPED_RAZMIRE) {
                append("@dbl@I should show the @dre@shade@dbl@ remains to @dre@Ulsquire@dbl@.")
            }

            if (stage == HELPED_ULSQUIRE) {
                append("@dre@Ulsquire@dbl@ seems to know a lot about this area, maybe if I @dre@investigate@dbl@ around here a little more I can help the locals.")
            }

            if (stage == LEARNED_ABOUT_TEMPLE) {
                append("@dre@Ulsquire@dbl@ seems to know a lot about this area, he's quite interested in @dre@'Flaemtaer temple'@dbl@ and wishes he could rebuild it.")
            }

            if (stage == REPAIRING) {
                append("@dbl@I've started @dre@rebuilding@dbl@ the @dre@temple@dbl@ using @dre@limestone bricks@dbl@, @dre@wooden planks@dbl@ and @dre@nails@dbl@. I wonder what @dre@power@dbl@ the @dre@temple@dbl@ has, if any?|")
                if (MorttonSerum.temporary.any(player.inventory::contains) || MorttonSerum.permanent.any(player.inventory::contains)) {
                    append("@dbl@I have some @dre@olive oil@dbl@ which @dre@Ulsquire@dbl@ said may be useful when the @dre@temple@dbl@ is constructed.")
                }
            }

            if (stage == CAN_LIGHT_ALTAR) {
                append("@dbl@There must be some way to make use of the @dre@altar@dbl@ that appears in the @dre@middle@dbl@ of the @dre@temple@dbl@.")
            }

            if (stage == BLESSED_OIL) {
                append("@dre@Ulsquire@dbl@ said something about putting the @dre@Shades@dbl@ to rest by giving them a @dre@holy cremation@dbl@, maybe this @dre@oil@dbl@ can help?")
            }

            if (stage == MADE_PYRE_LOGS) {
                val shadeCount = ShadeRewards.remains.count { it in player.inventory }
                val pyreLogCount = PyreLogs.entries.count { it.item in player.inventory }
                if (shadeCount == 0 && pyreLogCount == 0) {
                    append("@dbl@Maybe the @dre@pyre logs@dbl@ are connected to the @dre@Shade@dbl@ remains?|")
                } else if (shadeCount > 0 && pyreLogCount == 0) {
                    append("@dbl@I have some @dre@Shade@dbl@ remains, I need to find a way to put its @dre@spirit@dbl@ to rest.")
                } else if (shadeCount == 0 && pyreLogCount > 0) {
                    append("@dbl@I have some @dre@pyre logs@dbl@, perhaps I can use these somehow to put a @dre@Shades spirit@dbl@ to rest.")
                } else {
                    append("@str@Maybe the pyre logs are connected to the Shade remains?|")
                    append("@dbl@I have some @dre@Shade@dbl@ remains and I have some @dre@pyre logs@dbl@, I can now try to put a @dre@shades@dbl@ spirit to rest.")
                }
            }

            if (stage == LOADED_PYRE) {
                append("@dbl@I need to put the @dre@shade remains@dbl@ on the @dre@funeral pyre@dbl@ and then @dre@light@dbl@ it in order to put the@dre@ shade spirit@dbl@ to rest.")
            }

            if (stage == CREMATED) {
                append("@dbl@The @dre@shades spirit@dbl@ was released, I should tell @dre@Ulsquire@dbl@.")
            }
        }
        val journal = QuestJournalInterface("Shades of Mort'ton")
        journal.addText(text)
        player.overlays.open(journal)
    }

    fun hasFlag(player: Player, flag: Int) =
        player.varpManager.getValue(PersistentVarp.MORTTON_FLAGS) and flag != 0

    fun setFlag(player: Player, flag: Int) {
        val varps = player.varpManager
        varps.setValue(PersistentVarp.MORTTON_FLAGS, varps.getValue(PersistentVarp.MORTTON_FLAGS) or flag)
    }
}
