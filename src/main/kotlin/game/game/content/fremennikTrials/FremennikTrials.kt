/* Adapted from LostCityRS/Content quest_viking at 65b754f768b79b941b21b2a1eb3b0d1ecae3cdfe. */
package game.content.fremennikTrials

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.npc.spawn.rellekka.Fremennik
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Stores Brundt's council progression and each independently selectable trial in the two revision-377 varps.
 *
 * @author lare96
 */
object FremennikTrials {
    const val BRUNDT = 1294
    const val JOURNAL_BUTTON = 10115
    const val STARTED = 1
    const val COUNCIL_READY = 8
    const val COMPLETE = 10
    const val XP = 2812.4
    const val ASK = "Do you have any quests?"
    const val INTERESTED = "Yes, I am interested."
    const val ACCEPT = "I want to become a Fremennik!"
    const val REPORT = "Report my seven votes."

    /**
     * Trial stage ranges within varp 348 and the final stage of each trial.
     *
     * @author lare96
     */
    enum class Trial(val councillor: String, val shift: Int, val width: Int, val passed: Int) {
        SWENSEN("Swensen the Navigator", 10, 2, 2),
        MANNI("Manni the Reveller", 12, 2, 2),
        SIGLI("Sigli the Huntsman", 14, 2, 3),
        THORVALD("Thorvald the Warrior", 16, 2, 2),
        PEER("Peer the Seer", 18, 2, 3),
        OLAF("Olaf the Bard", 20, 3, 7),
        SIGMUND("Sigmund the Merchant", 23, 4, 15);

        val mask = (1 shl width) - 1
    }

    private val progress = QuestProgress(PersistentVarp.FREMENNIK_TRIALS, COMPLETE, 3)
    private val rewards = listOf(Skill.ATTACK, Skill.DEFENCE, Skill.STRENGTH, Skill.HITPOINTS, Skill.WOODCUTTING,
        Skill.FLETCHING, Skill.FISHING, Skill.CRAFTING, Skill.AGILITY, Skill.THIEVING)

    fun stage(player: Player): Int = progress.stage(player)

    fun active(player: Player): Boolean = stage(player) in STARTED until COMPLETE

    fun trialStage(player: Player, trial: Trial): Int =
        (player.varpManager.getValue(PersistentVarp.FREMENNIK_TRIALS_BITS) ushr trial.shift) and trial.mask

    fun hasVote(player: Player, trial: Trial): Boolean = trialStage(player, trial) == trial.passed

    internal fun bits(player: Player): Int = player.varpManager.getValue(PersistentVarp.FREMENNIK_TRIALS_BITS)

    internal fun updateBits(player: Player, mask: Int, value: Int) {
        player.varpManager.setAndSendValue(PersistentVarp.FREMENNIK_TRIALS_BITS,
            (bits(player) and mask.inv()) or (value and mask))
    }

    internal fun start(player: Player) {
        if (progress.advance(player, STARTED)) refresh(player)
    }

    internal fun advanceTrial(player: Player, trial: Trial, expected: Int, next: Int): Boolean {
        if (expected >= next) return false
        return changeTrial(player, trial, expected, next)
    }

    internal fun changeTrial(player: Player, trial: Trial, expected: Int, next: Int): Boolean {
        if (!active(player) || expected == trial.passed || next !in 0..trial.passed ||
            trialStage(player, trial) != expected) return false
        updateBits(player, trial.mask shl trial.shift, next shl trial.shift)
        if (next == trial.passed) {
            progress.advance(player, STARTED + Trial.entries.count { hasVote(player, it) })
        }
        return true
    }

    private fun finish(player: Player) {
        if (!player.isAlive || !Trial.entries.all { hasVote(player, it) } || stage(player) != COUNCIL_READY) return
        val blade = WarriorTrial.won(player)
        if (blade && !player.inventory.hasSpaceFor(Item(WarriorTrial.BLADE))) {
            player.sendMessage("You need a free inventory space to receive your Fremennik blade.")
            return
        }
        if (!progress.complete(player, COUNCIL_READY)) return
        val name = Fremennik.grantName(player)
        for (skill in rewards) player.skill(skill).let { it.experience += XP }
        if (blade) player.inventory.add(WarriorTrial.BLADE)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.sendMessage("Brundt welcomes you into the Fremennik. Your Fremennik name is $name.")
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed The\\nFremennik Trials!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 150, 3748))
                plr.sendText("3 Quest Points", 12150)
                plr.sendText("2,812.4 XP in ten skills", 12151)
                plr.sendText("Fremennik name: $name", 12152)
                plr.sendText(if (blade) "Fremennik blade" else "", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    internal fun talkToBrundt(player: Player) {
        val dialogue = player.newDialogue()
        when (stage(player)) {
            0 -> dialogue.npc(BRUNDT, "Greetings, outerlander!")
                .options(ASK, ::offer, "What is this place?", { it.newDialogue()
                    .npc(BRUNDT, "This is Rellekka, homeland of the Fremennik.")
                    .options(ASK, ::offer, "Farewell.", { p -> p.overlays.closeWindows() }).open() }).open()
            COMPLETE -> dialogue.npc(BRUNDT, "Well met, ${Fremennik.nameOf(player)}.",
                "May your travels bring honour to the Fremennik!").open()
            COUNCIL_READY -> dialogue.npc(BRUNDT, "Greetings again, outerlander.",
                "How have you fared with our council of elders?")
                .options(REPORT, { it.newDialogue()
                    .player("Seven members of the council have agreed to vote for me.")
                    .npc(BRUNDT, "I have been following your trials with interest.",
                        "Let me be the first to welcome you into the Fremennik!")
                    .then(::finish).open() }, "Farewell.", { it.overlays.closeWindows() }).open()
            else -> {
                dialogue.npc(BRUNDT, "You have ${stage(player) - 1} of the seven votes you need.",
                    "Try asking Askeladden if you need help with the trials.")
                MerchantTrial.option(player, BRUNDT)?.let {
                    dialogue.options(listOf(it, DialogueOption("Farewell.") { p -> p.overlays.closeWindows() }))
                }
                dialogue.open()
            }
        }
    }

    private fun offer(player: Player) {
        player.newDialogue().player(ASK)
            .npc(BRUNDT, "There is a way to earn a place among the Fremennik.")
            .options(INTERESTED, { it.newDialogue()
                .npc(BRUNDT, "Speak to our council of twelve elders.",
                    "You'll need seven of them to vote in your favour.")
                .npc(BRUNDT, "Each elder decides what you must do to earn their vote.",
                    "Shall I tell the tribe of your intentions?")
                .options(ACCEPT, { candidate ->
                    start(candidate)
                    candidate.newDialogue().npc(BRUNDT, "Then seek the elders around the village.",
                        "May you find a welcome among us.").open()
                }, "I don't want to become a Fremennik.", { p -> p.overlays.closeWindows() }).open()
            }, "No, I'm not interested.", { it.overlays.closeWindows() }).open()
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    fun journal(player: Player) {
        val journal = QuestJournalInterface("The Fremennik Trials")
        when (stage(player)) {
            0 -> {
                journal.addLine("@dbl@I can start this quest by speaking to @dre@Brundt the Chieftain@dbl@")
                journal.addLine("@dbl@in the longhall in @dre@Rellekka@dbl@.")
                journal.newLine()
                journal.addLine("@dbl@Making a lyre requires 40 Woodcutting, 40 Crafting")
                journal.addLine("@dbl@and 25 Fletching. The trials also involve combat.")
            }
            COMPLETE -> {
                journal.addLine("@str@I earned seven council votes and became a Fremennik.")
                journal.addLine("@dbl@My Fremennik name is @dre@${Fremennik.nameOf(player)}@dbl@.")
                journal.newLine()
                journal.addLine("@red@QUEST COMPLETE!")
            }
            else -> {
                journal.addLine("@str@Brundt told me I need seven votes from the council.")
                journal.addLine("@dbl@I have ${stage(player) - 1} of the seven votes.")
                journal.newLine()
                for (trial in Trial.entries) {
                    journal.addLine(if (hasVote(player, trial)) "@str@${trial.councillor} will vote for me."
                        else "@dbl@I still need ${trial.councillor}'s vote.")
                }
                MerchantTrial.hint(player)?.let { journal.newLine(); journal.addLine("@dbl@$it") }
                if (stage(player) == COUNCIL_READY) {
                    journal.newLine()
                    journal.addLine("@dbl@I should tell @dre@Brundt@dbl@ that I have seven votes.")
                }
            }
        }
        player.overlays.open(journal)
    }
}
