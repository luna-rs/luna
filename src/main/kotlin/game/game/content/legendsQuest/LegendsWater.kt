// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.legendsQuest

import api.predef.magic
import api.predef.prayer
import api.predef.smithing
import api.predef.rand
import game.content.legendsQuest.LegendsQuest as Quest
import game.obj.entrances.Entrances
import game.player.Sound
import game.skill.Skills
import game.skill.smithing.Smithing
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.`object`.GameObject

/**
 * The original bowl, blessing, reeds and enchanted vials, available before the assignment.
 *
 * @author lare96
 */
object LegendsWater {
    const val SKETCH = 720
    const val GOLD_BAR = 2357
    const val BOWL = 721
    const val BLESSED = 722
    const val PURE = 726
    const val REED = 727
    const val BOOK = 730
    const val VIAL = 229
    const val WATER_VIAL = 227
    const val ENCHANTED = 731
    const val HOLY_WATER = 732
    const val REEDS = 2944
    const val POOL = 2942
    const val SPRING = 2941
    const val FORGE = "Yes, make a golden bowl."
    private const val DOSE_SHIFT = 19
    private const val DOSE_MASK = 31 shl DOSE_SHIFT
    val unblessed = mapOf(BOWL to BLESSED, 723 to 725, 724 to PURE)
    private val blessed = unblessed.values.toSet()
    private val ordinaryContainers = mapOf(1925 to 1929, 1935 to 1937, 1923 to 1921, VIAL to WATER_VIAL)

    fun forge(player: Player, anvil: GameObject) {
        if (player.smithing.level < 50 || !Quest.has(player, Smithing.HAMMER)) {
            player.sendMessage("You need level 50 Smithing and a hammer to make a golden bowl.")
            return
        }
        player.newDialogue().text("Would you like to make a golden bowl?")
            .options(FORGE, {
                if (anvil.state != EntityState.ACTIVE ||
                    !it.world.collisionManager.reached(it, anvil, InteractionPolicy.STANDARD_SIZE)) return@options
                if (!it.inventory.contains(Item(GOLD_BAR, 2)) || !Quest.has(it, Smithing.HAMMER) || it.smithing.level < 50) {
                    it.sendMessage("You need two gold bars and a hammer.")
                    return@options
                }
                Entrances.sequence(it, {
                    it.animation(Animation(898))
                    it.playSound(Sound.ANVIL_4)
                }, null, null, null, {
                    if (!it.isAlive || !it.inventory.contains(Item(GOLD_BAR, 2))) return@sequence
                    if (Skills.success(31, 256, it.smithing.level)) {
                        if (it.inventory.updateAll(listOf(Item(BOWL)), listOf(Item(GOLD_BAR, 2)))) {
                            it.smithing.experience += 30.0
                            it.sendMessage("You forge a bowl out of solid gold.")
                        }
                    } else {
                        it.inventory.remove(Item(GOLD_BAR, if (rand().nextInt(256) < 135) 2 else 1))
                        it.sendMessage("You make a mistake forging the bowl and spill some molten gold.")
                    }
                })
            }, "No, thanks.", {}).open()
    }

    fun bless(player: Player, bowl: Int) {
        val result = unblessed[bowl] ?: return
        if (player.prayer.level < 42) {
            player.sendMessage("You need level 42 Prayer to bless the bowl.")
            return
        }
        if (blessed.any { Quest.owns(player, it) }) {
            player.sendMessage("Gujuo will only help you keep one blessed golden bowl.")
            return
        }
        if (!Quest.has(player, bowl)) return
        if (!Skills.success(80, 250, player.prayer.level)) {
            player.prayer.level = (player.prayer.level - 5).coerceAtLeast(0)
            player.sendMessage("You cannot concentrate deeply enough to bless the bowl.")
            return
        }
        if (replace(player, bowl, result)) player.sendMessage("Gujuo helps you bless the golden bowl.")
    }

    fun cutReed(player: Player) {
        if (Quest.give(player, REED)) {
            player.animation(Animation(910))
            player.sendMessage("You cut a hollow reed from the tall reeds.")
        }
    }

    fun fillFromPool(player: Player) {
        val holder = when {
            Quest.has(player, BLESSED) && Quest.stage(player) !in Quest.GERMINATED_SEEDS until Quest.DEFEATED_SECOND_DEMON -> BLESSED
            Quest.has(player, ENCHANTED) -> ENCHANTED
            Quest.has(player, BLESSED) -> BLESSED
            Quest.has(player, BOWL) -> BOWL
            else -> ordinaryContainers.keys.firstOrNull { Quest.has(player, it) }
        }
        if (holder == null) {
            player.sendMessage("You have nothing to put the water in.")
            return
        }
        if (holder == BLESSED && Quest.stage(player) in Quest.GERMINATED_SEEDS until Quest.DEFEATED_SECOND_DEMON) {
            Quest.advance(player, Quest.GERMINATED_SEEDS, Quest.FOUND_DRY_POOL)
            player.sendMessage("The pool has dried up. Black sludge has replaced the sacred water.")
            return
        }
        fill(player, holder, withReed = true)
    }

    fun fill(player: Player, holder: Int, withReed: Boolean) {
        val result = when (holder) {
            BLESSED -> PURE
            ENCHANTED -> HOLY_WATER
            BOWL -> 724
            else -> ordinaryContainers[holder] ?: return
        }
        val costs = if (withReed) listOf(Item(REED), Item(holder)) else listOf(Item(holder))
        if (!player.inventory.updateAll(listOf(Item(result)), costs)) return
        player.sendMessage("You collect some ${if (result == PURE || result == HOLY_WATER) "sacred " else ""}water.")
        if (result == PURE) {
            Quest.flags(player, Quest.flags(player) and DOSE_MASK.inv())
            Quest.advance(player, Quest.LEARNED_ABOUT_WATER, Quest.FILLED_BOWL)
            Quest.advance(player, Quest.DEFEATED_SECOND_DEMON, Quest.COLLECTED_SACRED_WATER)
        }
    }

    fun useDose(player: Player): Boolean {
        if (!Quest.has(player, PURE)) return false
        val used = ((Quest.flags(player) and DOSE_MASK) ushr DOSE_SHIFT) + 1
        if (used == 10 && !replace(player, PURE, BLESSED)) return false
        Quest.flags(player, (Quest.flags(player) and DOSE_MASK.inv()) or (if (used < 10) used shl DOSE_SHIFT else 0))
        return true
    }

    fun empty(player: Player, bowl: Int) {
        when (bowl) {
            723, 724 -> replace(player, bowl, BOWL)
            725, PURE -> replace(player, bowl, BLESSED)
        }
    }

    fun enchantVials(player: Player) {
        val count = minOf(10, player.inventory.computeAmountForId(VIAL),
            (player.magic.level - 5) / 5, (player.prayer.level - 5) / 5)
        if (count <= 0) {
            player.sendMessage("You need an empty vial and at least 10 Magic and Prayer.")
            return
        }
        if (player.inventory.updateAll(listOf(Item(ENCHANTED, count)), listOf(Item(VIAL, count)))) {
            player.magic.level -= count * 5
            player.prayer.level -= count * 5
            player.sendMessage("You enchant the empty vials with the Book of Binding.")
        }
    }

    fun replace(player: Player, from: Int, to: Int): Boolean =
        player.inventory.updateAll(listOf(Item(to)), listOf(Item(from)))
}
