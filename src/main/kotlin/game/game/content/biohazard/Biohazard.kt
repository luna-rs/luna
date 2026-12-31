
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
                plr.sendText("Full West Ardougne Access", 12152)
                plr.sendText("Full Training Camp Access", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by speaking to @dre@Elena @dbl@who is in @dre@East|@dre@Ardougne")
                return@buildString
            }
            append("@str@I've spoken to Elena, the Mourners stole her distillator|")
            if (stage > STARTED) {
                append("|@str@I've spoken to Jerico about getting into West Ardougne|")
            } else if (stage == STARTED) {
                append("|@dbl@I need to talk to @dre@Jerico @dbl@about getting over the wall and|@dbl@into @dre@West Ardougne")
            }

            if (stage == SPOKE_TO_JERICO) {
                append("|@dre@Omart @dbl@will be able to get me over the wall")
                append("|@dbl@He's waiting at the @dre@South @dbl@end of the wall")
            }

            if (stage == FED_TOWER) {
                append("|@dbl@I've chucked some birdfeed onto the Watch Tower")
            }

            if (stage == RELEASED_PIGEONS) {
                append("|@dbl@The Watch Tower is now surrounded by flapping pigeons!")
                append("|@dbl@Maybe I can sneak over the wall while the mourners are|@dbl@distracted")
            }

            if (stage >= CROSSED_WALL) {
                append("|@str@I've crossed the wall into West Ardougne")
                append("|@str@Omart and Kilron will stay to help me out again|")
                if (stage < FOUND_DISTILLATOR) {
                    append("|@dbl@Somewhere in this city is @dre@Elena's distillator @dbl@- I must find|@dbl@it and return it to her|")
                }
            }

            if (stage == SPOILED_STEW) {
                append("|@dbl@I have rather unkindly poisoned the mourners' stew by|@dbl@putting rotten apples into it!")
                append("|@dbl@At least the mourners aren't very nice people, so I don't|@dbl@feel bad about this")
            }

            if (stage > FOUND_DISTILLATOR) {
                append("|@str@I've found Elena's Distillator and returned it to her|")
            } else if (stage == FOUND_DISTILLATOR) {
                append("|@str@I managed to find Elena's distillator")
                if (player.inventory.contains(DISTILLATOR)) {
                    append("|@dbl@Now I can return the @dre@distillator @dbl@to @dre@Elena")
                } else {
                    append("|@dbl@I seem to have mislaid the @dre@distillator")
                    append("|@dbl@I had better try to find another, or @dre@Elena @dbl@will be upset")
                }
            }

            if (stage > DELIVERED_DISTILLATOR) {
                append("|@str@Elena gave me some chemicals to take to Guidor|")
            } else if (stage == DELIVERED_DISTILLATOR) {
                append("|@dbl@Elena's asked me to take the following items to @dre@Guidor @dbl@who|@dbl@lives in @dre@Varrock")
                append("|@dre@Plague Sample @dbl@from @dre@Elena")
                if (player.inventory.contains(SAMPLE)) {
                    append("|@str@Elena gave me the Plague Sample")
                }
                append("|@dre@Liquid Honey")
                if (player.inventory.contains(HONEY)) {
                    append("|@str@I have the Liquid Honey")
                }
                append("|@dre@Sulphuric Broline")
                if (player.inventory.contains(BROLINE)) {
                    append("|@str@I have the Sulphuric Broline")
                }
                append("|@dre@Ethenea")
                if (player.inventory.contains(ETHENEA)) {
                    append("|@str@I have the Ethenea")
                }
                append("|@dre@Touch Paper @dbl@from the @dre@Chemist @dbl@in @dre@Rimmington")
            }

            if (stage > SPOKE_TO_CHEMIST) {
                append("|@str@I've given all the items to Guidor|")
            } else if (stage == SPOKE_TO_CHEMIST) {
                append("|@dbl@The Varrock guards are out looking for someone carrying|@dbl@suspicious materials. I must smuggle the items to @dre@Guidor|@dbl@secretly")
            }

            if (stage == FOUND_SECRET) {
                append("|@dre@Guidor's @dbl@findings were very interesting")
                append("|@dbl@Apparently there is no @dre@Plague@dbl@!")
                append("|@dbl@I should see what Elena thinks of this")
            }

            if (stage == TOLD_ELENA) {
                append("|@str@I've told Elena Guidor's findings, she was horrified!|")
                append("|@dbl@I need to confront the @dre@King of East Ardougne")
            }

            if (stage == COMPLETE) {
                append("|@str@I've spoken to King Lathas, he admits the Plague was fake!|")
                append("|@str@I have been given permission to use the Royal Training|@str@Gounds which are located North West of Ardougne|")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("Biohazard")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
