package game.content.recruitmentDrive

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.blackKnightsFortress.BlackKnightsFortress
import game.content.druidicRitual.DruidicRitual
import game.content.makeover.MakeoverMage
import game.content.respawn.RespawnPoint.faladorRespawn
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Sir Amik's nomination, the Temple Knight examinations and Sir Tiffy's commission.
 *
 * @author lare96
 */
object RecruitmentDrive {
    const val JOURNAL = 8964
    const val TIFFY = 2290
    const val REFERRED = 1
    const val TESTING = 2
    const val PASSED = 3
    const val COMPLETE = 4
    const val ACCEPT = "Put my name forward."
    const val START = "I'm ready for the tests."
    const val REPORT = "How did I do?"
    const val RECRUIT = "What about my recruitment?"
    const val VOUCHER = 5606
    val park = Position(2997, 3374)
    private const val MALE_AT_START = 1 shl 23
    private val progress = QuestProgress(PersistentVarp.RECRUITMENT_DRIVE, COMPLETE, 1, stageMask = 7)

    fun stage(p: Player) = progress.stage(p)

    fun qualified(p: Player) = BlackKnightsFortress.stage(p) == BlackKnightsFortress.COMPLETE &&
        DruidicRitual.stage(p) == DruidicRitual.COMPLETE

    fun refresh(p: Player) {
        val colour = when (stage(p)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        p.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    fun amik(p: Player, npc: Npc) {
        val talk = p.newDialogue()
        when {
            stage(p) == COMPLETE -> talk.npc(npc.id, "I hear you've earned your place. You've done Falador proud.")
            stage(p) > 0 -> talk.npc(npc.id, "Your contact is Sir Tiffy Cashien in Falador Park.")
            !qualified(p) -> talk.npc(npc.id, "The druids need help at their circle in Taverley. Prove yourself there first.")
            else -> talk.npc(npc.id, "You dealt with the Black Knights discreetly. I know a secret order that needs people like you.")
                .options(ACCEPT, {
                    if (stage(it) == 0 && qualified(it) && it.position.isWithinDistance(npc.position, 8)) {
                        if (it.appearance.isMale) it.varpManager.setValue(PersistentVarp.RECRUITMENT_DRIVE, MALE_AT_START)
                        progress.advance(it, REFERRED)
                        refresh(it)
                        it.sendMessage("Sir Amik sends you to Sir Tiffy Cashien in Falador Park.")
                    }
                }, "Perhaps another time.", {})
        }
        talk.open()
    }

    fun tiffy(p: Player) {
        if (stage(p) == PASSED) {
            p.newDialogue().npc(TIFFY, "Five tests passed! Your place among the Temple Knights is assured.")
                .options(REPORT, { finish(it) }, "I'll come back later.", {}).open()
            return
        }
        p.newDialogue().npc(TIFFY, "Sir Amik's candidate! Five trials await you. Bank everything first, even your equipment.")
            .npc(TIFFY, "Bring only your wits. No man can defeat Sir Leye. The Make-over Mage lives south-west of here.")
            .options(START, {
                if (stage(it) !in REFERRED..TESTING || !it.position.isWithinDistance(park, 8) ||
                    it.dynamicMap != null || !it.isAlive || !qualified(it)) return@options
                if (it.inventory.size() != 0 || it.equipment.size() != 0) {
                    it.sendMessage("Bank all your possessions, including worn equipment, before the tests.")
                    return@options
                }
                if (stage(it) == REFERRED) progress.advance(it, TESTING)
                if (stage(it) == TESTING) TrialSession.begin(it)
            }, "I'll come back later.", {}).open()
    }

    fun passed(p: Player) {
        val session = TrialSession.current(p) ?: return
        if (session.index != 4 || !session.passed) return
        if (stage(p) == TESTING && progress.advance(p, PASSED)) {
            p.sendMessage("You've passed all five trials. Speak to Sir Tiffy for your commission.")
        }
    }

    private fun finish(p: Player) {
        if (stage(p) != PASSED || !p.position.isWithinDistance(park, 8) || p.dynamicMap != null) return
        val refund = (p.varpManager.getValue(PersistentVarp.RECRUITMENT_DRIVE) and MALE_AT_START != 0) &&
            p.appearance.isFemale
        val reward = mutableListOf(Item(5574))
        if (refund) reward.addAll(listOf(Item(VOUCHER), Item(995, MakeoverMage.FEE)))
        if (!p.inventory.hasSpaceForAll(reward) ||
            refund && p.inventory.computeAmountForId(995) > Int.MAX_VALUE - MakeoverMage.FEE) {
            p.sendMessage("Make room for your rewards and speak to Sir Tiffy again.")
            return
        }
        if (!progress.complete(p, PASSED)) return
        reward.forEach { check(p.inventory.add(it)) }
        for (skill in listOf(Skill.PRAYER, Skill.HERBLORE, Skill.AGILITY)) p.skill(skill).experience += 1000.0
        p.faladorRespawn = true
        refresh(p)
        p.playJingle(Jingles.QUEST_COMPLETE_1)
        p.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed\\nRecruitment Drive!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 220, 5574))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("1,000 Prayer, Agility and Herblore XP", 12151)
                plr.sendText("Gaze of Saradomin", 12152)
                plr.sendText("Initiate helm and armoury access", 12153)
                plr.sendText(if (refund) "3,000 coins and a makeover voucher" else "", 12154)
                plr.sendText("", 12155)
            }
        })
    }

    fun journal(p: Player) {
        val book = QuestJournalInterface("Recruitment Drive")
        val session = p.controllers.primary as? TrialSession
        val lines = when {
            stage(p) == 0 -> listOf("Speak to @dre@Sir Amik Varze@dbl@ upstairs at Falador Castle.",
                if (BlackKnightsFortress.stage(p) == BlackKnightsFortress.COMPLETE)
                    "@str@Black Knights' Fortress" else "@dre@Complete Black Knights' Fortress.",
                if (DruidicRitual.stage(p) == DruidicRitual.COMPLETE)
                    "@str@Druidic Ritual" else "@dre@Complete Druidic Ritual.")
            session != null -> listOf("I have passed ${session.index} of five trials.",
                "My examiner is @dre@${session.room.nameText}@dbl@.",
                "I can leave by the portal to start a fresh attempt.")
            stage(p) == PASSED -> listOf("@str@I passed all five trials.", "I should report to Sir Tiffy in Falador Park.")
            stage(p) == COMPLETE -> listOf("@str@I joined the Temple Knights.", "@red@QUEST COMPLETE!",
                "1 Quest Point", "1,000 Prayer, Herblore and Agility XP",
                "Initiate helm and access to Sir Tiffy's armoury.", "Sir Tiffy can change my respawn point.")
            else -> listOf("@str@Sir Amik recommended me for the Temple Knights.",
                "Meet @dre@Sir Tiffy Cashien@dbl@ in Falador Park.",
                "I need empty hands, equipment and inventory.",
                "No man can defeat Sir Leye. I may need a makeover.")
        }
        lines.forEach(book::addLine)
        p.overlays.open(book)
    }
}
