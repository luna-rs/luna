package game.content.handInTheSand

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.Sound
import io.luna.net.msg.out.SoundMessageWriter
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Bert's investigation. The low nine bits hold the journal stage, followed by Sandy's three answers.
 *
 * @author lare96
 */
object HandInTheSand {
    const val TITLE = "The Hand in the Sand"
    const val JOURNAL = 16128
    const val BERT = 3108
    const val CAPTAIN = 3109
    const val SANDY = 3110
    const val MAZION = 3114
    const val ZAVISTIC = 2059
    const val BETTY = 583
    const val BELL = 6847
    const val DESK = 10805
    const val COFFEE = 10806
    const val COUNTER = 10812
    val doorway = Position(3016, 3259)

    const val HAND = 6945
    const val WET_HAND = 6946
    const val BERT_ROTA = 6947
    const val SANDY_ROTA = 6948
    const val SCROLL = 6949
    const val ORB = 6950
    const val ACTIVE_ORB = 6951
    const val SERUM = 6952
    const val WATER = 6953
    const val JUICE = 6954
    const val DYE = 6955
    const val LENS = 6956
    const val HEAD = 6957
    const val SAMPLE = 6958

    const val START = 0
    const val REPORT = 5
    const val IDENTIFY = 10
    const val HOURS = 15
    const val SEARCH = 20
    const val COMPARE = 25
    const val SPELL = 30
    const val POTION = 35
    const val MIX = 40
    const val SAMPLE_NEEDED = 42
    const val DISTRACT = 45
    const val QUESTION = 50
    const val RECORDING = 55
    const val SUPPLIES = 60
    const val SANDPIT = 65
    const val ENTRANA = 70
    const val RETURN = 75
    const val COMPLETE = 100

    private val story = PersistentVarp.HAND_IN_THE_SAND
    private val progress = QuestProgress(story, COMPLETE, 1, stageMask = 0x1ff)
    private var Player.deliveryDay by Attr.long { -1L }.persist("bert_sand_day")
    private var Player.distractedUntil by Attr.long()
    private var Player.orbStarted by Attr.long()
    private var Player.trick by Attr.int { -1 }

    fun stage(p: Player) = progress.stage(p)
    fun qualified(p: Player) = p.crafting.staticLevel >= 49 && p.thieving.staticLevel >= 17
    fun answers(p: Player) = p.varpManager.getValue(story) shr 9 and 7
    fun distracted(p: Player) = stage(p) == DISTRACT && p.distractedUntil > System.currentTimeMillis()

    fun scene(p: Player) {
        val state = when {
            stage(p) == COMPLETE -> 6
            distracted(p) -> 1
            stage(p) == MIX -> 8
            else -> 0
        }
        val scene = PersistentVarp.HAND_IN_THE_SAND_SCENE
        if (p.varpManager.getValue(scene) != state) p.varpManager.setAndSendValue(scene, state)
    }

    fun refresh(p: Player) {
        scene(p)
        val colour = when (stage(p)) {
            START -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        p.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    fun advance(p: Player, expected: Int, next: Int) {
        if (p.isAlive && stage(p) == expected && progress.advance(p, next)) refresh(p)
    }

    fun give(p: Player, id: Int): Boolean {
        if (id in p.bank) {
            p.sendMessage("You already have one in your bank.")
            return false
        }
        if (id in p.inventory) {
            p.sendMessage("You already have one in your inventory.")
            return false
        }
        if (p.inventory.add(id)) return true
        p.sendMessage("You need a free inventory space.")
        return false
    }

    fun desk(p: Player) {
        when (stage(p)) {
            SEARCH, COMPARE -> if (give(p, SANDY_ROTA)) {
                p.sendMessage("You find the original rota tucked under the payroll.")
                advance(p, SEARCH, COMPARE)
            }
            else -> p.sendMessage("You find a month's worth of unpaid bills.")
        }
    }

    fun pocket(p: Player) {
        if (stage(p) !in SEARCH until DISTRACT || SAMPLE in p.inventory || SAMPLE in p.bank) {
            p.sendMessage("You have no reason to risk that.")
        } else if (p.thieving.level < 17) {
            p.sendMessage("You need 17 Thieving.")
        } else if ((1..3).random() == 1) {
            p.sendMessage("Sandy shifts his weight. You withdraw your hand just in time.")
        } else if (give(p, SAMPLE)) {
            p.sendMessage("You lift a pinch of sand from the seam of Sandy's pocket.")
        }
    }

    fun mix(p: Player, base: Int, ingredient: Int, product: Int) {
        val bag = p.inventory
        if (stage(p) == MIX && bag.containsAll(base, ingredient) && bag.replace(base, product)) {
            bag.remove(ingredient)
            p.sendMessage("You make ${Item(product).itemDef.name.lowercase()}.")
        }
    }

    fun focus(p: Player) {
        if (stage(p) != MIX) return
        if (p.position != doorway) {
            p.sendMessage("Stand in the doorway on the east side of Betty's shop to catch the light.")
        } else if (p.inventory.replace(LENS, SERUM)) {
            p.queue(SoundMessageWriter(Sound.HANDSAND_VIALSHATTER.id, 1, 0))
            advance(p, MIX, SAMPLE_NEEDED)
            p.sendMessage("The lens breaks as the mixture clears. Betty gives you the serum.")
        }
    }

    fun distract(p: Player, choice: Int) {
        if (stage(p) != DISTRACT || SERUM !in p.inventory) return
        if (p.trick == -1) p.trick = (0..2).random()
        if (choice != p.trick) {
            p.sendMessage("Sandy keeps his eyes firmly on his coffee.")
            return
        }
        p.distractedUntil = System.currentTimeMillis() + 15_000
        scene(p)
        p.sendMessage("Sandy turns to the window. Now's your chance!")
    }

    fun dose(p: Player) {
        if (!distracted(p)) {
            p.sendMessage("Sandy is watching his coffee.")
        } else if (p.inventory.remove(SERUM)) {
            p.queue(SoundMessageWriter(Sound.HANDSAND_GULP.id, 1, 0))
            advance(p, DISTRACT, QUESTION)
            p.sendMessage("The serum vanishes into the coffee. Activate the orb before questioning Sandy.")
        }
    }

    fun activate(p: Player) {
        if (stage(p) != QUESTION || !p.position.isWithinDistance(Position(2788, 3176), 8)) {
            p.sendMessage("Activate the orb in Sandy's office once he's drunk the serum.")
        } else if (p.inventory.replace(ORB, ACTIVE_ORB)) {
            p.orbStarted = System.currentTimeMillis()
            p.queue(SoundMessageWriter(Sound.HANDSAND_ORB.id, 1, 0))
            p.sendMessage("The orb glows. You have a minute to record Sandy's answers.")
        }
    }

    fun recording(p: Player) = ACTIVE_ORB in p.inventory && p.orbStarted > System.currentTimeMillis() - 60_000

    fun tick(p: Player) {
        if (p.distractedUntil != 0L && !distracted(p)) {
            p.distractedUntil = 0
            scene(p)
        }
        if (stage(p) == QUESTION && ACTIVE_ORB in p.inventory && !recording(p)) {
            p.inventory.replace(ACTIVE_ORB, ORB)
            p.sendMessage("The orb dims. Activate it again to continue recording.")
        }
    }

    fun record(p: Player, question: Int) {
        if (stage(p) != QUESTION || !recording(p)) return
        val flags = p.varpManager.getValue(story) or (1 shl (question + 9))
        p.varpManager.setAndSendValue(story, flags)
        if (answers(p) == 7) {
            advance(p, QUESTION, RECORDING)
            p.sendMessage("The orb holds Sandy's confession. Take it to Zavistic.")
        }
    }

    fun deliver(p: Player) {
        val today = LocalDate.now(ZoneOffset.UTC).toEpochDay()
        when {
            stage(p) != COMPLETE -> return
            p.deliveryDay >= today -> p.sendMessage("Bert has already delivered today's sand.")
            p.bank.add(Item(1783, 84)) -> {
                p.deliveryDay = today
                p.sendMessage("Bert delivers 84 buckets of sand to your bank.")
            }
            else -> p.sendMessage("Make room in your bank for the sand first.")
        }
    }

    fun finish(p: Player) {
        if (!p.isAlive || stage(p) != RETURN || !p.inventory.remove(HEAD)) return
        if (!progress.complete(p, RETURN)) return
        p.thieving.addExperience(1000.0)
        p.crafting.addExperience(9000.0)
        refresh(p)
        p.playJingle(Jingles.QUEST_COMPLETE_1)
        p.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed $TITLE!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 200, HAND))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("1,000 Thieving XP", 12151)
                plr.sendText("9,000 Crafting XP", 12152)
                plr.sendText("Daily sand deliveries from Bert", 12153)
                plr.sendText("", 12154)
                plr.sendText("", 12155)
            }
        })
    }

    private val hints = linkedMapOf(
        START to "Speak to Bert by the Yanille sandpit.",
        REPORT to "Take the hand and a beer to the Guard Captain in Yanille.",
        IDENTIFY to "Ring the Wizards' Guild bell and show Zavistic the hand.",
        HOURS to "Ask Bert about his working hours.",
        SEARCH to "Search Sandy's desk in Brimhaven for his copy of the rota.",
        COMPARE to "Take both rotas to Bert in Yanille.",
        SPELL to "Show Bert's scroll to Zavistic at the Wizards' Guild.",
        POTION to "Take an empty vial to Betty in Port Sarim.",
        MIX to "Mix redberries, then white berries into Betty's water. Dye a lantern lens pink.",
        SAMPLE_NEEDED to "Bring the serum and sand from Sandy's pocket to Betty.",
        DISTRACT to "Distract Sandy and put the serum in his coffee.",
        QUESTION to "Activate the orb and question Sandy about the rota, Bert and the wizard.",
        RECORDING to "Play the confession to Zavistic.",
        SUPPLIES to "Bring Zavistic a bucket of sand and five earth runes.",
        SANDPIT to "Talk to Zavistic to watch the spell refill the pit.",
        ENTRANA to "Ask Mazion at Entrana's sandpit about the missing wizard.",
        RETURN to "Take Clarence's head back to Zavistic."
    )

    fun journal(p: Player) {
        val page = QuestJournalInterface(TITLE)
        val current = stage(p)
        if (current == START) {
            page.addLine(if (p.crafting.staticLevel >= 49) "@str@49 Crafting" else "@dre@49 Crafting")
            page.addLine(if (p.thieving.staticLevel >= 17) "@str@17 Thieving" else "@dre@17 Thieving")
        }
        for ((step, hint) in hints) {
            if (step < current) page.addLine("@str@$hint")
        }
        page.newLine()
        when {
            current == COMPLETE -> {
                page.addLine("@red@QUEST COMPLETE!")
                page.addLine("@dbl@I can ask Bert for 84 buckets of sand each day.")
            }
            current == MIX && LENS in p.inventory -> page.addLine("@dbl@Shine the lens on Betty's counter from the doorway.")
            current == QUESTION -> {
                page.addLine("@dbl@${hints[current]}")
                page.addLine("I have recorded ${Integer.bitCount(answers(p))} of 3 answers.")
            }
            else -> page.addLine("@dbl@${hints[current]}")
        }
        p.overlays.open(page)
    }
}