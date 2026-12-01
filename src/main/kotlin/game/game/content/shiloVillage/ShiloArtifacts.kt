package game.content.shiloVillage

import api.predef.crafting

import api.predef.rand
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import game.content.shiloVillage.ShiloVillage as Quest

/**
 * Quest evidence, Zadimus's burial, and the recipes for the original ward and key.
 *
 * @author lare96
 */
object ShiloArtifacts {
    const val ACTIVATE_ONCE = "Yes, just this once."
    const val ACTIVATE_ALWAYS = "Yes, always let it draw from my spiritual energy."

    fun buryZadimus(player: Player) {
        if (!player.inventory.contains(Quest.ZADIMUS_REMAINS) || Quest.complete(player)) return
        if (player.z != 0 || player.x !in 2794..2798 || player.y !in 3087..3090) {
            player.newDialogue().text("A whisper asks you to lay the remains to rest in a sacred place.").open()
            return
        }
        player.animation(Animation(830))
        player.newDialogue().text("You bury the remains. The spirit of Zadimus rises before you.")
            .npc(Quest.ZADIMUS, "You have released me from my torture. I shall aid you.",
                "Remember this: I am the key, but only kin may approach her.")
            .then {
                if (it.isAlive && it.inventory.remove(Item(Quest.ZADIMUS_REMAINS))) {
                    it.inventory.add(Quest.SHARD)
                    it.newDialogue().give(Item(Quest.SHARD), "A shard of bone pushes through the soil.", false).open()
                }
            }.open()
    }

    fun carve(player: Player, from: Int, tool: Int, result: Int, level: Int, xp: Double) {
        if (!player.isAlive || !player.inventory.contains(from) || !player.inventory.contains(tool) ||
            Quest.owns(player, result)) return
        if (player.crafting.level < level) {
            player.sendMessage("You need level " + level + " Crafting to do that.")
            return
        }
        if (result == Quest.KEY && !Quest.hasClue(player, Quest.Clue.DOOR) ||
            result == Quest.BEADS && !Quest.hasClue(player, Quest.Clue.CRUMPLED)) {
            player.sendMessage("You aren't sure how to make that yet. Look for more clues.")
            return
        }
        if (tool == Quest.BRONZE_WIRE) player.inventory.remove(tool)
        if (!player.inventory.remove(from)) return
        player.inventory.add(result)
        player.crafting.addExperience(xp)
        val message = when (result) {
            Quest.KEY -> "Remembering the bone lock, you carve the shard into a key."
            Quest.IVORY -> "You carve some of the ivory into beads."
            else -> "You thread the ivory beads onto the bronze wire to make the Beads of the Dead."
        }
        player.newDialogue().give(Item(result), message, false).open()
    }

    fun crystal(player: Player) {
        val prayer = player.skill(Skill.PRAYER)
        when {
            Quest.complete(player) -> player.sendMessage("The crystal no longer responds.")
            prayer.level < 10 -> player.sendMessage("You need at least 10 Prayer points to activate the crystal.")
            Quest.hasClue(player, Quest.Clue.CRYSTAL) -> activateCrystal(player)
            else -> player.newDialogue().give(Item(Quest.CRYSTAL), "The crystal tries to draw spiritual energy.", false)
                .options(ACTIVATE_ONCE, ::activateCrystal, ACTIVATE_ALWAYS, {
                    Quest.record(it, Quest.Clue.CRYSTAL)
                    activateCrystal(it)
                }, "No, it sounds dangerous.", { it.overlays.closeWindows() }).open()
        }
    }

    private fun activateCrystal(player: Player) {
        val prayer = player.skill(Skill.PRAYER)
        if (!player.inventory.contains(Quest.CRYSTAL) || prayer.level < 10 || Quest.complete(player)) return
        prayer.level = (prayer.level - (prayer.staticLevel * rand(2, 4) / 100).coerceAtLeast(1)).coerceAtLeast(0)
        val distance = player.position.computeLongestDistance(ShiloTombs.hillsideDoor)
        val (id, message) = when {
            distance < 10 -> 615 to "The crystal blazes brilliantly."
            distance < 50 -> 614 to "The crystal glows yellow."
            distance < 100 -> 613 to "The crystal glows red."
            distance < 200 -> 612 to "The crystal glows faintly blue."
            else -> Quest.CRYSTAL to "You are too far away for the crystal to react."
        }
        player.newDialogue().give(Item(id), message, false).open()
    }

    fun layToRest(player: Player) {
        if (Quest.stage(player) != Quest.RETRIEVED_REMAINS || !player.inventory.contains(Quest.REMAINS)) return
        player.newDialogue()
            .give(Item(Quest.REMAINS), "You place Rashiliyia's remains on Bervirius' dolmen.", false)
            .npc(Quest.RASHILIYIA, "Thank you for releasing my spirit. Zamorak returned my son as one of the undead.",
                "I let hatred corrupt me. Now I can finally rest with my son.")
            .then(Quest::finish).open()
    }
}
