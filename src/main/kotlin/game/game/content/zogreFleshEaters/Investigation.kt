package game.content.zogreFleshEaters

import game.content.zogreFleshEaters.ZogreFleshEaters as Quest
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.varp.PersistentVarp

/**
 * Evidence is physical. Each original source can replace a lost exhibit before the hearing.
 *
 * @author lare96
 */
object Investigation {
    private val supplies = listOf(Item(2878, 3), Item(3026, 2))
    private val evidence = listOf(4837, 4829, 4811, 4816)
    private val varp = PersistentVarp.ZOGRE_FLESH_EATERS

    private fun flag(player: Player, mask: Int) {
        val manager = player.varpManager
        manager.setAndSendValue(varp, manager.getValue(varp) or mask)
    }

    fun owns(player: Player, id: Int) = player.inventory.contains(id) || player.bank.contains(id)

    private fun find(player: Player, id: Int, message: String) {
        when {
            owns(player, id) -> player.sendMessage("I already have that. I should check my bank.")
            !player.inventory.add(id) -> player.sendMessage("I need a free inventory space.")
            else -> player.sendMessage(message)
        }
    }

    fun openPassage(player: Player) = flag(player, 1 shl 16)

    fun grish(player: Player) {
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            0 -> if (!Quest.canStart(player)) {
                dialogue.npc(2038, "Me needs hunter who knows jungle potions.",
                    "Need 30 Ranged, 4 Smithing and 8 Herblore too.").open()
            } else {
                dialogue.npc(2038, "Dead ogres walking at Jiggig! Find out who woke them",
                    "so we can dance for our ancestors again.")
                    .player("I'll investigate. What should I take?")
                    .npc(2038, "Take chompy and restores. Ask guard by barricade.")
                    .then {
                        if (Quest.stage(it) == 0 && Quest.canStart(it)) {
                            if (it.inventory.addAll(supplies)) Quest.advance(it, 1)
                            else it.sendMessage("Make five free spaces for Grish's supplies.")
                        }
                    }.open()
            }
            7 -> dialogue.npc(2038, "Curse stays? Then we move. Bring back our sacred",
                "thing from the stand below the western stairs.").then {
                if (Quest.stage(it) == 7 && (owns(it, 4839) || it.inventory.add(4839))) Quest.advance(it, 8)
                else it.sendMessage("I need room for the ogre gate key.")
            }.open()
            8, 9 -> if (player.inventory.contains(4818)) {
                dialogue.npc(2038, "You brought our old dance treasure back!",
                    "Now our ancestors can rest.").then { Quest.finish(it) }.open()
            } else {
                if (!owns(player, 4839)) find(player, 4839, "Grish replaces the key.")
                dialogue.npc(2038, "Search the stand deep in the tomb. Bring the artefact here.").open()
            }
            Quest.COMPLETE -> dialogue.npc(2038, "Thanks, human. We dance again!").open()
            else -> dialogue.npc(2038, "Any news? Me needs to know what woke the dead.").open()
        }
    }

    fun guard(player: Player) {
        player.newDialogue().npc(2042, "Bones got up and walked! Stairs south-east.",
            "Look for dead human by broken book stand.").then { Quest.advance(it, 2) }.open()
    }

    fun coffin(player: Player, knife: Boolean) {
        val state = player.varpManager.getValue(varp) shr 5 and 7
        when {
            state == 0 && !knife -> {
                flag(player, 1 shl 5)
                player.sendMessage("A triangular hole pierces the coffin. A knife might force the lock.")
            }
            state < 3 && !knife -> player.sendMessage("I need to use a knife on the lock.")
            state < 3 && !player.inventory.contains(946) -> return
            else -> {
                flag(player, 3 shl 5)
                find(player, 4808, "Inside the coffin I find the black prism that pierced its side.")
            }
        }
    }

    fun search(player: Player, id: Int) {
        when (id) {
            6846 -> find(player, 4809, "A torn page describes a ritual for raising the dead.")
            6875 -> find(player, 4817, "The drawers hold a guide to drawing portraits.")
            6876 -> find(player, 4837, "A torn sheet is missing from this book of necromancy.")
            6877 -> find(player, 4829, "I find a book defending the views of H.A.M.")
        }
    }

    fun unpack(player: Player) {
        if (!player.inventory.contains(4810)) return
        val contents = listOf(Item(4811), Item(2959), Item(946))
        if (owns(player, 4811)) player.sendMessage("I already have the tankard.")
        else if (player.inventory.computeRemainingSize() < 2) player.sendMessage("I need two free spaces.")
        else {
            player.inventory.remove(4810)
            player.inventory.addAll(contents)
            player.sendMessage("I find rotten food, a knife and a Dragon Inn tankard.")
        }
    }

    fun zavistic(player: Player) {
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            2 -> if (player.inventory.contains(4808) && player.inventory.contains(4809)) {
                dialogue.npc(2059, "A black prism and a necromantic spell! Sithik Ints",
                    "studies that sort of magic. He's upstairs north of here.")
                    .then { Quest.advance(it, 3) }.open()
            } else dialogue.npc(2059, "Bring me the prism and the torn page together.").open()
            4 -> if (evidence.all { player.inventory.contains(it) }) {
                dialogue.npc(2059, "The page matches his book. H.A.M. gives him a motive.",
                    "The signed sketch puts him at the inn with the victim.",
                    "Put this potion in his tea. His disguise will fail.").then {
                    if (Quest.stage(it) == 4 && evidence.all { id -> it.inventory.contains(id) }) {
                        for (id in evidence) it.inventory.remove(id)
                        it.inventory.add(4836)
                        Quest.advance(it, 5)
                    }
                }.open()
            } else dialogue.npc(2059, "I need his necromancy and H.A.M. books, the tankard",
                "and a portrait signed by a witness.").open()
            5 -> {
                find(player, 4836, "Zavistic replaces the strange potion.")
                dialogue.npc(2059, "Use it on Sithik's tea.").open()
            }
            else -> dialogue.npc(2059, "What business do you have with the Wizards' Guild?").open()
        }
    }

    fun sithik(player: Player) {
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            3 -> dialogue.npc(2061, "Me? Raise an army of dead ogres? I'm bedridden!",
                "You can search my room if you like.").then { Quest.advance(it, 4) }.open()
            6 -> dialogue.npc(2062, "An ogre! All right, I paid Brentle to plant the spell.",
                "The curse will last for generations.")
                .player("Then how can the ogres defend themselves?")
                .npc(2062, "Use brutal arrows with a composite ogre bow.",
                    "Snake weed and rogue's purse make a disease balm.")
                .then { Quest.advance(it, 7) }.open()
            else -> dialogue.npc(2061, "I'm too ill to get up. Leave my tea alone.").open()
        }
    }

    fun draw(player: Player) {
        val inv = player.inventory
        when {
            !inv.contains(970) || !inv.contains(973) -> player.sendMessage("I need papyrus and charcoal.")
            owns(player, 4814) || owns(player, 4816) -> player.sendMessage("I have already drawn him.")
            inv.remove(970) -> {
                val accurate = inv.contains(4817)
                inv.add(if (accurate) 4814 else 4815)
                player.sendMessage(if (accurate) "I follow the portrait book and draw Sithik."
                    else "My sketch looks nothing like him. I should study portraiture.")
            }
        }
    }

    fun bartender(player: Player, item: Int) {
        if (!player.inventory.contains(item)) return
        when {
            item == 4811 -> {
                flag(player, 1 shl 8)
                player.sendMessage("The bartender recognises Brentle Vahn's tankard. He met a wizard here.")
            }
            item == 4815 -> player.sendMessage("The bartender can't recognise anyone in that sketch.")
            player.varpManager.getValue(varp) and 256 == 0 -> player.sendMessage("Show him the tankard first.")
            !owns(player, 4816) && player.inventory.remove(4814) -> {
                player.inventory.add(4816)
                flag(player, 1 shl 9)
                player.sendMessage("The bartender signs the portrait. Sithik hired Brentle here.")
            }
        }
    }

    fun dose(player: Player) {
        if (Quest.stage(player) != 5 || !player.inventory.remove(4836)) return
        player.inventory.add(3377)
        flag(player, 1 shl 14)
        Quest.advance(player, 6)
        player.sendMessage("Sithik drinks his tainted tea. His skin turns green!")
    }
}
