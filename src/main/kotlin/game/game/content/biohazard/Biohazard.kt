
/* Adapted from LostCityRS/Content at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.biohazard

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.plagueCity.PlagueCity
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Biohazard's saved stages, evidence and one-time reward.
 *
 * @author lare96
 */
object Biohazard {
    const val STARTED = 1
    const val SPOKE_TO_JERICO = 2
    const val FED_TOWER = 3
    const val RELEASED_PIGEONS = 4
    const val CROSSED_WALL = 5
    const val SPOILED_STEW = 6
    const val FOUND_DISTILLATOR = 7
    const val DELIVERED_DISTILLATOR = 10
    const val SPOKE_TO_CHEMIST = 12
    const val FOUND_SECRET = 14
    const val TOLD_ELENA = 15
    const val COMPLETE = 16

    const val JOURNAL = 7352
    const val ETHENEA = 415
    const val HONEY = 416
    const val BROLINE = 417
    const val SAMPLE = 418
    const val TOUCH_PAPER = 419
    const val DISTILLATOR = 420
    const val BIRD_FEED = 422
    const val MOURNER_KEY = 423
    const val PIGEONS = 424
    const val EMPTY_CAGE = 425
    const val PRIEST_TOP = 426
    const val PRIEST_BOTTOM = 428
    const val DOCTORS_GOWN = 430
    const val ROTTEN_APPLE = 1984

    const val JERICO = 366
    const val OMART = 350
    const val KILRON = 349
    const val CHEMIST = 367
    const val SICK_MOURNER = 370
    const val NURSE = 373
    const val GUARD = 368
    const val WIFE = 342
    const val GUIDOR = 343
    const val LATHAS = 364

    const val FEED_CUPBOARD = 2056
    const val OPEN_FEED_CUPBOARD = 2057
    const val GOWN_CUPBOARD = 2062
    const val OPEN_GOWN_CUPBOARD = 2063
    const val TOWER = 2067
    const val STEW = 2043
    const val FENCE = 2068
    const val CRATE = 2064
    const val GUIDOR_DOOR = 2032
    val crateGateIds = setOf(2058, 2060)
    val varrockGateIds = setOf(2050, 2051)

    val feedCupboard = Position(2611, 3326)
    val gownCupboard = Position(2517, 3276)
    val stew = Position(2543, 3332)
    val fence = Position(2541, 3331)
    val crate = Position(2554, 3327, 1)
    val guidorDoor = Position(3282, 3382)
    val eastWall = Position(2559, 3267)
    val westWall = Position(2556, 3267)
    val vials = linkedMapOf(ETHENEA to "ethenea", HONEY to "liquid honey", BROLINE to "sulphuric broline")

    private val progress = QuestProgress(PersistentVarp.BIOHAZARD, COMPLETE, 3)
    private val delivery = (vials.keys + SAMPLE).map { Item(it) }
    private val analysis = delivery + Item(TOUCH_PAPER)

    internal var Player.admittedAsDoctor by Attr.boolean().persist("biohazard_admitted_as_doctor")
    internal var Player.openedCrateGate by Attr.boolean().persist("biohazard_opened_crate_gate")
    internal var Player.admittedAsPriest by Attr.boolean().persist("biohazard_admitted_as_priest")
    internal var Player.searchedByGuard by Attr.boolean().persist("biohazard_searched_by_guard")

    fun stage(player: Player) = progress.stage(player)

    fun rescuedElena(player: Player) = PlagueCity.stage(player) >= PlagueCity.COMPLETE

    internal fun advance(player: Player, from: Int, to: Int): Boolean {
        if (!player.isAlive || stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    internal fun owns(player: Player, id: Int) = player.inventory.contains(id) ||
        player.equipment.contains(id) || player.bank.contains(id)

    internal fun give(player: Player, id: Int): Boolean {
        if (owns(player, id)) return false
        val success = player.inventory.add(Item(id))
        if (!success) player.sendMessage("You need a free inventory space.")
        return success
    }

    internal fun handOverDistillator(player: Player) {
        if (stage(player) != FOUND_DISTILLATOR || !player.inventory.contains(DISTILLATOR)) return
        val toGive = delivery.filterNot { owns(player, it.id) }
        if (player.inventory.computeRemainingSize() + 1 < toGive.size) {
            player.sendMessage("You need room for three vials and a sample.")
            return
        }
        if (advance(player, FOUND_DISTILLATOR, DELIVERED_DISTILLATOR)) {
            player.inventory.remove(Item(DISTILLATOR))
            player.inventory.addAll(toGive)
            player.sendMessage("Elena takes the distillator and gives you the samples.")
        }
    }

    internal fun replaceSamples(player: Player) {
        if (stage(player) !in DELIVERED_DISTILLATOR..SPOKE_TO_CHEMIST) return
        for (item in delivery) {
            if (BiohazardErrand.entries.none { it.vial == item.id && it.hasCorrectVial(player) }) give(player, item.id)
        }
    }

    internal fun wearingDoctorGown(player: Player) = player.equipment[Equipment.CHEST]?.id == DOCTORS_GOWN

    internal fun wearingPriestRobes(player: Player) = player.equipment[Equipment.CHEST]?.id == PRIEST_TOP &&
        player.equipment[Equipment.LEGS]?.id == PRIEST_BOTTOM

    internal fun testSample(player: Player): Boolean {
        if (stage(player) != SPOKE_TO_CHEMIST || !player.admittedAsPriest ||
            !player.inventory.containsAll(analysis)) return false
        if (!advance(player, SPOKE_TO_CHEMIST, FOUND_SECRET)) return false
        player.inventory.removeAll(analysis)
        return true
    }

    internal fun finish(player: Player) {
        if (!player.isAlive || !progress.complete(player, TOLD_ELENA)) return
        player.skill(Skill.THIEVING).experience += 1250.0
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nBiohazard Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, DISTILLATOR))
                plr.sendText("${progress.questPoints} Quest Points", 12150)
                plr.sendText("1,250 Thieving XP", 12151)
                for (id in 12152..12155) plr.sendText("", id)
            }
        })
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val journal = QuestJournalInterface("Biohazard")
        if (stage == 0) {
            journal.addLine("@dbl@I can start by speaking to @dre@Elena @dbl@at her home")
            journal.addLine("@dbl@in @dre@East Ardougne @dbl@after completing Plague City.")
        } else {
            val history = listOf(
                STARTED to "Elena asked me to get her distillator back.",
                SPOKE_TO_JERICO to "Jerico put me in touch with Omart and Kilron.",
                CROSSED_WALL to "I distracted the tower guards and crossed the wall.",
                FOUND_DISTILLATOR to "I retrieved the distillator from the mourners.",
                DELIVERED_DISTILLATOR to "Elena gave me three vials and a sample.",
                FOUND_SECRET to "Guidor tested the sample. There is no plague!",
                TOLD_ELENA to "I reported Guidor's findings to Elena.",
                COMPLETE to "King Lathas admitted the plague was a hoax.")
            history.filter { it.first <= stage }.forEach { journal.addLine("@str@" + it.second) }
            journal.newLine()
            val objective = when (stage) {
                STARTED -> listOf("Speak to Jerico near the East Ardougne chapel.")
                SPOKE_TO_JERICO -> listOf("Find bird feed in Jerico's cupboard and throw it",
                    "onto the watchtower. His pigeons are out back.")
                FED_TOWER -> listOf("Release Jerico's pigeons beside the watchtower.")
                RELEASED_PIGEONS -> listOf("Meet Omart at the south end of the wall.")
                CROSSED_WALL -> listOf("Put a rotten apple in the mourners' stew.")
                SPOILED_STEW -> listOf("Find a gown at Nurse Sarah's, then investigate",
                    "the sick mourner upstairs at headquarters.")
                FOUND_DISTILLATOR -> listOf("Return the distillator to Elena.")
                DELIVERED_DISTILLATOR -> listOf("Ask the Rimmington chemist for touch paper for Guidor.")
                SPOKE_TO_CHEMIST -> listOf("Send the three vials through the chemist's errand boys.",
                    "Collect them at the Dancing Donkey Inn in Varrock.",
                    "See Guidor with the vials, sample and touch paper.",
                    "His wife is only expecting a priest.")
                FOUND_SECRET -> listOf("Tell Elena what Guidor found.")
                TOLD_ELENA -> listOf("Confront King Lathas at East Ardougne Castle.")
                else -> emptyList()
            }
            objective.forEach { journal.addLine("@dbl@$it") }
            if (stage == COMPLETE) journal.addLine("@red@QUEST COMPLETE!")
        }
        player.overlays.open(journal)
    }
}
