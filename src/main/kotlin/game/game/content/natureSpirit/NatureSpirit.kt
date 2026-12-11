package game.content.natureSpirit

import api.predef.*
import api.predef.ext.*
import api.quest.QuestProgress
import game.content.mortMyre.MortMyre
import game.content.priestInPeril.PriestInPeril
import game.content.restlessGhost.RestlessGhost
import game.obj.entrances.Entrances
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Native Nature Spirit stages and rewards, following Lost City Content's 377-wip quest_druidspirit.
 *
 * @author lare96
 */
object NatureSpirit {
    const val DREZEL = PriestInPeril.DREZEL
    const val FILLIMAN = 1050
    const val SPIRIT = 1051
    const val ULIZIUS = 1054
    const val BOWL = 2964
    const val MIRROR = 2966
    const val JOURNAL = 2967
    const val SCROLL = 2968
    const val USED_SCROLL = 2969
    const val AMULET = RestlessGhost.AMULET
    const val NATURE_STONE = 3527
    const val FAITH_STONE = 3528
    const val SPIRIT_STONE = 3529
    const val JOURNAL_BUTTON = 8137
    const val REWARD_INTERFACE = 12140
    val swampGates = setOf(3506, 3507)

    val bowl = Position(3437, 3337)
    val tree = Position(3439, 3338)
    val entrance = Position(3440, 3337)
    val filliman = Position(3440, 3336)
    val natureStone = Position(3439, 3336)
    val faithStone = Position(3440, 3335)
    val spiritStone = Position(3441, 3336)
    val pool = Position(3441, 9740, 1)
    val interior = Position(3442, 9738, 1)
    val drezel = Position(3440, 9895)
    const val NATURE_OFFERED = 1
    const val SPIRIT_OFFERED = 2
    const val OFFERINGS = NATURE_OFFERED or SPIRIT_OFFERED

    const val UNSTARTED = 0
    const val STARTED = 5
    const val ENTERED_SWAMP = 10
    const val FAILED_TALK = 15
    const val SPOKEN = 20
    const val REFLECTION = 25
    const val RETURNED_JOURNAL = 30
    const val RECEIVED_SCROLL = 35
    const val BLESSED = 40
    const val CAST_SCROLL = 45
    const val PICKED_FUNGUS = 50
    const val IDENTIFIED_FUNGUS = 55
    const val RITUAL = 60
    const val ENTERED_GROTTO = 65
    const val TRANSFORMED = 70
    const val BLESSED_SICKLE = 75
    const val CAST_SICKLE = 80
    const val PICKED_BLOOM = 85
    const val FILLED_POUCH = 90
    const val FIRST_GHAST = 95
    const val SECOND_GHAST = 100
    const val THIRD_GHAST = 105
    const val COMPLETE = 110

    private const val TITLE = "Nature Spirit"
    private val progress = QuestProgress(PersistentVarp.NATURE_SPIRIT, COMPLETE, 2)
    private val starterFood = listOf(Item(2327, 3), Item(2323, 3))

    fun stage(player: Player) = progress.stage(player)
    fun offerings(player: Player) = player.varpManager.getValue(PersistentVarp.NATURE_SPIRIT_OFFERINGS)
    fun ghostSpeak(player: Player) = AMULET in player.equipment
    fun restlessGhostDone(player: Player) = RestlessGhost.stage(player) >= RestlessGhost.COMPLETE
    fun priestInPerilDone(player: Player) = PriestInPeril.stage(player) >= PriestInPeril.COMPLETE
    fun canStart(player: Player) = restlessGhostDone(player) && priestInPerilDone(player)

    fun advance(player: Player, expected: Int, next: Int): Boolean {
        if (stage(player) != expected || !player.isAlive || !progress.advance(player, next)) return false
        refresh(player)
        return true
    }

    fun start(player: Player) {
        if (!canStart(player) || stage(player) != UNSTARTED) return
        if (player.inventory.computeRemainingSize() < 6) {
            player.sendMessage("Make six spaces for the food Drezel wants you to take.")
            return
        }
        if (advance(player, UNSTARTED, STARTED)) {
            player.inventory.updateAll(starterFood, emptyList())
            Entrances.itemBox(player, 2327, "Drezel gives you three meat pies and three apple pies for the journey.")
        }
    }

    fun enteredSwamp(player: Player) {
        advance(player, STARTED, ENTERED_SWAMP)
    }

    fun liftedBowl(player: Player, groundItem: GroundItem) {
        if (groundItem.id != BOWL || groundItem.position != bowl || !groundItem.isGlobal ||
            MIRROR in player.inventory || player.world.locator.findItems(bowl, 0) {
                it.id == MIRROR && it.isVisibleTo(player)
            }.isNotEmpty()) return
        player.world.addItem(MIRROR, position = bowl, plr = player)
        player.sendMessage("You find a small mirror under the washing bowl.")
    }

    fun searchTree(player: Player) {
        if (stage(player) !in ENTERED_SWAMP until RETURNED_JOURNAL || JOURNAL in player.inventory) {
            player.sendMessage("You find nothing interesting.")
        } else if (player.inventory.add(Item(JOURNAL))) {
            Entrances.itemBox(player, JOURNAL, "You find Filliman Tarlock's journal tucked inside a knot in the tree.")
        } else {
            player.sendMessage("You need a free inventory space for the journal.")
        }
    }

    fun giveScroll(player: Player) {
        val current = stage(player)
        if (current !in RETURNED_JOURNAL..IDENTIFIED_FUNGUS || SCROLL in player.inventory) return
        if (!player.inventory.add(Item(SCROLL))) {
            player.sendMessage("You need a free inventory space for the scroll.")
            return
        }
        if (current == RETURNED_JOURNAL) advance(player, RETURNED_JOURNAL, RECEIVED_SCROLL)
        Entrances.itemBox(player, SCROLL, "Filliman gives you a Druidic spell.")
    }

    fun offer(player: Player, index: Int, item: Int, flag: Int) {
        if (stage(player) !in PICKED_FUNGUS until RITUAL) return
        val flags = offerings(player)
        if (flags and flag != 0) {
            player.sendMessage("This stone seems to be complete already.")
            return
        }
        if (player.inventory[index]?.id != item) return
        player.inventory[index] = null
        player.varpManager.setAndSendValue(PersistentVarp.NATURE_SPIRIT_OFFERINGS, flags or flag)
        player.sendMessage(if (flag == NATURE_OFFERED) "The stone seems to absorb the fungus."
                           else "The stone seems to absorb the spell scroll.")
    }

    fun blessSickle(player: Player) {
        if (stage(player) != TRANSFORMED) return
        val index = player.inventory.computeIndexForId(MortMyre.SILVER_SICKLE)
        if (index < 0 || player.inventory.isFull) {
            player.sendMessage("Bring a silver sickle and leave a space for the pouch.")
            return
        }
        if (!advance(player, TRANSFORMED, BLESSED_SICKLE)) return
        player.inventory[index] = Item(MortMyre.BLESSED_SICKLE)
        player.inventory.add(Item(MortMyre.EMPTY_POUCH))
        Entrances.itemBox(player, MortMyre.BLESSED_SICKLE, "Filliman blesses your sickle and gives you a druid pouch.")
    }

    fun killedGhast(player: Player) {
        val current = stage(player)
        if (current in FILLED_POUCH..SECOND_GHAST && advance(player, current, current + 5)) {
            val kills = (current + 5 - FILLED_POUCH) / 5
            player.sendMessage("You have released ${kills} of the three ghasts' spirits.")
        }
    }

    fun finish(player: Player) {
        if (!player.isAlive || !progress.complete(player, THIRD_GHAST)) return
        player.crafting.addExperience(3000.0)
        player.hitpoints.addExperience(2000.0)
        player.defence.addExperience(2000.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(REWARD_INTERFACE) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Nature Spirit Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, MortMyre.BLESSED_SICKLE))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("3,000 Crafting XP", 12151)
                plr.sendText("2,000 Hitpoints XP", 12152)
                plr.sendText("2,000 Defence XP", 12153)
                plr.sendText("", 12154)
                plr.sendText("", 12155)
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
        val journal = QuestJournalInterface(TITLE)
        val current = stage(player)
        if (current == UNSTARTED) {
            journal.addLine("@dbl@Speak to @dre@Drezel@dbl@ in the mausoleum beneath Paterdomus.")
            journal.newLine()
            journal.addLine("@dbl@Story requirements")
            journal.addLine(if (restlessGhostDone(player)) "@str@The Restless Ghost" else "@dre@The Restless Ghost")
            journal.addLine(if (priestInPerilDone(player)) "@str@Priest in Peril" else "@dre@Priest in Peril")
            journal.addLine("@dbl@Level 18 Crafting is recommended to make a silver sickle.")
        } else {
            for ((stage, line) in history) {
                if (current >= stage) journal.addLine("@str@${line}")
            }
            journal.newLine()
            if (current == IDENTIFIED_FUNGUS) {
                if (offerings(player) and NATURE_OFFERED != 0) journal.addLine("@str@I placed the fungus on the nature stone.")
                if (offerings(player) and SPIRIT_OFFERED != 0) journal.addLine("@str@I placed the scroll on the spirit stone.")
            }
            journal.addLine(hints.getValue(current))
        }
        player.overlays.open(journal)
    }

    private val history = listOf(
        STARTED to "I agreed to look for Drezel's friend Filliman Tarlock.",
        SPOKEN to "I spoke to Filliman with a Ghostspeak amulet.",
        REFLECTION to "The mirror convinced Filliman that he was a ghost.",
        RETURNED_JOURNAL to "I returned Filliman's journal.",
        RECEIVED_SCROLL to "Filliman gave me a spell to make the swamp bloom.",
        BLESSED to "Drezel blessed me.",
        CAST_SCROLL to "I cast the druidic spell beside a rotting log.",
        PICKED_FUNGUS to "I picked a Mort Myre fungus.",
        RITUAL to "Filliman performed the ritual at the three stones.",
        TRANSFORMED to "Filliman became a Nature Spirit.",
        BLESSED_SICKLE to "Filliman blessed my sickle and gave me a druid pouch.",
        FILLED_POUCH to "I filled my pouch with Mort Myre's harvest.",
        THIRD_GHAST to "I released the spirits of three ghasts.",
        COMPLETE to "Filliman made the grotto an Altar of Nature."
    )

    private val hints = mapOf(
        STARTED to "@dbl@Find @dre@Filliman@dbl@ in Mort Myre, south of the gate.",
        ENTERED_SWAMP to "@dbl@Look for Filliman by his grotto in southern Mort Myre.",
        FAILED_TALK to "@dbl@Wear a Ghostspeak amulet to understand Filliman.",
        SPOKEN to "@dbl@Find something that can show Filliman he has no reflection.",
        REFLECTION to "@dbl@Search the grotto tree for Filliman's journal.",
        RETURNED_JOURNAL to "@dbl@Ask Filliman how you can help him.",
        RECEIVED_SCROLL to "@dbl@Ask Drezel to bless you before using the spell.",
        BLESSED to "@dbl@Cast the druidic spell beside a rotting log in Mort Myre.",
        CAST_SCROLL to "@dbl@Pick a fresh fungus from a bloomed log.",
        PICKED_FUNGUS to "@dbl@Tell Filliman about the fungus you picked.",
        IDENTIFIED_FUNGUS to "@dbl@Place the nature and spirit offerings. Stand on the faith stone.",
        RITUAL to "@dbl@Enter the grotto for the rest of Filliman's transformation.",
        ENTERED_GROTTO to "@dbl@Speak to Filliman inside the grotto.",
        TRANSFORMED to "@dbl@Bring a silver sickle to the Nature Spirit.",
        BLESSED_SICKLE to "@dbl@Cast Bloom with the blessed sickle near swamp plants.",
        CAST_SICKLE to "@dbl@Pick the plants that bloomed.",
        PICKED_BLOOM to "@dbl@Use three swamp harvests to fill the druid pouch.",
        FILLED_POUCH to "@dbl@Use the pouch to reveal ghasts. Defeat three in Mort Myre.",
        FIRST_GHAST to "@dbl@One ghast defeated. Defeat two more.",
        SECOND_GHAST to "@dbl@Two ghasts defeated. Defeat one more.",
        THIRD_GHAST to "@dbl@Return to the Nature Spirit in the grotto.",
        COMPLETE to "@dre@QUEST COMPLETE!"
    )
}