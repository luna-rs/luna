package game.content.gertrudesCat

import api.predef.cooking
import api.predef.ext.playJingle
import api.predef.ext.scheduleOnce
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The personal story and reward for Gertrude's Cat, adapted from Lost City Content 44eab090.
 *
 * @author lare96
 */
object GertrudesCat {
    const val GERTRUDE = 780
    const val SHILOP = 781
    const val WILOUGH = 783
    const val FLUFFS = 759
    const val CRATE = 767
    const val LOST_KITTEN_NPC = 760
    const val EMPTY_BARREL = 2619
    const val EMPTY_CRATE = 2620
    const val COINS = 995
    const val PAYMENT = 100
    const val RAW_SARDINE = 327
    const val DOOGLE_LEAVES = 1573
    const val MILK = 1927
    const val BUCKET = 1925
    const val SEASONED_SARDINE = 1552
    const val LOST_KITTEN = 1554
    const val QUEST_BUTTON = 7360
    const val REWARD_INTERFACE = 12140

    const val NOT_STARTED = 0
    const val STARTED = 1
    const val PAID = 2
    const val FED_MILK = 3
    const val FED_SARDINE = 4
    const val RESCUED = 5
    const val COMPLETE = 6

    val house = Position(3151, 3410)
    val market = Position(3221, 3434)
    val lumberyardCat = Position(3306, 3512, 1)
    val ladder = Position(3310, 3509)

    // The searchable crate NPCs in map square 51,54.
    val crates = listOf(Position(3305, 3500), Position(3310, 3499), Position(3307, 3507),
                        Position(3303, 3506), Position(3298, 3514), Position(3311, 3511))

    private const val TITLE = "Gertrude's Cat"
    private const val CHOCOLATE_CAKE = 1897
    private const val STEW = 2003
    private const val COOKING_XP = 1525.0
    private const val PICK_UP = 827
    private const val CAT_SCRATCH = 315
    private val progress = QuestProgress(PersistentVarp.GERTRUDES_CAT, COMPLETE, 1)
    private val reward = listOf(Item(CHOCOLATE_CAKE), Item(STEW))

    fun stage(player: Player) = progress.stage(player)

    fun start(player: Player) {
        if (stage(player) == NOT_STARTED && progress.advance(player, STARTED)) refresh(player)
    }

    fun pay(player: Player, child: Int) {
        if (stage(player) != STARTED) return
        val price = Item(COINS, PAYMENT)
        if (!player.inventory.contains(price)) {
            player.newDialogue().npc(child, "I'll be waiting when you have the money.").open()
            return
        }
        player.inventory.remove(price)
        progress.advance(player, PAID)
        player.newDialogue()
            .npc(child, "Fluffs followed us to the old lumber mill, northeast of Varrock.", "It's just beyond the Jolly Boar Inn.")
            .npc(child, "Look for the broken fence to get inside.")
            .open()
    }

    fun season(player: Player, sardine: Int, leaves: Int) {
        if (player.inventory[sardine]?.id != RAW_SARDINE || player.inventory[leaves]?.id != DOOGLE_LEAVES) return
        player.inventory[sardine] = Item(SEASONED_SARDINE)
        player.inventory[leaves] = null
        player.sendMessage("You rub the doogle leaves over the sardine.")
    }

    fun approach(player: Player, cat: Npc, pickUp: Boolean) {
        if (stage(player) >= RESCUED) {
            player.sendMessage("Fluffs has already gone home with her kitten.")
            return
        }
        player.animation(Animation(PICK_UP))
        cat.speak("Hisss!")
        cat.animation(Animation(CAT_SCRATCH))
        player.damage(3)
        if (!player.isAlive) return
        player.sendMessage(when {
            !pickUp -> "Perhaps the cat wants something?"
            stage(player) == PAID -> "Maybe the cat is thirsty?"
            stage(player) == FED_MILK -> "Maybe the cat is hungry?"
            stage(player) == FED_SARDINE -> "The cat seems afraid to leave. You can hear kittens mewing nearby."
            else -> "Fluffs won't let you pick her up."
        })
    }

    fun offer(player: Player, cat: Npc, slot: Int, item: Int) {
        if (player.inventory[slot]?.id != item) return
        val stage = stage(player)
        if (stage >= RESCUED) {
            player.sendMessage("Fluffs has already gone home with her kitten.")
            return
        }

        when (item) {
            MILK -> {
                if (stage != PAID) {
                    player.sendMessage("The cat doesn't seem to be thirsty.")
                    return
                }
                player.inventory[slot] = Item(BUCKET)
                progress.advance(player, FED_MILK)
                player.sendMessage("Fluffs laps up the milk.")
            }
            SEASONED_SARDINE -> {
                if (stage != FED_MILK) {
                    player.sendMessage("The cat doesn't seem to be hungry.")
                    return
                }
                player.inventory[slot] = null
                player.varpManager.setValue(PersistentVarp.GERTRUDES_CAT_CRATE, crateKey(crates.random()))
                progress.advance(player, FED_SARDINE)
                player.sendMessage("Fluffs eats the sardine. You can hear kittens mewing nearby.")
            }
            LOST_KITTEN -> {
                if (stage != FED_SARDINE) return
                player.inventory[slot] = null
                player.varpManager.setValue(PersistentVarp.GERTRUDES_CAT_CRATE, 0)
                progress.advance(player, RESCUED)
                cat.speak("Purr...")
                player.animation(Animation(PICK_UP))
                player.newDialogue().text("Fluffs has run off home with her offspring.").open()
                return
            }
            else -> {
                cat.speak("Hiss!")
                player.sendMessage("The cat doesn't want that fish. It seems to be a very fussy cat!")
                return
            }
        }
        player.animation(Animation(PICK_UP))
        cat.speak("Mew!")
    }

    private fun crateKey(position: Position) = (position.x shl 14) or position.y

    fun search(player: Player, crate: Npc) {
        player.sendMessage("You search the crate.")
        if (stage(player) != FED_SARDINE || LOST_KITTEN in player.inventory || LOST_KITTEN in player.bank ||
            crateKey(crate.basePosition) != player.varpManager.getValue(PersistentVarp.GERTRUDES_CAT_CRATE)) {
            player.sendMessage("You find nothing.")
        } else if (player.inventory.add(Item(LOST_KITTEN))) {
            player.newDialogue().text("You find a kitten!").open()
        } else {
            player.sendMessage("You need a free inventory space to pick up the kitten.")
        }
    }

    fun releaseKitten(player: Player, index: Int): Boolean {
        if (player.inventory[index]?.id != LOST_KITTEN) return false
        player.inventory[index] = null
        player.overlays.closeWindows()
        val kitten = Npc(player.context, LOST_KITTEN_NPC, player.position)
        kitten.respawnTicks = -1
        if (player.world.npcs.add(kitten)) {
            kitten.speak("Mew!")
            player.world.scheduleOnce(5) { player.world.npcs.remove(kitten) }
        }
        player.sendMessage("You put the kitten down and it runs off.")
        return true
    }

    fun finish(player: Player) {
        if (stage(player) != RESCUED) return
        if (player.inventory.computeRemainingSize() < reward.size) {
            player.newDialogue().npc(GERTRUDE, "Make a little room so I can give you some food.").open()
            return
        }
        if (!progress.complete(player, RESCUED)) return
        player.inventory.updateAll(reward, emptyList())
        player.cooking.addExperience(COOKING_XP)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        // The historical Fluffs scroll ID is a Rogues' Den interface in the loaded 377 cache.
        player.overlays.open(object : StandardInterface(REWARD_INTERFACE) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed Gertrude's Cat.", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, CHOCOLATE_CAKE))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("1,525 Cooking XP", 12151)
                plr.sendText("A Chocolate Cake", 12152)
                plr.sendText("Some Stew", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(QUEST_BUTTON, colour))
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            when (stage) {
                NOT_STARTED -> {
                    append("@dbl@I can start this quest by talking to @dre@Gertrude@dbl@.|@dbl@She can be found in a house south of the road leading|")
                    append("@dre@west out of Varrock@dbl@.")
                }
                STARTED -> {
                    append("@str@I accepted the challenge of finding Gertrude's lost cat.||")
                    append("@dbl@I need to @dre@speak to Shilop and Wilough@dbl@ at the @dre@marketplace@dbl@.")
                }
                PAID -> {
                    append("@str@I accepted the challenge of finding Gertrude's lost cat.|")
                    append("@str@I spoke to Shilop, Gertrude's Son.||")
                    append("@dbl@I need to @dre@go to their play area@dbl@ and @dre@find the lost cat and|@dre@return it to Gertrude@dbl@.")
                }
                FED_MILK -> {
                    append("@str@I accepted the challenge of finding Gertrude's lost cat.|")
                    append("@str@I spoke to Shilop, Gertrude's Son.|")
                    append("@str@I found the lost cat but it won't come back.||")
                    append("@dbl@I still need to @dre@get her to follow me home@dbl@.")
                }
                FED_SARDINE -> {
                    append("@str@I accepted the challenge of finding Gertrude's lost cat.|")
                    append("@str@I spoke to Shilop, Gertrude's Son.|")
                    append("@str@I found the lost cat but it won't come back.|")
                    append("@str@I gave the cat milk and sardines.||")
                    append("@dbl@I still need to @dre@get her to follow me home@dbl@.")
                }
                RESCUED -> {
                    append("@str@I accepted the challenge of finding Gertrude's lost cat.|")
                    append("@str@I spoke to Shilop, Gertrude's Son.|")
                    append("@str@The cat didn't follow me back.|")
                    append("@str@I gave the cat milk and sardines.|")
                    append("@str@I gave Fluffs her kitten back.||")
                    append("@dbl@She ran off home.")
                }
                COMPLETE -> {
                    append("@str@I helped Gertrude to find her lost cat,|")
                    append("@str@I fed it and returned her missing kitten,|")
                    append("@str@Gertrude gave me my very own pet for a reward.||")
                    append("@red@QUEST COMPLETE!")
                }
            }
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
