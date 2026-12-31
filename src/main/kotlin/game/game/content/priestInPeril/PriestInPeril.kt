package game.content.priestInPeril

import api.predef.ext.addItem
import api.predef.ext.playJingle
import api.predef.prayer
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import game.player.Sound
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.Item
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Persistent stages and quest items for Priest in Peril, adapted from Lost City Content 44eab090.
 *
 * @author lare96
 */
object PriestInPeril {
    const val ROALD = 648
    const val KEY_MONK = 1046
    const val GUARDIAN = 1047
    const val TRAPPED_DREZEL = 1048
    const val DREZEL = 1049
    val TEMPLE_DOORS = setOf(3489, 3490)
    const val CELL = 3463
    const val COFFIN = 3480
    const val WELL = 3485
    const val GOLD_KEY = 2944
    const val IRON_KEY = 2945
    const val WOLFBANE = 2952
    const val MURKY_WATER = 2953
    const val BLESSED_WATER = 2954
    const val BUCKET = 1925
    const val CHOOSE_WATER = "What would you like to fill the bucket with?"
    const val DRAW_MURKY = "Draw murky water for Drezel."
    const val DRAW_ORDINARY = "Fill the bucket with ordinary water."
    const val ESSENCE = 1436
    const val NOTED_ESSENCE = 1437
    const val JOURNAL_BUTTON = 8115
    const val REWARD_INTERFACE = 12140

    const val STARTED = 1
    const val AGREED = 2
    const val DOG_KILLED = 3
    const val RETURN_TO_TEMPLE = 4
    const val FIND_KEY = 5
    const val UNLOCKED = 6
    const val COFFIN_SEALED = 7
    const val MEET_DREZEL = 8
    const val ESSENCE_START = 10
    const val COMPLETE = 60
    const val WARNED = 61

    private val progress = QuestProgress(PersistentVarp.PRIEST_IN_PERIL, COMPLETE, 1, WARNED)

    fun stage(player: Player) = progress.stage(player)

    fun canEnterTemple(player: Player): Boolean = stage(player) >= RETURN_TO_TEMPLE

    fun advance(player: Player, from: Int, to: Int): Boolean {
        if (!player.isAlive || stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    fun owns(player: Player, id: Int): Boolean =
        id in player.inventory || id in player.bank || id in player.equipment

    fun guardianKilled(killer: Player) {
        advance(killer, AGREED, DOG_KILLED)
    }

    fun dropKey(monk: Npc, killer: Player) {
        if (stage(killer) != FIND_KEY || owns(killer, GOLD_KEY) || owns(killer, IRON_KEY)) return
        if (monk.world.locator.findItems(monk.position, 24, true) { it.id == GOLD_KEY && it.isVisibleTo(killer) }
                .isNotEmpty()) return
        monk.world.addItem(DeathGroundItem(monk.context, GOLD_KEY, 1, monk.position, ChunkUpdatableView.localView(killer), monk))
    }

    fun offerWater(player: Player, slot: Int, well: Position, fillOrdinary: (Player) -> Unit) {
        fun canFill(plr: Player) = plr.isAlive && plr.position.isWithinDistance(well, 3) &&
            plr.inventory[slot]?.id == BUCKET
        player.newDialogue().text(CHOOSE_WATER).options(DRAW_MURKY, {
            if (canFill(it) && stage(it) == UNLOCKED) fillBucket(it, slot)
        }, DRAW_ORDINARY, { if (canFill(it)) fillOrdinary(it) }).open()
    }

    private fun fillBucket(player: Player, slot: Int) {
        if (player.inventory[slot]?.id != BUCKET) return
        player.inventory[slot] = Item(MURKY_WATER)
        player.animation(Animation(832))
        player.playSound(Sound.WELL_FILL)
        player.sendMessage("You fill the bucket from the well.")
    }

    fun blessWater(player: Player, slot: Int) {
        if (stage(player) != UNLOCKED || player.inventory[slot]?.id != MURKY_WATER) return
        player.inventory[slot] = Item(BLESSED_WATER)
        player.sendMessage("Drezel blesses the water for you.")
    }

    fun sealCoffin(player: Player, slot: Int) {
        if (player.inventory[slot]?.id != BLESSED_WATER || !advance(player, UNLOCKED, COFFIN_SEALED)) return
        player.inventory[slot] = Item(BUCKET)
        player.animation(Animation(1077))
        player.sendMessage("You pour the blessed water over the coffin.")
    }

    fun handInEssence(player: Player) {
        val current = stage(player)
        if (!player.isAlive || current !in ESSENCE_START until COMPLETE) return
        val amount = minOf(COMPLETE - current, player.inventory.computeAmountForId(ESSENCE))
        if (amount == 0) return

        // The final delivery frees at least one inventory slot for Wolfbane.
        if (current + amount == COMPLETE) {
            if (!progress.complete(player, current)) return
            player.inventory.remove(Item(ESSENCE, amount))
            player.inventory.add(Item(WOLFBANE))
            player.prayer.addExperience(1406.0)
            refresh(player)
            player.playJingle(Jingles.QUEST_COMPLETE_1)
            player.overlays.open(object : StandardInterface(REWARD_INTERFACE) {
                override fun onOpen(plr: Player) {
                    plr.sendText("You have completed the\\nPriest In Peril Quest!", 12144)
                    plr.queue(WidgetItemModelMessageWriter(12145, 250, WOLFBANE))
                    plr.sendText("1 Quest Point", 12150)
                    plr.sendText("1406 Prayer XP", 12151)
                    plr.sendText("Wolfbane dagger", 12152)
                    plr.sendText("Route to Canifis", 12153)
                    for (id in 12154..12155) plr.sendText("", id)
                }
            })
        } else if (advance(player, current, current + amount)) {
            player.inventory.remove(Item(ESSENCE, amount))
            player.sendMessage("You give Drezel $amount rune essence. He needs ${COMPLETE - current - amount} more.")
        }
    }

    fun replaceWolfbane(player: Player) {
        if (stage(player) < COMPLETE || !player.isAlive || owns(player, WOLFBANE)) return
        if (!player.inventory.add(Item(WOLFBANE))) player.sendMessage("You need a free space for Wolfbane.")
        else player.sendMessage("Drezel returns Wolfbane to you.")
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            in STARTED until COMPLETE -> 0xffff00
            else -> 0x00ff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by speaking to @dre@King Roald@dbl@ in @dre@Varrock|@dre@Palace||@dbl@I must be able to defeat a @dre@level 30 enemy")
            } else if (stage == STARTED) {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.||")
                append("@dre@Drezel@dbl@ lives in a @dre@temple@dbl@ to the @dre@east@dbl@ of Varrock Palace. I|@dbl@should head there and @dre@investigate@dbl@ what's happened to him")
            } else if (stage == AGREED) {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.|")
                append("@str@I headed to the temple where Drezel lives, but it was all|@str@locked shut. I spoke through the locked door to Drezel.|")
                append("@dbl@He told me that there was an annoying @dre@dog@dbl@ below the|@dbl@temple, and has asked me to @dre@kill it@dbl@ for him")
            } else if (stage == DOG_KILLED) {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.|")
                append("@str@I headed to the temple where Drezel lives, but it was all|@str@locked shut. I spoke through the locked door to Drezel.|")
                append("@str@He told me that there was an annoying dog below the|@str@temple, and asked me to kill it, which I did easily.||")
                append("@dbl@I should tell @dre@King Roald@dbl@ everything's fine with @dre@Drezel@dbl@ now I|@dbl@have killed that @dre@dog@dbl@ for him, and claim my @dre@reward")
            } else if (stage == RETURN_TO_TEMPLE) {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.|")
                append("@str@I headed to the temple where Drezel lives, but it was all|@str@locked shut. I spoke through the locked door to Drezel.|")
                append("@str@He told me that there was an annoying dog below the|@str@temple, and asked me to kill it, which I did easily.|")
                append("@str@When I told Roald what I had done, he was furious. The|@str@person who told me to kill the dog wasn't Drezel at all!||")
                append("@dbl@I must return to the @dre@temple@dbl@ and find out what happened to|@dbl@the real @dre@Drezel@dbl@, or the King will have me executed!")
            } else if (stage == FIND_KEY) {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.|")
                append("@str@I headed to the temple where Drezel lives, but it was all|@str@locked shut. I spoke through the locked door to Drezel.|")
                append("@str@He told me that there was an annoying dog below the|@str@temple, and asked me to kill it, which I did easily.|")
                append("@str@When I told Roald what I had done, he was furious. The|@str@person who told me to kill the dog wasn't Drezel at all!|")
                append("@str@I returned to the temple and found the real Drezel locked|@str@in a makeshift cell upstairs, guarded by a vampire.||")
                append("@dbl@I need to find the @dre@key@dbl@ to his cell and free him!|")
            } else if (stage == UNLOCKED) {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.|")
                append("@str@I headed to the temple where Drezel lives, but it was all|@str@locked shut. I spoke through the locked door to Drezel.|")
                append("@str@He told me that there was an annoying dog below the|@str@temple, and asked me to kill it, which I did easily.|")
                append("@str@When I told Roald what I had done, he was furious. The|@str@person who told me to kill the dog wasn't Drezel at all!|")
                append("@str@I returned to the temple and found the real Drezel locked|@str@in a makeshift cell upstairs, guarded by a vampire.|")
                append("@str@I used a key from the monument to open the cell door|")
                append("@dbl@but I still have to do something about that @dre@vampire||")
            } else if (stage == COFFIN_SEALED) {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.|")
                append("@str@I headed to the temple where Drezel lives, but it was all|@str@locked shut. I spoke through the locked door to Drezel.|")
                append("@str@He told me that there was an annoying dog below the|@str@temple, and asked me to kill it, which I did easily.|")
                append("@str@When I told Roald what I had done, he was furious. The|@str@person who told me to kill the dog wasn't Drezel at all!|")
                append("@str@I returned to the temple and found the real Drezel locked|@str@in a makeshift cell upstairs, guarded by a vampire.|")
                append("@str@I used a key from the monument to open the cell door and|@str@used Holy Water to trap the vampire in his coffin.|")
                append("@dbl@I should speak to @dre@Drezel@dbl@ again")
            } else if (stage == MEET_DREZEL) {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.|")
                append("@str@I headed to the temple where Drezel lives, but it was all|@str@locked shut. I spoke through the locked door to Drezel.|")
                append("@str@He told me that there was an annoying dog below the|@str@temple, and asked me to kill it, which I did easily.|")
                append("@str@When I told Roald what I had done, he was furious. The|@str@person who told me to kill the dog wasn't Drezel at all!|")
                append("@str@I returned to the temple and found the real Drezel locked|@str@in a makeshift cell upstairs, guarded by a vampire.|")
                append("@str@I used a key from the monument to open the cell door and|@str@and used Holy Water to trap the vampire in his coffin.|")
                append("@dbl@I should head downstairs to the @dre@monument@dbl@ like @dre@Drezel|@dbl@asked me to, and assess what @dre@damage@dbl@ has been done")
            } else if (stage >= ESSENCE_START && stage < COMPLETE) {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.|")
                append("@str@I headed to the temple where Drezel lives, but it was all|@str@locked shut. I spoke through the locked door to Drezel.|")
                append("@str@He told me that there was an annoying dog below the|@str@temple, and asked me to kill it, which I did easily.|")
                append("@str@When I told Roald what I had done, he was furious. The|@str@person who told me to kill the dog wasn't Drezel at all!|")
                append("@str@I returned to the temple and found the real Drezel locked|@str@in a makeshift cell upstairs, guarded by a vampire.|")
                append("@str@I used a key from the monument to open the cell door and|@str@and used Holy Water to trap the vampire in his coffin.|")
                append("@str@I followed Drezel downstairs only to find that the Salve|@str@had been contaminated and now needed purifying.|")
                append("@dbl@I need to bring Drezel @dre@fifty rune essences@dbl@ to undo the|@dbl@damage done by the Zamorakians and @dre@purify the|@dre@Salve")
            } else {
                append("@str@I spoke to King Roald who asked me to investigate why his|@str@friend Priest Drezel has stopped communicating with him.|")
                append("@str@I headed to the temple where Drezel lives, but it was all|@str@locked shut. I spoke through the locked door to Drezel.|")
                append("@str@He told me that there was an annoying dog below the|@str@temple, and asked me to kill it, which I did easily.|")
                append("@str@When I told Roald what I had done, he was furious. The|@str@person who told me to kill the dog wasn't Drezel at all!|")
                append("@str@I returned to the temple and found the real Drezel locked|@str@in a makeshift cell upstairs, guarded by a vampire.|")
                append("@str@I used a key from the monument to open the cell door and|@str@and used Holy Water to trap the vampire in his coffin.|")
                append("@str@I followed Drezel downstairs only to find that the Salve|@str@had been contaminated and now needed purifying.|")
                append("@str@I brought Drezel fifty rune essences and the contaminants|@str@were dissolved from the Salve, and Drezel rewarded me|")
                append("@str@for all of my help with an ancient holy weapon to fight|@str@with.||")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("Priest in Peril")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
