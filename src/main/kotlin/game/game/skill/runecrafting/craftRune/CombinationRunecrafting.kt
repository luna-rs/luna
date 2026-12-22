package game.skill.runecrafting.craftRune

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.player.Sound
import game.skill.magic.CombinationRune
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic

/**
 * Binds an elemental rune and pure essence into combination runes at the altar of the other element. This uses up the
 * talisman of the rune that is brought. Half of the runes fail, unless the player wears a binding necklace.
 *
 * Experience, levels and charges are from the wiki, messages from Lost City's `runecraft_combo_runes.rs2`.
 *
 * @author cbartram
 */
object CombinationRunecrafting {

    /**
     * The pure essence identifier. Rune essence cannot be bound into combination runes.
     */
    const val PURE_ESSENCE = 7936

    /**
     * The necklace that makes every rune succeed.
     */
    const val BINDING_NECKLACE = 5521

    /**
     * How many times a binding necklace can be used at an altar.
     */
    const val BINDING_NECKLACE_CHARGES = 16

    /**
     * The uses left before the player's binding necklace disintegrates. They belong to the player, not to the necklace.
     */
    var Player.bindingNecklaceCharges by Attr.int { BINDING_NECKLACE_CHARGES }.persist("binding_necklace_charges")

    /**
     * One way to make a combination rune.
     *
     * @property altar The rune of the altar this is done at.
     * @property brought The rune the player brings, along with its talisman.
     * @property exp The experience for every rune that succeeds.
     */
    enum class Recipe(val altar: CraftableRune, val brought: CraftableRune, val result: CombinationRune,
                      val level: Int, val exp: Double) {
        MIST_AT_AIR(CraftableRune.AIR, CraftableRune.WATER, CombinationRune.MIST, 6, 8.0),
        MIST_AT_WATER(CraftableRune.WATER, CraftableRune.AIR, CombinationRune.MIST, 6, 8.5),
        DUST_AT_AIR(CraftableRune.AIR, CraftableRune.EARTH, CombinationRune.DUST, 10, 8.3),
        DUST_AT_EARTH(CraftableRune.EARTH, CraftableRune.AIR, CombinationRune.DUST, 10, 9.0),
        MUD_AT_WATER(CraftableRune.WATER, CraftableRune.EARTH, CombinationRune.MUD, 13, 9.3),
        MUD_AT_EARTH(CraftableRune.EARTH, CraftableRune.WATER, CombinationRune.MUD, 13, 9.5),
        SMOKE_AT_AIR(CraftableRune.AIR, CraftableRune.FIRE, CombinationRune.SMOKE, 15, 8.5),
        SMOKE_AT_FIRE(CraftableRune.FIRE, CraftableRune.AIR, CombinationRune.SMOKE, 15, 9.5),
        STEAM_AT_WATER(CraftableRune.WATER, CraftableRune.FIRE, CombinationRune.STEAM, 19, 9.3),
        STEAM_AT_FIRE(CraftableRune.FIRE, CraftableRune.WATER, CombinationRune.STEAM, 19, 10.0),
        LAVA_AT_EARTH(CraftableRune.EARTH, CraftableRune.FIRE, CombinationRune.LAVA, 23, 10.0),
        LAVA_AT_FIRE(CraftableRune.FIRE, CraftableRune.EARTH, CombinationRune.LAVA, 23, 10.5);

        /**
         * The talisman that is used up.
         */
        val talisman = brought.altar.talisman
    }

    /**
     * Makes as many runes of [recipe] as [plr] has essence and runes for.
     *
     * @param succeeds Decides for every rune whether it succeeds without a binding necklace.
     */
    fun craft(plr: Player, recipe: Recipe, succeeds: () -> Boolean = { rand().nextBoolean() }) {
        val name = "${itemName(recipe.result.id)}s"
        if (plr.runecrafting.level < recipe.level) {
            plr.sendMessage("You need a Runecrafting level of ${recipe.level} to bind $name.")
            return
        }
        val inv = plr.inventory
        val amount = minOf(inv.computeAmountForId(PURE_ESSENCE), inv.computeAmountForId(recipe.brought.id))
        val missing = when {
            !inv.contains(recipe.talisman) -> articleItemName(recipe.talisman)
            !inv.contains(recipe.brought.id) -> "${itemName(recipe.brought.id)}s"
            amount == 0 -> itemName(PURE_ESSENCE)
            else -> null
        }
        if (missing != null) {
            plr.sendMessage("You need $missing to bind $name.")
            return
        }
        if (!inv.removeAll(listOf(Item(PURE_ESSENCE, amount), Item(recipe.brought.id, amount), Item(recipe.talisman)))) {
            return
        }
        val bound = if (useNecklace(plr)) amount else (1..amount).count { succeeds() }

        plr.animation(Animation(791))
        plr.graphic(Graphic(186, 100))
        plr.playSound(Sound.BIND_RUNES)
        if (bound > 0) {
            inv.add(Item(recipe.result.id, bound))
            plr.runecrafting.addExperience(recipe.exp * bound)
        }
        plr.sendMessage(when (bound) {
            amount -> "You bind the temple's power into $name."
            0 -> "You fail to bind the runes."
            else -> "You partially succeed to bind the temple's power into $name."
        })
    }

    /**
     * Uses a charge of the binding necklace [plr] wears, which disintegrates with its last one.
     *
     * @return `true` if a necklace is worn.
     */
    private fun useNecklace(plr: Player): Boolean {
        if (plr.equipment[Equipment.AMULET]?.id != BINDING_NECKLACE) return false
        plr.bindingNecklaceCharges--
        if (plr.bindingNecklaceCharges <= 0) {
            plr.equipment[Equipment.AMULET] = null
            plr.bindingNecklaceCharges = BINDING_NECKLACE_CHARGES
            plr.sendMessage("Your Binding necklace has disintegrated.")
        }
        return true
    }
}
