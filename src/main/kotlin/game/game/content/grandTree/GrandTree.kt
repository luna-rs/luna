package game.content.grandTree

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.*
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import game.player.Sound
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter
import kotlin.random.Random

/**
 * The revision-377 quest stages and evidence, adapted from Lost City Content.
 *
 * @author lare96
 */
object GrandTree {
    const val STARTED = 10
    const val HAZELMERE = 20
    const val TRANSLATED = 30
    const val GLOUGH_TOLD = 40
    const val PRISONER_FOUND = 50
    const val PRISONER_SPOKEN = 60
    const val JOURNAL_FOUND = 70
    const val RELEASED = 80
    const val ORDER_FOUND = 90
    const val ANITA_CLUE = 100
    const val PLANS_FOUND = 110
    const val TWIGS_GIVEN = 120
    const val TRAPDOOR_SOLVED = 130
    const val DEMON_DEFEATED = 140
    const val SEARCHING_ROOTS = 150
    const val COMPLETE = 160

    const val JOURNAL_WIDGET = 7361
    const val HAZELMERE_NPC = 669
    const val KING = 670
    const val GLOUGH = 671
    const val ANITA = 672
    const val CHARLIE = 673
    const val FOREMAN = 674
    const val SHIPYARD_WORKER = 675
    const val FEMI = 676
    const val DEMON = 677
    const val GUARD = 163

    const val BARK = 783
    const val BOOK = 784
    const val GLOUGHS_JOURNAL = 785
    const val MESSAGE = 786
    const val ORDER = 787
    const val KEY = 788
    const val DACONIA = 793
    const val PLANS = 794

    const val CUPBOARD = 2434
    const val OPEN_CUPBOARD = 2435
    const val CHEST = 2436
    const val OPEN_CHEST = 3368
    const val PILLAR_T = 2440
    const val TRAPDOOR = 2444
    const val OPEN_TRAPDOOR = 2445
    const val KING_TRAPDOOR = 2446
    const val CLIMB_TREE = 2447
    const val CLIMB_DOWN_TREE = 2448
    const val ROOT_DOOR = 2451
    val rootIds = setOf(1985, 1986)
    val evidence = (BARK..PLANS).toSet()
    val twigs = (789..792).toList()

    val surfaceKing = Position(2466, 3497)
    val foundationKing = Position(2464, 9897)
    val foundationLadder = Position(2463, 9897)
    val foundationLanding = Position(2463, 9896)
    val kingTrapdoor = Position(2463, 3497)
    val jail = Position(2464, 3496, 3)
    val jailExit = Position(2465, 3496, 3)
    val prisoner = Position(2464, 3495, 3)
    val prisonerReach = InteractionPolicy(InteractionType.DISTANCE, 2)
    val hazelmere = Position(2678, 3086, 1)
    val glough = Position(2478, 3463, 1)
    val anita = Position(2390, 3514, 1)
    val foreman = Position(2999, 3043)
    val foremanOffice = Position(2954, 3025)
    val shipyardWorker = Position(2944, 3040)
    val shipyardGate = Position(2945, 3041)
    val crashLanding = Position(2917, 3058)
    val cupboard = Position(2476, 3465, 1)
    val chest = Position(2482, 3462, 1)
    val climbTree = Position(2484, 3464, 1)
    val climbDownTree = Position(2485, 3464, 2)
    val trapdoor = Position(2487, 3464, 2)
    val tunnelLanding = Position(2491, 9864)
    val demonSpawn = Position(2479, 9867)
    val tunnelGlough = Position(2490, 9864)
    val rootDoor = Position(2466, 9904)
    val roots = listOf(
        Position(2456, 9886), Position(2457, 9881), Position(2455, 9874), Position(2443, 9878),
        Position(2439, 9881), Position(2444, 9893), Position(2452, 9893), Position(2465, 9891),
        Position(2468, 9890), Position(2467, 9896), Position(2473, 9897), Position(2481, 9904),
        Position(2485, 9885), Position(2490, 9889), Position(2467, 9872))

    private val progress = QuestProgress(PersistentVarp.GRAND_TREE, COMPLETE, 5)
    private var Player.pillars by Attr.int().persist("grand_tree_pillars")
    internal var Player.imprisoned by Attr.boolean().persist("grand_tree_imprisoned")
    internal var Player.shipyardPassword by Attr.boolean().persist("grand_tree_shipyard_password")
    internal var Player.crashedGlider by Attr.boolean().persist("grand_tree_glider_crash")
    internal var Player.shipyardOffice by Attr.boolean().persist("grand_tree_foreman_office")

    fun stage(player: Player) = progress.stage(player)

    fun advance(player: Player, from: Int, to: Int): Boolean {
        if (stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_WIDGET, colour))
    }

    internal fun owned(player: Player, id: Int) = player.inventory.contains(id) || player.bank.contains(id)

    internal fun give(player: Player, id: Int): Boolean {
        if (owned(player, id)) return false
        return player.inventory.add(Item(id))
    }

    fun pillarPosition(index: Int) = Position(2485 + index, 3467, 2)

    fun placed(player: Player, index: Int) = player.pillars and (1 shl index) != 0

    internal fun placeTwig(player: Player, index: Int, slot: Int) {
        if (stage(player) != TWIGS_GIVEN || placed(player, index)) return
        if (player.inventory[slot]?.id != twigs[index]) {
            player.sendMessage("The twigs don't fit that pillar.")
            return
        }
        if (!player.inventory.remove(slot, Item(twigs[index]))) return
        player.pillars = player.pillars or (1 shl index)
        player.animation(Animation(832))
        player.playSound(Sound.PUT_DOWN)
        player.sendMessage("You place the twigs on the pillar.")
        if (player.pillars == 15 && advance(player, TWIGS_GIVEN, TRAPDOOR_SOLVED)) {
            player.playSound(Sound.MACHINERY)
            player.sendMessage("You hear the grinding of an ancient pulley system.")
        }
    }

    internal fun startSearch(player: Player) {
        if (advance(player, DEMON_DEFEATED, SEARCHING_ROOTS)) {
            player.varpManager.setValue(PersistentVarp.GRAND_TREE_DACONIA_ROOT, Random.nextInt(1, roots.size + 1))
        }
    }

    internal fun search(player: Player, position: Position) {
        val index = player.varpManager.getValue(PersistentVarp.GRAND_TREE_DACONIA_ROOT) - 1
        if (stage(player) == SEARCHING_ROOTS && (roots.getOrNull(index) ?: roots.first()) == position &&
            !owned(player, DACONIA)) {
            if (give(player, DACONIA)) player.sendMessage("You've found a Daconia rock!")
            else player.sendMessage("You need room for the Daconia rock.")
        } else {
            player.sendMessage("You search the root but don't find anything.")
        }
    }

    internal fun finish(player: Player) {
        if (!player.inventory.contains(DACONIA) || !progress.complete(player, SEARCHING_ROOTS)) return
        val carried = player.inventory.computeAmountForId(DACONIA)
        player.inventory.remove(Item(DACONIA, carried))
        val banked = player.bank.computeAmountForId(DACONIA)
        if (banked > 0) player.bank.remove(Item(DACONIA, banked))
        player.skill(Skill.ATTACK).addExperience(18_400.0)
        player.skill(Skill.AGILITY).addExperience(7_900.0)
        player.skill(Skill.MAGIC).addExperience(2_150.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nGrand Tree Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, DACONIA))
                listOf("5 Quest Points", "18,400 Attack XP", "7,900 Agility XP", "2,150 Magic XP", "", "")
                    .forEachIndexed { index, line -> plr.sendText(line, 12150 + index) }
            }
        })
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val journal = QuestJournalInterface("The Grand Tree")
        if (stage == 0) {
            journal.addLine("Speak to King Narnode Shareen in the Grand Tree.")
            journal.newLine()
            journal.addLine(if (player.skill(Skill.AGILITY).staticLevel >= 25) "@str@Level 25 Agility" else "Level 25 Agility")
            journal.addLine("I must defeat a level 172 Black Demon.")
        } else {
            val steps = listOf(
                "Take the King's bark sample to Hazelmere, east of Yanille.",
                "Translate Hazelmere's message\nand report to King Narnode.",
                "Tell Glough about the Daconia rocks.",
                "Report back to King Narnode.",
                "Speak to Charlie at the top of the Grand Tree.",
                "Search the cupboard in Glough's tree house.",
                "Confront Glough about his journal.",
                "Take the glider to Karamja and speak to the foreman.",
                "Tell Charlie what the lumber order reveals.",
                "Ask Anita for the key and search Glough's chest.",
                "Show King Narnode the invasion plans.",
                "Find out what the twigs from Glough's house open.",
                "Investigate the trapdoor in Glough's tree house.",
                "Tell King Narnode about the demon, below the Grand Tree.",
                if (player.inventory.contains(DACONIA)) "Give the Daconia rock to King Narnode."
                else "Search the roots below the Grand Tree for a Daconia rock.")
            steps.take(stage / 10).forEachIndexed { index, line ->
                journal.addLine(if ((index + 1) * 10 < stage) "@str@$line" else line)
                if (index == 7 && stage == RELEASED) journal.addLine("Charlie says the password is Ka-Lu-Min.")
            }
            if (stage == COMPLETE) {
                journal.newLine()
                journal.addLine("The Grand Tree is safe. @gre@QUEST COMPLETE!")
            }
        }
        player.overlays.open(journal)
    }
}
