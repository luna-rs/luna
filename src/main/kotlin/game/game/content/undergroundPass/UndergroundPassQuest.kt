package game.content.undergroundPass

import api.predef.*
import api.predef.ext.*
import api.quest.QuestProgress
import game.combat.spells.IbanStaff
import game.content.biohazard.Biohazard
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Underground Pass progress and journal from the Lost City revision-377 quest registry.
 *
 * @author lare96
 */
object UndergroundPassQuest {
    const val KOFTIK_MET = 1
    const val BRIDGE_CROSSED = 2
    const val WELL_DESCENDED = 3
    const val UNICORN_CRUSHED = 4
    const val CAVERN_ENTERED = 5
    const val NILOOF_MET = 6
    const val DOLL_FOUND = 7
    const val IBAN_CONFRONTED = 8
    const val IBAN_DEFEATED = 9
    const val COMPLETE = 10
    const val RANGED_LEVEL = 25

    const val JOURNAL = 9927
    const val LATHAS = 364
    const val KOFTIK_OUTSIDE = 972
    const val NILOOF = 994
    const val DOLL = 1492
    const val HISTORY = 1494

    const val GAUNTLETS_GIVEN = 1
    const val BLOOD = 1 shl 1
    const val DOVE = 1 shl 2
    const val ASHES = 1 shl 3
    const val SHADOW = 1 shl 4
    const val DOLL_COMPONENTS = BLOOD or DOVE or ASHES or SHADOW
    const val ORBS = 0b1111 shl 5
    const val CAT_RETURNED = 1 shl 9
    const val READ_RANDAS = 1 shl 10
    const val COMMISSIONED = 1 shl 11
    const val JERRO_MET = 1 shl 13
    const val JERRO_OFFERING = 1 shl 14
    const val CARL_OFFERING = 1 shl 15
    const val HARRY_OFFERING = 1 shl 16
    const val KOFTIK_INSANE = 1 shl 17
    const val HORN_OFFERING = 1 shl 18
    const val OFFERINGS = JERRO_OFFERING or CARL_OFFERING or HARRY_OFFERING or HORN_OFFERING
    const val HISTORY_READ = 1 shl 19
    const val INSCRIPTION_READ = 1 shl 20
    const val BREW_POURED = 1 shl 21

    private val progress = QuestProgress(PersistentVarp.UNDERGROUND_PASS, COMPLETE, 5)
    private val flagVarp = PersistentVarp.UNDERGROUND_PASS_FLAGS
    private val rewards = listOf(Item(IbanStaff.STAFF), Item(560, 15), Item(554, 30))

    fun stage(player: Player) = progress.stage(player)

    fun has(player: Player, mask: Int) = player.varpManager.getValue(flagVarp) and mask == mask

    internal fun mark(player: Player, mask: Int) {
        val flags = player.varpManager.getValue(flagVarp)
        if (flags and mask != mask) player.varpManager.setAndSendValue(flagVarp, flags or mask)
    }

    fun orbFlag(id: Int) = 1 shl (id - PassObstacles.ORBS.first + 5)

    fun prerequisites(player: Player) =
        Biohazard.stage(player) == Biohazard.COMPLETE && player.ranged.staticLevel >= RANGED_LEVEL

    internal fun advance(player: Player, from: Int, to: Int): Boolean {
        if (stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    internal fun owned(player: Player, id: Int) =
        player.inventory.contains(id) || player.bank.contains(id) || player.equipment.contains(id)

    internal fun give(player: Player, id: Int): Boolean {
        if (owned(player, id)) return false
        if (!player.inventory.add(Item(id))) {
            player.sendMessage("You need a free inventory space.")
            return false
        }
        return true
    }

    internal fun dropStoryItem(player: Player, npc: Npc, item: Int) {
        if (player.isEventBot || owned(player, item)) return
        val view = ChunkUpdatableView.localView(player)
        player.world.addItem(DeathGroundItem(player.context, item, 1, npc.position, view, npc))
    }

    internal fun near(player: Player, npc: Npc) =
        player.isAlive && npc.state == EntityState.ACTIVE && player.position.isWithinDistance(npc.position, 4)

    fun lathas(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        when {
            stage(player) == IBAN_DEFEATED -> dialogue
                .npc(LATHAS, "The traveller returns. Have you any news?")
                .player("I defeated Iban and his undead minions.")
                .npc(LATHAS, "Our mages will restore the Well of Voyage.",
                    "When it is ready, I will call on you to find Tyras.")
                .then { if (near(it, npc)) finish(it) }
            stage(player) == COMPLETE -> dialogue.npc(LATHAS, "My mages are restoring the well.",
                "I'll send word when they're ready.")
            stage(player) > 0 || has(player, COMMISSIONED) -> dialogue
                .npc(LATHAS, "How are you managing in the pass?",
                    "Koftik is waiting at the cave west of West Ardougne.")
            !prerequisites(player) -> dialogue.npc(LATHAS, "Train to level 25 Ranged before you face the pass.")
            else -> dialogue.npc(LATHAS, "My scouts found the way to the Well of Voyage.",
                "A cult led by Iban has taken over the caverns.")
                .player("Can I help?")
                .npc(LATHAS, "Find my tracker Koftik west of West Ardougne.",
                    "Bring food and armour. We lost many men there.")
                .then {
                    if (near(it, npc) && prerequisites(it) && stage(it) == 0) {
                        mark(it, COMMISSIONED)
                        refresh(it)
                    }
                }
        }
        dialogue.open()
    }

    internal fun meetKoftik(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        if (stage(player) == 0 && has(player, COMMISSIONED)) {
            dialogue.player("Are you the King's scout?")
                .npc(KOFTIK_OUTSIDE, "I am. The King says you need to cross the mountains.")
                .npc(KOFTIK_OUTSIDE, "The old pass is the only way. It's full of Zamorak's influence.")
                .options("I'll take my chances.", { visitor ->
                    if (near(visitor, npc)) advance(visitor, 0, KOFTIK_MET)
                    visitor.newDialogue().npc(KOFTIK_OUTSIDE, "I'll catch up with you by the bridge.").open()
                }, "Tell me more.", { visitor ->
                    if (near(visitor, npc)) advance(visitor, 0, KOFTIK_MET)
                    visitor.newDialogue().npc(KOFTIK_OUTSIDE, "A warrior named Randas disappeared in those caves.",
                        "Even he couldn't resist the voices in the dark.").open()
                }).open()
        } else {
            dialogue.npc(KOFTIK_OUTSIDE, when (stage(player)) {
                0 -> "I'm waiting for word from the King."
                IBAN_DEFEATED -> "King Lathas needs to hear that Iban is dead."
                COMPLETE -> "Good to see you back in daylight."
                else -> "Go on ahead. I'll meet you in the pass."
            }).open()
        }
    }

    fun refresh(player: Player) {
        val colour = when {
            stage(player) >= COMPLETE -> 0x00ff00
            stage(player) > 0 || has(player, COMMISSIONED) -> 0xffff00
            else -> 0xff0000
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    private fun finish(player: Player) {
        if (stage(player) != IBAN_DEFEATED) return
        if (!player.inventory.hasSpaceForAll(rewards)) {
            player.sendMessage("Make room for Iban's staff and the runes before reporting back.")
            return
        }
        if (!progress.complete(player, IBAN_DEFEATED)) return
        player.inventory.addAll(rewards)
        IbanStaff.fill(player)
        player.skill(Skill.AGILITY).addExperience(3000.0)
        player.skill(Skill.ATTACK).addExperience(3000.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\n'Underground Pass Quest'!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, DOLL))
                plr.sendText("5 Quest Points", 12150)
                plr.sendText("3,000 Agility XP", 12151)
                plr.sendText("3,000 Attack XP", 12152)
                plr.sendText("Use of the Iban Blast spell", 12153)
                plr.sendText("Iban's Staff", 12154)
                plr.sendText("", 12155)
            }
        })
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == COMPLETE) {
                append("@str@I have informed King Lathas that I have destroyed Iban.|")
                append("@str@He told me that he would send magi to restore the well.|")
                append("|@dre@QUEST COMPLETE!")
                return@buildString
            }

            if (stage == 0) {
                if (!has(player, COMMISSIONED)) {
                    append("@dbl@I can start this quest by speaking to @dre@King Lathas@dbl@ who is|")
                    append("@dbl@in @dre@East Ardougne@dbl@.")
                } else {
                    append("@dbl@King Lathas asked me to meet a tracker named @dre@Koftik@dbl@. He|")
                    append("@dbl@can be found by a @dre@cave entrance@dbl@ in far @dre@West Ardougne.")
                }
                return@buildString
            }
            append("@str@King Lathas asked me to meet a tracker named Koftik. He|")
            append("@str@can be found by a cave entrance in far West Ardougne.|")
            if (stage == KOFTIK_MET) {
                val hasArrowParts = UndergroundPass.DAMP_CLOTH in player.inventory ||
                    PassBridge.LIT.any { (wrapped, lit) ->
                        wrapped in player.inventory || lit in player.inventory ||
                            wrapped in player.equipment || lit in player.equipment
                    }
                if (!hasArrowParts) {
                    append("|@dbl@I have met Koftik. He fears these caves, but he agreed to|")
                    append("@dbl@help. He said to meet him at the @dre@bridge@dbl@ inside the cave.|")
                } else {
                    append("|@str@I have met Koftik. He fears these caves, but he agreed to|")
                    append("@str@help. He said to meet him at the bridge inside the cave.|")
                    append("|@dbl@I have met Koftik at an underground river where there is a|")
                    append("@dbl@drawbridge. But it's held up by @dre@ropes@dbl@ and pulleys. Koftik|")
                    append("@dbl@found a damp cloth amongst the charred remains of some|@dbl@arrows.")
                }
                return@buildString
            }
            append("|@str@I have met Koftik. He fears these caves, but he agreed to|")
            append("@str@help. He said to meet him at the bridge inside the cave.|")
            append("|@str@I have met Koftik at an underground river where there is a|")
            append("@str@drawbridge. But it's held up by ropes and pulleys. Koftik|")
            append("@str@found a damp cloth amongst the charred remains of some|@str@arrows.|")
            append("|@str@I managed to cross the bridge by shooting the stay rope|")
            append("@str@with a burning arrow. I guess the only way now is onwards.|")
            if (stage == BRIDGE_CROSSED) {
                append("|@dbl@I must work my way deeper into these caverns.|")
                if (has(player, READ_RANDAS)) {
                    append("|@dbl@I have found a journal, it tells of a @dre@well@dbl@ that I must enter,|")
                    append("@dbl@but it's blocked due to too much holy energy in the area.")
                }
                return@buildString
            }
            append("|@str@After destroying four orbs I was able to climb down a well.|")
            if (stage == WELL_DESCENDED) {
                append("@dbl@Something is watching me, I'm starting to understand|@dbl@Koftik's fear.|")
                append("|@dbl@I must work my way deeper into these caverns.")
                return@buildString
            }
            append("@str@Something is watching me, I'm starting to understand|@str@Koftik's fear.|")
            if (stage == UNICORN_CRUSHED) {
                if (!has(player, INSCRIPTION_READ)) {
                    append("|@dbl@I must work my way deeper into these caverns.")
                } else {
                    append("|@dbl@I have found yet another @dre@well@dbl@. Upon it an inscription says|")
                    append("@dbl@that I must 'feed' it @dre@three crests@dbl@ and a @dre@creature's remains@dbl@.")
                }
                return@buildString
            }
            append("|@str@I have found yet another well. Upon it an inscription says|")
            append("@str@that I must 'feed' it three crests and a creature's remains.|")
            if (stage == CAVERN_ENTERED) {
                if (!has(player, KOFTIK_INSANE)) {
                    append("|@dbl@After 'feeding' crests and a horn to the well I was able to|")
                    append("@dbl@pass through the double doors that lead to a huge cavern.|")
                    append("|@dbl@Maybe I should do a little exploration down here.")
                } else {
                    append("|@str@After 'feeding' crests and a horn to the well I was able to|")
                    append("@str@pass through the double doors that lead to a huge cavern.|")
                    append("|@dbl@I have seen Koftik again, I fear for his sanity. In his raving|")
                    append("@dbl@he did mention @dre@dwarfs@dbl@ that live in the south of this cavern.")
                }
                return@buildString
            }
            append("|@str@After 'feeding' crests and a horn to the well I was able to|")
            append("@str@pass through the double doors that lead to a huge cavern.|")
            append("|@str@I have seen Koftik again, I fear for his sanity. In his raving|")
            append("@str@he did mention dwarfs that live in the south of this cavern.|")
            if (stage == NILOOF_MET) {
                append("|@dbl@I have met some dwarfs living here, the group leader said|")
                append("@dbl@to seek Iban's advisor: a @dre@witch@dbl@ living on a platform above.")
                return@buildString
            }
            append("|@str@I have met some dwarfs living here, the group leader said|")
            append("@str@to seek Iban's advisor: a witch living on a platform above.|")
            val blood = has(player, BLOOD)
            val dove = has(player, DOVE)
            val ashes = has(player, ASHES)
            val shadow = has(player, SHADOW)
            if (stage == DOLL_FOUND && !blood && !dove && !ashes && !shadow) {
                append("|@dbl@After distracting the witch with her cat I was able to steal a|")
                append("@dbl@doll and a book. The book may give some clues.")
                if (has(player, HISTORY_READ)) {
                    append("|@dbl@The book tells of four elements that brought Iban back|@dbl@from the dead:|")
                    append("@dbl@Flesh|@dbl@Blood|@dbl@Shadow|@dbl@Conscience")
                }
                return@buildString
            }
            append("|@str@After distracting the witch with her cat I was able to steal a|")
            append("@str@doll and a book. The book may give some clues.|")
            if (stage == DOLL_FOUND || stage == IBAN_CONFRONTED) {
                if (ashes) {
                    append("|@dbl@Having burned Iban's tomb, I was able to collect some of|")
                    append("@dbl@ his ashes. I rubbed some of the ash into the doll.|")
                }
                if (blood) {
                    append("|@dbl@I killed the huge blood-drinking spider, Kalrag. As it died I|")
                    append("@dbl@managed to smear some of its fluids onto the doll.|")
                }
                if (shadow) {
                    append("|@dbl@Collecting Shadow was tough, but after defeating 3 demons|")
                    append("@dbl@I was able to open a chest. The doll now has Iban's|@dbl@shadow.|")
                }
                if (dove) {
                    append("|@dbl@After searching some cages I found some dove bones.|")
                    append("@dbl@Crushing these over the doll imbued it with Iban's|@dbl@conscience|")
                }
                if (blood && dove && ashes && shadow) {
                    append("|@dbl@I have completed the doll, all that remains is to face @dre@Iban@dbl@.|")
                    append("@dbl@Even with the doll, how do I kill something that's dead?|")
                }
                return@buildString
            }

            if (stage == IBAN_DEFEATED) {
                append("|@dbl@Throwing Iban's doll into the Well of the Damned, I sent him|")
                append("@dbl@to meet his god. Knowing how forgiving Zamorak is, I|")
                append("@dbl@ doubt I'll be seeing anything from him again.|")
                append("@dbl@I must report back to @dre@the king@dbl@ and tell him about all this.|")
            }
        }
        val journal = QuestJournalInterface("Underground Pass")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
