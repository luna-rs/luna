/* Story mechanics adapted from LostCityRS/Content quest_misc at a60809082bc9f8fbdaa00c7b1a1d3fd6134c18fe. */
package game.content.throneOfMiscellania

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.fremennikTrials.FremennikTrials
import game.content.heroesQuest.HeroesQuest
import game.content.questRewards.QuestRewards
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The Miscellania regency, from Vargas's first audience through the peace treaty and regency ceremony.
 *
 * @author lare96
 */
object ThroneOfMiscellania {
    const val VARGAS = 1373
    const val GUARD = 1374
    const val SIGRID = 1359
    const val BRAND = 1371
    const val ASTRID = 1372
    const val GHRIM = 1375
    const val DERRIK = 1376
    const val FLOWER_GIRL = 1378
    const val MIXED_FLOWERS = 2472
    const val BAD_ANTHEM = 3894
    const val GOOD_ANTHEM = 3895
    const val TREATY = 3896
    const val NIB = 3897
    const val PEN = 3898
    const val IRON_BAR = 2351
    const val JOURNAL_BUTTON = 6518

    const val NOT_STARTED = 0
    const val MET_VARGAS = 10
    const val MET_SIGRID = 20
    const val RECOGNITION = 30
    const val NEED_ANTHEM = 40
    const val BRAND_ANTHEM = 50
    const val GHRIM_ANTHEM = 60
    const val GOT_TREATY = 70
    const val NEED_PEN = 80
    const val SIGNED = 90
    const val COMPLETE = 100

    const val REQUIRED_APPROVAL = 96
    const val ACCEPT = "If I may be so bold..."
    const val ASK_NIB = "I have a slightly strange request..."
    const val CORRECT_ANTHEM = "Can you improve this anthem?"
    const val BUY_FLOWERS = "Yes, please."
    val penLogs = setOf(1511, 1521, 1519, 1517, 1515, 1513, 2862)

    private const val TITLE = "Throne of Miscellania"
    private const val INITIAL_APPROVAL = 32
    private const val MAX_APPROVAL = 127
    private val progress = QuestProgress(PersistentVarp.THRONE_OF_MISCELLANIA, COMPLETE, 1)
    internal val rating = PersistentVarp.MISCELLANIA_RATING
    internal val treasury = PersistentVarp.MISCELLANIA_TREASURY
    internal val flags = PersistentVarp.MISCELLANIA_FLAGS
    val subjects = (1379..1384) + (1386..1392)

    fun stage(player: Player): Int = progress.stage(player)

    fun canStart(player: Player): Boolean =
        HeroesQuest.stage(player) == HeroesQuest.COMPLETE &&
            FremennikTrials.stage(player) == FremennikTrials.COMPLETE

    internal fun field(player: Player, varp: PersistentVarp, shift: Int, mask: Int): Int =
        (player.varpManager.getValue(varp) ushr shift) and mask

    internal fun setField(player: Player, varp: PersistentVarp, shift: Int, mask: Int, value: Int) {
        val old = player.varpManager.getValue(varp)
        val next = (old and (mask shl shift).inv()) or ((value and mask) shl shift)
        if (old != next) player.varpManager.setAndSendValue(varp, next)
    }

    fun approval(player: Player): Int = field(player, rating, 18, MAX_APPROVAL)

    fun increaseApproval(player: Player) {
        ManagingMiscellania.update(player)
        setField(player, rating, 18, MAX_APPROVAL, (approval(player) + 1).coerceAtMost(MAX_APPROVAL))
    }

    fun subjectKilled(player: Player) {
        ManagingMiscellania.update(player)
        setField(player, rating, 18, MAX_APPROVAL, (approval(player) - 6).coerceAtLeast(0))
        setField(player, flags, 30, 1, 1)
    }

    internal fun nearby(player: Player, npc: Npc): Boolean =
        player.state == EntityState.ACTIVE && player.isAlive && !player.isLocked &&
            npc.state == EntityState.ACTIVE && npc.isAlive && player.z == npc.z &&
            player.position.isWithinDistance(npc.position, 3)

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    private fun advance(player: Player, next: Int) {
        if (progress.advance(player, next)) refresh(player)
    }

    fun king(player: Player, npc: Npc) {
        val current = stage(player)
        val speech = player.newDialogue()
        when (current) {
            NOT_STARTED -> {
                speech.npc(VARGAS, "Who seeks an audience with the King of Miscellania?")
                    .npc(VARGAS, "A curse has left me unable to rule. I need someone to serve as regent.")
                    .options(ACCEPT, { offerRegency(it, npc) }, "I'm afraid I must decline.", {})
            }
            MET_SIGRID -> speech.npc(VARGAS, "I'll recognise Etceteria when Sigrid changes its insulting anthem.")
                .then { if (nearby(it, npc) && stage(it) == current) advance(it, RECOGNITION) }
            GOT_TREATY -> {
                if (player.inventory.contains(TREATY)) {
                    speech.npc(VARGAS, "I can barely hold a normal pen. Find me one large enough to sign this treaty.")
                        .then {
                            if (nearby(it, npc) && stage(it) == current && it.inventory.remove(TREATY)) {
                                advance(it, NEED_PEN)
                            }
                        }
                } else speech.npc(VARGAS, "Bring me Queen Sigrid's treaty.")
            }
            NEED_PEN -> {
                if (player.inventory.contains(PEN)) {
                    speech.npc(VARGAS, "With this pen I can finally sign the treaty and end our rivalry.")
                        .then {
                            if (nearby(it, npc) && stage(it) == current && it.inventory.remove(PEN)) {
                                advance(it, SIGNED)
                                king(it, npc)
                            }
                        }
                } else speech.npc(VARGAS, "Have you found a pen large enough for me?")
            }
            SIGNED -> {
                ManagingMiscellania.update(player)
                val engaged = MiscellaniaCourtship.engaged(player)
                val enoughApproval = approval(player) >= REQUIRED_APPROVAL
                speech.npc(VARGAS, "How are you getting on?")
                if (engaged && field(player, treasury, 29, 1) == 0) {
                    speech.npc(VARGAS, "I hear ${MiscellaniaCourtship.partnerName(player)} has agreed to marry you.")
                        .onLastOpen {
                            if (nearby(it, npc) && stage(it) == SIGNED) setField(it, treasury, 29, 1, 1)
                        }
                } else if (!engaged) {
                    speech.npc(VARGAS, "Has my child agreed to marry you?")
                        .player("I'm still working on it, Your Majesty.")
                }
                if (!enoughApproval) {
                    speech.npc(VARGAS, "Ghrim says the islanders still need convincing. Try helping them with their work.")
                }
                if (engaged && enoughApproval) {
                    speech.npc(VARGAS, "You have ended the war and earned the people's trust. Ghrim, proceed.")
                        .npc(GHRIM, "I declare you Regent of Miscellania. May you bring prosperity to our kingdom.")
                        .then { finish(it, npc) }
                }
            }
            COMPLETE -> speech.npc(VARGAS, "How fares the kingdom, Regent? Speak to Ghrim if you need advice.")
            else -> speech.npc(VARGAS, "How are the peace talks with Queen Sigrid coming along?")
        }
        speech.openQueued()
    }

    private fun offerRegency(player: Player, npc: Npc) {
        if (!canStart(player)) {
            player.newDialogue().npc(VARGAS, "For this undertaking, first complete Heroes' Quest and The Fremennik Trials.").open()
            return
        }
        player.newDialogue().npc(VARGAS, "Prove your diplomacy by making peace with Queen Sigrid of Etceteria.")
            .npc(VARGAS, "The regent must also be part of the royal family. Win ${MiscellaniaCourtship.partnerName(player)}'s hand.")
            .npc(VARGAS, "Speak to Advisor Ghrim if you need advice.")
            .then {
                if (nearby(it, npc) && canStart(it) && stage(it) == NOT_STARTED) {
                    if (approval(it) < INITIAL_APPROVAL) setField(it, rating, 18, MAX_APPROVAL, INITIAL_APPROVAL)
                    advance(it, MET_VARGAS)
                }
            }.open()
    }

    fun queen(player: Player, npc: Npc, offeredItem: Int? = null) {
        val current = stage(player)
        val speech = player.newDialogue()
        when {
            offeredItem == BAD_ANTHEM || current == BRAND_ANTHEM && player.inventory.contains(BAD_ANTHEM) ->
                speech.npc(SIGRID, "That's the best your bard could do? Bring me a better anthem.")
            current == MET_VARGAS -> speech.npc(SIGRID,
                "We can make peace if King Vargas recognises Etceteria as a sovereign nation.")
                .then { if (nearby(it, npc) && stage(it) == current) advance(it, MET_SIGRID) }
            current == RECOGNITION -> speech.npc(SIGRID,
                "A new anthem? Fine, if you can find someone to compose it.")
                .then { if (nearby(it, npc) && stage(it) == current) advance(it, NEED_ANTHEM) }
            current == GHRIM_ANTHEM && player.inventory.contains(GOOD_ANTHEM) ->
                speech.npc(SIGRID, "This anthem will do nicely. Take this treaty back to King Vargas.")
                    .then {
                        if (nearby(it, npc) && stage(it) == current && exchange(it, GOOD_ANTHEM, TREATY)) {
                            advance(it, GOT_TREATY)
                        }
                    }
            current == GOT_TREATY && !QuestRewards.owns(player, TREATY) ->
                speech.npc(SIGRID, "You lost the treaty? I'll make you another copy.")
                    .then {
                        if (nearby(it, npc) && stage(it) == current && !QuestRewards.owns(it, TREATY)) {
                            QuestRewards.give(it, TREATY)
                        }
                    }
            current >= SIGNED -> speech.npc(SIGRID, "I'm glad our kingdoms are finally at peace.")
            else -> speech.npc(SIGRID, "What news from Miscellania?")
        }
        speech.openQueued()
    }

    fun royal(player: Player, npc: Npc) {
        val current = stage(player)
        if (npc.id == BRAND && (current == NEED_ANTHEM ||
                current in BRAND_ANTHEM..GHRIM_ANTHEM && !hasAnthem(player))) {
            val text = if (current == NEED_ANTHEM) {
                "A new anthem for Etceteria? You've come to the right bard. Here's my composition!"
            } else "You lost my anthem? Luckily, I made plenty of copies."
            player.newDialogue().npc(BRAND, text).then {
                if (nearby(it, npc) && stage(it) == current && !hasAnthem(it) && QuestRewards.give(it, BAD_ANTHEM) &&
                    current == NEED_ANTHEM) {
                    advance(it, BRAND_ANTHEM)
                }
            }.openQueued()
        } else MiscellaniaCourtship.talk(player, npc)
    }

    private fun hasAnthem(player: Player) =
        QuestRewards.owns(player, BAD_ANTHEM) || QuestRewards.owns(player, GOOD_ANTHEM)

    fun advisor(player: Player, npc: Npc) {
        val current = stage(player)
        val speech = player.newDialogue().npc(GHRIM, if (current == COMPLETE) "Greetings, Regent." else "How may I help?")
        if (field(player, flags, 30, 1) == 1) {
            speech.npc(GHRIM, "Harming the people of Miscellania will cost you their support.")
                .onLastOpen { if (nearby(it, npc)) setField(it, flags, 30, 1, 0) }
        }
        val options = mutableListOf(
            DialogueOption(ManagingMiscellania.MANAGE) {
                ManagingMiscellania.discuss(it, npc)
            },
            DialogueOption("How do I manage the kingdom?") {
                ManagingMiscellania.explain(it, npc)
            }
        )
        if (current in BRAND_ANTHEM..GHRIM_ANTHEM && player.inventory.contains(BAD_ANTHEM) &&
            !QuestRewards.owns(player, GOOD_ANTHEM)) {
            options += DialogueOption(CORRECT_ANTHEM) { visitor ->
                visitor.newDialogue().npc(GHRIM, "The prince means well. I've corrected his anthem. Take this to Queen Sigrid.")
                    .then {
                        if (nearby(it, npc) && stage(it) == current && !QuestRewards.owns(it, GOOD_ANTHEM) &&
                            exchange(it, BAD_ANTHEM, GOOD_ANTHEM) && current == BRAND_ANTHEM) {
                            advance(it, GHRIM_ANTHEM)
                        }
                    }.openQueued()
            }
        }
        options += DialogueOption("What should I do next?") {
            val currentStage = stage(it)
            it.newDialogue().npc(GHRIM, if (currentStage == NOT_STARTED) "The King is looking for a regent."
                else nextStep(currentStage)).open()
        }
        speech.options(options).open()
    }

    fun smith(player: Player, npc: Npc) {
        val speech = player.newDialogue().npc(DERRIK, "Can I help you with anything?")
        val anvil = { visitor: Player -> visitor.newDialogue().npc(DERRIK, "Of course you may use the anvil.").open() }
        if (stage(player) == NEED_PEN) {
            speech.options("Can I use your anvil?", anvil, ASK_NIB, { visitor ->
                val request = visitor.newDialogue().npc(DERRIK, "A pen nib the size of a helm? I'll need an iron bar.")
                if (!QuestRewards.owns(visitor, NIB) && !QuestRewards.owns(visitor, PEN) &&
                    visitor.inventory.contains(IRON_BAR)) {
                    request.npc(DERRIK, "That bar will do. Give me a moment.").then {
                        if (nearby(it, npc) && stage(it) == NEED_PEN && !QuestRewards.owns(it, NIB) &&
                            !QuestRewards.owns(it, PEN) && exchange(it, IRON_BAR, NIB)) {
                            it.newDialogue().npc(DERRIK, "One giant nib, ready for a sturdy log.").open()
                        }
                    }
                }
                request.openQueued()
            }, "Nothing, thanks.", {})
        } else speech.options("Can I use your anvil?", anvil, "Nothing, thanks.", {})
        speech.open()
    }

    fun makePen(player: Player, nibSlot: Int, logSlot: Int, log: Int) {
        if (player.inventory[nibSlot]?.id != NIB || player.inventory[logSlot]?.id != log || log !in penLogs) return
        val inventory = player.inventory
        if (inventory.removeFromIndex(nibSlot, Item(NIB)) && inventory.removeFromIndex(logSlot, Item(log))) {
            inventory[logSlot] = Item(PEN)
            player.sendMessage("You fit the nib to the end of the log to make a giant pen.")
        }
    }

    fun flowers(player: Player, npc: Npc) {
        val speech = player.newDialogue().npc(FLOWER_GIRL, "Flowers for sale. Three for 15 coins.")
        if (QuestRewards.canPay(player, 15)) {
            speech.options(BUY_FLOWERS, {
                if (nearby(it, npc) && QuestRewards.give(it, MIXED_FLOWERS, 15)) {
                    if (kotlin.random.Random.nextBoolean()) increaseApproval(it)
                    it.newDialogue().npc(FLOWER_GIRL, "Thank you! Here you go.").open()
                }
            }, "No, thank you.", {})
        } else speech.player("I don't have enough coins.")
        speech.open()
    }

    private fun exchange(player: Player, from: Int, to: Int): Boolean {
        if (!player.inventory.remove(from)) return false
        if (player.inventory.add(Item(to))) return true
        player.inventory.add(Item(from))
        return false
    }

    private fun finish(player: Player, npc: Npc) {
        ManagingMiscellania.update(player)
        if (!nearby(player, npc) || !MiscellaniaCourtship.engaged(player) || approval(player) < REQUIRED_APPROVAL ||
            !progress.complete(player, SIGNED)) return
        ManagingMiscellania.creditQuestBonus(player)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nThrone of Miscellania Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, PEN))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("10,000 coins in the", 12151)
                plr.sendText("royal coffers", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    private fun nextStep(stage: Int): String = when (stage) {
        MET_VARGAS -> "Speak to Queen Sigrid in Etceteria."
        MET_SIGRID -> "Tell King Vargas what Queen Sigrid asks."
        RECOGNITION -> "Tell Queen Sigrid what King Vargas requires."
        NEED_ANTHEM -> "Find a bard to compose a new anthem."
        BRAND_ANTHEM -> "Ask Advisor Ghrim to correct the anthem."
        GHRIM_ANTHEM -> "Show Queen Sigrid the corrected anthem."
        GOT_TREATY -> "Take the treaty to King Vargas."
        NEED_PEN -> "Ask Derrik for help making a giant pen."
        SIGNED -> "Return to King Vargas once the people support you and you are engaged."
        else -> "The two kingdoms are at peace."
    }

    fun journal(player: Player) {
        val stage = stage(player)
        fun marriage() = buildString {
            if (stage < COMPLETE) {
                append("|")
            }

            if (MiscellaniaCourtship.engaged(player)) {
                if (player.appearance.isMale) {
                    append("@str@The Princess agreed to marry me.|")
                } else {
                    append("@str@The Prince agreed to marry me.|")
                }
            } else {
                if (player.appearance.isMale) {
                    append("@dbl@I need to get the @dre@Princess@dbl@ to agree to marry me.|")
                } else {
                    append("@dbl@I need to get the @dre@Prince@dbl@ to agree to marry me.|")
                }
            }
        }
        val text = buildString {
            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest by talking to @dre@King Vargas@dbl@ in|")
                append("@dre@Miscellania@dbl@. To start this quest I need to have completed:|")
                if (HeroesQuest.stage(player) < HeroesQuest.COMPLETE) {
                    append("@dre@Hero's Quest|")
                } else {
                    append("@str@Hero's Quest|")
                }
                if (FremennikTrials.stage(player) < FremennikTrials.COMPLETE) {
                    append("@dre@The Fremennik Trials|")
                } else {
                    append("@str@The Fremennik Trials|")
                }
                append("|")
                append("@dbl@It would be an advantage to have at least one of the|")
                append("@dbl@following skills:|")
                append("@dre@Level 35 Herblore|")
                append("@dre@Level 45 Woodcutting|")
                return@buildString
            }
            append("@str@I offered to become the new ruler of Miscellania.|")
            if (stage == MET_VARGAS) {
                append("|@dbl@I need to negotiate peace with @dre@Etceteria@dbl@.|")
                append(marriage())
                return@buildString
            }
            append("@str@I talked to Queen Sigrid.|")
            if (stage == MET_SIGRID) {
                append("|@dbl@She wants @dre@King Vargas@dbl@ to recognise Etceteria as a|")
                append("@dbl@sovereign nation.|")
                append(marriage())
                return@buildString
            }
            append("@str@She wants King Vargas to recognise Etceteria as a|")
            append("@str@sovereign nation. I talked to King Vargas.|")
            if (stage == RECOGNITION) {
                append("|@dbl@King Vargas will recognise Etceteria if it changes its|")
                append("@dre@national anthem@dbl@.|")
                append(marriage())
                return@buildString
            }
            append("@str@King Vargas will recognise Etceteria if it changes its|")
            append("@str@national anthem. I talked to Queen Sigrid.|")
            if (stage == NEED_ANTHEM) {
                append("|@dbl@I need to find a @dre@bard@dbl@ to compose the anthem.|")
                append(marriage())
                return@buildString
            }
            append("@str@Prince Brand composed an anthem, but it's not very good.|")
            if (stage == BRAND_ANTHEM) {
                append("|@dbl@Maybe I should find someone to correct it.|")
                append(marriage())
                return@buildString
            }
            append("@str@Advisor Ghrim made a better version.|")
            if (stage == GHRIM_ANTHEM) {
                append("|@dbl@I should show the anthem to @dre@Queen Sigrid@dbl@.|")
                append(marriage())
                return@buildString
            }
            append("@str@Queen Sigrid gave me the treaty for the King to sign.|")
            if (stage == GOT_TREATY) {
                append("|@dbl@I should show this to @dre@King Vargas@dbl@.|")
                append(marriage())
                return@buildString
            }
            append("|")
            append("@str@I gave the King the treaty.|")
            if (stage == NEED_PEN) {
                append("|@dbl@The King needs a @dre@large pen@dbl@ to sign the treaty.|")
                append(marriage())
                return@buildString
            }
            append("@str@I gave the King the giant pen, and he signed the treaty.|")
            if (stage == SIGNED) {
                if (approval(player) < REQUIRED_APPROVAL) {
                    append("|@dbl@I need to get the @dre@support@dbl@ of the population.|")
                } else {
                }
                append(marriage())
                return@buildString
            }
            append(marriage())
            append("@str@I got the support of the population.|")
            append("@red@QUEST COMPLETE!")
        }
        val journal = QuestJournalInterface("Throne of Miscellania")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
