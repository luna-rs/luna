package game.content.monkeyMadness

import api.predef.ext.*
import api.quest.QuestProgress
import game.content.grandTree.GrandTree
import game.content.treeGnomeVillage.TreeGnomeVillage
import game.player.Jingles
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Monkey Madness: its stages, the progress kept with each gnome and monkey, and the quest's items and actors.
 * The main stage and the four packed progress varps use the client's own varp slots for the quest.
 *
 * @author TheLining
 */
object MonkeyMadness {
    const val STARTED = 1
    const val SHOWN_SEAL = 2
    const val ARRIVED_ATOLL = 3
    const val CHAPTER_2_DONE = 4
    const val CHAPTER_3_DONE = 5
    const val DEMON_DEFEATED = 6
    const val REPORTED = 7
    const val REWARDED = 8
    const val COMPLETE = 9
    const val TRAINED = 10

    const val QUEST_POINTS = 3
    const val JOURNAL_WIDGET = 11132

    const val NARNODE = 670
    const val GLOUGH = 671
    const val FOREMAN = 674
    const val SHIPYARD_WORKER = 675
    const val DAERO = 1407
    const val WAYDAR = 1408
    const val WAYDAR_SCENE = 1409
    const val GARKOR = 1411
    const val GARKOR_BATTLE = 1412
    const val LUMO = 1413
    const val LUMO_BATTLE = 1414
    const val BUNKDO = 1415
    const val BUNKDO_BATTLE = 1416
    const val CARADO = 1417
    const val CARADO_BATTLE = 1418
    const val LUMDO = 1419
    const val KARAM_HIDDEN = 1420
    const val KARAM_BATTLE = 1421
    const val KARAM = 1422
    const val BUNKWICKET = 1423
    const val WAYMOTTIN = 1424
    const val ZOOKNOCK = 1425
    const val ZOOKNOCK_BATTLE = 1426
    const val CARANOCK = 1427
    const val CARANOCK_SCENE = 1428
    const val DUGOPUL = 1429
    const val TREFAJI = 1431
    const val ABERAB = 1432
    const val HAFUBA = 1438
    const val DENADU = 1439
    const val LOFU = 1440
    const val KRUK = 1441
    val NINJA_CAPTAINS = listOf(1442, 1443, 1444, 1445, 1446)
    const val PADULAH = 1447
    const val AWOWOGEI = 1448
    const val UWOGO = 1449
    const val MURUWOI = 1450
    const val SLEEPING_MONKEY = 1451
    const val MONKEY_CHILD = 1452
    const val MONKEYS_UNCLE = 1453
    const val MONKEYS_AUNT = 1454
    const val NINJA_GUARD = 1455
    val ARCHERS = listOf(1456, 1457, 1458)
    const val RAVINE_ARCHER = 1457
    const val ELDER_GUARD_WEST = 1461
    const val ELDER_GUARD_EAST = 1462
    const val ZOO_MONKEY = 1463
    const val FREED_MONKEY = 1464
    const val BONZARA = 1468
    const val MONKEY_MINDER = 1469
    const val FOREMAN_SCENE = 1470
    const val JUNGLE_DEMON = 1472

    const val SPARE_CONTROLS = 4002
    const val ROYAL_SEAL = 4004
    const val ORDERS = 4005
    const val DENTURES = 4006
    const val ENCHANTED_BAR = 4007
    const val AMULET_MOULD = 4020
    const val AMULET = 4021
    const val UNSTRUNG_AMULET = 4022
    const val TALISMAN = 4023
    const val KARAMJAN_GREEGREE = 4031
    const val BACKPACK_MONKEY = 4033
    const val SIGIL = 4035
    const val GOLD_BAR = 2357
    const val BALL_OF_WOOL = 1759
    const val BANANA = 1963
    const val COINS = 995
    const val DIAMOND = 1601

    /**
     * The monkey remains Zooknock accepts, each with the greegree he makes from it.
     */
    val REMAINS = mapOf(3179 to 4024, 3180 to 4025, 3181 to 4026, 3182 to 4027, 3183 to 4031, 3185 to 4029,
        3186 to 4030, 4034 to 4028)
    val GREEGREES = (4024..4031).toSet()

    val APE_ATOLL_LANDING = Position(2801, 2707)
    val GNOMEBALL_LANDING = Position(2393, 3466)

    /**
     * A number kept in a run of bits of one of the quest's packed progress varps.
     *
     * @author TheLining
     */
    class Field(private val varp: PersistentVarp, private val start: Int, end: Int = start) {
        private val mask = (1 shl (end - start + 1)) - 1

        operator fun get(player: Player): Int = (player.varpManager.getValue(varp) shr start) and mask

        operator fun set(player: Player, value: Int) {
            val current = player.varpManager.getValue(varp)
            val next = (current and (mask shl start).inv()) or ((value and mask) shl start)
            if (next != current) player.varpManager.setAndSendValue(varp, next)
        }

        fun on(player: Player) = get(player) != 0

        fun mark(player: Player) = set(player, 1)

        fun clear(player: Player) = set(player, 0)

        /**
         * Moves the field up to [value], never back.
         */
        fun raise(player: Player, value: Int) {
            if (get(player) < value) set(player, value)
        }
    }

    private val flags = PersistentVarp.MONKEY_MADNESS_FLAGS
    private val gnomes = PersistentVarp.MONKEY_MADNESS_GNOMES
    private val monkeys = PersistentVarp.MONKEY_MADNESS_MONKEYS
    private val misc = PersistentVarp.MONKEY_MADNESS_MISC

    val daeroJourney = Field(flags, 0)
    val daeroSquad = Field(flags, 1)
    val daeroCaranock = Field(flags, 2)
    val puzzleSolved = Field(flags, 4)
    val unconscious = Field(flags, 5)
    val gaveGoldBar = Field(flags, 7)
    val gaveMould = Field(flags, 8)
    val gaveDentures = Field(flags, 9)
    val gaveTalisman = Field(flags, 10)
    val gaveRemains = Field(flags, 11)
    val collectingAmulet = Field(flags, 12)
    val collectingTalisman = Field(flags, 13)
    val childWantsToy = Field(flags, 14)
    val awaitingBattle = Field(flags, 15)
    val seenBattle = Field(flags, 16)
    val monkeyClue = Field(flags, 17)

    val kruk = Field(monkeys, 0, 1)
    val awowogei = Field(monkeys, 2, 4)
    val child = Field(monkeys, 5, 8)
    val elderGuard = Field(monkeys, 9, 10)

    val narnode = Field(gnomes, 0, 3)
    val caranock = Field(gnomes, 4, 6)
    val daero = Field(gnomes, 7, 10)
    val waydar = Field(gnomes, 11, 12)
    val lumdo = Field(gnomes, 13, 15)
    val garkor = Field(gnomes, 16, 19)
    val zooknock = Field(gnomes, 20, 23)
    val karam = Field(gnomes, 24, 25)
    val lumo = Field(gnomes, 26, 27)

    val foreman = Field(misc, 0, 1)
    val jailCount = Field(misc, 2, 9)
    val minder = Field(misc, 10, 11)
    val remainsKind = Field(misc, 12, 16)

    const val NARNODE_WORRIED = 1
    const val NARNODE_ASKED = 2
    const val NARNODE_SEAL = 3
    const val NARNODE_HEARD_SHIPYARD = 4
    const val NARNODE_HEARD_CARANOCK = 5
    const val NARNODE_HEARD_WINDS = 6
    const val NARNODE_ORDERS = 7

    const val CARANOCK_MET = 1
    const val CARANOCK_DENIED = 2
    const val CARANOCK_DISMISSED = 3

    const val DAERO_FOUND = 1
    const val DAERO_ORDERS = 2
    const val DAERO_MISSION = 3
    const val DAERO_HANGAR = 4
    const val DAERO_REINIT = 5
    const val DAERO_REINIT_DONE = 6
    const val DAERO_DONE = 7

    const val WAYDAR_LANDED = 1

    const val LUMDO_ASKED_PROOF = 1
    const val LUMDO_REFUSED = 2
    const val LUMDO_SAILED = 3

    const val ZOOKNOCK_FOUND = 1
    const val ZOOKNOCK_HEARD_STORY = 2
    const val ZOOKNOCK_TOLD_STORY = 3
    const val ZOOKNOCK_MISSION = 4
    const val ZOOKNOCK_ITEMS = 5
    const val ZOOKNOCK_GREEGREE = 6

    const val GARKOR_MET = 1
    const val GARKOR_SENT_TO_ZOOKNOCK = 2
    const val GARKOR_WRONG_MONKEY = 3
    const val GARKOR_ALLIANCE = 4
    const val GARKOR_PLAN = 5
    const val GARKOR_SIGIL = 6
    const val GARKOR_FINISHED = 7

    const val CHILD_MET = 1
    const val CHILD_ASKED_WHO = 2
    const val CHILD_UNCLE = 3
    const val CHILD_TOY = 4
    const val CHILD_BANANAS = 5
    const val CHILD_GIVEN = 6
    const val CHILD_TALISMAN = 7
    const val CHILD_LOST_TOY = 8

    const val AWOWOGEI_TASK = 1
    const val AWOWOGEI_PLEASED = 2

    private val progress = QuestProgress(PersistentVarp.MONKEY_MADNESS, COMPLETE, QUEST_POINTS, TRAINED)

    fun stage(player: Player) = progress.stage(player)

    /**
     * Moves the main stage forward to [to]. A stage already reached is left alone.
     */
    internal fun advance(player: Player, to: Int): Boolean {
        if (!progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    fun started(player: Player) = stage(player) >= STARTED

    fun finished(player: Player) = stage(player) >= COMPLETE

    /**
     * Whether the original story prerequisites have been met or the quest is already underway.
     */
    fun mayStart(player: Player) = started(player) ||
        (GrandTree.stage(player) == GrandTree.COMPLETE && TreeGnomeVillage.stage(player) == TreeGnomeVillage.COMPLETE)

    internal fun refresh(player: Player) {
        val colour = when {
            stage(player) >= COMPLETE -> 0x00ff00
            stage(player) > 0 -> 0xffff00
            else -> 0xff0000
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_WIDGET, colour))
    }

    fun wearsAmulet(player: Player) = player.equipment[Equipment.AMULET]?.id == AMULET

    fun carries(player: Player, id: Int) = player.inventory.contains(id) || player.equipment.contains(id)

    fun wearsSigil(player: Player) = player.equipment.contains(SIGIL)

    /**
     * Completes the quest once the King's reward is in hand.
     */
    internal fun complete(player: Player): Boolean {
        if (!progress.complete(player, REWARDED)) return false
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\n'Monkey Madness' Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, BACKPACK_MONKEY))
                listOf("3 Quest Points", "10,000 coins", "3 diamonds", "Royal Guard training", "from Daero", "")
                    .forEachIndexed { index, line -> plr.sendText(line, 12150 + index) }
            }

            override fun onClose(plr: Player) = MmNarnode.training(plr)
        })
        return true
    }

    internal fun rewardItems() = listOf(Item(COINS, 10_000), Item(DIAMOND, 3))
}
