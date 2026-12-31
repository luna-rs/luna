/*
 * Mechanics adapted from LostCityRS/Content scripts/quests/quest_dragon,
 * revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
 */
package game.content.dragonSlayer

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter
import kotlin.random.Random

/**
 * Tracks the Dragon Slayer story and credits its rewards through the native Elvarg death hook.
 *
 * @author lare96
 */
object DragonSlayer {
    const val GUILD_MASTER = 198
    const val ELVARG = 742
    const val OZIACH = 747
    const val MAZE_MAP_PART = 1535
    const val WORMBRAIN_MAP_PART = 1536
    const val ORACLE_MAP_PART = 1537
    const val CRANDOR_MAP = 1538
    const val ANTI_DRAGON_SHIELD = 1540
    const val JOURNAL_BUTTON = 7383

    const val GUILD_MASTER_SPOKEN_TO = 1
    const val OZIACH_SPOKEN_TO = 2
    const val SHIP_BOUGHT = 3
    const val SHIP_REPAIRED = 7
    const val MAP_GIVEN_TO_NED = 8
    const val SAILED_TO_CRANDOR = 9
    const val COMPLETE = 10

    private const val REWARD_XP = 18_650
    private val progress = QuestProgress(PersistentVarp.DRAGON_SLAYER, COMPLETE, 2)
    private val elvargLairExit = Position(2846, 9636)
    val mapParts = listOf(MAZE_MAP_PART, WORMBRAIN_MAP_PART, ORACLE_MAP_PART)

    /**
     * The passage changes the sailing notes after the shipwreck.
     */
    private var Player.foundCrandorPassage by Attr.boolean().persist("dragon_slayer_found_crandor_passage")

    internal fun discoveredPassage(player: Player) {
        player.foundCrandorPassage = true
    }

    fun stage(player: Player): Int = progress.stage(player)

    fun collectingMap(player: Player): Boolean = stage(player) in OZIACH_SPOKEN_TO until MAP_GIVEN_TO_NED

    internal fun advance(player: Player, next: Int) {
        if (progress.advance(player, next)) refresh(player)
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    /**
     * Combines the three distinct carried pieces, including when the inventory is full at the start.
     */
    internal fun assembleMap(player: Player) {
        val inventory = player.inventory
        if (!collectingMap(player)) return
        if (!inventory.containsAll(*mapParts.toIntArray())) {
            player.sendMessage("You need all three pieces to assemble the Crandor map.")
            return
        }
        val pieces = mapParts.map { Item(it, inventory.computeAmountForId(it)) }
        inventory.updateAll(listOf(Item(CRANDOR_MAP)), pieces)
        player.newDialogue().text("You fit the three pieces together.", "The map shows a route through the reefs to Crandor.").open()
    }

    /**
     * Requires the native kill credit and the final hit. Public combat with Elvarg awards quest progress only
     * to a player who has reached the encounter in the story.
     */
    internal fun elvargDefeated(player: Player, elvarg: Npc) {
        if (elvarg.combat.lastDamageReceived?.attacker !== player || player.state != EntityState.ACTIVE || !player.isAlive ||
            !progress.complete(player, SAILED_TO_CRANDOR)) return

        player.varpManager.setAndSendValue(PersistentVarp.DRAGON_SLAYER_SHIP_REPAIRS, 0)
        player.varpManager.setAndSendValue(PersistentVarp.DRAGON_SLAYER_NED_HIRED, 0)
        for (id in listOf(Skill.STRENGTH, Skill.DEFENCE)) {
            val skill = player.skill(id)
            skill.experience += REWARD_XP
        }
        if (player.z == 0 && player.x in 2847..2863 && player.y in 9628..9646) player.move(elvargLairExit)
        refresh(player)
        player.playJingle(when (Random.nextInt(4)) {
            0 -> Jingles.QUEST_COMPLETE_3
            1 -> Jingles.QUEST_COMPLETE_2
            else -> Jingles.QUEST_COMPLETE_1
        })
        player.sendMessage("Congratulations! Quest complete!")
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nDragon Slayer Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, 1127))
                plr.sendText("${progress.questPoints} Quest Points", 12150)
                plr.sendText("18,650 Strength XP", 12151)
                plr.sendText("18,650 Defence XP", 12152)
                plr.sendText("Ability to equip", 12153)
                plr.sendText("Rune Platebodies", 12154)
                plr.sendText("", 12155)
            }
        })
    }

    internal fun nearby(player: Player, npc: Npc, distance: Int = 3): Boolean =
        player.state == EntityState.ACTIVE && player.isAlive && !player.isLocked && npc.state == EntityState.ACTIVE &&
            player.z == npc.z && player.position.isWithinDistance(npc.position, distance)

    /**
     * Shows the player's next story objective on the native quest journal.
     */
    fun journal(player: Player) {
        val stage = stage(player)
        fun shipRepairs() = buildString {
            if (player.varpManager.getValue(PersistentVarp.DRAGON_SLAYER_SHIP_REPAIRS) < 3) {
                append("@dbl@My ship will need some repairs, using @dre@wooden planks@dbl@ and|@dre@steel nails@dbl@, before it is seaworthy again.|")
            } else {
                append("@str@I have repaired my ship using wooden planks and steel|@str@nails.|")
            }
        }
        fun shieldCheck() = buildString {
            if (player.inventory.contains(ANTI_DRAGON_SHIELD) || player.bank.contains(ANTI_DRAGON_SHIELD) || player.equipment.contains(ANTI_DRAGON_SHIELD)) {
                append("@str@The Duke of Lumbridge gave me an anti-dragonbreath|@str@shield.|")
            } else {
                append("@dbl@I should ask the @dre@Duke of Lumbridge@dbl@ for an @dre@anti-|@dre@dragonbreath shield@dbl@.|")
            }
        }
        fun oracleRhyme() = buildString {
            append("@dbl@I asked the @dre@Oracle@dbl@ about the lost map piece, and she told|@dbl@me the following rhyme:|")
            append("@dre@The map's behind a door below,|")
            append("@dre@but entering is rather tough.|")
            append("@dre@This is what you need to know:|")
            append("@dre@You must use the following stuff...|")
            append("@dre@First, a drink used by a mage.|")
            append("@dre@Next, some worm string, changed to sheet.|")
            append("@dre@Then, a small crustacean cage.|")
            append("@dre@Last, a bowl that's not seen heat.|")
        }
        fun mapPieces() = buildString {
            if (stage < MAP_GIVEN_TO_NED) {
                if (player.inventory.contains(MAZE_MAP_PART) || player.inventory.contains(CRANDOR_MAP)) {
                    append("@str@I found the piece of the map that was hidden in Melzar's|@str@Maze.|")
                } else {
                    append("@dbl@One-third of the map is in @dre@Melzar's Maze@dbl@, near|@dre@Rimmington@dbl@.|")
                }
                if (player.inventory.contains(ORACLE_MAP_PART) || player.inventory.contains(CRANDOR_MAP)) {
                    append("@str@I found the piece of the map that was hidden in beneath Ice|@str@Mountain.|")
                } else {
                    if (player.varpManager.getValue(PersistentVarp.DRAGON_SLAYER_ORACLE) == 2) {
                        append(oracleRhyme())
                    } else {
                        append("@dbl@One-third of the map is hidden, and only the @dre@Oracle@dbl@ on @dre@Ice|@dre@Mountain@dbl@ will know where it is.|")
                    }
                }
                if (player.inventory.contains(WORMBRAIN_MAP_PART) || player.inventory.contains(CRANDOR_MAP)) {
                    append("@str@I found the piece of the map that the goblin, Wormbrain,|@str@stole.|")
                } else {
                    append("@dbl@One-third of the map was stolen by a @dre@goblin@dbl@ from the|@dre@Goblin Village@dbl@.|")
                }
            } else {
                append("@str@I found the piece of the map that was hidden in Melzar's|@str@Maze.|")
                append("@str@I found the piece of the map that was hidden in beneath Ice|@str@Mountain.|")
                append("@str@I found the piece of the map that the goblin, Wormbrain,|@str@stole.|")
            }
        }
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by speaking to the @dre@Guildmaster@dbl@ in|@dbl@the @dre@Champions' Guild@dbl@, south-west of Varrock.|")
                append("@dbl@I will need to be able to defeat a @dre@level 83 dragon@dbl@.|")
                if (player.varpManager.getValue(PersistentVarp.QUEST_POINTS) < 32) {
                    append("@dbl@To enter the Champions' Guild I need @dre@32 Quest Points@dbl@.")
                } else {
                    append("@str@To enter the Champions' Guild I need 32 Quest Points.")
                }
                return@buildString
            }
            append("@str@The Guildmaster of the Champions' Guild said his friend|@str@Oziach could help me with a Rune Plate mail body.|")
            if (stage > GUILD_MASTER_SPOKEN_TO) {
                append("@dre@Oziach@dbl@ will sell me @dre@Rune Plate Mail@dbl@ if I can prove myself|@dbl@worthy by killing the @dre@Dragon Elvarg@dbl@ who lives on @dre@Crandor@dbl@|")
            }

            if (stage == GUILD_MASTER_SPOKEN_TO) {
                append("@dbl@I should speak to @dre@Oziach@dbl@, who lives by the cliffs to the|@dbl@west of @dre@Edgeville@dbl@.")
            }

            if (stage == OZIACH_SPOKEN_TO) {
                if (player.varpManager.getValue(PersistentVarp.DRAGON_SLAYER_ORACLE) < 1 || player.varpManager.getValue(PersistentVarp.DRAGON_SLAYER_SHIELD) < 1 || player.varpManager.getValue(PersistentVarp.DRAGON_SLAYER_WORMBRAIN) < 1) {
                    append("@dbl@I should return to @dre@Oziach@dbl@ for more detailed instructions.")
                } else {
                    append("@dbl@To defeat the dragon I will need to find a @dre@map@dbl@ to|@dbl@Crandor, a @dre@ship@dbl@, a @dre@captain@dbl@ to take me there and some kind|")
                    append("@dbl@of @dre@protection@dbl@ against the dragon's breath.|")
                    append(mapPieces())
                    append(shieldCheck())
                    append("@dbl@I should see if there is a @dre@ship@dbl@ for sale in @dre@Port Sarim@dbl@.|")
                }
            }

            if (stage == SHIP_BOUGHT) {
                if (player.varpManager.getValue(PersistentVarp.DRAGON_SLAYER_ORACLE) < 1 || player.varpManager.getValue(PersistentVarp.DRAGON_SLAYER_SHIELD) < 1 || player.varpManager.getValue(PersistentVarp.DRAGON_SLAYER_WORMBRAIN) < 1) {
                    append("@dbl@I should return to @dre@Oziach@dbl@ for more detailed instructions.")
                } else {
                    append("@dbl@To defeat the dragon I will need to find a @dre@map@dbl@ to|@dbl@Crandor, a @dre@ship@dbl@, a @dre@captain@dbl@ to take me there and some kind|")
                    append("@dbl@of @dre@protection@dbl@ against the dragon's breath.|")
                    append(mapPieces())
                    append(shieldCheck())
                    append("@str@I bought a ship in Port Sarim called the Lady Lumbridge.|")
                    append(shipRepairs())
                    append("@dbl@I still need to find a @dre@captain@dbl@ for my ship.|")
                }
            }

            if (stage == SHIP_REPAIRED) {
                append("@dbl@To defeat the dragon I will need to find a @dre@map@dbl@ to|@dbl@Crandor, a @dre@ship@dbl@, a @dre@captain@dbl@ to take me there and some kind|")
                append("@dbl@of @dre@protection@dbl@ against the dragon's breath.|")
                append(mapPieces())
                append(shieldCheck())
                append("@str@I bought a ship in Port Sarim called the Lady Lumbridge.|")
                append(shipRepairs())
                append("@dbl@I still need to find a @dre@captain@dbl@ for my ship.|")
            }

            if (stage == MAP_GIVEN_TO_NED) {
                append(mapPieces())
                append(shieldCheck())
                append("@str@I bought a ship in Port Sarim called the Lady Lumbridge.|")
                append(shipRepairs())
                append("@str@Captain Ned from Draynor Village has agreed to sail the|@str@ship to Crandor for me.|")
                append("@dbl@Now I should go to my ship in @dre@Port Sarim@dbl@ and set sail for|@dre@Crandor@dbl@!")
            }

            if (stage == SAILED_TO_CRANDOR) {
                append(mapPieces())
                append(shieldCheck())
                if (player.foundCrandorPassage) {
                    append("@str@Now that I have found the secret passage leading from|@str@Karamja to Crandor I don't need to worry about having a|@str@seaworthy ship or a captain fit to sail it anymore.|")
                } else {
                    append("@str@Captain Ned from Draynor Village has agreed to sail the|@str@ship to Crandor for me.|")
                    append(shipRepairs())
                }
                append("@dbl@Now all I need to do is kill the @dre@dragon@dbl@!")
            }

            if (stage >= COMPLETE) {
                append("@str@The Guildmaster of the Champions' Guild said his friend|@str@Oziach could help me with a Rune Plate mail body.|")
                append("@str@Oziach would sell me Rune Plate Mail if I could prove myself|@str@worthy by killing the Dragon Elvarg who lives on Crandor|")
                append("@str@I now had all three pieces of the map to Crandor|")
                append("@str@I successfully got the first map piece from Melzar's Maze.|")
                append("@str@I retrieved the second map piece from the Dwarven Mines.|")
                append("@str@I got the third map piece from a Goblin called Wormbrain.||")
                append("@str@I bought a ship in Port Sarim called the Lady Lumbridge.|")
                append("@str@Captain Ned from Draynor Village had agreed to sail the|@str@ship to Crandor for me.||")
                append("@str@My ship crash landed on Crandor, but luckily for me after|@str@defeating Elvarg I could use the secret passage leading to|@str@Karamja and make my way back home triumphant.||")
                append("@str@Now I had proved myself worthy by killing Elvarg, Oziach|@str@agreed to sell me Rune Plate, the armour of heroes!||")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("Dragon Slayer")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
