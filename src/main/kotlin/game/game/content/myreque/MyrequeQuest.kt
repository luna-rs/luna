package game.content.myreque

import api.predef.*
import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.natureSpirit.NatureSpirit
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The saved routequest story, based on Lost City's pinned 289 implementation and the 377 cache.
 *
 * @author lare96
 */
object MyrequeQuest {
    const val TITLE = "In Search of the Myreque"
    const val JOURNAL = 11907

    const val UNSTARTED = 0
    const val STARTED = 5
    const val SPOKE_TO_BOATMAN = 10
    const val BOATMAN_AGREED = 15
    const val BOAT_REPAIRED = 20
    const val HOLLOWS = 25
    const val FOUND_GUARD = 52
    const val ANSWERED_QUESTIONS = 55
    const val UNDERGROUND = 60
    const val MET_VELIAF = 65
    const val WEAPONS_DELIVERED = 70
    const val AMBUSH = 80
    const val SAVED_MYREQUE = 85
    const val TOLD_EXIT = 90
    const val DISCOVERED_WALL = 95
    const val FOUND_EXIT = 97
    const val SPOKE_TO_STRANGER = 100
    const val COMPLETE = 105
    const val REWARD_XP = 600.0

    const val CYREG = 1567
    const val CURPILE = 1568
    const val VELIAF = 1569
    const val SANI = 1570
    const val HAROLD = 1571
    const val RADIGAD = 1572
    const val POLMAFI = 1573
    const val IVAN = 1574
    const val HELLHOUND = 1575
    const val STRANGER = 1576
    const val VANSTROM = 1577
    const val MIST = 1578
    const val VANSTROM_STANDING = 1579
    const val VAMPIRE = 1581
    const val PLANK = 960
    const val NAILS = 1539
    const val HAMMER = 2347

    val tavern = Position(3503, 3477)
    val boatman = Position(3522, 3284)
    val guard = Position(3508, 3440)
    val boat = Position(3523, 3284)
    val door = Position(3510, 3447)
    val stalagmite = Position(3492, 9824)
    val hideout = Position(3505, 9832)
    val veliaf = Position(3506, 9838)
    val wall = Position(3480, 9837)
    val ladder = Position(3477, 9846)
    val hound = Position(3506, 9834)
    val members = linkedMapOf(
        SANI to Position(3508, 9837, 3), HAROLD to Position(3504, 9837, 3),
        RADIGAD to Position(3509, 9831, 3), POLMAFI to Position(3514, 9838, 3),
        IVAN to Position(3513, 9843, 3)
    )
    val weapons = listOf(Item(1295), Item(1281, 2), Item(1207), Item(1424), Item(1339))
    private val progress = QuestProgress(PersistentVarp.IN_SEARCH_OF_THE_MYREQUE, COMPLETE, 2)
    private const val BRIDGE_SHIFT = 20
    private const val ALL_RUNGS = 7
    private const val ALL_MEMBERS = 31

    fun stage(player: Player) = progress.stage(player)

    fun canStart(player: Player) = NatureSpirit.stage(player) == NatureSpirit.COMPLETE

    fun hasWeapons(player: Player) = weapons.all { player.inventory.computeAmountForId(it.id) >= it.amount }

    fun advance(player: Player, expected: Int, next: Int): Boolean {
        if (!player.isAlive || stage(player) != expected || !progress.advance(player, next)) return false
        refresh(player)
        return true
    }

    fun introductionFlags(player: Player) = player.varpManager.getValue(PersistentVarp.MYREQUE_MEMBERS)
    fun introduced(player: Player, id: Int): Boolean =
        introductionFlags(player) and (1 shl (id - SANI)) != 0

    fun introduce(player: Player, id: Int) {
        if (stage(player) == MET_VELIAF && id in members) {
            val flags = introductionFlags(player) or (1 shl (id - SANI))
            player.varpManager.setAndSendValue(PersistentVarp.MYREQUE_MEMBERS, flags)
        }
    }

    fun metEveryone(player: Player) = introductionFlags(player) and ALL_MEMBERS == ALL_MEMBERS

    fun rungRepaired(player: Player, rung: Int) =
        player.varpManager.getValue(PersistentVarp.MYREQUE_ROUTE) and (1 shl (BRIDGE_SHIFT + rung)) != 0

    fun remainingRungs(player: Player) =
        3 - Integer.bitCount(player.varpManager.getValue(PersistentVarp.MYREQUE_ROUTE) ushr BRIDGE_SHIFT and ALL_RUNGS)

    fun repairRung(player: Player, rung: Int): Boolean {
        if (stage(player) != HOLLOWS || rung !in 0..2) return false
        if (rungRepaired(player, rung)) return true
        if (HAMMER !in player.inventory || !player.inventory.removeAll(listOf(Item(PLANK), Item(NAILS, 10)))) return false
        val varps = player.varpManager
        varps.setAndSendValue(PersistentVarp.MYREQUE_ROUTE,
            varps.getValue(PersistentVarp.MYREQUE_ROUTE) or (1 shl (BRIDGE_SHIFT + rung)))
        player.sendMessage("You repair a broken rung of the rope bridge.")
        return true
    }

    fun crossedBridge(player: Player) {
        if (remainingRungs(player) == 0) advance(player, HOLLOWS, FOUND_GUARD)
    }

    fun finish(player: Player) {
        if (!player.isAlive || !progress.complete(player, SPOKE_TO_STRANGER)) return
        player.attack.addExperience(REWARD_XP)
        player.defence.addExperience(REWARD_XP)
        player.strength.addExperience(REWARD_XP)
        player.hitpoints.addExperience(REWARD_XP)
        player.crafting.addExperience(REWARD_XP)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed In Search of the Myreque!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 200, 1281))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("600 Attack & Defence XP", 12151)
                plr.sendText("600 Strength & Hitpoints XP", 12152)
                plr.sendText("600 Crafting XP", 12153)
                plr.sendText("Discovered the route to Mort'ton", 12154)
                plr.sendText("", 12155)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            UNSTARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    fun journal(player: Player) {
        val current = stage(player)
        val journal = QuestJournalInterface(TITLE)
        if (current == UNSTARTED) {
            journal.addLine("@dbl@Talk to Vanstrom Klause in the Hair of the Dog inn in Canifis.")
            journal.addLine(if (canStart(player)) "@str@Nature Spirit" else "@dre@Complete Nature Spirit.")
            journal.addLine("@dbl@I will need 25 Agility and must defeat a level 97 foe.")
        } else {
            for ((milestone, line) in history) {
                if (current >= milestone) journal.addLine("@str@$line")
            }
            journal.newLine()
            if (current < WEAPONS_DELIVERED) {
                journal.addLine("@dbl@Vanstrom asked me to deliver these steel weapons:")
                for (weapon in weapons) {
                    val colour = if (player.inventory.computeAmountForId(weapon.id) >= weapon.amount) "@str@" else "@dre@"
                    journal.addLine("$colour${weapon.amount} x ${weapon.itemDef.name}")
                }
                journal.newLine()
            }
            when (current) {
                HOLLOWS -> journal.addLine("@dbl@Repair ${remainingRungs(player)} rope bridge rungs with planks, nails and a hammer.")
                MET_VELIAF -> {
                    journal.addLine("@dbl@Introduce myself to the other members, then give Veliaf the weapons.")
                    for (id in members.keys) {
                        val colour = if (introduced(player, id)) "@str@" else "@dre@"
                        journal.addLine(colour + io.luna.game.model.def.NpcDefinition.ALL.retrieve(id).name)
                    }
                }
                else -> journal.addLine(hints[current].orEmpty())
            }
        }
        player.overlays.open(journal)
    }

    private val history = listOf(
        STARTED to "Vanstrom asked me to deliver weapons to the Myreque.",
        SPOKE_TO_BOATMAN to "I found Cyreg Paddlehorn in Mort'ton.",
        BOATMAN_AGREED to "I persuaded Cyreg to help me find the Myreque.",
        BOAT_REPAIRED to "I gave Cyreg three wooden planks for his boat.",
        HOLLOWS to "I travelled by boat to the Hollows.",
        FOUND_GUARD to "I repaired the rope bridge and found Curpile.",
        ANSWERED_QUESTIONS to "I answered Curpile's questions.",
        UNDERGROUND to "I entered the underground tunnels.",
        MET_VELIAF to "I met Veliaf Hurtz, the leader of the Myreque.",
        WEAPONS_DELIVERED to "I delivered the weapons to Veliaf.",
        AMBUSH to "Vanstrom followed me, killed Sani and Harold and summoned a hellhound.",
        SAVED_MYREQUE to "I defeated the hellhound and saved the remaining Myreque.",
        TOLD_EXIT to "Veliaf told me how to leave via a secret wall.",
        DISCOVERED_WALL to "I discovered the passage to the inn basement.",
        FOUND_EXIT to "I climbed from the basement into Canifis."
    )

    private val hints = mapOf(
        STARTED to "@dbl@Speak to the boatman in Mort'ton with the weapons.",
        SPOKE_TO_BOATMAN to "@dbl@Persuade Cyreg to help me.",
        BOATMAN_AGREED to "@dbl@Show Cyreg a druid pouch with five charges and give him three planks.",
        BOAT_REPAIRED to "@dbl@Board the boat in Mort'ton.",
        FOUND_GUARD to "@dbl@Talk to Curpile Fyod and answer his questions.",
        ANSWERED_QUESTIONS to "@dbl@Open the large wooden doors and search the tunnels.",
        UNDERGROUND to "@dbl@Find the Myreque's hideout and speak to Veliaf.",
        WEAPONS_DELIVERED to "@dbl@Speak to Veliaf again.",
        AMBUSH to "@dbl@Defeat Vanstrom's skeletal hellhound.",
        SAVED_MYREQUE to "@dbl@Ask Veliaf how to get out.",
        TOLD_EXIT to "@dbl@Search the wall at the north end of the passage.",
        DISCOVERED_WALL to "@dbl@Climb the ladder in the inn cellar.",
        FOUND_EXIT to "@dbl@Return to the inn and find Vanstrom.",
        SPOKE_TO_STRANGER to "@dbl@Finish speaking to the stranger.",
        COMPLETE to "@red@QUEST COMPLETE!"
    )
}
