// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.legendsQuest

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.herblore
import api.predef.woodcutting
import api.predef.ext.scheduleOnce
import game.content.legendsQuest.LegendsQuest as Quest
import game.obj.entrances.Entrances
import game.skill.Skills
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject

/**
 * One player's Yommi seed, sapling and totem at a real Kharazi planting site.
 *
 * @author lare96
 */
object YommiTree {
    const val SEEDS = 735
    const val GERMINATED = 736
    const val TOTEM = 749
    const val SOIL = 2956
    const val BABY = 2945
    const val SAPLING = 2946
    const val ADULT = 2948
    const val FELLED = 2950
    const val TRIMMED = 2952
    const val CARVED = 2954
    const val RUNE_AXE = 1359
    const val CORRUPTED_TOTEM = 2936

    private val decay = mapOf(SAPLING to 2947, ADULT to 2949, FELLED to 2951, TRIMMED to 2953, CARVED to 2955)
    private var Player.tree by Attr.nullableObj(GameObject::class)

    fun active(player: Player): GameObject? = player.tree?.takeIf { it.state == EntityState.ACTIVE }

    fun germinate(player: Player) {
        if (Quest.stage(player) !in Quest.DEFEATED_FIRST_DEMON until Quest.RECEIVED_GILDED_TOTEM) return
        val amount = player.inventory.computeAmountForId(SEEDS)
        if (amount == 0) return
        if (player.inventory.updateAll(listOf(Item(GERMINATED, amount), Item(LegendsWater.BLESSED)),
                listOf(Item(SEEDS, amount), Item(LegendsWater.PURE)))) {
            Quest.advance(player, Quest.DEFEATED_FIRST_DEMON, Quest.GERMINATED_SEEDS)
            player.sendMessage("You soak the Yommi seeds in sacred water. Small shoots begin to grow.")
        }
    }

    fun plant(player: Player, soil: GameObject) {
        if (Quest.stage(player) !in Quest.DEFEATED_FIRST_DEMON..Quest.DEFEATED_FINAL_DEMON ||
            Quest.owns(player, TOTEM) || active(player) != null) return
        if (player.herblore.level < 45 || player.woodcutting.level < 50) {
            player.sendMessage("You need level 45 Herblore and level 50 Woodcutting to grow a Yommi tree.")
            return
        }
        if (!Quest.has(player, LegendsWater.PURE)) {
            player.sendMessage("You'll need a bowl of sacred water to grow the tree.")
            return
        }
        if (!Quest.has(player, GERMINATED)) return
        if (Quest.stage(player) < Quest.COLLECTED_SACRED_WATER || !Skills.success(40, 243, player.herblore.level)) {
            player.inventory.remove(Item(GERMINATED))
            player.sendMessage("The seed withers in the soil.")
            return
        }
        val sprout = Entrances.replace(soil, BABY) ?: return
        player.inventory.remove(Item(GERMINATED))
        player.tree = sprout
        player.sendMessage("You plant a Yommi seed in the fertile soil.")
        player.world.scheduleOnce(3) {
            if (active(player) === sprout) grow(player, sprout, SAPLING, "The sapling needs sacred water.")
        }
    }

    fun water(player: Player, sapling: GameObject) {
        if (active(player) !== sapling || !Quest.has(player, LegendsWater.PURE)) return
        if (grow(player, sapling, ADULT, "The Yommi sapling grows into a tall tree.")) {
            LegendsWater.empty(player, LegendsWater.PURE)
        }
    }

    fun cut(player: Player, tree: GameObject, tool: Int) {
        if (active(player) !== tree) return
        if (tool != RUNE_AXE) {
            player.sendMessage("You need a rune axe to work this wood.")
            return
        }
        if (player.woodcutting.level < 50) return
        val (next, message) = when (tree.id) {
            ADULT -> FELLED to "You chop down the Yommi tree."
            FELLED -> TRIMMED to "You trim the branches from the felled Yommi tree."
            TRIMMED -> CARVED to "You carve a totem pole from the Yommi trunk."
            else -> return
        }
        if (grow(player, tree, next, message)) player.animation(Animation(867))
    }

    private fun grow(player: Player, old: GameObject, id: Int, message: String): Boolean {
        val tree = Entrances.replace(old, id) ?: return false
        player.tree = tree
        player.sendMessage(message)
        val rotten = decay[id] ?: return true
        player.world.scheduleOnce(50) {
            if (active(player) === tree) {
                player.tree = null
                Entrances.replace(tree, rotten)?.let { corpse ->
                    player.world.scheduleOnce(50) { Entrances.replace(corpse, SOIL) }
                }
            }
        }
        return true
    }

    fun lift(player: Player, tree: GameObject) {
        if (active(player) !== tree || Quest.owns(player, TOTEM) || !Quest.give(player, TOTEM)) return
        player.tree = null
        Entrances.replace(tree, 2957)?.let { ground ->
            player.world.scheduleOnce(50) { Entrances.replace(ground, SOIL) }
        }
        Quest.advance(player, Quest.COLLECTED_SACRED_WATER, Quest.COLLECTED_TOTEM)
        player.sendMessage("You lift the Yommi totem pole.")
    }

    fun logout(player: Player) {
        active(player)?.let { Entrances.replace(it, SOIL) }
        player.tree = null
    }
}
