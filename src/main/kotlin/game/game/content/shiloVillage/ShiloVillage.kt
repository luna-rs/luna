/* Mechanics and journal adapted from LostCityRS/Content quest_zombiequeen at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.shiloVillage

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.junglePotion.JunglePotion
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Stores the revision-377 stages, investigation clues and Nazastarool's defeated forms.
 *
 * @author lare96
 */
object ShiloVillage {
    const val MOSOL = 500
    const val ZADIMUS = 501
    const val RASHILIYIA = 506
    const val JOURNAL_BUTTON = 7376

    const val NOT_STARTED = 0
    const val STARTED = 1
    const val FOUND_MOUND = 2
    const val SEARCHED_MOUND = 3
    const val DUG_MOUND = 4
    const val LIT_MOUND = 5
    const val ROPED_MOUND = 6
    const val ENTERED_TEMPLE = 7
    const val LEFT_TEMPLE = 8
    const val ENTERED_BERVIRIUS = 9
    const val KEY_USED = 10
    const val ENTERED_WITH_BEADS = 11
    const val OFFERED_BONES = 12
    const val RETRIEVED_REMAINS = 14
    const val COMPLETE = 15
    const val TRUFITUS_FIRST_FOLLOW_UP = 16
    const val TRUFITUS_LAST_FOLLOW_UP = 17

    const val BELT = 625
    const val PLAQUE = 606
    const val TATTERED = 607
    const val CRUMPLED = 608
    const val REMAINS = 609
    const val ZADIMUS_REMAINS = 610
    const val CRYSTAL = 611
    const val SHARD = 604
    const val KEY = 605
    const val BEADS = 616
    const val IVORY = 618
    const val POMMEL = 623
    const val NOTES = 624
    const val SPADE = 952
    const val ROPE = 954
    const val CHISEL = 1755
    const val BRONZE_WIRE = 1794
    const val BONES = 526
    const val TORCH = 594
    const val UNLIT_TORCH = 596
    const val TINDERBOX = 590
    const val REWARD_XP = 3875.0
    val lights = setOf(32, 33, TORCH)
    val burialGround = Position(2796, 3088)

    private val progress = QuestProgress(PersistentVarp.SHILO_VILLAGE, COMPLETE, 2, TRUFITUS_LAST_FOLLOW_UP)

    /**
     * The native investigation and encounter flags.
     *
     * @author lare96
     */
    enum class Clue(private val bit: Int) {
        RAFT(0), PLAQUE(1), NOTES(2), CRYSTAL(3), DOOR(4), TATTERED(5), CRUMPLED(6),
        ZOMBIE(9), SKELETON(10), GHOST(11);

        val mask = 1 shl bit
    }

    val forms = listOf(Clue.ZOMBIE, Clue.SKELETON, Clue.GHOST)
    private const val BONES_SHIFT = 7
    private const val BONES_MASK = 3 shl BONES_SHIFT

    fun stage(player: Player) = progress.stage(player)

    fun complete(player: Player) = stage(player) >= COMPLETE

    fun canStart(player: Player) = JunglePotion.stage(player) >= JunglePotion.COMPLETE

    internal fun advance(player: Player, nextStage: Int): Boolean {
        if (!progress.advance(player, nextStage)) return false
        refresh(player)
        return true
    }

    fun hasClue(player: Player, clue: Clue) =
        player.varpManager.getValue(PersistentVarp.SHILO_VILLAGE_CLUES) and clue.mask != 0

    internal fun record(player: Player, clue: Clue) {
        val varps = player.varpManager
        val id = PersistentVarp.SHILO_VILLAGE_CLUES
        varps.setAndSendValue(id, varps.getValue(id) or clue.mask)
    }

    internal fun bonesOffered(player: Player): Int =
        (player.varpManager.getValue(PersistentVarp.SHILO_VILLAGE_CLUES) and BONES_MASK) shr BONES_SHIFT

    internal fun setBonesOffered(player: Player, count: Int) {
        val varps = player.varpManager
        val id = PersistentVarp.SHILO_VILLAGE_CLUES
        varps.setAndSendValue(id, (varps.getValue(id) and BONES_MASK.inv()) or (count shl BONES_SHIFT))
    }

    internal fun clearForms(player: Player) {
        val varps = player.varpManager
        val id = PersistentVarp.SHILO_VILLAGE_CLUES
        varps.setAndSendValue(id, varps.getValue(id) and forms.fold(0) { mask, clue -> mask or clue.mask }.inv())
    }

    fun wearingBeads(player: Player) = player.equipment.contains(BEADS)

    internal fun owns(player: Player, id: Int) =
        player.inventory.contains(id) || player.bank.contains(id) || player.equipment.contains(id)

    internal fun find(player: Player, id: Int, message: String): Boolean {
        if (owns(player, id)) return false
        if (!player.inventory.add(Item(id))) {
            player.sendMessage("You need a free inventory space.")
            return false
        }
        player.newDialogue().give(Item(id), message, false).open()
        return true
    }

    internal fun finish(player: Player) {
        if (!player.isAlive || !player.inventory.contains(REMAINS) || !progress.complete(player, RETRIEVED_REMAINS)) return
        player.inventory.remove(Item(REMAINS))
        val crafting = player.skill(Skill.CRAFTING)
        crafting.experience += REWARD_XP
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.sendMessage("Congratulations! Quest complete!")
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Shilo Village Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, BEADS))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("Access to Shilo Village", 12151)
                plr.sendText("3,875 Crafting XP", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when {
            complete(player) -> 0x00ff00
            stage(player) == NOT_STARTED -> 0xff0000
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage >= COMPLETE) {
                append("@str@I discovered Shilo Village was being overrun by zombies|")
                append("@str@from Rashiliyia the 'Queen of the Dead'. To save Shilo|")
                append("@str@village I need to stop Rashiliyia from completing her evil|")
                append("@str@plans. I searched the dolmen in Rashiliyia's tomb and I|")
                append("@str@found Rashiliyia's remains.|")
                append("|@str@I took the remains to the tomb of her son Bervirius so that|")
                append("@str@they could be together in the afterlife. This seemed to|")
                append("@str@break the curse and free Rashiliyia and Shilo Village is no|")
                append("@str@longer under attack from Zombies.|")
                append("|@dbl@I can now get access to all the features of @dre@Shilo Village@dbl@.|")
                append("@red@QUEST COMPLETE!")
                return@buildString
            }

            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest by speaking to @dre@Mosol Rei@dbl@ deep in the|")
                append("@dbl@unexplored jungles of @dre@Southern Karamja@dbl@.|")
                append("@dbl@To start this quest I need to complete the following:-|")
                append("@dre@Jungle Potion|")
                append("@dbl@To complete this quest I'll need the following:-|")
                append("@dre@Level 20 Crafting|")
                append("@dre@Level 32 Agility|")
                append("@dbl@I also need to be able to defeat a @dre@level 86 Monster@dbl@.")
                return@buildString
            }
            append("@str@I spoke to Mosol Rei in South Karamja, and have agreed to|")
            append("@str@help his village. He gave me a 'Wampum belt'. I took the|")
            append("@str@belt to Trufitus in Tai Bwo Wannai.|")
            append("@str@After speaking to Trufitus I found that there is a legend|")
            append("@str@about a place called Ah Za Rhoon that may contain the key|")
            append("@str@to defeating Rashiliyia and the zombies invading Shilo Village.|")
            if (stage == STARTED || stage == FOUND_MOUND) {
                append("|@dbl@I need to find the location of '@dre@Ah Za Rhoon@dbl@'.")
                return@buildString
            }
            append("@str@I need to find the location of 'Ah Za Rhoon'.|")
            if (stage == SEARCHED_MOUND) {
                append("@dbl@I've found a @dre@mound of earth@dbl@ in the jungle which seems|")
                append("@dbl@curious.")
                return@buildString
            }
            append("@str@I've found a mound of earth in the jungle which seems|")
            append("@str@curious. I've used a spade to excavate the mound of earth.|")
            if (stage == DUG_MOUND) {
                append("@dbl@After using the spade on the @dre@mound of earth@dbl@ I hit granite|")
                append("@dbl@and discovered a dark @dre@fissure@dbl@.")
                return@buildString
            }
            append("@str@After using the spade on the mound of earth I hit granite|")
            append("@str@and discovered a dark fissure. I illuminated the fissure|")
            append("@str@and saw it was a long way down.|")
            if (stage == LIT_MOUND) {
                append("@dbl@I need to find the entrance to @dre@Ah Za Rhoon@dbl@, perhaps this|")
                append("@dre@fissure@dbl@ could be the way in?")
                return@buildString
            }
            append("@str@I attached a rope to the start of the fissure.|")
            if (stage == ROPED_MOUND) {
                append("@dbl@I need to find @dre@Ah Za Rhoon@dbl@, perhaps this @dre@rope@dbl@ down this|")
                append("@dre@fissure@dbl@ will give me some clues as to where it is.")
                return@buildString
            }
            append("@str@I climbed down the rope into some sort of underground cavern|")
            append("@str@system, I need to identify this place.|")
            if (stage >= ENTERED_TEMPLE && !hasClue(player, Clue.NOTES)) {
                append("@dbl@The @dre@cavern system@dbl@ I found might be @dre@Ah Za Rhoon@dbl@, if I could|")
                append("@dre@identify@dbl@ the @dre@cavern@dbl@ it would help a lot.|")
                if (hasClue(player, Clue.PLAQUE)) {
                    append("@str@Trufitus identified the plaque as coming from Ah Za Rhoon.|")
                    append("@str@The plaque also mentioned something about Zadimus.|")
                } else if (player.inventory.contains(PLAQUE)) {
                    append("@dbl@I've found a @dre@plaque@dbl@ which might be worth @dre@researching@dbl@.|")
                    append("@dbl@Perhaps @dre@Trufitus@dbl@ can give me a hand with this?|")
                }
                if (hasClue(player, Clue.TATTERED)) {
                    append("@str@I've read the tattered scroll, it gives details about Bervirius|")
                    append("@str@who was Rashiliyia's son.|")
                } else if (player.inventory.contains(TATTERED)) {
                    append("@dbl@I've found a @dre@tattered scroll@dbl@ behind a hidden bookcase this|")
                    append("@dbl@may help me to uncover some history of @dre@Rashiliyia@dbl@.|")
                }
                if (hasClue(player, Clue.CRUMPLED)) {
                    append("@str@I read the crumpled scroll, it said that Rashiliyia attacked|")
                    append("@str@people, it also said something about a ward.|")
                } else if (player.inventory.contains(CRUMPLED)) {
                    append("@dbl@I've found a @dre@crumbled scroll@dbl@ in a sack, this might help me to|")
                    append("@dbl@uncover some history of @dre@Rashiliyia@dbl@.|")
                }
                if (player.inventory.contains(SHARD)) {
                    append("@str@I buried Zadimus' remains and got a bone shard.|")
                } else if (player.inventory.contains(ZADIMUS_REMAINS)) {
                    append("@dbl@I've discovered the grisly @dre@remains @dbl@of some poor soul.|")
                }
                return@buildString
            }
            append("|@str@I'm pretty sure that the cavern accessed by the fissure is|")
            append("@str@the destroyed temple of Ah Za Rhoon. While in Ah Za|")
            append("@str@Rhoon I found a scroll which gave details of Bervirius and|")
            append("@str@where he was buried. I found his tomb on Cairn isle.|")
            if (hasClue(player, Clue.NOTES) && !hasClue(player, Clue.DOOR)) {
                append("@dbl@I should check this place out for possible clues about|")
                append("@dre@Rashiliyia @dbl@and her final@dre@ resting place@dbl@.|")
                append("@str@I searched the dolmen in Bervirius tomb and found a crystal,|")
                append("@str@some notes and a bone sword pommel. These items may help|")
                append("@str@me to locate Rashiliyia's Tomb.|")
                append("|@dbl@I need to look for @dre@Rashiliyia's@dbl@ final @dre@resting place@dbl@ perhaps|")
                append("@dbl@then I can find a way to stop her reign of terror.|")
                return@buildString
            }

            if (stage < KEY_USED && hasClue(player, Clue.DOOR)) {
                append("@dbl@I should check this place out for possible clues about|")
                append("@dre@Rashiliyia @dbl@and her final@dre@ resting place@dbl@.|")
                append("@str@I've found a door in the jungle to the North of Ah Za Rhoon|")
                append("@str@which I cannot get past. The lock is made out of bone!|")
                append("@dbl@If this is @dre@Rashiliyia's@dbl@ final resting place I'll probably need to|")
                append("@dbl@find a suitable @dre@key@dbl@ to get in.|")
                append("@str@I searched the dolmen in Bervirius tomb and found a crystal,|")
                append("@str@some notes and a bone sword pommel. These items may help|")
                append("@str@me to locate Rashiliyia's Tomb.|")
                append("|@dbl@I need to look for @dre@Rashiliyia's@dbl@ final @dre@resting place@dbl@ perhaps|")
                append("@dbl@then I can find a way to stop her reign of terror.|")
                append("@str@I've found a door in the jungle to the North of Ah Za Rhoon|")
                append("@str@which I cannot get past. The lock is made out of bone!||")
                append("@dbl@If this is @dre@Rashiliyia's@dbl@ final resting place I'll probably need to|")
                append("@dbl@find a suitable @dre@key@dbl@ to get in.|")
                return@buildString
            }
            append("@str@I've found a door in the jungle to the North of Ah Za Rhoon|")
            append("@str@which I cannot get past. The lock is made out of bone! I|")
            append("@str@made a bone key from the bone shard that Zadimus gave|")
            append("@str@me and I managed to get past the door.|")
            if (stage == KEY_USED) {
                append("@dbl@If this is @dre@Rashiliyia's@dbl@ final resting place I'd better search it|")
                append("@dbl@thoroughly and see if I can find her @dre@remains@dbl@.|")
                if ((player.inventory.contains(BEADS)) || (player.equipment.contains(BEADS))) {
                    append("@dbl@I've made a @dre@necklace@dbl@ which I've named '@dre@Beads of the dead@dbl@',|")
                    append("@dbl@hopefully these will protect me from @dre@Rashiliyia@dbl@|")
                }
                return@buildString
            }
            append("@str@I've made a necklace which I've named 'Beads of the dead',|")
            append("@str@hopefully these will protect me from Rashiliyia.|")
            if (stage <= ENTERED_WITH_BEADS) {
                val bones = bonesOffered(player)
                if (bones > 0) {
                    append("@str@I've found a door with skeletal carvings in it, in some places|")
                    append("@str@the door has recesses where bones should be.|")
                    if (bones == 1) {
                        append("@dbl@I've placed one @dre@bone@dbl@ in one of the @dre@recesses@dbl@.|")
                        append("@dbl@There are @dre@two recesses@dbl@ left.|")
                    } else {
                        append("@dbl@I've placed two @dre@bones@dbl@ in the door @dre@recesses@dbl@.|")
                        append("@dbl@There is @dre@one recess@dbl@ left.|")
                    }
                }
                append("|@dbl@If this is @dre@Rashiliyia's@dbl@ final resting place I'd better search it|")
                append("@dbl@thoroughly and see if I can find her @dre@remains@dbl@.|")
                return@buildString
            }
            append("@str@I found a door with skeletal carvings, some places in the door|")
            append("@str@had recesses. I've placed three bones in each of the|")
            append("@str@recesses this seemed to unlock the door.|")
            if (stage == OFFERED_BONES) {
                if (hasClue(player, Clue.ZOMBIE)) {
                    append("|@str@When I investigated the Dolmen in Rashiliya's Tomb room a|")
                    append("@str@Zombie Nazastarool attacked me. I managed to slay the|")
                    append("@str@Nazastarool.|")
                }
                if (hasClue(player, Clue.SKELETON)) {
                    append("@str@When I investigated the Dolmen in Rashiliya's Tomb room a|")
                    append("@str@Zombie Nazastarool attacked me which I slayed. A skeletal|")
                    append("@str@Nazastarool appeared after this but I managed to slay this|")
                    append("@str@guardian too.|")
                }
                if (hasClue(player, Clue.GHOST)) {
                    append("@str@When I investigated the Dolmen in Rashiliya's Tomb room a|")
                    append("@str@Zombie Nazastarool attacked me which I slayed. A skeletal|")
                    append("@str@Nazastarool appeared after this but I managed to slay this|")
                    append("@str@guardian too. The third and final guardian was a ghostly|")
                    append("@str@Nazastarool and after an epic battle, I defeated it.|")
                }
                append("@dbl@I need to find @dre@Rashiliya's remains@dbl@ so that I can put her|")
                append("@dre@spirit@dbl@ to rest.|")
                return@buildString
            }
            append("@str@When I investigated the Dolmen in Rashiliya's Tomb room a|")
            append("@str@Zombie Nazastarool attacked me which I slayed. A skeletal|")
            append("@str@Nazastarool appeared after this but I managed to slay this|")
            append("@str@guardian too.|")
            append("@str@The third and final guardian was a ghostly Nazastarool and|")
            append("@str@after an epic battle, I defeated it.|")
            if (player.inventory.contains(REMAINS)) {
                append("@str@I searched the dolmen in Rashiliyia's tomb and I found|")
                append("@str@Rashiliyia's remains.|")
                append("@dbl@I have @dre@Rashiliyia's remains@dbl@. I need to find a way to put|")
                append("@dbl@her @dre@spirit@dbl@ to @dre@rest@dbl@.")
            } else {
                append("@dbl@I need to find @dre@Rashiliya's remains@dbl@ so that I can put her|")
                append("@dre@spirit@dbl@ to rest.|")
            }
        }
        val journal = QuestJournalInterface("Shilo Village")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
