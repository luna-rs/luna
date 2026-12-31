/* Mechanics adapted from LostCityRS/Content quest_blackarmgang at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.shieldOfArrav

import api.predef.ext.playJingle
import game.content.knightsSword.KnightsSword
import game.content.knightsSword.KnightsSwordDialogue
import game.content.questRewards.QuestRewards.owns
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import api.quest.QuestProgress
import game.obj.entrances.Entrances
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.`object`.GameObject
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The two native Shield of Arrav stories, with shared museum and royal handovers.
 *
 * @author lare96
 */
object ShieldOfArrav {
    const val RELDO = 647
    const val RELDO_PORTRAIT = 2661
    const val BARAEK = 547
    const val TRAMP = 641
    const val KATRINE = 642
    const val STRAVEN = 644
    const val JONNY = 645
    const val CURATOR = 646
    const val ROALD = 648
    const val BOOKCASE = 2402
    const val PHOENIX_CHEST = 2403
    const val PHOENIX_CHEST_OPEN = 2404
    const val BLACK_ARM_CUPBOARD = 2400
    const val BLACK_ARM_CUPBOARD_OPEN = 2401
    const val WEAPONS_STORE_DOOR = 2398
    const val BOOK = 757
    const val STORE_KEY = 759
    const val REPORT = 761
    const val PHOENIX_HALF = 763
    const val BLACK_ARM_HALF = 765
    const val CROSSBOW = 767
    const val CERTIFICATE = 769
    const val COINS = 995
    const val JOURNAL_BUTTON = 7345
    const val READ_BOOK = 2
    const val ASKED_RELDO = 3
    const val PAID_BARAEK = 4
    const val ASSIGNED_REPORT = 8
    const val PHOENIX_JOINED = 9
    const val PHOENIX_COMPLETE = 10
    const val ASSIGNED_CROSSBOWS = 2
    const val BLACK_ARM_JOINED = 3
    const val BLACK_ARM_COMPLETE = 4
    const val ASK_QUEST = "I'm looking for a quest."
    const val ASK_GANG = "Do you know where the Phoenix Gang is?"
    const val PAY_BARAEK = "I'll pay 20 coins."
    const val JOIN_PHOENIX = "I'd like to join the Phoenix Gang."
    const val FIND_ALLEY = "What's down the alley?"
    const val JOIN_BLACK_ARM = "I'd like to join the Black Arm Gang."
    const val BRIBE = 20
    private const val REWARD = 600
    private val phoenix = QuestProgress(PersistentVarp.SHIELD_OF_ARRAV_PHOENIX, PHOENIX_COMPLETE, 1)
    private val blackArm = QuestProgress(PersistentVarp.SHIELD_OF_ARRAV_BLACK_ARM, BLACK_ARM_COMPLETE, 1)

    fun phoenixStage(player: Player): Int = phoenix.stage(player)

    fun blackArmStage(player: Player): Int = blackArm.stage(player)

    fun completed(player: Player): Boolean =
        phoenixStage(player) == PHOENIX_COMPLETE || blackArmStage(player) == BLACK_ARM_COMPLETE

    fun refresh(player: Player) {
        val colour = when {
            completed(player) -> 0x00ff00
            phoenixStage(player) > 0 || blackArmStage(player) > 0 -> 0xffff00
            else -> 0xff0000
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    private fun advance(player: Player, progress: QuestProgress, from: Int, to: Int) {
        if (progress.stage(player) == from && progress.advance(player, to)) refresh(player)
    }

    private fun nearby(player: Player, npc: Npc): Boolean =
        player.isAlive && !player.isLocked && npc.state == EntityState.ACTIVE &&
            npc.isAlive && player.z == npc.z && player.position.isWithinDistance(npc.position, 3)

    fun reldo(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        val seekingImcando = KnightsSword.stage(player) == KnightsSword.STARTED
        val options = mutableListOf<DialogueOption>()
        val askAboutImcando = DialogueOption(KnightsSwordDialogue.ASK_IMCANDO) {
            if (nearby(it, npc)) KnightsSwordDialogue.imcando(it, RELDO_PORTRAIT)
        }
        val askAboutGang = DialogueOption(ASK_GANG) {
            it.newDialogue().npc(RELDO_PORTRAIT, "I don't know where the thieves went.",
                "Ask Baraek, the fur trader in the market.")
                .then { reader -> if (nearby(reader, npc)) advance(reader, phoenix, READ_BOOK, ASKED_RELDO) }
                .open()
        }
        when (phoenixStage(player)) {
            0 -> {
                dialogue.npc(RELDO_PORTRAIT, "Can I help you find something?")
                options += DialogueOption(ASK_QUEST) {
                    it.newDialogue().npc(RELDO_PORTRAIT, "Try the book about the Shield of Arrav.",
                        "One of the cases along the west wall should hold it.")
                        .then { reader -> if (nearby(reader, npc)) advance(reader, phoenix, 0, 1) }.open()
                }
                options += DialogueOption("Just looking.") {}
            }
            1 -> dialogue.npc(RELDO_PORTRAIT, "Look in the bookcase along the west wall.")
            READ_BOOK -> {
                if (seekingImcando) {
                    dialogue.npc(RELDO_PORTRAIT, "Can I help you find something?")
                    options += askAboutGang
                } else {
                    dialogue.npc(RELDO_PORTRAIT, "I don't know where the thieves went.",
                        "Ask Baraek, the fur trader in the market.")
                        .then { if (nearby(it, npc)) advance(it, phoenix, READ_BOOK, ASKED_RELDO) }
                }
            }
            else -> dialogue.npc(RELDO_PORTRAIT, "Baraek may know more about the Phoenix Gang.")
        }
        if (seekingImcando) {
            if (options.isEmpty()) options += DialogueOption("That's all, thanks.") {}
            options.add(0, askAboutImcando)
        }
        if (game.content.lostTribe.LostTribe.stage(player) == 5) {
            if (options.isEmpty()) options += DialogueOption("That's all, thanks.") {}
            options.add(0, DialogueOption(game.content.lostTribe.TribeDialogue.RELDO_TOPIC) {
                game.content.lostTribe.TribeDialogue.reldo(it)
            })
        }
        if (options.isNotEmpty()) dialogue.options(options)
        dialogue.open()
    }

    fun searchBookcase(player: Player) {
        if (phoenixStage(player) == 1 && !owns(player, BOOK)) {
            if (player.inventory.add(BOOK)) player.sendMessage("You find a book about the Shield of Arrav.")
            else player.sendMessage("You need room for the book.")
        } else player.sendMessage("The bookcase holds a collection of old books.")
    }

    fun readBook(player: Player) {
        val journal = QuestJournalInterface("The Shield of Arrav")
        journal.addText("The Shield of Arrav||by A. R. Wright||||Arrav is probably the best known hero of the 4th age. Many legends are told of his heroics. One surviving artefact from the 4th age is a fabulous|shield.||This shield is believed to have once belonged to Arrav and is now indeed known as the Shield of Arrav. For over 150 years it was the prize piece in the royal museum of Varrock.")
        journal.newLine()
        journal.addText("However, in the year 143 of the fifth age a gang of thieves called the Phoenix Gang broke into the museum and stole the shield in a daring raid. As a result, the current ruler, King Roald, put a 1200 gold bounty (a massive sum of money in those days) on the return of the shield, hoping that one of the culprits would betray his fellows out of greed.")
        journal.newLine()
        journal.addText("This tactic did not work however, and the thieves who stole the shield have since gone on to become the most powerful crime gang in Varrock, despite making an enemy of the Royal Family many years ago.|||The reward for the return of the shield still stands.")
        advance(player, phoenix, 1, READ_BOOK)
        player.overlays.open(journal)
    }

    fun baraek(player: Player, npc: Npc) {
        val dialogue = player.newDialogue().npc(BARAEK, "Interested in buying or selling furs?")
        if (phoenixStage(player) == ASKED_RELDO && blackArmStage(player) < BLACK_ARM_JOINED) {
            dialogue.options(ASK_GANG, {
                it.newDialogue().npc(BARAEK, "That information could get me into trouble. It will cost you $BRIBE coins.")
                    .options(PAY_BARAEK, { buyer ->
                        if (nearby(buyer, npc) && phoenixStage(buyer) == ASKED_RELDO) {
                            if (buyer.inventory.remove(Item(COINS, BRIBE))) {
                                advance(buyer, phoenix, ASKED_RELDO, PAID_BARAEK)
                                buyer.newDialogue().npc(BARAEK, "Look for the VTAM Corporation down the ladder",
                                    "in the alley east of the Blue Moon Inn.").open()
                            } else buyer.newDialogue().npc(BARAEK, "Come back when you have $BRIBE coins.").open()
                        }
                    }, "I'll keep my money.", {}).open()
            }, "No, thanks.", {})
        }
        dialogue.open()
    }

    fun tramp(player: Player, npc: Npc) {
        player.newDialogue().npc(TRAMP, "Can you spare a moment?")
            .options(FIND_ALLEY, {
                it.newDialogue().npc(TRAMP, "The Black Arm Gang keeps its headquarters down there.",
                    "Speak to Katrine if you're looking for work.")
                    .then { listener ->
                        if (nearby(listener, npc) && phoenixStage(listener) < PHOENIX_JOINED) {
                            advance(listener, blackArm, 0, 1)
                        }
                    }.open()
            }, "I've got to go.", {}).open()
    }

    fun katrine(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        when {
            phoenixStage(player) >= PHOENIX_JOINED -> dialogue.npc(KATRINE, "The Phoenix Gang isn't welcome here.")
            blackArmStage(player) == 1 -> dialogue.npc(KATRINE, "What do you want from the Black Arm Gang?")
                .options(JOIN_BLACK_ARM, {
                    it.newDialogue().npc(KATRINE, "Steal two Phoenix crossbows from their weapons store.",
                        "Bring them to me and I'll know you can be trusted.")
                        .then { recruit ->
                            if (nearby(recruit, npc) && phoenixStage(recruit) < PHOENIX_JOINED) {
                                advance(recruit, blackArm, 1, ASSIGNED_CROSSBOWS)
                            }
                        }.open()
                }, "Nothing.", {})
            blackArmStage(player) == ASSIGNED_CROSSBOWS -> {
                if (player.inventory.computeAmountForId(CROSSBOW) >= 2) {
                    dialogue.npc(KATRINE, "Two Phoenix crossbows. Well done. Welcome to the Black Arm Gang.")
                        .then {
                            if (nearby(it, npc) && blackArmStage(it) == ASSIGNED_CROSSBOWS &&
                                phoenixStage(it) < PHOENIX_JOINED && it.inventory.remove(Item(CROSSBOW, 2))) {
                                advance(it, blackArm, ASSIGNED_CROSSBOWS, BLACK_ARM_JOINED)
                            }
                        }
                } else dialogue.npc(KATRINE, "I still need two crossbows from the Phoenix weapons store.")
            }
            blackArmStage(player) >= BLACK_ARM_JOINED -> dialogue.npc(KATRINE, "Good to see you again.")
            else -> dialogue.npc(KATRINE, "Who sent you?")
        }
        dialogue.open()
    }

    fun straven(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        when {
            blackArmStage(player) >= BLACK_ARM_JOINED -> dialogue.npc(STRAVEN, "The Black Arm Gang isn't welcome here.")
            phoenixStage(player) == PAID_BARAEK -> dialogue.npc(STRAVEN, "This is the VTAM Corporation. What do you want?")
                .options(JOIN_PHOENIX, {
                    it.newDialogue().npc(STRAVEN, "Prove your loyalty first. Jonny the Beard is at the Blue Moon Inn.",
                        "Defeat him and bring me his intelligence report.")
                        .then { recruit ->
                            if (nearby(recruit, npc) && blackArmStage(recruit) < BLACK_ARM_JOINED) {
                                advance(recruit, phoenix, PAID_BARAEK, ASSIGNED_REPORT)
                            }
                        }.open()
                }, "Wrong place. Sorry.", {})
            phoenixStage(player) == ASSIGNED_REPORT -> {
                if (player.inventory.contains(REPORT)) {
                    dialogue.npc(STRAVEN, "That's the report I wanted. Welcome to the Phoenix Gang.",
                        "Take this key to our weapons store.")
                        .then {
                            if (nearby(it, npc) && phoenixStage(it) == ASSIGNED_REPORT &&
                                blackArmStage(it) < BLACK_ARM_JOINED && it.inventory.remove(REPORT)) {
                                it.inventory.add(STORE_KEY)
                                advance(it, phoenix, ASSIGNED_REPORT, PHOENIX_JOINED)
                            }
                        }
                } else dialogue.npc(STRAVEN, "Jonny should be in the Blue Moon Inn. Bring back his report.")
            }
            phoenixStage(player) >= PHOENIX_JOINED -> {
                dialogue.npc(STRAVEN, "Welcome back to headquarters.")
                if (!owns(player, STORE_KEY)) {
                    dialogue.then {
                        if (nearby(it, npc) && !owns(it, STORE_KEY)) it.inventory.add(STORE_KEY)
                    }
                }
            }
            else -> dialogue.npc(STRAVEN, "Only authorised VTAM personnel are allowed here.")
        }
        dialogue.open()
    }

    fun open(objectAtTile: GameObject, openId: Int) {
        Entrances.replace(objectAtTile, openId, 20)
    }

    fun searchHalf(player: Player, phoenixSide: Boolean) {
        val id = if (phoenixSide) PHOENIX_HALF else BLACK_ARM_HALF
        val joined = if (phoenixSide) phoenixStage(player) == PHOENIX_JOINED
                     else blackArmStage(player) == BLACK_ARM_JOINED
        if (!joined || owns(player, id) || owns(player, CERTIFICATE)) {
            player.sendMessage("You find nothing else of interest.")
        } else if (player.inventory.add(id)) player.sendMessage("You find half of the Shield of Arrav.")
        else player.sendMessage("You need room for the broken shield.")
    }

    fun curator(player: Player, npc: Npc) {
        val dialogue = player.newDialogue().npc(CURATOR, "Welcome to the Varrock Museum.")
        if (player.inventory.containsAll(PHOENIX_HALF, BLACK_ARM_HALF) && joined(player)) {
            dialogue.npc(CURATOR, "These pieces fit together. You found Arrav's shield!",
                "I'll write a certificate for you and one for the person who helped you.")
                .then {
                    if (nearby(it, npc) && joined(it) && it.inventory.containsAll(PHOENIX_HALF, BLACK_ARM_HALF) &&
                        !owns(it, CERTIFICATE)) {
                        it.inventory.remove(PHOENIX_HALF)
                        it.inventory.remove(BLACK_ARM_HALF)
                        it.inventory.add(Item(CERTIFICATE, 2))
                        it.sendMessage("The curator gives you two certificates. The king will honour them.")
                    }
                }
        } else if (player.inventory.contains(PHOENIX_HALF) || player.inventory.contains(BLACK_ARM_HALF)) {
            dialogue.npc(CURATOR, "That looks like part of an old shield. Can you find the other half?")
        }
        dialogue.open()
    }

    private fun joined(player: Player): Boolean =
        !completed(player) && (phoenixStage(player) == PHOENIX_JOINED || blackArmStage(player) == BLACK_ARM_JOINED)

    fun roald(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        when {
            completed(player) -> dialogue.npc(ROALD, "You've already claimed your share of the reward.")
            joined(player) && player.inventory.contains(CERTIFICATE) ->
                dialogue.npc(ROALD, "My father offered a reward for that shield.",
                    "The certificate entitles you to 600 coins.")
                    .then { finish(it, npc) }
            else -> dialogue.npc(ROALD, "The museum curator can verify the Shield of Arrav if you find it.")
        }
        dialogue.open()
    }

    private fun finish(player: Player, npc: Npc) {
        if (!nearby(player, npc) || !joined(player) || !player.inventory.contains(CERTIFICATE)) return
        val reward = Item(COINS, REWARD)
        val certificate = player.inventory[player.inventory.computeIndexForId(CERTIFICATE)] ?: return
        if (player.inventory.computeAmountForId(COINS) > Int.MAX_VALUE - REWARD ||
            (certificate.amount > 1 && !player.inventory.hasSpaceFor(reward))) {
            player.sendMessage("You need room to carry the reward.")
            return
        }
        val changed = if (phoenixStage(player) == PHOENIX_JOINED) phoenix.complete(player, PHOENIX_JOINED)
                      else blackArm.complete(player, BLACK_ARM_JOINED)
        if (!changed) return
        player.inventory.remove(CERTIFICATE)
        player.inventory.add(reward)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nShield of Arrav Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, COINS))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("600 Coins", 12151)
                for (id in 12152..12155) plr.sendText("", id)
            }
        })
    }

    fun journal(player: Player) {
        val phoenix = phoenixStage(player)
        val blackArm = blackArmStage(player)
        val text = buildString {
            if (blackArm == 0 && phoenix == 0) {
                append("@dbl@I can start this quest by speaking to @dre@Reldo@dbl@ in @dre@Varrock's|@dre@Palace Library@dbl@, or by speaking to the @dre@Tramp@dbl@ near|")
                append("@dbl@the @dre@Blue Moon Inn@dbl@ in @dre@Varrock@dbl@.|")
                append("@dbl@I will need the help of a @dre@Fellow Adventurer@dbl@ and some|@dbl@combat experience may be an advantage.|")
            }

            if (blackArm < BLACK_ARM_JOINED) {
                if (phoenix == 1) {
                    append("@dre@Reldo@dbl@ says there is a @dre@quest@dbl@ hidden in one of the books in|@dbl@his @dre@library somewhere. I should look for it and see.|")
                }
                if (phoenix == READ_BOOK) {
                    append("@str@I read about a valuable shield stolen long ago by a gang of|@str@thieves with an outstanding reward upon it.|")
                    append("@dbl@I should ask @dre@Reldo@dbl@ in the @dre@Varrock palace library@dbl@ if he|@dbl@knows anything more about this.|")
                }
                if (phoenix == ASKED_RELDO) {
                    append("@str@I read about a valuable shield stolen long ago by a gang of|@str@thieves with an outstanding reward upon it.|")
                    append("@dbl@Reldo told me that the fur trader in @dre@Varrock@dbl@, named|@dre@Baraek@dbl@, knows about the @dre@Phoenix Gang@dbl@. I should speak to|@dbl@him next.|")
                }
                if (phoenix == PAID_BARAEK) {
                    append("@str@I read about a valuable shield stolen long ago by a gang of|@str@thieves with an outstanding reward upon it.|")
                    append("@dbl@Baraek told me that the @dre@'Phoenix Gang'@dbl@ have a hideout in|@dbl@the @dre@south-eastern part of Varrock@dbl@, disguising themselves|")
                    append("@dbl@as the @dre@VTAM Corporation@dbl@. I should find them and join.|")
                }
                if (phoenix == ASSIGNED_REPORT) {
                    append("@str@I read about a valuable shield stolen long ago by a gang of|@str@thieves with an outstanding reward upon it.|")
                    append("@str@Baraek told me that the 'Phoenix Gang' have a hideout in|@str@the south-eastern part of Varrock, disguising themselves|")
                    append("@str@as the VTAM Corporation.|")
                    if (player.inventory.contains(REPORT)) {
                        append("@str@I spoke to Straven in the Phoenix Gang Headquarters|@str@south east of the Blue Moon Inn. He offered to let me|")
                        append("@str@join the Gang in return for killing Jonny the Beard and|@str@recovering an Intelligence Report from him.|")
                        append("@dbl@I confronted and killed @dre@Jonny the Beard@dbl@ in the @dre@Blue|@dre@Moon Inn@dbl@ and took an @dre@Intelligence Report@dbl@ from him. I|")
                        append("@dbl@should take this @dre@Report@dbl@ to @dre@Straven@dbl@.|")
                    } else {
                        append("@dbl@I spoke to @dre@Straven@dbl@ in the @dre@Phoenix Gang Headquarters|@dbl@south east of the @dre@Blue Moon Inn@dbl@. He offered to let me|")
                        append("@dbl@join the @dre@Gang@dbl@ in return for killing @dre@Jonny the Beard@dbl@ and|@dbl@recovering an @dre@Intelligence Report@dbl@ from him. I can find|")
                        append("@dre@Jonny@dbl@ in the @dre@Blue Moon Inn@dbl@.|")
                    }
                }
                if (phoenix == PHOENIX_JOINED) {
                    append("@str@I read about a valuable shield stolen long ago by a gang of|@str@thieves with an outstanding reward upon it.|")
                    append("@str@Baraek told me that the 'Phoenix Gang' have a hideout in|@str@the south-eastern part of Varrock, disguising themselves|")
                    append("@str@as the VTAM Corporation.|")
                    if (player.inventory.computeAmountForId(CERTIFICATE) > 1) {
                        append("@str@I spoke to Straven in the Phoenix Gang Headquarters|@str@south east of the Blue Moon Inn. He offered to let me|")
                        append("@str@join the Gang in return for killing Jonny the Beard and|@str@recovering an Intelligence Report from him.|")
                        append("@str@I confronted and killed Jonny the Beard in the Blue|@str@Moon Inn and took an Intelligence Report from him. I|")
                        append("@str@gave this Report to Straven and he allowed me to join the|@str@Phoenix Gang.|")
                        append("@dbl@I searched the @dre@Phoenix Gang Headquarters@dbl@ and found|@dbl@what seemed to be half of the @dre@Shield of Arrav@dbl@. A|")
                        append("@dre@Fellow Adventurer@dbl@ also found a @dre@Shield Half@dbl@ and gave it to|@dbl@me. I took them both to the @dre@Curator@dbl@ in @dre@Varrock Museum|")
                        append("@dbl@who confirmed they were genuine. The @dre@Curator@dbl@ gave me|@dbl@two @dre@Certificates@dbl@. I should now give one to a @dre@Fellow|")
                        append("@dre@Adventurer@dbl@ and take my @dre@Certificate@dbl@ to @dre@King Roald|@dbl@in @dre@Varrock Palace@dbl@ to collect my reward.")
                    } else if (player.inventory.computeAmountForId(CERTIFICATE) == 1) {
                        append("@str@I spoke to Straven in the Phoenix Gang Headquarters|@str@south east of the Blue Moon Inn. He offered to let me|")
                        append("@str@join the Gang in return for killing Jonny the Beard and|@str@recovering an Intelligence Report from him.|")
                        append("@str@I confronted and killed Jonny the Beard in the Blue|@str@Moon Inn and took an Intelligence Report from him. I|")
                        append("@str@gave this Report to Straven and he allowed me to join the|@str@Phoenix Gang.|")
                        append("@dbl@I searched the @dre@Phoenix Gang Headquarters@dbl@ and found|@dbl@what seemed to be half of the @dre@Shield of Arrav@dbl@. A|")
                        append("@dre@Fellow Adventurer@dbl@ also found a @dre@Shield Half@dbl@ and gave it to|@dbl@me. We took them both to the @dre@Curator@dbl@ in @dre@Varrock Museum|")
                        append("@dbl@who confirmed they were genuine. The @dre@Curator@dbl@ gave us a|@dre@Certificate@dbl@ each. I should now take my @dre@Certificate|")
                        append("@dbl@to @dre@King Roald@dbl@ in @dre@Varrock Palace@dbl@ to collect my reward.")
                    } else if (player.inventory.contains(BLACK_ARM_HALF) && player.inventory.contains(PHOENIX_HALF)) {
                        append("@str@I spoke to Straven in the Phoenix Gang Headquarters|@str@south east of the Blue Moon Inn. He offered to let me|")
                        append("@str@join the Gang in return for killing Jonny the Beard and|@str@recovering an Intelligence Report from him.|")
                        append("@str@I confronted and killed Jonny the Beard in the Blue|@str@Moon Inn and took an Intelligence Report from him. I|")
                        append("@str@gave this Report to Straven and he allowed me to join the|@str@Phoenix Gang.|")
                        append("@dbl@I searched the @dre@Phoenix Gang Headquarters@dbl@ and found|@dbl@what seems to be half of the @dre@Shield of Arrav@dbl@. A|")
                        append("@dre@Fellow Adventurer@dbl@ also found a @dre@Shield Half@dbl@ and gave it to|@dbl@me. I should take them both to the @dre@Curator@dbl@ in @dre@Varrock|")
                        append("@dre@Museum@dbl@ to see if they're genuine.")
                    } else if (player.inventory.computeAmountForId(BLACK_ARM_HALF) < 1 && player.inventory.contains(PHOENIX_HALF)) {
                        append("@str@I spoke to Straven in the Phoenix Gang Headquarters|@str@south east of the Blue Moon Inn. He offered to let me|")
                        append("@str@join the Gang in return for killing Jonny the Beard and|@str@recovering an Intelligence Report from him.|")
                        append("@str@I confronted and killed Jonny the Beard in the Blue|@str@Moon Inn and took an Intelligence Report from him. I|")
                        append("@str@gave this Report to Straven and he allowed me to join the|@str@Phoenix Gang.|")
                        append("@dbl@I searched the @dre@Phoenix Gang Headquarters@dbl@ and found|@dbl@what seems to be half of the @dre@Shield of Arrav@dbl@. I should|")
                        append("@dbl@see if a @dre@Fellow Adventurer@dbl@ can find the other @dre@Shield Half@dbl@|@dbl@and take them both to the @dre@Curator@dbl@ in @dre@Varrock Museum|")
                        append("@dbl@to see if they're genuine.")
                    } else {
                        append("@dbl@I confronted and killed @dre@Jonny the Beard@dbl@ in the @dre@Blue|@dre@Moon Inn@dbl@ and took an @dre@Intelligence Report@dbl@ from him. I|")
                        append("@dbl@gave this @dre@Report@dbl@ to @dre@Straven@dbl@ and he allowed me to join the|@dre@Phoenix Gang@dbl@. I can now search the @dre@Gang Headquarters|")
                        append("@dbl@ for the @dre@Shield of Arrav@dbl@.")
                    }
                }
                if (phoenix == PHOENIX_COMPLETE) {
                    append("@str@I read about a valuable shield stolen long ago by a gang of|@str@thieves with an outstanding reward upon it.|")
                    append("@str@Baraek told me that the 'Phoenix Gang' have a hideout in|@str@the south-eastern part of Varrock, disguising themselves|")
                    append("@str@as the VTAM Corporation.|")
                    append("@str@I spoke to Straven in the Phoenix Gang Headquarters|@str@south east of the Blue Moon Inn. He offered to let me|")
                    append("@str@join the Gang in return for killing Jonny the Beard and|@str@recovering an Intelligence Report from him.|")
                    append("@str@I confronted and killed Jonny the Beard in the Blue|@str@Moon Inn and took an Intelligence Report from him. I|")
                    append("@str@gave this Report to Straven and he allowed me to join the|@str@Phoenix Gang.|")
                    append("@str@I searched the Phoenix Gang Headquarters and found|@str@half of the Shield of Arrav.|")
                    append("@str@A Fellow Adventurer found the other Shield Half and we|@str@took both Shield Halves to the Curator at the Varrock|")
                    append("@str@Museum who confirmed they were genuine.|@str@The Curator gave me and a Fellow Adventurer a|@str@Certificate each.|")
                    append("@str@I took my Certificate to King Roald in Varrock Palace|@str@and he rewarded me for helping to return the Shield of|@str@Arrav.||")
                }
            }

            if (phoenix < PHOENIX_JOINED) {
                if (blackArm == 1) {
                    if (phoenix >= 1) {
                        append("|@str@I also spoke to the Tramp in Varrock.|")
                        append("@dbl@According to him there is a criminal organisation known as|@dbl@the '@dre@Black Arm Gang@dbl@' down an alley near to him. I should|")
                        append("@dbl@speak to their @dre@leader, Katrine@dbl@, about joining.|")
                    } else {
                        append("@str@To start this quest, I spoke to the Tramp in Varrock.|@str@He gave me the location of the Black Arm Gang HQ.|")
                        append("@dbl@He directed me to speak to @dre@Katrine@dbl@ in the @dre@gang HQ@dbl@.|")
                    }
                }
                if (blackArm == ASSIGNED_CROSSBOWS) {
                    if (phoenix >= 1) {
                        append("|@str@I also spoke to the Tramp in Varrock.|")
                        append("@str@According to him there is a criminal organisation known as|@str@the 'Black Arm Gang' down an alley near to him. I should|")
                        append("@str@speak to their leader, Katrine, about joining.|")
                    } else {
                        append("@str@To start this quest, I spoke to the Tramp in Varrock.|@str@He gave me the location of the Black Arm Gang HQ.|")
                        append("@str@He directed me to speak to Katrine in the Gang|@str@Headquarters.|")
                    }
                    append("@dbl@I spoke to @dre@Katrine@dbl@ in the @dre@Black Arm Gang Headquarters.|@dbl@She offered to let me join the gang in return for|")
                    append("@dbl@stealing two @dre@Phoenix Crossbows@dbl@ from the @dre@Phoenix Gang.@dbl@|")
                    if (player.inventory.computeAmountForId(CROSSBOW) > 1) {
                        append("@dbl@With the help of a @dre@Fellow Adventurer@dbl@, I was able to obtain|@dbl@these @dre@Crossbows@dbl@. @dbl@I should now return them to @dre@Katrine@dbl@.|")
                    } else if (player.inventory.contains(STORE_KEY)) {
                        append("@dbl@With the help of a @dre@Fellow Adventurer@dbl@, I was able to obtain a|@dre@Key@dbl@ to the @dre@Phoenix Gang's Weapon Stash@dbl@ south east of|")
                        append("@dbl@the @dre@Blue Moon Inn@dbl@. I should now be able to steal the @dre@Crossbows|")
                    } else {
                        append("@dbl@I should seek help by asking a @dre@Fellow Adventurer@dbl@ to|@dbl@infiltrate the Phoenix Gang@dbl@.|")
                    }
                }
                if (blackArm == BLACK_ARM_JOINED) {
                    append("@str@To start this quest, I spoke to the Tramp in Varrock.|@str@He gave me the location of the Black Arm Gang HQ.|")
                    append("@str@He directed me to speak to Katrine in the Gang|@str@Headquarters.|")
                    append("@str@I spoke to Katrine in the Black Arm Gang Headquarters.|@str@She offered to let me join the gang in return for|")
                    append("@str@stealing two Phoenix Crossbows from the Phoenix Gang.|")
                    if (player.inventory.computeAmountForId(CERTIFICATE) > 1) {
                        append("@str@With the help of a Fellow Adventurer, I was able to obtain|@str@two Phoenix Crossbows. I gave them to Katrine and she|")
                        append("@str@allowed me to join the Black Arm Gang.|")
                        append("@dbl@I searched the @dre@Black Arm Gang Headquarters@dbl@ and found|@dbl@what seemed to be half of the @dre@Shield of Arrav@dbl@. A|")
                        append("@dre@Fellow Adventurer @dbl@also found a @dre@Shield Half@dbl@ and gave it to|@dbl@me. I took them both to the @dre@Curator@dbl@ in @dre@Varrock|")
                        append("@dre@Museum@dbl@ who confirmed they @dbl@were genuine.|@dbl@The @dre@Curator@dbl@ gave me two @dre@Certificates@dbl@. I @dbl@should now give|")
                        append("@dbl@one to a @dre@Fellow Adventurer@dbl@ and take my @dre@Certificate|")
                        append("@dbl@to @dre@King Roald@dbl@ in @dre@Varrock Palace@dbl@ to collect my reward.")
                    } else if (player.inventory.computeAmountForId(CERTIFICATE) == 1) {
                        append("@str@With the help of a Fellow Adventurer, I was able to obtain|@str@two Phoenix Crossbows. I gave them to Katrine and she|")
                        append("@str@allowed me to join the Black Arm Gang.|")
                        append("@dbl@I searched the @dre@Black Arm Gang Headquarters@dbl@ and found|@dbl@what seemed to be half of the @dre@Shield of Arrav@dbl@. A|")
                        append("@dre@Fellow Adventurer @dbl@also found a @dre@Shield Half@dbl@ and gave it to|@dbl@me. We took them both to the @dre@Curator@dbl@ in @dre@Varrock|")
                        append("@dre@Museum@dbl@ who confirmed they were genuine.|@dbl@The @dre@Curator@dbl@ gave us a @dre@Certificate@dbl@ each. I should now|")
                        append("@dbl@take my @dre@Certificate@dbl@ to @dre@King Roald@dbl@ in @dre@Varrock Palace|@dbl@ to collect my reward.")
                    } else if (player.inventory.contains(PHOENIX_HALF) && player.inventory.contains(BLACK_ARM_HALF)) {
                        append("@str@With the help of a Fellow Adventurer, I was able to obtain|@str@two Phoenix Crossbows. I gave them to Katrine and she|")
                        append("@str@allowed me to join the Black Arm Gang.|")
                        append("@dbl@I searched the @dre@Black Arm Gang Headquarters@dbl@ and found|@dbl@what seems to be half of the @dre@Shield of Arrav@dbl@. A|")
                        append("@dre@Fellow Adventurer @dbl@also found a @dre@Shield Half@dbl@ and gave it to|@dbl@me. I should take them both to the @dre@Curator@dbl@ in @dre@Varrock|")
                        append("@dre@Museum@dbl@ to see if they're genuine.")
                    } else if (player.inventory.computeAmountForId(PHOENIX_HALF) < 1 && player.inventory.contains(BLACK_ARM_HALF)) {
                        append("@str@With the help of a Fellow Adventurer, I was able to obtain|@str@two Phoenix Crossbows. I gave them to Katrine and she|")
                        append("@str@allowed me to join the Black Arm Gang.|")
                        append("@dbl@I searched the @dre@Black Arm Gang Headquarters@dbl@ and found|@dbl@what seems to be half of the @dre@Shield of Arrav@dbl@. I should|")
                        append("@dbl@see if a @dre@Fellow Adventurer@dbl@ can find the other @dre@Shield Half|@dbl@and take them both to the @dre@Curator@dbl@ in @dre@Varrock|")
                        append("@dre@Museum@dbl@ to see if they're genuine.")
                    } else {
                        append("@dbl@With the help of a @dre@Fellow Adventurer@dbl@, I was able to obtain|@dbl@two @dre@Phoenix Crossbows@dbl@. @dbl@I gave them to @dre@Katrine@dbl@ and she|")
                        append("@dbl@allowed me to join the @dre@Black Arm Gang@dbl@. I can now search|@dbl@the @dre@Gang Headquarters@dbl@ for the @dre@Shield of Arrav@dbl@.|")
                    }
                }
                if (blackArm == BLACK_ARM_COMPLETE) {
                    append("@str@To start this quest, I spoke to the Tramp in Varrock.|@str@He gave me the location of the Black Arm Gang HQ.|")
                    append("@str@He directed me to speak to Katrine in the Gang|@str@Headquarters.|")
                    append("@str@I spoke to Katrine in the Black Arm Gang Headquarters.|@str@She offered to let me join the gang in return for|")
                    append("@str@stealing two Phoenix Crossbows from the Phoenix Gang.|")
                    append("@str@With the help of a Fellow Adventurer, I was able to obtain|@str@two Phoenix Crossbows. I gave them to Katrine and she|")
                    append("@str@allowed me to join the Black Arm Gang.|@str@I searched the Black Arm Gang Headquarters and found|@str@half of the Shield of Arrav.|")
                    append("@str@A Fellow Adventurer found the other Shield Half and we|@str@took both Shield Halves to the Curator at the Varrock|")
                    append("@str@Museum who confirmed they were genuine.|@str@The Curator gave me and a Fellow Adventurer a|")
                    append("@str@Certificate each.|@str@I took my Certificate to King Roald in Varrock Palace|")
                    append("@str@and he rewarded me for helping to return the Shield of|@str@Arrav.||")
                }
            }

            if (blackArm == BLACK_ARM_COMPLETE || phoenix == PHOENIX_COMPLETE) {
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("Shield of Arrav")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
