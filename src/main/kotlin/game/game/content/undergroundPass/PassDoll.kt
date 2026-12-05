package game.content.undergroundPass

import api.predef.*
import api.predef.ext.*
import game.content.undergroundPass.UndergroundPassQuest as Quest
import game.player.Sound
import game.player.book.BookInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject

/**
 * Kardia's distraction and the four components of Iban's doll.
 *
 * @author lare96
 */
object PassDoll {
    const val CAT_NPC = 993
    const val CAT = 1491
    const val WITCH = 992
    const val WITCH_DOOR = 3270
    const val WITCH_CHEST = 3272
    const val OPEN_WITCH_CHEST = 3273
    const val WITCH_WINDOW = 3362
    const val KALRAG = 997
    const val DOVE = 1496
    const val SHADOW = 1500
    const val BREW = 1501
    const val ASHES = 1502
    const val BREW_BARREL = 3344
    const val TINDERBOX = 590
    const val BUCKET = 1925
    const val RANDAS_JOURNAL = 1493
    val demonAmulets = mapOf(998 to 1497, 999 to 1498, 1000 to 1499)
    private val amulets = demonAmulets.values
    val components = mapOf(DOVE to Quest.DOVE, SHADOW to Quest.SHADOW, ASHES to Quest.ASHES)
    private val witchLoot = listOf(Item(Quest.DOLL), Item(Quest.HISTORY), Item(145), Item(127))
    private val dwarfFood = listOf(Item(2327, 2), Item(2293))

    fun speakToNiloof(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val dialogue = player.newDialogue()
        when (stage) {
            Quest.CAVERN_ENTERED -> dialogue
                .npc(npc.id, "We came here as miners. Iban holds the Well of Voyage.",
                    "It has become a pit for the souls of his followers.")
                .npc(npc.id, "Find his adviser Kardia, the witch on the platforms.",
                    "She knows how to destroy him. Take food for the journey.")
                .then {
                    if (Quest.near(it, npc) && Quest.advance(it, Quest.CAVERN_ENTERED, Quest.NILOOF_MET)) {
                        if (it.inventory.hasSpaceForAll(dwarfFood)) it.inventory.addAll(dwarfFood)
                    }
                }
            Quest.NILOOF_MET -> dialogue.npc(npc.id, "Find Kardia in the house on the platforms above.")
            Quest.DOLL_FOUND, Quest.IBAN_CONFRONTED -> dialogue.npc(npc.id,
                "The doll holds the secret. Gather Iban's blood, flesh,",
                "shadow and conscience, then take it to the well.")
                .then {
                    if (Quest.near(it, npc) && makingDoll(it) && Quest.give(it, Quest.DOLL)) {
                        it.sendMessage("Niloof returns the doll you lost.")
                    }
                }
            else -> dialogue.npc(npc.id, "Be careful. The Soulless are everywhere.")
        }
        dialogue.open()
    }

    fun takeCat(player: Player) {
        if (Quest.stage(player) == Quest.NILOOF_MET && !Quest.has(player, Quest.CAT_RETURNED)) {
            if (Quest.give(player, CAT)) player.sendMessage("You pick up Kardia's cat.")
        } else {
            player.sendMessage("The cat watches you warily.")
        }
    }

    fun distractWitch(player: Player, slot: Int) {
        if (Quest.stage(player) != Quest.NILOOF_MET || Quest.has(player, Quest.CAT_RETURNED) ||
            !PassQuestScenes.consume(player, slot, CAT)) return
        Quest.mark(player, Quest.CAT_RETURNED)
        player.sendMessage("You set the cat by the door and knock. Kardia takes it inside.")
    }

    fun openWitchChest(player: Player, chest: GameObject) {
        if (Quest.stage(player) != Quest.NILOOF_MET || !Quest.has(player, Quest.CAT_RETURNED)) {
            player.sendMessage("You find nothing in the chest.")
            return
        }
        if (!player.inventory.hasSpaceForAll(witchLoot)) {
            player.sendMessage("Make room for the objects in the witch's chest.")
            return
        }
        if (Quest.advance(player, Quest.NILOOF_MET, Quest.DOLL_FOUND)) {
            if (chest.id == WITCH_CHEST) UndergroundPass.swap(chest, OPEN_WITCH_CHEST, 20)
            player.playSound(Sound.CHEST_OPEN)
            player.inventory.addAll(witchLoot)
            player.sendMessage("You find a wooden doll, a book and two potions.")
        }
    }

    fun blood(player: Player) {
        if (makingDoll(player) && player.inventory.contains(Quest.DOLL) && !Quest.has(player, Quest.BLOOD)) {
            Quest.mark(player, Quest.BLOOD)
            player.sendMessage("You smear the doll with Kalrag's blood.")
        }
    }

    fun findDove(player: Player, cage: Int): Boolean =
        cage == PassScenery.SOULLESS_CAGE && makingDoll(player) && !Quest.has(player, Quest.DOVE) &&
            Quest.give(player, DOVE)

    fun drawBrew(player: Player, slot: Int) {
        if (player.inventory[slot]?.id != BUCKET) return
        player.inventory.set(slot, Item(BREW))
        player.sendMessage("You fill the bucket with the dwarves' brew.")
    }

    fun prepareTomb(player: Player, slot: Int) {
        if (!makingDoll(player) || Quest.has(player, Quest.BREW_POURED) || player.inventory[slot]?.id != BREW) return
        player.inventory.set(slot, Item(BUCKET))
        Quest.mark(player, Quest.BREW_POURED)
        player.sendMessage("You pour the strong brew over Iban's tomb.")
    }

    fun lightTomb(player: Player, tomb: GameObject) {
        if (!makingDoll(player) || Quest.has(player, Quest.ASHES)) return
        if (!Quest.has(player, Quest.BREW_POURED)) {
            player.sendMessage("The tomb will not light.")
            return
        }
        if (!Quest.give(player, ASHES)) return
        UndergroundPass.swap(tomb, if (tomb.id == PassScenery.TOMB_LEFT) 3355 else 3356, 10)
        player.playSound(Sound.FIRE_LIT)
        player.sendMessage("The tomb burns. You gather ashes from its remains.")
    }

    fun takeShadow(player: Player): Boolean {
        if (!makingDoll(player) || Quest.has(player, Quest.SHADOW) || Quest.owned(player, SHADOW) ||
            !amulets.all(player.inventory::contains)) return false
        amulets.forEach { player.inventory.remove(Item(it)) }
        player.inventory.add(Item(SHADOW))
        player.playSound(Sound.CHEST_OPEN)
        player.sendMessage("The amulets break the seal. You find a strange dark liquid.")
        return true
    }

    fun addComponent(player: Player, index: Int, id: Int, dollIndex: Int) {
        val flag = components.getValue(id)
        if (!makingDoll(player) || Quest.has(player, flag) || player.inventory[dollIndex]?.id != Quest.DOLL ||
            !PassQuestScenes.consume(player, index, id)) return
        Quest.mark(player, flag)
        player.sendMessage(when (id) {
            DOVE -> "You crush the dove's bones and rub them into the doll."
            SHADOW -> "The dark liquid seeps into the cloth."
            else -> "You rub the ashes into the doll."
        })
    }

    fun inspect(player: Player) {
        val applied = listOf(Quest.BLOOD to "Blood", Quest.DOVE to "Crushed bones",
            Quest.ASHES to "Ashes", Quest.SHADOW to "Dark liquid")
            .filter { Quest.has(player, it.first) }.joinToString(", ") { it.second }
        player.sendMessage(if (applied.isEmpty()) "The doll is made of wood and cloth." else "On the doll: $applied.")
    }

    fun read(player: Player, story: Boolean) {
        val book = if (story) {
            if (makingDoll(player)) Quest.mark(player, Quest.HISTORY_READ)
            BookInterface("The History of Iban", listOf(listOf(
                "They named him Iban.\nThey said Zamorak had\nraised him from death.",
                "Four things gave him life:\nblood, flesh, conscience\nand shadow.")))
        } else {
            if (Quest.stage(player) in Quest.KOFTIK_MET..Quest.BRIDGE_CROSSED) Quest.mark(player, Quest.READ_RANDAS)
            BookInterface("The Diary of Randas", listOf(listOf(
                "I heard whispers in the\ndark and followed them.\nThe air grew colder.",
                "Four orbs protect the\nwell. Their light must\ndie before I go below.")))
        }
        player.overlays.open(book)
    }

    private fun makingDoll(player: Player) = Quest.stage(player) in Quest.DOLL_FOUND..Quest.IBAN_CONFRONTED
}
