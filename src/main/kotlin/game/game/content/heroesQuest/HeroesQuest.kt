/* Mechanics adapted from LostCityRS/Content quest_hero at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.heroesQuest

import api.predef.ext.playJingle
import game.content.questRewards.QuestRewards.owns
import api.quest.QuestProgress
import game.content.dragonSlayer.DragonSlayer
import game.content.lostCity.LostCity
import game.content.merlinsCrystal.MerlinsCrystal
import game.content.shieldOfArrav.ShieldOfArrav
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The saved Heroes' Quest stages, proof handover, and revision-377 quest interface.
 *
 * @author lare96
 */
object HeroesQuest {
    const val ACHIETTIES = 796
    const val FIRE_BIRD = 139
    const val ICE_QUEEN = 795
    const val ICE_GLOVES = 1580
    const val FIRE_FEATHER = 1583
    const val RAW_LAVA_EEL = 2148
    const val LAVA_EEL = 2149
    const val ARMBAND = 1579
    const val JOURNAL_BUTTON = 7363
    const val APPLY = "What do I need to become a hero?"
    const val OFFER_PROOFS = "I brought the three proofs."
    const val NOT_STARTED = 0
    const val STARTED = 1
    const val PHOENIX_BRIEFED = 2
    const val PHOENIX_SPOKE_TO_ALFONSE = 3
    const val PHOENIX_SPOKE_TO_CHARLIE = 4
    const val PHOENIX_KILLED_GRIP = 5
    const val PHOENIX_OBTAINED_ARMBAND = 6
    const val BLACK_ARM_BRIEFED = 7
    const val BLACK_ARM_GAVE_PASSWORD = 8
    const val BLACK_ARM_OBTAINED_PAPERS = 9
    const val BLACK_ARM_PASSED_DISGUISE = 10
    const val BLACK_ARM_GAVE_PAPERS = 11
    const val BLACK_ARM_LOOTED_CHEST = 12
    const val BLACK_ARM_OBTAINED_ARMBAND = 13
    const val COMPLETE = 15

    private const val TITLE = "Heroes' Quest"
    private const val REWARD_MODEL = 1377
    private const val REQUIRED_POINTS = 55
    private val progress = QuestProgress(PersistentVarp.HEROES_QUEST, COMPLETE, 1)
    private val proofs = intArrayOf(FIRE_FEATHER, LAVA_EEL, ARMBAND)
    internal val experience = mapOf(
        Skill.ATTACK to 3_075.0, Skill.DEFENCE to 3_075.0, Skill.STRENGTH to 3_075.0,
        Skill.HITPOINTS to 3_075.0, Skill.RANGED to 2_075.0, Skill.FISHING to 2_725.0,
        Skill.COOKING to 2_825.0, Skill.WOODCUTTING to 1_575.0, Skill.FIREMAKING to 1_575.0,
        Skill.SMITHING to 2_275.0, Skill.MINING to 2_575.0, Skill.HERBLORE to 1_325.0
    )

    fun stage(player: Player): Int = progress.stage(player)

    fun canStart(player: Player): Boolean =
        player.varpManager.getValue(PersistentVarp.QUEST_POINTS) >= REQUIRED_POINTS &&
            DragonSlayer.stage(player) == DragonSlayer.COMPLETE && LostCity.stage(player) == LostCity.COMPLETE &&
            MerlinsCrystal.stage(player) == MerlinsCrystal.COMPLETE && ShieldOfArrav.completed(player)

    fun isInProgress(player: Player): Boolean = stage(player) in STARTED until COMPLETE

    fun hasProofs(player: Player): Boolean = player.inventory.containsAll(*proofs)

    fun achietties(player: Player, npc: Npc) {
        val dialogue = player.newDialogue().npc(ACHIETTIES, "Welcome to the Heroes' Guild.")
        when {
            stage(player) == NOT_STARTED -> dialogue.options(APPLY, {
                if (!canStart(it)) {
                    it.newDialogue().npc(ACHIETTIES, "I can give this assignment to adventurers with 55 quest points.",
                        "Finish Shield of Arrav, Lost City, Merlin's Crystal and Dragon Slayer first.").open()
                } else {
                    it.newDialogue().npc(ACHIETTIES, "Bring me a firebird feather from Entrana, a cooked lava eel,",
                        "and an armband from a master thief.")
                        .then { recruit ->
                            if (nearby(recruit, npc) && canStart(recruit)) advance(recruit, NOT_STARTED, STARTED)
                        }.open()
                }
            }, "I'm just visiting.", {})
            stage(player) == COMPLETE -> dialogue.npc(ACHIETTIES, "Good to see you, hero.")
            hasProofs(player) -> dialogue.options(OFFER_PROOFS, {
                it.newDialogue().npc(ACHIETTIES, "The feather, the eel and the armband. You've earned the title of hero.")
                    .then { hero -> finish(hero, npc) }.open()
            }, "I need a moment.", {})
            else -> dialogue.npc(ACHIETTIES, "I'm still waiting for the three proofs.",
                "Check your journal if you need directions.")
        }
        dialogue.open()
    }

    internal fun advance(player: Player, expected: Int, next: Int): Boolean {
        if (stage(player) != expected || !progress.advance(player, next)) return false
        refresh(player)
        return true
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

    internal fun finish(player: Player, achietties: Npc) {
        val current = stage(player)
        if (achietties.id != ACHIETTIES || !nearby(player, achietties) ||
            current !in STARTED until COMPLETE || !hasProofs(player) || !progress.complete(player, current)) return

        proofs.forEach { player.inventory.remove(it) }
        experience.forEach { (skill, reward) -> player.skill(skill).experience += reward }
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Hero's Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, REWARD_MODEL))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("Access to the Heroes' Guild", 12151)
                plr.sendText("A total of 29,250 XP", 12152)
                plr.sendText("spread over twelve skills", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage > BLACK_ARM_OBTAINED_ARMBAND) {
                append("@str@I gave Achietties an Entranan firebird feather, a cooked|")
                append("@str@lava eel from a dangerous fishing spot and (after some|")
                append("@str@difficulty) a master thief's armband, and proved myself|")
                append("@str@worthy of entrance to the Heroes' Guild.|")
                append("@dre@QUEST COMPLETE!")
                return@buildString
            }

            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest by speaking to @dre@Achietties@dbl@ at the|")
                append("@dbl@entrance to the @dre@Heroes' Guild@dbl@ in @dre@Burthorpe@dbl@.")
                return@buildString
            }
            append("@dre@Achietties@dbl@ will let me into the @dre@Heroes' Guild@dbl@ if I can get:|")
            if (owns(player, FIRE_FEATHER)) {
                append("@str@1) An Entranan firebird feather - I now have one!|")
                append("@str@The high priest on Entrana confirmed that a firebird exists|")
                append("@str@on their island. I needed to equip ice gloves (from the|")
                append("@str@Ice Queen within White Wolf Mountain) to pick up the|")
                append("@str@feather from the firebird I defeated on Entrana.|")
            } else {
                append("@dbl@1) An @dre@Entranan firebird feather@dbl@.|")
                if (owns(player, ICE_GLOVES)) {
                    append("@str@The high priest of Entrana confirmed that a firebird exists|")
                    append("@str@on their island and I obtained ice gloves from the Ice Queen|")
                    append("@str@within White Wolf Mountain to pick up the feather.|")
                    append("@dbl@I need to defeat the @dre@firebird@dbl@ on @dre@Entrana@dbl@ and retrieve|")
                    append("@dbl@an @dre@Entranan firebird feather@dbl@ with the @dre@ice gloves@dbl@ equipped.|")
                } else {
                    append("@dbl@I should check if anyone important on @dre@Entrana@dbl@ knows|")
                    append("@dbl@where I can find an Entrana firebird.|")
                }
            }

            if (owns(player, LAVA_EEL)) {
                append("@str@2) A cooked lava eel - I now have one!|")
                append("@str@Gerrant, the fishing shop owner in Port Sarim, told me I'll|")
                append("@str@need a lava-proof fishing rod. I can make this oily fishing|")
                append("@str@rod by covering an ordinary fishing rod with fire-proof|")
                append("@str@blamish oil. To make the oil he gave me a jar of blamish|")
                append("@str@slime to mix with harralander and water.|")
                append("@str@I oiled a fishing rod and used it to catch a lava eel.|")
            } else {
                append("@dbl@2) A @dre@cooked lava eel.|")
                if (owns(player, RAW_LAVA_EEL) || owns(player, 1585) || owns(player, 1581) || owns(player, 1582)) {
                    append("@str@Gerrant, the fishing shop owner in Port Sarim, told me I'll|")
                    append("@str@need a lava-proof fishing rod. I can make this oily fishing|")
                    append("@str@rod by covering an ordinary fishing rod with fire-proof|")
                    append("@str@blamish oil. To make the oil he gave me a jar of blamish|")
                    append("@str@slime to mix with harralander and water.|")
                }
                if (owns(player, RAW_LAVA_EEL)) {
                    append("@dbl@I now have a @dre@raw lava eel@dbl@, but I need to @dre@cook@dbl@ it.|")
                } else if (owns(player, 1585)) {
                    append("@dbl@I can catch a @dre@lava eel@dbl@ with my @dre@oily fishing rod.|")
                } else if (owns(player, 1581) || owns(player, 1582)) {
                    append("@dbl@I can make an @dre@oily fishing rod@dbl@ with Gerrant's @dre@slime@dbl@.|")
                } else {
                    append("@dbl@I should speak to a @dre@fishing expert@dbl@.|")
                }
            }

            if (owns(player, ARMBAND)) {
                append("@str@3) A master thief's armband - I now have one!|")
            } else {
                append("@dbl@3) A @dre@master thief's armband.|")
            }

            if (stage == BLACK_ARM_OBTAINED_ARMBAND) {
                append("@str@I spoke to Katrine about the master thief's armband. She|")
                append("@str@told me I can get one by stealing one of Pete's candlesticks.|")
                append("@str@I used the Black Arm password to enter the Brimhaven Black|")
                append("@str@Arm hideout, south-east of the Shrimp and Parrot.|")
                append("@str@Trobert, the Brimhaven Black Arm leader, told me that the|")
                append("@str@key to the treasure room is carried by Grip, Scarface Pete's|")
                append("@str@head guard. He provided me with the ID papers of Grip's new|")
                append("@str@deputy, a deserter from the Black Knight's Fortress.|")
                append("@str@I managed to pass myself off as Hartigen the Black|")
                append("@str@Knight and enter Scarface Pete's mansion.|")
                append("@str@I presented myself to Grip, who has the key to the|")
                append("@str@treasure room.|")
                append("@str@With the help of a Phoenix Gang member who killed Grip|")
                append("@str@for me, I managed to get a candlestick from the chest in|")
                append("@str@the treasure room of Scarface Pete's mansion.|")
                append("@str@I gave Scarface Pete's candlestick to Katrine, and in|")
                append("@str@reward she gave me a master thief's armband.|")
            } else if (stage == PHOENIX_OBTAINED_ARMBAND) {
                append("@str@I spoke to Straven about the Master Thieves Armband.|")
                append("@str@Then I told Alfonse the password 'Gherkin'.|")
                append("@str@Charlie told me about a secret door into Scarface Pete's|")
                append("@str@hideout, but he couldn't find a way of getting through it.|")
                append("@str@A rival gang member collected a candlestick for me after I|")
                append("@str@killed Grip and got the Treasure Room key for them.|")
                append("@str@I gave Straven Scarface Pete's candlestick, and in reward|")
                append("@str@he gave me a Master Thieves Armband to prove my skills.|")
            } else {
                if (ShieldOfArrav.phoenixStage(player) >= ShieldOfArrav.PHOENIX_JOINED) {
                    append("@dbl@I worked with the @dre@Phoenix Gang@dbl@ when I was searching for the|")
                    append("@dre@Shield of Arrav@dbl@. I should visit their hideout, maybe they can|")
                    append("@dbl@help me.|")
                    if (stage < PHOENIX_BRIEFED) {
                        return@buildString
                    }
                    append("@str@I spoke to Straven about the Master Thieves Armband.|")
                    if (stage == PHOENIX_BRIEFED) {
                        append("@dbl@He told me that I can get one by stealing @dre@Pete's Candlestick|")
                        append("@dbl@I should use the password he gave me at @dre@Brimhaven")
                        return@buildString
                    }
                    append("@str@Then I told Alfonse the password 'Gherkin'.|")
                    if (stage == PHOENIX_SPOKE_TO_ALFONSE) {
                        append("@dbl@He said I should speak to @dre@Charlie@dbl@ round the back")
                        return@buildString
                    }
                    append("@str@Charlie told me about a secret door into Scarface Pete's|")
                    append("@str@hideout, but he couldn't find a way of getting through it.|")
                    if (stage == PHOENIX_SPOKE_TO_CHARLIE) {
                        append("@dbl@Maybe @dre@another player@dbl@ can help me get through this @dre@door@dbl@?")
                        return@buildString
                    }
                    append("@str@A rival gang member collected a candlestick for me after I|")
                    append("@str@killed Grip and got the Treasure Room key for them.|")
                    append("@dbl@As soon as they have given me my @dre@candlestick@dbl@ I should|")
                    append("@dbl@head back to @dre@Varrock@dbl@ and give it to @dre@Straven@dbl@ for my @dre@reward|")
                } else {
                    if (stage < BLACK_ARM_BRIEFED) {
                        append("@dre@Katrine@dbl@ (the leader of the @dre@Black Arm Gang@dbl@ in @dre@south-west|")
                        append("@dre@Varrock@dbl@) can help me.")
                        return@buildString
                    }
                    append("@str@I spoke to Katrine about the master thief's armband. She|")
                    append("@str@told me I can get one by stealing one of Pete's candlesticks.|")
                    if (stage == BLACK_ARM_BRIEFED) {
                        append("@dbl@I should say the password she gave me at @dbl@the @dre@Black|")
                        append("@dre@Arm hideout@dbl@ in @dre@Brimhaven@dbl@. @dbl@It's located @dre@south-east@dbl@ of|")
                        append("@dbl@the @dre@Shrimp and Parrot@dbl@.")
                        return@buildString
                    }
                    append("@str@I used the Black Arm password to enter the Brimhaven Black|")
                    append("@str@Arm hideout, south-east of the Shrimp and Parrot.|")
                    if (stage == BLACK_ARM_GAVE_PASSWORD) {
                        append("@dbl@I should speak to other gang members in the hideout for")
                        append("@dbl@help.")
                        return@buildString
                    }
                    append("@str@Trobert, the Brimhaven Black Arm leader, told me that the|")
                    append("@str@key to the treasure room is carried by Grip, Scarface Pete's|")
                    append("@str@head guard. He provided me with the ID papers of Grip's new|")
                    append("@str@deputy, a deserter from the Black Knight's Fortress.|")
                    if (stage == BLACK_ARM_OBTAINED_PAPERS) {
                        append("@dbl@I need to disguise myself as @dre@Hartigen the Black Knight@dbl@ in|")
                        append("@dbl@order to get inside @dre@Scarface Pete's mansion.")
                        return@buildString
                    }
                    append("@str@I managed to pass myself off as Hartigen the Black|")
                    append("@str@Knight and enter Scarface Pete's mansion.|")
                    if (stage == BLACK_ARM_PASSED_DISGUISE) {
                        append("@dbl@Now I need to present myself to @dre@Grip@dbl@, the head guard.")
                        return@buildString
                    }
                    append("@str@I presented myself to Grip, who has the key to the|")
                    append("@str@treasure room.|")
                    if (stage == BLACK_ARM_GAVE_PAPERS) {
                        append("@dbl@I can move around the hideout, but now I need @dre@Grip's key|")
                        append("@dbl@ to get into the @dre@treasure room@dbl@ and get the @dre@candlestick@dbl@.|")
                        append("@dbl@Maybe @dre@another player@dbl@ can help me discreetly defeat @dre@Grip@dbl@?|")
                        return@buildString
                    }
                    append("@str@With the help of a Phoenix Gang member who killed Grip|")
                    append("@str@for me, I managed to get a candlestick from the chest in|")
                    append("@str@the treasure room of Scarface Pete's mansion.|")
                    append("@dbl@After rewarding the player who assisted me, I should take|")
                    append("@dre@the Pete's candlestick@dbl@ to @dre@Katrine@dbl@ for my @dre@master thief's|")
                    append("@dre@armband@dbl@.|")
                }
            }

            if (owns(player, ARMBAND) && owns(player, LAVA_EEL) && owns(player, FIRE_FEATHER)) {
                append("@dbl@I have @dre@all required items@dbl@. I should give them to @dre@Achietties@dbl@ at|")
                append("@dbl@the entrance to the @dre@Heroes' Guild@dbl@ in @dre@Burthorpe@dbl@.")
            }
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
