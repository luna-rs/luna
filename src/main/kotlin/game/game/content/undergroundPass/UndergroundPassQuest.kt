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
                plr.sendText("You have completed the\\nUnderground Pass Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, DOLL))
                plr.sendText("5 Quest Points", 12150)
                plr.sendText("3,000 Agility XP", 12151)
                plr.sendText("3,000 Attack XP", 12152)
                plr.sendText("Iban's staff", 12153)
                plr.sendText("15 death runes", 12154)
                plr.sendText("and 30 fire runes", 12155)
            }
        })
    }

    fun journal(player: Player) {
        val current = stage(player)
        val journal = QuestJournalInterface("Underground Pass")
        fun line(text: String, finished: Boolean = false) {
            journal.addLine((if (finished) "@str@" else "@dbl@") + text)
        }
        if (current == COMPLETE) {
            line("I reported Iban's defeat to King Lathas.", true)
            line("He will send his mages to restore the Well of Voyage.", true)
            journal.newLine()
            journal.addLine("@dre@QUEST COMPLETE!")
        } else if (!has(player, COMMISSIONED) && current == 0) {
            line("Speak to @dre@King Lathas@dbl@ in East Ardougne to start.")
            line("I need to complete Biohazard.", Biohazard.stage(player) == Biohazard.COMPLETE)
            line("I need level 25 Ranged.", player.ranged.staticLevel >= RANGED_LEVEL)
        } else {
            line("The King asked me to find his scout, Koftik.", current >= KOFTIK_MET)
            if (current >= BRIDGE_CROSSED) line("I lowered the drawbridge with a burning arrow.", true)
            if (current >= WELL_DESCENDED) line("I burned four orbs and descended the well.", true)
            if (current >= UNICORN_CRUSHED) line("I used a boulder to crush the unicorn.", true)
            if (current >= CAVERN_ENTERED) line("I offered three crests and a horn at the blood well.", true)
            if (current >= NILOOF_MET) line("Niloof told me about the witch Kardia.", true)
            if (current >= DOLL_FOUND) line("I distracted the witch and took a doll and a book.", true)
            journal.newLine()
            when (current) {
                0 -> line("Koftik is at the cave west of West Ardougne.")
                KOFTIK_MET -> line("I should meet Koftik by the drawbridge inside the pass.")
                BRIDGE_CROSSED -> {
                    if (has(player, READ_RANDAS)) line("Randas's journal describes the well and four orbs.")
                    line("I have destroyed ${PassObstacles.ORBS.count { has(player, orbFlag(it)) }} of the orbs.")
                }
                WELL_DESCENDED -> line("The unicorn's cage may help me get past this cavern.")
                UNICORN_CRUSHED -> line("The well of blood asks for three crests and a horn.")
                CAVERN_ENTERED -> line("I should seek the dwarves below the platforms.")
                NILOOF_MET -> line("Kardia's cat may give me the chance to search her house.")
                DOLL_FOUND, IBAN_CONFRONTED -> {
                    if (has(player, DOLL_COMPONENTS)) {
                        line("The doll is complete. I must cast it into Iban's well.")
                    } else {
                        if (has(player, HISTORY_READ)) line("The book describes four parts of Iban's being.")
                        line("Kalrag's blood", has(player, BLOOD))
                        line("The dove's bones", has(player, DOVE))
                        line("The ashes from the tomb", has(player, ASHES))
                        line("Iban's shadow", has(player, SHADOW))
                    }
                }
                IBAN_DEFEATED -> line("I defeated Iban. I must report back to King Lathas.")
            }
        }
        player.overlays.open(journal)
    }
}
