package game.content.natureSpirit

import api.predef.*
import api.predef.ext.*
import api.quest.QuestProgress
import game.content.mortMyre.MortMyre
import game.content.priestInPeril.PriestInPeril
import game.content.restlessGhost.RestlessGhost
import game.obj.entrances.Entrances
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Native Nature Spirit stages and rewards, following Lost City Content's 377-wip quest_druidspirit.
 *
 * @author lare96
 */
object NatureSpirit {
    const val DREZEL = PriestInPeril.DREZEL
    const val FILLIMAN = 1050
    const val SPIRIT = 1051
    const val ULIZIUS = 1054
    const val BOWL = 2964
    const val MIRROR = 2966
    const val JOURNAL = 2967
    const val SCROLL = 2968
    const val USED_SCROLL = 2969
    const val AMULET = RestlessGhost.AMULET
    const val NATURE_STONE = 3527
    const val FAITH_STONE = 3528
    const val SPIRIT_STONE = 3529
    const val JOURNAL_BUTTON = 8137
    const val REWARD_INTERFACE = 12140
    val swampGates = setOf(3506, 3507)

    val bowl = Position(3437, 3337)
    val tree = Position(3439, 3338)
    val entrance = Position(3440, 3337)
    val filliman = Position(3440, 3336)
    val natureStone = Position(3439, 3336)
    val faithStone = Position(3440, 3335)
    val spiritStone = Position(3441, 3336)
    val pool = Position(3441, 9740, 1)
    val interior = Position(3442, 9738, 1)
    val drezel = Position(3440, 9895)
    const val NATURE_OFFERED = 1
    const val SPIRIT_OFFERED = 2
    const val OFFERINGS = NATURE_OFFERED or SPIRIT_OFFERED

    const val UNSTARTED = 0
    const val STARTED = 5
    const val ENTERED_SWAMP = 10
    const val FAILED_TALK = 15
    const val SPOKEN = 20
    const val REFLECTION = 25
    const val RETURNED_JOURNAL = 30
    const val RECEIVED_SCROLL = 35
    const val BLESSED = 40
    const val CAST_SCROLL = 45
    const val PICKED_FUNGUS = 50
    const val IDENTIFIED_FUNGUS = 55
    const val RITUAL = 60
    const val ENTERED_GROTTO = 65
    const val TRANSFORMED = 70
    const val BLESSED_SICKLE = 75
    const val CAST_SICKLE = 80
    const val PICKED_BLOOM = 85
    const val FILLED_POUCH = 90
    const val FIRST_GHAST = 95
    const val SECOND_GHAST = 100
    const val THIRD_GHAST = 105
    const val COMPLETE = 110

    private const val TITLE = "Nature Spirit"
    private val progress = QuestProgress(PersistentVarp.NATURE_SPIRIT, COMPLETE, 2)
    private val starterFood = listOf(Item(2327, 3), Item(2323, 3))

    fun stage(player: Player) = progress.stage(player)
    fun offerings(player: Player) = player.varpManager.getValue(PersistentVarp.NATURE_SPIRIT_OFFERINGS)
    fun ghostSpeak(player: Player) = AMULET in player.equipment
    fun restlessGhostDone(player: Player) = RestlessGhost.stage(player) >= RestlessGhost.COMPLETE
    fun priestInPerilDone(player: Player) = PriestInPeril.stage(player) >= PriestInPeril.COMPLETE
    fun canStart(player: Player) = restlessGhostDone(player) && priestInPerilDone(player)

    fun advance(player: Player, expected: Int, next: Int): Boolean {
        if (stage(player) != expected || !player.isAlive || !progress.advance(player, next)) return false
        refresh(player)
        return true
    }

    fun start(player: Player) {
        if (!canStart(player) || stage(player) != UNSTARTED) return
        if (player.inventory.computeRemainingSize() < 6) {
            player.sendMessage("Make six spaces for the food Drezel wants you to take.")
            return
        }
        if (advance(player, UNSTARTED, STARTED)) {
            player.inventory.updateAll(starterFood, emptyList())
            Entrances.itemBox(player, 2327, "Drezel gives you three meat pies and three apple pies for the journey.")
        }
    }

    fun enteredSwamp(player: Player) {
        advance(player, STARTED, ENTERED_SWAMP)
    }

    fun liftedBowl(player: Player, groundItem: GroundItem) {
        if (groundItem.id != BOWL || groundItem.position != bowl || !groundItem.isGlobal ||
            MIRROR in player.inventory || player.world.locator.findItems(bowl, 0) {
                it.id == MIRROR && it.isVisibleTo(player)
            }.isNotEmpty()) return
        player.world.addItem(MIRROR, position = bowl, plr = player)
        player.sendMessage("You find a small mirror under the washing bowl.")
    }

    fun searchTree(player: Player) {
        if (stage(player) !in ENTERED_SWAMP until RETURNED_JOURNAL || JOURNAL in player.inventory) {
            player.sendMessage("You find nothing interesting.")
        } else if (player.inventory.add(Item(JOURNAL))) {
            Entrances.itemBox(player, JOURNAL, "You find Filliman Tarlock's journal tucked inside a knot in the tree.")
        } else {
            player.sendMessage("You need a free inventory space for the journal.")
        }
    }

    fun giveScroll(player: Player) {
        val current = stage(player)
        if (current !in RETURNED_JOURNAL..IDENTIFIED_FUNGUS || SCROLL in player.inventory) return
        if (!player.inventory.add(Item(SCROLL))) {
            player.sendMessage("You need a free inventory space for the scroll.")
            return
        }
        if (current == RETURNED_JOURNAL) advance(player, RETURNED_JOURNAL, RECEIVED_SCROLL)
        Entrances.itemBox(player, SCROLL, "Filliman gives you a Druidic spell.")
    }

    fun offer(player: Player, index: Int, item: Int, flag: Int) {
        if (stage(player) !in PICKED_FUNGUS until RITUAL) return
        val flags = offerings(player)
        if (flags and flag != 0) {
            player.sendMessage("This stone seems to be complete already.")
            return
        }
        if (player.inventory[index]?.id != item) return
        player.inventory[index] = null
        player.varpManager.setAndSendValue(PersistentVarp.NATURE_SPIRIT_OFFERINGS, flags or flag)
        player.sendMessage(if (flag == NATURE_OFFERED) "The stone seems to absorb the fungus."
                           else "The stone seems to absorb the spell scroll.")
    }

    fun blessSickle(player: Player) {
        if (stage(player) != TRANSFORMED) return
        val index = player.inventory.computeIndexForId(MortMyre.SILVER_SICKLE)
        if (index < 0 || player.inventory.isFull) {
            player.sendMessage("Bring a silver sickle and leave a space for the pouch.")
            return
        }
        if (!advance(player, TRANSFORMED, BLESSED_SICKLE)) return
        player.inventory[index] = Item(MortMyre.BLESSED_SICKLE)
        player.inventory.add(Item(MortMyre.EMPTY_POUCH))
        Entrances.itemBox(player, MortMyre.BLESSED_SICKLE, "Filliman blesses your sickle and gives you a druid pouch.")
    }

    fun killedGhast(player: Player) {
        val current = stage(player)
        if (current in FILLED_POUCH..SECOND_GHAST && advance(player, current, current + 5)) {
            val kills = (current + 5 - FILLED_POUCH) / 5
            player.sendMessage("You have released ${kills} of the three ghasts' spirits.")
        }
    }

    fun finish(player: Player) {
        if (!player.isAlive || !progress.complete(player, THIRD_GHAST)) return
        player.crafting.addExperience(3000.0)
        player.hitpoints.addExperience(2000.0)
        player.defence.addExperience(2000.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(REWARD_INTERFACE) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the 'Nature Spirit' Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, MortMyre.BLESSED_SICKLE))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("3,000 Crafting XP", 12151)
                plr.sendText("2,000 Hitpoints XP", 12152)
                plr.sendText("2,000 Defence XP", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val color = when (stage(player)) {
            UNSTARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, color))
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            val enteredGrotto = StringBuilder()
            enteredGrotto.append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
            enteredGrotto.append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
            enteredGrotto.append("@str@I've communicated with Filliman using the amulet of|@str@ghostspeak.|")
            enteredGrotto.append("@str@I managed to convince Filliman that he's a ghost.|@str@Filliman is looking for his journal to help him plan what his|")
            enteredGrotto.append("@str@next step is.|")
            enteredGrotto.append("@str@I've given Filliman his journal. I wonder what he plans to do|@str@now?|")
            enteredGrotto.append("@str@I've agreed to help Filliman become a nature spirit.|@str@I need to find 'something from nature', 'something of|")
            enteredGrotto.append("@str@faith' and 'something of the spirit-to-become freely given'.|")
            enteredGrotto.append("@str@Filliman gave me a 'bloom' spell to cast in the swamp.|@str@With the bloom spell I can collect 'Something of nature.'|")
            enteredGrotto.append("@str@I've been blessed at the temple by Drezel.|")
            enteredGrotto.append("@str@I've cast the bloom spell in the swamp.|")
            enteredGrotto.append("@str@I collected a Mort Myre Fungi.|")
            enteredGrotto.append("@str@I mannaged to get all the required items that Filliman|@str@asked for.|")
            enteredGrotto.append("@str@He says that he can cast the spell now which will transform|@str@him into a Nature Spirit.|")
            enteredGrotto.append("@str@I entered Fillimans grotto as he asked me to.|")
            when (stage) {
                UNSTARTED -> {
                    append("@dbl@I can start this quest by speaking to @dre@Drezel@dbl@ in the|@dre@Mausoleum@dbl@ beneath @dre@Paterdomus@dbl@.||")
                    append("@dbl@This quest has the following requirements:|")
                    if (restlessGhostDone(player)) {
                        append("@str@The Restless Ghost|")
                    } else {
                        append("@dre@The Restless Ghost|")
                    }
                    if (priestInPerilDone(player)) {
                        append("@str@Priest in Peril||")
                    } else {
                        append("@dre@Priest in Peril||")
                    }
                    append("@dbl@The following are also recommended:|")
                    if (player.skill(Skill.CRAFTING).staticLevel >= 18) {
                        append("@str@Level 18 Crafting")
                    } else {
                        append("@dre@Level 18 Crafting")
                    }
                }
                STARTED, ENTERED_SWAMP -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@dbl@I need to look for @dre@Filliman Tarlock@dbl@ in the @dre@Swamps@dbl@ of Mort|@dbl@Myre. I should be wary of the @dre@Ghasts@dbl@.")
                }
                FAILED_TALK -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
                    append("@dbl@I can't really communicate with this @dre@spirit@dbl@.")
                }
                SPOKEN -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
                    append("@str@I've communicated with Filliman using the amulet of|@str@ghostspeak.|")
                    append("@dbl@I think I need to convince this poor fellow @dre@Tarlock@dbl@ that he's|@dbl@actually @dre@dead@dbl@!")
                }
                REFLECTION -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
                    append("@str@I've communicated with Filliman using the amulet of|@str@ghostspeak.|")
                    append("@str@I managed to convince Filliman that he's a ghost.|@str@Filliman is looking for his journal to help him plan what his|")
                    append("@str@next step is:|")
                    if (player.inventory.contains(JOURNAL)) {
                        append("@str@Perhaps I should try to help Filliman to find his journal?|")
                        append("@dbl@I've found @dre@Filliman's journal@dbl@, perhaps @dre@Filliman@dbl@ is still|@dbl@looking for it?")
                    } else {
                        append("@dbl@Perhaps I should try to help @dre@Filliman@dbl@ to find his @dre@journal@dbl@?")
                    }
                }
                RETURNED_JOURNAL -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
                    append("@str@I've communicated with Filliman using the amulet of|@str@ghostspeak.|")
                    append("@str@I managed to convince Filliman that he's a ghost.|@str@Filliman is looking for his journal to help him plan what his|")
                    append("@str@next step is.|")
                    append("@str@I've given Filliman his journal. I wonder what he plans to do|@str@now?|")
                    append("@dre@Filliman@dbl@ might need @dre@my help@dbl@ with his @dre@plan@dbl@.")
                }
                RECEIVED_SCROLL -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
                    append("@str@I've communicated with Filliman using the amulet of|@str@ghostspeak.|")
                    append("@str@I managed to convince Filliman that he's a ghost.|@str@Filliman is looking for his journal to help him plan what his|")
                    append("@str@next step is.|")
                    append("@str@I've given Filliman his journal. I wonder what he plans to do|@str@now?|")
                    append("@str@I've agreed to help Filliman become a nature spirit.|@str@I need to find 'something from nature', 'something of|")
                    append("@str@faith' and 'something of the spirit-to-become freely given'.|")
                    append("@dre@Filliman@dbl@ gave me a '@dre@bloom'@dbl@ spell but I need to be @dre@blessed@dbl@ at|@dbl@the @dre@temple@dbl@ before I can cast it. I am supposed to collect|")
                    append("@dbl@'@dre@something from nature@dbl@'.")
                }
                BLESSED -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
                    append("@str@I've communicated with Filliman using the amulet of|@str@ghostspeak.|")
                    append("@str@I managed to convince Filliman that he's a ghost.|@str@Filliman is looking for his journal to help him plan what his|")
                    append("@str@next step is.|")
                    append("@str@I've given Filliman his journal. I wonder what he plans to do|@str@now?|")
                    append("@str@I've agreed to help Filliman become a nature spirit.|@str@I need to find 'something from nature', 'something of|")
                    append("@str@faith' and 'something of the spirit-to-become freely given'.|")
                    append("@str@Filliman gave me a 'bloom' spell to cast in the swamp.|@str@With the bloom spell I can collect 'Something of nature.'|")
                    append("@str@I've been blessed at the temple by Drezel.|")
                    append("@dbl@I need to collect '@dre@something of nature.@dbl@'")
                }
                CAST_SCROLL -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
                    append("@str@I've communicated with Filliman using the amulet of|@str@ghostspeak.|")
                    append("@str@I managed to convince Filliman that he's a ghost.|@str@Filliman is looking for his journal to help him plan what his|")
                    append("@str@next step is.|")
                    append("@str@I've given Filliman his journal. I wonder what he plans to do|@str@now?|")
                    append("@str@I've agreed to help Filliman become a nature spirit.|@str@I need to find 'something from nature', 'something of|")
                    append("@str@faith' and 'something of the spirit-to-become freely given'.|")
                    append("@str@Filliman gave me a 'bloom' spell to cast in the swamp.|@str@With the bloom spell I can collect 'Something of nature.'|")
                    append("@str@I've been blessed at the temple by Drezel.|")
                    append("@str@I've cast the bloom spell in the swamp.|")
                    append("@dbl@I need to collect '@dre@something of nature.@dbl@'")
                }
                PICKED_FUNGUS, IDENTIFIED_FUNGUS -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
                    append("@str@I've communicated with Filliman using the amulet of|@str@ghostspeak.|")
                    append("@str@I managed to convince Filliman that he's a ghost.|@str@Filliman is looking for his journal to help him plan what his|")
                    append("@str@next step is.|")
                    append("@str@I've given Filliman his journal. I wonder what he plans to do|@str@now?|")
                    append("@str@I've agreed to help Filliman become a nature spirit.|@str@I need to find 'something from nature', 'something of|")
                    append("@str@faith' and 'something of the spirit-to-become freely given'.|")
                    append("@str@Filliman gave me a 'bloom' spell to cast in the swamp.|@str@With the bloom spell I can collect 'Something of nature.'|")
                    append("@str@I've been blessed at the temple by Drezel.|")
                    append("@str@I've cast the bloom spell in the swamp.|")
                    append("@str@I collected a Mort Myre Fungi.|")
                    if (offerings(player) and NATURE_OFFERED != 0) {
                        append("@str@The Mort Myre Fungi was absorbed into the nature stone|@str@I think I have collected 'something of nature.'|")
                    } else if (player.inventory.contains(MortMyre.FUNGUS)) {
                        append("@dbl@I have a @dre@Mort Myre Fungi@dbl@, I hope this is what @dre@Filliman|@dbl@wanted.|")
                    } else {
                        append("@dbl@I need to collect '@dre@something of nature@dbl@'.|")
                    }
                    append("@dbl@I need to find '@dre@Something with faith@dbl@'|")
                    if (offerings(player) and SPIRIT_OFFERED != 0) {
                        append("@str@The spell scroll was absorbed into the spirit stone I think I|@str@have collected 'something of spirit-to-become freely|")
                        append("@str@given.'")
                    } else {
                        append("@dbl@I need to find :|@dbl@'@dre@Something of the spirit-to-become freely given.@dbl@'")
                    }
                }
                RITUAL -> {
                    append("@str@After talking to Drezel in the temple of Saradomin I've|@str@agreed to look for a Druid called Filliman Tarlock.|")
                    append("@str@I've found a spirit in the swamp which I think might be|@str@Filliman Tarlock.|")
                    append("@str@I've communicated with Filliman using the amulet of|@str@ghostspeak.|")
                    append("@str@I managed to convince Filliman that he's a ghost.|@str@Filliman is looking for his journal to help him plan what his|")
                    append("@str@next step is.|")
                    append("@str@I've given Filliman his journal. I wonder what he plans to do|@str@now?|")
                    append("@str@I've agreed to help Filliman become a nature spirit.|@str@I need to find 'something from nature', 'something of|")
                    append("@str@faith' and 'something of the spirit-to-become freely given'.|")
                    append("@str@Filliman gave me a 'bloom' spell to cast in the swamp.|@str@With the bloom spell I can collect 'Something of nature.'|")
                    append("@str@I've been blessed at the temple by Drezel.|")
                    append("@str@I've cast the bloom spell in the swamp.|")
                    append("@str@I collected a Mort Myre Fungi.|")
                    append("@str@I managed to get all the required items that Filliman|@str@asked for.|")
                    append("@str@He says that he can cast the spell now which will transform|@str@him into a Nature Spirit.|")
                    append("@dre@Filliman@dbl@ asked me to meet him in his @dre@grotto@dbl@.")
                }
                ENTERED_GROTTO -> {
                    append(enteredGrotto)
                    append("@dre@Filliman@dbl@ asked me to meet him in his @dre@grotto@dbl@.")
                }
                TRANSFORMED -> {
                    append(enteredGrotto)
                    append("@str@Filliman has turned into a nature spirit, it was an impressive|@str@transformation!|")
                    append("@str@Filliman says he can help me to defeat the ghasts.|")
                    if (player.inventory.contains(MortMyre.SILVER_SICKLE)) {
                        append("@str@I have the silver sickle that Filliman asked me to get.|")
                        append("@dbl@I need to take this @dre@silver sickle@dbl@ back to @dre@Filliman@dbl@.")
                    } else {
                        append("@dre@Filliman@dbl@ asked me to get a @dre@silver sickle@dbl@.")
                    }
                }
                BLESSED_SICKLE -> {
                    append(enteredGrotto)
                    append("@str@Filliman has turned into a nature spirit, it was an impressive|@str@transformation!|")
                    append("@str@Filliman says he can help me to defeat the ghasts.|")
                    append("@str@Filliman has blessed the silver sickle for me.|")
                    append("@dbl@I need to use the @dre@sickle@dbl@ to make the swamp bloom.")
                }
                CAST_SICKLE -> {
                    append(enteredGrotto)
                    append("@str@Filliman has turned into a nature spirit, it was an impressive|@str@transformation!|")
                    append("@str@Filliman says he can help me to defeat the ghasts.|")
                    append("@str@Filliman has blessed the silver sickle for me.|")
                    append("@str@I cast the bloom spell in the swamp.|")
                    append("@dre@Filliman@dbl@ said something about collecting '@dre@natures bounty@dbl@'.")
                }
                PICKED_BLOOM -> {
                    append(enteredGrotto)
                    append("@str@Filliman has turned into a nature spirit, it was an impressive|@str@transformation!|")
                    append("@str@Filliman says he can help me to defeat the ghasts.|")
                    append("@str@Filliman has blessed the silver sickle for me.|")
                    append("@str@I cast the bloom spell in the swamp.|")
                    append("@str@I collected some bloomed items from the swamp.|")
                    append("@dre@Filliman@dbl@ said something about a '@dre@druid pouch@dbl@' perhaps this|@dbl@will help with the @dre@ghasts@dbl@.")
                }
                FILLED_POUCH -> {
                    append(enteredGrotto)
                    append("@str@Filliman has turned into a nature spirit, it was an impressive|@str@transformation!|")
                    append("@str@Filliman says he can help me to defeat the ghasts.|")
                    append("@str@Filliman has blessed the silver sickle for me.|")
                    append("@str@I cast the bloom spell in the swamp.|")
                    append("@str@I collected some bloomed items from the swamp.|")
                    append("@str@I collected some bloomed items from the swamp and put|@str@them into a druid pouch.|")
                    append("@dre@Filliman@dbl@ asked me to kill @dre@three ghasts@dbl@.")
                }
                FIRST_GHAST -> {
                    append(enteredGrotto)
                    append("@str@Filliman has turned into a nature spirit, it was an impressive|@str@transformation!|")
                    append("@str@Filliman says he can help me to defeat the ghasts.|")
                    append("@str@Filliman has blessed the silver sickle for me.|")
                    append("@str@I cast the bloom spell in the swamp.|")
                    append("@str@I collected some bloomed items from the swamp.|")
                    append("@str@I collected some bloomed items from the swamp and put|@str@them into a druid pouch.|")
                    append("@str@The druid pouch made a ghast appear which I attacked and|@str@killed.|")
                    append("@dre@Filliman@dbl@ asked me to kill @dre@three ghasts@dbl@.|")
                    append("@dbl@I've killed @dre@one@dbl@ ghast, I have another @dre@two@dbl@ to kill.")
                }
                SECOND_GHAST -> {
                    append(enteredGrotto)
                    append("@str@Filliman has turned into a nature spirit, it was an impressive|@str@transformation!|")
                    append("@str@Filliman says he can help me to defeat the ghasts.|")
                    append("@str@Filliman has blessed the silver sickle for me.|")
                    append("@str@I cast the bloom spell in the swamp.|")
                    append("@str@I collected some bloomed items from the swamp.|")
                    append("@str@I collected some bloomed items from the swamp and put|@str@them into a druid pouch.|")
                    append("@str@The druid pouch made a ghast appear which I attacked and|@str@killed.|")
                    append("@str@I've killed two ghasts now.|")
                    append("@dre@Filliman@dbl@ asked me to kill @dre@three ghasts@dbl@.|")
                    append("@dbl@I've killed @dre@two@dbl@ ghasts, I have another @dre@one@dbl@ to kill.")
                }
                THIRD_GHAST -> {
                    append(enteredGrotto)
                    append("@str@Filliman has turned into a nature spirit, it was an impressive|@str@transformation!|")
                    append("@str@Filliman says he can help me to defeat the ghasts.|")
                    append("@str@Filliman has blessed the silver sickle for me.|")
                    append("@str@I cast the bloom spell in the swamp.|")
                    append("@str@I collected some bloomed items from the swamp.|")
                    append("@str@I collected some bloomed items from the swamp and put|@str@them into a druid pouch.|")
                    append("@str@The druid pouch made a ghast appear which I attacked and|@str@killed.|")
                    append("@str@I've killed two ghasts now.|")
                    append("@str@I've killed three ghasts now.|")
                    append("@dbl@I should tell @dre@Filliman@dbl@ that I've killed the @dre@three ghasts@dbl@.")
                }
                COMPLETE -> {
                    append("@str@Drezel, a priest of Saradomin, asked me to look for the|@str@druid Filliman Tarlock in the swamps of Mort Myre. However|")
                    append("@str@Filliman had been slain and appeared as a ghost. After|@str@pesuading Filliman that he was in fact dead I helped him to|")
                    append("@str@make a transformation into a Nature Spirit.||")
                    append("@str@In return for this help Filliman blessed a silver sickle and|@str@showed me how to defeat the ghasts of Mort Myre.|")
                    append("@str@He also gave me some skill experience in crafting,|@str@hitpoints and defence.|")
                    append("@red@QUEST COMPLETE!")
                }
            }
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
