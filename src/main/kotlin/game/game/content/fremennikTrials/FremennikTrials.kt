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
                plr.sendText("You have completed the\\nTrials Of The Fremennik Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 150, 3748))
                plr.sendText("3 Quest Points", 12150)
                plr.sendText("2,812.4 XP in ten skills", 12151)
                plr.sendText("Fremennik name:", 12152)
                plr.sendText(name, 12153)
                plr.sendText(if (blade) "Fremennik blade" else "", 12154)
                plr.sendText("", 12155)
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
        val stage = stage(player)
        fun owns(id: Int) = id in player.inventory || id in player.bank || id in player.equipment

        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by speaking to @dre@Chieftain Brundt@dbl@ in the @dre@Fremennik Longhall@dbl@, which is in the town of @dre@Rellekka@dbl@ to the north of @dre@Sinclair Mansion@dbl@.|")
                append("@dbl@To complete the quest I need:|")
                append("@dre@Level 40 Woodcutting|Level 40 Crafting|Level 25 Fletching|")
                append("@dbl@I must also be able to defeat a @dre@level 69 enemy@dbl@ and must not be afraid of @dre@combat without any weapons or armour")
                return@buildString
            }

            if (stage == COMPLETE) {
                append("@str@I made my way to the far north of Kandarin and found the|")
                append("@str@Barbarian hometown of Rellekka. The tribe that live there|")
                append("@str@call themselves the Fremennik, and offered me the chance|")
                append("@str@to join them if I could pass their trials.|")
                append("@str@I managed to persuade seven of the twelve council of|")
                append("@str@elders to vote for me at their next meeting, and became|")
                append("@str@an honorary member of the Fremennik.||")
                append("@red@QUEST COMPLETE!|")
                append("@dbl@They also gave me a new name:|")
                append("@dre@${Fremennik.nameOf(player)}")
                return@buildString
            }

            if (stage < COMPLETE) {
                val votes = Trial.entries.count { hasVote(player, it) }
                append("@str@I spoke to Brundt the Fremennik chieftan, and he told me|@str@that I could join their tribe if I could pass some trials|@str@and get seven of the twelve council members votes.|")
                if (votes == 7) {
                    append("@dbl@I have @dre@seven votes@dbl@! I should go speak to @dre@Brundt@dbl@ again|")
                } else if (votes == 6) {
                    append("@dbl@I have @dre@six@dbl@ votes so far|")
                } else if (votes == 5) {
                    append("@dbl@I have @dre@five@dbl@ votes so far|")
                } else if (votes == 4) {
                    append("@dbl@I have @dre@four@dbl@ votes so far|")
                } else if (votes == 3) {
                    append("@dbl@I have @dre@three@dbl@ votes so far|")
                } else if (votes == 2) {
                    append("@dbl@I have @dre@two@dbl@ votes so far|")
                } else if (votes == 1) {
                    append("@dbl@I have @dre@one@dbl@ vote so far|")
                } else if (votes == 0) {
                    append("@dbl@I don't have any votes yet|")
                    append("@dbl@I should try and find some of the @dre@council members|")
                }
                if (hasVote(player, Trial.SWENSEN)) {
                    append("@str@I now have the Navigator's vote at the council.|")
                } else if (trialStage(player, Trial.SWENSEN) == 1) {
                    append("@dbl@The @dre@Navigator@dbl@ will vote for me if I can pass his trial|")
                    append("@dbl@I need to get from one end of his @dre@maze@dbl@ to the other|")
                } else if (trialStage(player, Trial.SWENSEN) == 0) {
                    append("|")
                }
                if (trialStage(player, Trial.SIGMUND) < 15 && trialStage(player, Trial.SIGMUND) > 0) {
                    append("@dbl@The @dre@Merchant@dbl@ will vote for me if I can pass his trial.|")
                    append("@dbl@Someone in this town has a @dre@rare flower@dbl@ that he wants.|")
                } else {
                    append("|")
                }
                if (trialStage(player, Trial.SIGMUND) == 3) {
                    append("@dbl@The @dre@bard@dbl@ is looking for some @dre@new boots@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 4) {
                    append("@dbl@The @dre@shopkeeper@dbl@ is looking for a @dre@tax reduction@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 5) {
                    append("|@dbl@The @dre@chieftan@dbl@ wants a @dre@map of new hunting grounds@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 6) {
                    append("|@dbl@The @dre@hunter@dbl@ is looking for a @dre@custom bowstring@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 7) {
                    append("|@dbl@The @dre@armourer@dbl@ is looking for a @dre@rare inedible fish@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 8) {
                    append("|@dbl@The @dre@fisherman@dbl@ is looking for a @dre@map of fishing spots@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 9) {
                    append("|@dbl@The @dre@navigator@dbl@ is looking for a @dre@weather forecast@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 10) {
                    append("|@dbl@The @dre@seer@dbl@ is looking for a @dre@warrior to be his bodyguard@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 11) {
                    append("|@dbl@The @dre@warrior@dbl@ is looking for a @dre@champions token@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 12) {
                    append("|@dbl@The @dre@reveller@dbl@ is looking for a @dre@legendary cocktail@dbl@...||")
                } else if (trialStage(player, Trial.SIGMUND) == 13) {
                    append("|@dbl@All @dre@Askeladden@dbl@ wants is @dre@some money@dbl@!||")
                } else {
                    append("|")
                }
                if (trialStage(player, Trial.SIGMUND) < 5 || trialStage(player, Trial.SIGMUND) > 13) {
                    if ((3699..3710).any(::owns)) {
                        append("@dbl@I should use my @dre@trade goods@dbl@ to try and get the @dre@flower|")
                    }
                }
                if (hasVote(player, Trial.SIGMUND)) {
                    append("@str@I now have the Merchant's vote at the council.|")
                } else if (trialStage(player, Trial.SIGMUND) < 15 && trialStage(player, Trial.SIGMUND) > 0) {
                    append("|")
                }
                if (hasVote(player, Trial.SIGLI)) {
                    append("@str@I now have the Hunter's vote at the council.|")
                } else if (trialStage(player, Trial.SIGLI) > 0) {
                    append("@dbl@The @dre@Hunter@dbl@ will vote for me if I can pass his trial.|")
                    append("@dbl@I need to @dre@track and defeat@dbl@ a creature called the @dre@Draugen|")
                } else if (trialStage(player, Trial.SIGLI) == 0) {
                    append("|")
                }
                if (hasVote(player, Trial.PEER)) {
                    append("@str@I now have the Seer's vote at the council|")
                } else if (trialStage(player, Trial.PEER) > 0) {
                    append("@dbl@The @dre@Seer@dbl@ will vote for me if I can pass his trial|")
                    append("@dbl@I need to get from @dre@one side@dbl@ of his house to @dre@the other|")
                } else if (trialStage(player, Trial.PEER) == 0) {
                    append("|")
                }
                if (hasVote(player, Trial.THORVALD)) {
                    append("@str@I now have the Warrior's vote at the council|")
                } else if (trialStage(player, Trial.THORVALD) == 1) {
                    append("@dbl@The @dre@Warrior@dbl@ will vote for me if I can pass his trial|")
                    append("@dbl@I need to fight @dre@Koschei@dbl@ to the @dre@death@dbl@ in @dre@unarmed combat|")
                } else if (trialStage(player, Trial.THORVALD) == 0) {
                    append("|")
                }
                if (hasVote(player, Trial.MANNI)) {
                    append("@str@I now have the Reveller's vote at the council|")
                } else if (trialStage(player, Trial.MANNI) == 1) {
                    append("@dbl@The @dre@Reveller@dbl@ will vote for me if I can pass his trial|")
                    append("@dbl@I need to defeat him in a @dre@drinking contest@dbl@ somehow!|")
                } else if (trialStage(player, Trial.MANNI) == 0) {
                    append("|")
                }
                if (hasVote(player, Trial.OLAF)) {
                    append("@str@I now have the Bard's vote at the council.|")
                } else if (trialStage(player, Trial.OLAF) > 0) {
                    append("@dbl@The @dre@Bard@dbl@ will vote for me if I can pass his trial|")
                    append("@dbl@I must make myself @dre@a lyre@dbl@ and play it in the @dre@longhall|")
                    append("@dbl@First I need to get some @dre@wood@dbl@ from a @dbl@special musical tree|")
                    append("@dbl@Next I need to get some @dre@Golden Wool@dbl@ from a local troll|")
                    append("@dbl@Finally I need to get the @dre@Lake Spirit@dbl@ to @dre@enchant my lyre|")
                    if (owns(3690)) {
                        append("@dbl@Now I have an enchanted @dre@Lyre@dbl@ I should go play it at the @dre@long hall@dbl@ to pass the @dre@Bard's trial|")
                    } else if (owns(3689)) {
                        append("@dbl@Now I have my lyre, I should get it @dre@enchanted@dbl@|")
                    } else if (owns(3693) || owns(3694)) {
                        append("@dbl@I now have some @dre@golden wool@dbl@ to string my lyre|")
                    } else if (owns(3688)) {
                        append("@dbl@Now I have an unstrung lyre, I should get it @dre@strung@dbl@|")
                    } else if (owns(3692)) {
                        append("@dbl@Now I have musical wood, I should @dre@craft@dbl@ it into a @dre@lyre|")
                    }
                } else if (trialStage(player, Trial.OLAF) == 0) {
                    append("|")
                }
            }
        }
        val journal = QuestJournalInterface("The Fremennik Trials")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
