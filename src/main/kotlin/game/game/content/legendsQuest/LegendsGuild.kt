// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.legendsQuest

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.playJingle
import game.content.familyCrest.FamilyCrestQuest
import game.content.heroesQuest.HeroesQuest
import game.content.legendsQuest.LegendsQuest as Quest
import game.content.shiloVillage.ShiloVillage
import game.content.undergroundPass.UndergroundPassQuest
import game.content.waterfallQuest.WaterfallQuest
import game.player.Jingles
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Radimus's hand-in and the four skill choices recorded before the reward is granted.
 *
 * @author lare96
 */
object LegendsGuild {
    const val ASK_ASSIGNMENT = "What's involved in the quest?"
    const val ACCEPT_ASSIGNMENT = "Yes, it sounds great!"
    const val LOST_NOTES = "I lost my notes."
    const val BUY_COPY = "Yes, I'll pay for it."
    const val SURVEY = "Can I have the notes for the jungle survey?"
    const val TRAIN = "Yes, I'll train now."
    const val MORE_SKILLS = "More skills"
    private const val AWARDS = 4
    private const val XP_PER_CHOICE = 30_000.0
    private const val LAST_CHOICE = 70
    private var Player.legendsTraining by Attr.int().persist("legends_training_choices")
    private val menus = Skill.IDS.chunked(4)
    private val deliveries = listOf(Item(Quest.COMPLETED_MAP), Item(Quest.GILDED_TOTEM))

    internal fun restore(player: Player) {
        player.legendsTraining
    }

    fun isHall(npc: Npc): Boolean = npc.basePosition.y >= 3373

    internal fun requirements(player: Player): Map<String, Boolean> = linkedMapOf(
        "Family Crest" to (FamilyCrestQuest.stage(player) >= FamilyCrestQuest.COMPLETE),
        "Heroes' Quest" to (HeroesQuest.stage(player) >= HeroesQuest.COMPLETE),
        "Shilo Village" to ShiloVillage.complete(player),
        "Underground Pass" to (UndergroundPassQuest.stage(player) >= UndergroundPassQuest.COMPLETE),
        "Waterfall Quest" to (WaterfallQuest.stage(player) >= WaterfallQuest.COMPLETE))

    fun missingQuests(player: Player): List<String> = requirements(player).filterValues { !it }.keys.toList()

    fun guard(player: Player, id: Int) {
        player.newDialogue().npc(id, "This is the Legends' Guild.")
            .options("Can I go on the quest?", {
                val missing = missingQuests(it)
                val message = if (missing.isEmpty()) "Speak to Grand Vizier Radimus Erkle about your assignment."
                              else "The assignment requires you to finish ${missing.joinToString(", ")}."
                it.newDialogue().npc(id, message).open()
            }, "Thanks.", {}).open()
    }

    fun talk(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        if (isHall(npc)) {
            offerTraining(player)
        } else when (stage) {
            Quest.NOT_STARTED -> player.newDialogue().npc(Quest.RADIMUS, "Good day! Are you interested in the Legends' Guild?")
                .options(ASK_ASSIGNMENT, ::assignment, SURVEY, {
                    if (!Quest.owns(it, Quest.NOTES) && !Quest.owns(it, Quest.COMPLETED_MAP) &&
                        Quest.give(it, Quest.NOTES)) {
                        it.newDialogue().npc(Quest.RADIMUS, "Use papyrus and charcoal to map the three parts of Kharazi.").open()
                    }
                }, "Maybe some other time.", {}).open()
            Quest.RECEIVED_GILDED_TOTEM -> {
                if (Quest.has(player, Quest.COMPLETED_MAP)) handIn(player) else notes(player)
            }
            in Quest.STARTED until Quest.RETURNED_TO_RADIMUS -> notes(player)
            else -> player.newDialogue().npc(Quest.RADIMUS, "Do go through to the main Legends' Guild hall.").open()
        }
    }

    private fun notes(player: Player) {
        player.newDialogue().npc(Quest.RADIMUS, "How is the expedition going?")
            .options(LOST_NOTES, {
                it.newDialogue().npc(Quest.RADIMUS, "A new copy of the notes costs 30 coins.")
                    .options(BUY_COPY, { p ->
                        if (!KharaziSurvey.replaceNotes(p))
                            p.sendMessage("Bring 30 coins to replace notes you no longer own.")
                    }, "I'll look for my notes.", {}).open()
            }, "What is my assignment again?", {
                it.newDialogue().npc(Quest.RADIMUS, "Map the Kharazi Jungle and bring me a gift from its people.").open()
            }).open()
    }

    private fun assignment(player: Player) {
        val missing = missingQuests(player)
        if (missing.isNotEmpty()) {
            player.newDialogue().npc(Quest.RADIMUS, "Before I can give you the Legends' assignment, finish ${missing.joinToString(", ")}.")
                .open()
            return
        }
        player.newDialogue().npc(Quest.RADIMUS, "I need a map of the Kharazi Jungle.",
            "Make friends with the tribe and bring a token for the main hall.")
            .options(ACCEPT_ASSIGNMENT, {
                if (acceptAssignment(it)) {
                    it.newDialogue().npc(Quest.RADIMUS, "Take an axe and machete to cut through the jungle.",
                        "There is a machete in the cupboard if you need one.").open()
                }
            }, "Not just at the moment.", {}).open()
    }

    fun acceptAssignment(player: Player): Boolean {
        if (Quest.stage(player) != Quest.NOT_STARTED || missingQuests(player).isNotEmpty()) return false
        if (!Quest.owns(player, Quest.NOTES) && !Quest.owns(player, Quest.COMPLETED_MAP) &&
            !Quest.give(player, Quest.NOTES)) return false
        if (!Quest.advance(player, Quest.NOT_STARTED, Quest.STARTED)) return false
        if (Quest.owns(player, Quest.COMPLETED_MAP)) {
            Quest.advance(player, Quest.STARTED, Quest.MAPPED_JUNGLE)
            if (Quest.owns(player, Quest.BULLROARER)) Quest.advance(player, Quest.MAPPED_JUNGLE, Quest.RECEIVED_BULLROARER)
        }
        return true
    }

    fun handIn(player: Player) {
        if (Quest.stage(player) != Quest.RECEIVED_GILDED_TOTEM) return
        if (!deliveries.all { Quest.has(player, it.id) }) {
            player.newDialogue().npc(Quest.RADIMUS, "I need both the finished map and the gift from the tribe.").open()
            return
        }
        player.newDialogue()
            .npc(Quest.RADIMUS, "That totem will take pride of place in the main hall.",
                "And this map will help future expeditions to Kharazi.")
            .npc(Quest.RADIMUS, "I'll meet you in the main hall to discuss your reward.")
            .then {
                if (Quest.stage(it) == Quest.RECEIVED_GILDED_TOTEM && it.inventory.removeAll(deliveries)) {
                    Quest.advance(it, Quest.RECEIVED_GILDED_TOTEM, Quest.RETURNED_TO_RADIMUS)
                }
            }.open()
    }

    fun offerTraining(player: Player) {
        when (Quest.stage(player)) {
            LAST_CHOICE -> finish(player)
            in Quest.RETURNED_TO_RADIMUS until LAST_CHOICE -> {
                val remaining = (LAST_CHOICE - Quest.stage(player)) / 5
                player.newDialogue().npc(Quest.RADIMUS, "I can give you training in $remaining areas of your choice.")
                    .options(TRAIN, { chooseSkill(it, 0) }, "Some other time, perhaps.", {}).open()
            }
            Quest.COMPLETE -> player.newDialogue().npc(Quest.RADIMUS, "Welcome back to the Legends' Guild.").open()
            else -> player.newDialogue().npc(Quest.RADIMUS, "I'll be here when you have finished your assignment.").open()
        }
    }

    private fun chooseSkill(player: Player, page: Int) {
        val stage = Quest.stage(player)
        if (stage !in Quest.RETURNED_TO_RADIMUS until LAST_CHOICE) return
        val options = menus[page].map { skill ->
            DialogueOption(Skill.NAMES[skill]) { select(it, stage, skill) }
        } + DialogueOption(MORE_SKILLS) { chooseSkill(it, (page + 1) % menus.size) }
        player.newDialogue().npc(Quest.RADIMUS, "Which skill would you like to train?").options(options).open()
    }

    private fun select(player: Player, stage: Int, skill: Int) {
        if (!player.isAlive || !Quest.advance(player, stage, stage + 5)) return
        val shift = (stage - Quest.RETURNED_TO_RADIMUS) / 5 * 5
        player.legendsTraining = (player.legendsTraining and (31 shl shift).inv()) or (skill shl shift)
        if (stage + 5 == LAST_CHOICE) finish(player) else chooseSkill(player, 0)
    }

    private fun finish(player: Player) {
        if (!player.isAlive || !Quest.progress.complete(player, LAST_CHOICE)) return
        for (choice in 0 until AWARDS) {
            val skill = (player.legendsTraining shr (choice * 5)) and 31
            player.skill(skill).let { it.experience += XP_PER_CHOICE }
        }
        Quest.refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nLegends Guild Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, Quest.GILDED_TOTEM))
                plr.sendText("4 Quest Points", 12150)
                plr.sendText("Access to the Legends' Guild", 12151)
                plr.sendText("Four lots of 30,000 XP", 12152)
                plr.sendText("in any skill", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }
}
