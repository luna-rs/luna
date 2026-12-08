package game.content.plagueCity

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.*
import api.quest.QuestProgress
import game.content.quests.QuestGates
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.varp.Varbit
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Plague City's saved stages, rescue evidence and rewards, adapted from Lost City's revision-377 scripts.
 *
 * @author lare96
 */
object PlagueCity {
    const val STARTED = 1
    const val MASK_MADE = 2
    const val SOFTENING = 3
    const val SOFTENED = 7
    const val DUG = 8
    const val TIED = 9
    const val PIPE_OPEN = 10
    const val PICTURE_SHOWN = 20
    const val BOOK_RETURNED = 21
    const val FAMILY_TOLD = 22
    const val MILLI_TOLD = 23
    const val MOURNER_TOLD = 24
    const val CLERK_TOLD = 25
    const val RECIPE_GIVEN = 26
    const val BRAVEK_CURED = 27
    const val RESCUED = 28
    const val COMPLETE = 29
    const val SCROLL_READ = 30

    const val JOURNAL = 7372
    const val EDMOND = 714
    const val EDMOND_GARDEN = 3213
    const val EDMOND_SEWER = 3214
    const val ALRENA = 710
    const val JETHICK = 725
    const val TED = 721
    const val MARTHA = 722
    const val BILLY = 723
    const val MILLI = 724
    const val MOURNER = 3216
    const val CLERK = 713
    const val BRAVEK = 711
    const val ELENA_CELL = 715
    const val ELENA_CELL_PORTRAIT = 3215
    const val ELENA_HOME = 335
    const val ELENA_HOME_PORTRAIT = 3209

    const val WARRANT = 1503
    const val CURE = 1504
    const val SCROLL = 1505
    const val MASK = 1506
    const val KEY = 1507
    const val NOTE = 1508
    const val BOOK = 1509
    const val PICTURE = 1510
    const val BERRIES = 2126
    const val CHOCOLATE_MILK = 1977
    const val CHOCOLATE_DUST = 1975
    const val MILK = 1927
    const val SNAPE_GRASS = 231
    const val ROPE = 954
    const val SPADE = 952
    const val BUCKET = 1925
    const val WATER = 1929

    const val CUPBOARD = 2524
    const val CUPBOARD_OPEN = 2525
    const val CELL_DOOR = 2526
    const val OFFICE_DOOR = 2528
    const val BARREL = 2530
    const val PATCH = 2531
    const val HOLE = 2532
    const val MUD_PILE = 2533
    const val REHNISON_DOOR = 2537
    const val PIPE = 2542
    const val GRILL = 11422

    val garden = Position(2568, 3334)
    val cupboard = Position(2574, 3334)
    val picture = Position(2576, 3334)
    val patch = Position(2566, 3331)
    val mudPile = Position(2519, 9759)
    val mudLanding = Position(2518, 9760)
    val pipe = Position(2514, 9737)
    val grill = Position(2514, 9739)
    val rehnisonDoor = Position(2531, 3328)
    val rehnisonStairs = Position(2527, 3332)
    val officeDoor = Position(2530, 3314)
    val plagueDoor = Position(2540, 3273)
    val plagueDoors = setOf(Position(2533, 3272), plagueDoor)
    val plagueStairs = Position(2536, 3268)
    val barrel = Position(2534, 3268)
    val cellDoor = Position(2539, 9672)
    val cellStairs = Position(2536, 9671)
    val plagueDoorIds = setOf(2534, 2535)
    val publicPassages = mapOf(
        REHNISON_DOOR to setOf(rehnisonDoor),
        OFFICE_DOOR to setOf(officeDoor),
        CELL_DOOR to setOf(cellDoor),
        2054 to setOf(Position(2592, 3339)),
        2534 to plagueDoors,
        2535 to plagueDoors)

    private val progress = QuestProgress(PersistentVarp.PLAGUE_CITY, COMPLETE, 1, SCROLL_READ)
    internal var Player.questPipeUsed by Attr.boolean().persist("plague_city_pipe_used")
    internal var Player.warrantShown by Attr.boolean().persist("plague_city_warrant_shown")
    internal var Player.cellUnlocked by Attr.boolean().persist("plague_city_cell_unlocked")

    fun stage(player: Player) = progress.stage(player)

    fun mayCastArdougneTeleport(player: Player) = !QuestGates.enabled() || stage(player) >= SCROLL_READ

    fun shouldReadScroll(player: Player) = stage(player) == COMPLETE && QuestGates.enabled()

    internal fun advance(player: Player, from: Int, to: Int): Boolean {
        if (stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    fun refresh(player: Player) {
        val stage = stage(player)
        player.queue(WidgetColourMessageWriter(JOURNAL, when {
            stage == 0 -> 0xff0000
            stage >= COMPLETE -> 0x00ff00
            else -> 0xffff00
        }))
    }

    fun refreshScene(player: Player) {
        val stage = stage(player)
        player.sendVarbit(Varbit(1783, if (stage in DUG..TIED) 1 else 0))
        player.sendVarbit(Varbit(1784, if (stage >= RESCUED) 1 else 0))
        player.sendVarbit(Varbit(1787, when {
            stage == TIED -> 1
            stage == DUG -> 0
            else -> 2
        }))
    }

    internal fun owned(player: Player, id: Int) =
        player.inventory.contains(id) || player.bank.contains(id) || player.equipment.contains(id)

    internal fun give(player: Player, id: Int): Boolean {
        if (owned(player, id)) return false
        val item = Item(id)
        if (!player.inventory.hasSpaceFor(item)) {
            player.sendMessage("You need a free inventory space.")
            return false
        }
        player.inventory.add(item)
        return true
    }

    internal fun finish(player: Player) {
        if (!player.inventory.hasSpaceFor(Item(SCROLL)) &&
            listOf(PICTURE, KEY, WARRANT, NOTE, BOOK).none(player.inventory::contains)) {
            player.sendMessage("You need a free inventory space for Edmond's scroll.")
            return
        }
        if (!progress.complete(player, RESCUED)) return
        for (id in listOf(PICTURE, KEY, WARRANT, NOTE, BOOK)) {
            val amount = player.inventory.computeAmountForId(id)
            if (amount > 0) player.inventory.remove(Item(id, amount))
        }
        player.inventory.add(Item(SCROLL))
        player.skill(Skill.MINING).addExperience(2425.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nPlague City Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, MASK))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("2,425 Mining XP", 12151)
                plr.sendText("An Ardougne Teleport Scroll", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    fun readScroll(player: Player, slot: Int) {
        if (stage(player) != COMPLETE) return
        if (!QuestGates.enabled()) {
            player.newDialogue().text("The scroll describes the Ardougne Teleport spell.").open()
            return
        }
        if (!player.inventory.remove(slot, Item(SCROLL))) return
        advance(player, COMPLETE, SCROLL_READ)
        player.newDialogue().text("You memorise the Ardougne Teleport spell.").open()
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val journal = QuestJournalInterface("Plague City")
        if (stage == 0) {
            journal.addLine("@dbl@I can start by speaking to @dre@Edmond @dbl@in his garden")
            journal.addLine("@dbl@in northwest @dre@East Ardougne@dbl@.")
        } else {
            val entries = listOf(
                STARTED to "I agreed to find Edmond and Alrena's daughter, Elena.",
                MASK_MADE to "Alrena made me a gas mask using dwellberries.",
                SOFTENED to "I softened the soil with four buckets of water.",
                DUG to "I dug through to the sewers underneath the garden.",
                TIED to "I tied a rope to the sewer grill.",
                PIPE_OPEN to "Edmond helped me pull the grill off the pipe.",
                PICTURE_SHOWN to "Jethick recognised Elena from her picture.",
                BOOK_RETURNED to "I returned Jethick's book to the Rehnisons.",
                MILLI_TOLD to "Milli saw Elena dragged into a plague house.",
                CLERK_TOLD to "The clerk agreed to let me speak to Bravek.",
                BRAVEK_CURED to "I gave Bravek a hangover cure.",
                RESCUED to "I freed Elena and sent her home through the sewers.")
            entries.filter { it.first <= stage }.forEach { journal.addLine("@str@" + it.second) }
            journal.newLine()
            when {
                stage >= COMPLETE -> {
                    journal.addLine("@dbl@Edmond gave me a magic scroll and 2,425 Mining XP.")
                    journal.addLine("@dbl@I earned 1 Quest Point.")
                    journal.addLine("@red@QUEST COMPLETE!")
                }
                stage == BRAVEK_CURED -> {
                    journal.addLine("@dbl@Show Bravek's warrant at the plague house, then")
                    journal.addLine("@dbl@search for the key to Elena's cell.")
                }
                else -> journal.addLine("@dbl@" + when (stage) {
                    STARTED -> "Bring dwellberries from McGrubor's Wood to Alrena."
                    MASK_MADE -> "Talk to Edmond about digging into the sewers."
                    in SOFTENING until SOFTENED -> "Soften the soil in Edmond's garden with water."
                    SOFTENED -> "Dig into the soft soil with a spade."
                    DUG -> "Tie a rope to the grill at the sewer's far end."
                    TIED -> "Ask Edmond to help pull the grill off the pipe."
                    PIPE_OPEN -> "Wear the mask through the pipe and find Jethick."
                    PICTURE_SHOWN -> "Take Jethick's book to the house in the north."
                    BOOK_RETURNED -> "Ask Ted or Martha about Elena."
                    FAMILY_TOLD -> "Speak to Milli upstairs."
                    MILLI_TOLD -> "Investigate the plague house in the southeast."
                    MOURNER_TOLD -> "Ask the civic clerk for an audience with Bravek."
                    CLERK_TOLD -> "Speak to Bravek about entering the plague house."
                    RECIPE_GIVEN -> "Make the hangover cure described in Bravek's note."
                    RESCUED -> "Return to Edmond in East Ardougne."
                    else -> ""
                })
            }
        }
        player.overlays.open(journal)
    }
}
