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
                    plr.sendText("You have completed Priest in Peril!", 12144)
                    plr.queue(WidgetItemModelMessageWriter(12145, 250, WOLFBANE))
                    plr.sendText("1 Quest Point", 12150)
                    plr.sendText("1,406 Prayer XP", 12151)
                    plr.sendText("Wolfbane dagger", 12152)
                    for (row in 12153..12155) plr.sendText("", row)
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
        val journal = QuestJournalInterface("Priest in Peril")
        if (stage >= STARTED) journal.addLine("@str@King Roald sent me to investigate Paterdomus.")
        if (stage >= AGREED) journal.addLine("@str@A voice at the temple door asked me to kill the guard dog.")
        if (stage >= DOG_KILLED) journal.addLine("@str@I defeated the guard dog beneath the temple.")
        if (stage >= RETURN_TO_TEMPLE) journal.addLine("@str@Roald told me I had been tricked and sent me back.")
        if (stage >= FIND_KEY) journal.addLine("@str@The real Drezel was imprisoned upstairs by Zamorakian monks.")
        if (stage >= UNLOCKED) journal.addLine("@str@I opened Drezel's cell with the key from the monument.")
        if (stage >= COFFIN_SEALED) journal.addLine("@str@I sealed the vampire in its coffin with blessed water.")
        if (stage >= MEET_DREZEL) journal.addLine("@str@Drezel escaped and went down to the mausoleum.")
        if (stage >= COMPLETE) journal.addLine("@str@I gave Drezel enough rune essence to cleanse the Salve.")
        journal.newLine()
        journal.addLine(when (stage) {
            0 -> "@dbl@Speak to @dre@King Roald@dbl@ at Varrock Palace.\nI must be able to defeat a level 30 enemy."
            STARTED -> "@dbl@Go to Paterdomus east of Varrock and knock on the temple doors."
            AGREED -> "@dbl@Defeat the guard dog in the mausoleum beneath the temple."
            DOG_KILLED -> "@dbl@Tell King Roald what happened at the temple."
            RETURN_TO_TEMPLE -> "@dbl@Find the real Drezel upstairs in the temple."
            FIND_KEY -> "@dbl@Find a key to Drezel's cell and free him."
            UNLOCKED -> "@dbl@Get water from the well, have Drezel bless it and pour it over the coffin."
            COFFIN_SEALED -> "@dbl@Speak to Drezel upstairs again."
            MEET_DREZEL -> "@dbl@Meet Drezel in the mausoleum."
            in ESSENCE_START until COMPLETE -> "@dbl@Bring Drezel ${COMPLETE - stage} more unnoted rune essence."
            else -> "@dre@QUEST COMPLETE!"
        })
        player.overlays.open(journal)
    }
}
