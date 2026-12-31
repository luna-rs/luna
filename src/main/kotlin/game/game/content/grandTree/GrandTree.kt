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
                plr.sendText("5 Quest Points", 12150)
                plr.sendText("18,400 Attack XP", 12151)
                plr.sendText("7,900 Agility XP", 12152)
                plr.sendText("2,150 Magic XP", 12153)
                plr.sendText("Gnome Glider Access", 12154)
                plr.sendText("", 12155)
            }
        })
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest at the @dre@Grand Tree@dbl@ in the @dre@Gnome|")
                append("@dre@Stronghold@dbl@ by speaking to @dre@King Narnode Shareen@dbl@.|")
                append("|")
                append("@dbl@I must have:|")
                if (player.skill(Skill.AGILITY).staticLevel < 25) {
                    append("@dre@Level 25 Agility.|")
                } else {
                    append("@str@Level 25 Agility.|")
                }
                append("@dre@High enough combat to defeat a level 172 demon.")
                return@buildString
            }

            if (stage == STARTED) {
                append("@dre@King Narnode@dbl@ has told me that the Grand Tree is dying and|")
                append("@dbl@has asked me to help. He has asked me to take a @dre@sample of|")
                append("@dre@bark@dbl@ to the gnome @dre@Hazelmere@dbl@ who lives on an island east|")
                append("@dbl@of @dre@Yanille.@dbl@ I will need to @dre@translate@dbl@ what he says using the|")
                append("@dre@translation book@dbl@ Narnode gave me.")
                return@buildString
            }
            append("@str@King Narnode has told me that the Grand Tree is dying and|")
            append("@str@has asked me to help. I have taken a bark sample from the|")
            append("@str@Grand tree from King Narnode to Hazelmere.|")
            if (stage == HAZELMERE) {
                append("@dre@Hazelmere@dbl@ took the bark sample and gave me a @dre@message|")
                append("@dbl@that I need to @dre@translate@dbl@ using the @dre@translation book.@dbl@ I then|")
                append("@dbl@need to give the message to @dre@King Narnode.")
                return@buildString
            }
            append("@str@Hazelmere took the bark sample and gave me a message|")
            append("@str@that I translated and passed on to Kind Narnode. It seems|")
            append("@str@that Daconia rocks are killing the Grand tree!||")
            if (stage == TRANSLATED) {
                append("@dbl@The King wants me to tell @dre@Glough@dbl@ about the Daconia rocks.|")
                append("@dbl@He lives in a @dre@tree house@dbl@ just in front of the @dre@Grand Tree.")
                return@buildString
            }
            append("@str@On instructions from the King, I found Glough to tell him|")
            append("@str@about the Daconia rocks.|")
            if (stage == GLOUGH_TOLD) {
                append("@dbl@I told @dre@Glough@dbl@ about the Daconia rocks and he blames it on|")
                append("@dbl@humans. Maybe I should have a chat with @dre@King Narnode@dbl@.")
                return@buildString
            }
            append("@str@I told Glough about the Daconia rocks and he blames it on|")
            append("@str@humans.|")
            if (stage == PRISONER_FOUND) {
                append("@dre@King Narnode@dbl@ said I can speak to @dre@Charlie@dbl@, the prisoner at|")
                append("@dbl@the @dre@top@dbl@ of the @dre@Grand Tree.")
                return@buildString
            }
            append("@str@I found Charlie, the prisoner, and talked to him.|")
            if (stage == PRISONER_SPOKEN) {
                append("@dbl@I spoke to @dre@Charlie@dbl@ and agreed to @dre@search Glough's house@dbl@,|")
                append("@dbl@which is just in front of the @dre@Grand Tree@dbl@.")
                return@buildString
            }
            append("@str@I spoke to Charlie and agreed to search Glough's house,|")
            append("@str@which is just in front of the Grand Tree.|")
            if (stage == JOURNAL_FOUND) {
                append("@dbl@I found @dre@Glough's journal@dbl@ in his tree house.|")
                append("@dbl@I should go speak to him again.")
                return@buildString
            }
            append("@str@Glough threw me in prison but the King freed me!||")
            if (stage == RELEASED) {
                append("@dre@King Narnode@dbl@ has told me to use the @dre@glider. Charlie@dbl@ told me|")
                append("@dbl@to go to the @dre@shipyard@dbl@ in the @dre@Karamja jungle@dbl@ and speak to|")
                append("@dbl@the @dre@foreman@dbl@. The password is @dre@Ka-Lu-Min")
                return@buildString
            }
            append("@str@I crash landed in Karamja jungle and made my way to the|")
            append("@str@shipyard.|")
            if (stage == ORDER_FOUND) {
                append("@dbl@I have an @dre@invoice@dbl@ that the foreman had. I need to find|")
                append("@dbl@more proof of Glough's plans.")
                return@buildString
            }
            append("@str@I have an invoice that the foreman had. I need to find|")
            append("@str@more proof of Glough's plans.|")
            if (stage == ANITA_CLUE) {
                append("@dre@Charlie@dbl@ has suggested I ask @dre@Anita@dbl@ for the @dre@keys|")
                append("@dbl@to @dre@Glough's chest.@dbl@ She lives west of the @dre@toad swamp.")
                return@buildString
            }
            append("@str@I asked Anita, Glough's girlfriend, for the keys to Glough's|")
            append("@str@chest.|")
            append("@str@I found invasion plans in Glough's chest!|")
            if (stage == PLANS_FOUND) {
                append("@dbl@I should talk to the King and see what he says...")
                return@buildString
            }

            if (stage == TWIGS_GIVEN) {
                append("@dbl@King Narnode@dbl@ isn't convinced but gave me some @dre@twigs|")
                append("@dbl@found at Glough's house. I wonder what they are for?")
                return@buildString
            }
            append("@str@I used the twigs to open a trap door in Glough's house.||")
            if (stage == TRAPDOOR_SOLVED) {
                append("@dbl@I should investigate what's behind the @dre@trap door@dbl@ in Glough's|")
                append("@dbl@house.")
                return@buildString
            }
            append("@str@I defeated the Black Demon that Glough set on me! Glough|")
            append("@str@fled like the coward he really is.||")
            if (stage == DEMON_DEFEATED) {
                append("@dbl@I should talk to @dre@King Narnode@dbl@ and tell him what happened.|")
                append("@dbl@He should be in these caves somewhere.")
                return@buildString
            }
            append("@str@I should talk the King and tell him what happened.||")
            if (stage == SEARCHING_ROOTS) {
                if (player.inventory.contains(DACONIA)) {
                    append("@dre@King Narnode@dbl@ has seen the light. I have found a @dre@Daconia|")
                    append("@dre@rock@dbl@ that was hidden amongst the @dre@Grand Tree's roots.|")
                    append("@dre@I need to give it to the King.")
                } else {
                    append("@dre@King Narnode@dbl@ has seen the light. I need to find a @dre@Daconia|")
                    append("@dre@rock@dbl@ that is hidden amongst the @dre@Grand Tree's roots.")
                }
            }
            append("@str@King Narnode has seen the light. I found the last of the|")
            append("@str@Daconia rocks and the Grand Tree is safe.||")
            append("@dre@QUEST COMPLETE!")
        }
        val journal = QuestJournalInterface("The Grand Tree")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
