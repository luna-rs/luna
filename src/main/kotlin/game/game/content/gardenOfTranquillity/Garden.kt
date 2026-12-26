package game.content.gardenOfTranquillity

import api.attr.*
import api.predef.*
import api.predef.ext.*
import api.predef.numF
import api.quest.QuestProgress
import api.quest.awardQuestExperience
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter
import com.google.gson.JsonObject
import game.content.quests.Quest

/**
 * Saved quest stages, client garden varbits, journal and rewards.
 *
 * @author lare96
 */
object Garden {
    const val TITLE = "Garden of Tranquillity"
    const val BUTTON = 14604
    const val QUEEN = 2581
    const val WISE = 2253
    const val LIST = 6479
    const val TROLLEY = 6478
    const val RING = 6465
    const val INVITE = 50
    const val RETURN = 60
    const val COMPLETE = 63
    private val progress = QuestProgress(PersistentVarp.GARDEN_OF_TRANQUILLITY, COMPLETE, 2, stageMask = 63)

    // Client varbits 962-988 share two words with the six-bit stage.
    private val fields = mapOf(
        962 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 6, 1),
        963 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 7, 3),
        964 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 9, 3),
        965 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 11, 3),
        966 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 13, 1),
        967 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 14, 7),
        968 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 17, 3),
        969 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 19, 1),
        970 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 20, 1),
        971 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 21, 3),
        972 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 23, 1),
        973 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 24, 1),
        974 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 25, 1),
        975 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 26, 1),
        976 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 27, 3),
        977 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 29, 3),
        978 to Triple(PersistentVarp.GARDEN_OF_TRANQUILLITY, 31, 1),
        979 to Triple(PersistentVarp.PALACE_GARDEN, 0, 7),
        980 to Triple(PersistentVarp.PALACE_GARDEN, 3, 7),
        981 to Triple(PersistentVarp.PALACE_GARDEN, 6, 7),
        982 to Triple(PersistentVarp.PALACE_GARDEN, 9, 7),
        983 to Triple(PersistentVarp.PALACE_GARDEN, 12, 7),
        984 to Triple(PersistentVarp.PALACE_GARDEN, 15, 7),
        985 to Triple(PersistentVarp.PALACE_GARDEN, 18, 15),
        986 to Triple(PersistentVarp.PALACE_GARDEN, 22, 7),
        987 to Triple(PersistentVarp.PALACE_GARDEN, 25, 7),
        988 to Triple(PersistentVarp.PALACE_GARDEN, 28, 7)
    )

    fun stage(p: Player) = progress.stage(p)
    fun canStart(p: Player) = p.farming.staticLevel >= 25 && Quest.CREATURE_OF_FENKENSTRAIN.completed(p)

    fun advance(p: Player, from: Int, to: Int) {
        if (stage(p) == from && progress.advance(p, to)) refresh(p)
    }

    fun value(p: Player, id: Int): Int {
        val (varp, shift, mask) = fields.getValue(id)
        return (p.varpManager.getValue(varp) ushr shift) and mask
    }

    fun set(p: Player, id: Int, value: Int) {
        val (varp, shift, mask) = fields.getValue(id)
        require(value in 0..mask)
        val previous = p.varpManager.getValue(varp)
        val updated = (previous and (mask shl shift).inv()) or (value shl shift)
        if (previous != updated) p.varpManager.setAndSendValue(varp, updated)
    }

    fun owns(p: Player, id: Int) = id in p.inventory || id in p.equipment || id in p.bank

    fun exchange(p: Player, inputs: List<Item>, vararg outputs: Item): Boolean {
        val inventory = p.inventory
        if (!inventory.containsAll(inputs)) return false
        val rewards = outputs.toList()
        // updateAll reports any change, including a partial grant. Reserve the whole exchange first.
        val freed = inputs.count { inventory.computeAmountForId(it.id) == it.amount }
        if (inventory.computeSpaceForAll(rewards) > inventory.computeRemainingSize() + freed) {
            p.sendMessage("Make some more space in your inventory first.")
            return false
        }
        return inventory.updateAll(rewards, inputs)
    }

    fun give(p: Player, id: Int, amount: Int = 1): Boolean =
        owns(p, id) || exchange(p, emptyList(), Item(id, amount))

    private var Player.growth by Attr.obj { JsonObject() }.persist("tranquillity_growth")

    fun grow(p: Player, key: Int, seconds: Int) {
        p.growth = p.growth.deepCopy().apply { addProperty(key.toString(), System.currentTimeMillis() + seconds * 1000L) }
    }

    fun update(p: Player) {
        val now = System.currentTimeMillis()
        val due = p.growth.entrySet().filter { it.value.asLong <= now }
        if (due.isEmpty()) return
        val remaining = p.growth.deepCopy()
        for ((key, timestamp) in due) {
            remaining.remove(key)
            val id = key.toInt()
            if (id == 6463) {
                val index = p.inventory.computeIndexForId(id)
                if (index >= 0) p.inventory[index] = Item(6464)
                else if (id in p.bank) remaining.addProperty(key, now + 6000)
                continue
            }
            val bed = Bed.byBit.getValue(id)
            val fruit = bed == Bed.TREE && bed.finished(p)
            val limit = if (fruit) 12 else bed.mature
            val interval = if (fruit) 300_000L else 60_000L
            val next = minOf(limit, value(p, id) + 1 + ((now - timestamp.asLong) / interval).toInt())
            set(p, id, next)
            if (next < limit || bed == Bed.TREE && !fruit) remaining.addProperty(key, now + if (bed == Bed.TREE && next >= 8) 300_000L else interval)
            else p.sendMessage("Your " + bed.label + " has finished growing.")
        }
        p.growth = remaining
    }

    fun ready(p: Player) = Bed.entries.all { it.finished(p) } && value(p, 963) == 2 && value(p, 964) == 2

    fun refresh(p: Player) {
        val colour = when (stage(p)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        p.queue(WidgetColourMessageWriter(BUTTON, colour))
    }

    fun journal(p: Player) {
        val book = QuestJournalInterface(TITLE)
        fun task(done: Boolean, description: String) = book.addLine((if (done) "@str@" else "@dbl@") + description)
        when (stage(p)) {
            0 -> {
                book.addLine("Speak to Queen Ellamaria east of Varrock Palace.")
                task(p.farming.staticLevel >= 25, "Level 25 Farming")
                task(Quest.CREATURE_OF_FENKENSTRAIN.completed(p), "Creature of Fenkenstrain")
            }
            COMPLETE -> {
                book.addLine("I grew a palace garden and brought King Roald to see it.")
                book.addLine("The Queen rewarded me for my work.")
                book.addLine("@dre@QUEST COMPLETE!")
            }
            else -> {
                task(true, "I promised Ellamaria a garden for King Roald.")
                task(stage(p) >= 40, "Learn diplomacy from the Wise Old Man in Draynor.")
                if (stage(p) >= 40) {
                    book.addLine("Wear the activated ring to persuade the gardeners.")
                    if (value(p, 966) == 1) book.addLine("Fish my ring out of the well in Edgeville.")
                    for (bed in Bed.entries) task(bed.finished(p), bed.hint(p))
                    task(value(p, 963) == 2, "Bring the statue of Saradomin from Falador.")
                    task(value(p, 964) == 2, "Bring the king's statue from Lumbridge.")
                    book.addLine(when (stage(p)) {
                        INVITE -> "Invite King Roald to see the garden."
                        RETURN -> "Return to Ellamaria for my reward."
                        else -> "Talk to Ellamaria when everything is ready."
                    })
                }
            }
        }
        p.overlays.open(book)
    }

    fun finish(p: Player) {
        if (stage(p) != RETURN || !ready(p) || !p.isAlive) return
        if (!exchange(p, emptyList(), Item(6470), Item(5283), Item(5312), Item(5291, 5))) return
        check(progress.complete(p, RETURN))
        val xp = p.farming.awardQuestExperience(5000.0)
        refresh(p)
        p.playJingle(Jingles.QUEST_COMPLETE_1)
        p.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed Garden of Tranquillity!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, 6470))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText(numF(xp) + " Farming XP", 12151)
                plr.sendText("Activated ring of charos", 12152)
                plr.sendText("Compost potion (4)", 12153)
                plr.sendText("1 apple tree seed, 1 acorn", 12154)
                plr.sendText("5 guam seeds", 12155)
            }
        })
    }
}
