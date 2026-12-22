package game.skill.magic.enchantJewellery

import com.google.common.collect.ImmutableList
import game.player.Sound
import game.skill.magic.Rune
import game.skill.magic.RuneRequirement
import game.skill.magic.SpellRequirement
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic

/**
 * Represents all different levels of jewellery enchanting spells.
 *
 * @author lare96
 */
enum class EnchantJewelleryType(val spellId: Int,
                                val level: Int,
                                val xp: Double,
                                val requirements: List<SpellRequirement>,
                                val enchantMap: Map<Int, EnchantItem>) {

    LVL_1(spellId = 1155,
          level = 7,
          xp = 17.5,
          requirements = listOf(
              RuneRequirement(Rune.WATER, 1),
              RuneRequirement(Rune.COSMIC, 1)
          ),
          enchantMap = mapOf(
              1637 to EnchantItem(2550, Animation(931), Graphic(238), Sound.ENCHANT_SAPPHIRE_RING), // Ring of recoil.
              1656 to EnchantItem(3853, Animation(719), Graphic(114, 100), Sound.ENCHANT_SAPPHIRE_AMULET), // Games necklace.
              1694 to EnchantItem(1727, Animation(719), Graphic(114, 100), Sound.ENCHANT_SAPPHIRE_AMULET) // Amulet of magic.
          )),
    LVL_2(spellId = 1165,
          level = 27,
          xp = 37.0,
          requirements = listOf(
              RuneRequirement(Rune.AIR, 3),
              RuneRequirement(Rune.COSMIC, 1)
          ),
          enchantMap = mapOf(
              1639 to EnchantItem(2552, Animation(931), Graphic(238), Sound.ENCHANT_EMERALD_RING), // Ring of dueling
              1658 to EnchantItem(5521, Animation(720), Graphic(115, 100), Sound.ENCHANT_EMERALD_AMULET), // Binding necklace
              1696 to EnchantItem(1729, Animation(720), Graphic(115, 100), Sound.ENCHANT_EMERALD_AMULET), // Ring of defence
              6041 to EnchantItem(6040, Animation(720), Graphic(115, 100), Sound.ENCHANT_EMERALD_AMULET), // Pre-nature amulet
          )),
    LVL_3(spellId = 1176,
          level = 49,
          xp = 59.0,
          requirements = listOf(
              RuneRequirement(Rune.FIRE, 5),
              RuneRequirement(Rune.COSMIC, 1)
          ),
          enchantMap = mapOf(
              1641 to EnchantItem(2568, Animation(931), Graphic(238), Sound.ENCHANT_RUBY_RING),   // Ring of forging
              1698 to EnchantItem(1725, Animation(721), Graphic(116, 100), Sound.ENCHANT_RUBY_AMULET), // Amulet of strength
          )),
    LVL_4(spellId = 1180,
          level = 57,
          xp = 67.0,
          requirements = listOf(
              RuneRequirement(Rune.EARTH, 10),
              RuneRequirement(Rune.COSMIC, 1)
          ),
          enchantMap = mapOf(
              1643 to EnchantItem(2570, Animation(931), Graphic(238), Sound.ENCHANT_DIAMOND_RING),   // Ring of life
              1700 to EnchantItem(1731, Animation(719), Graphic(153, 100), Sound.ENCHANT_DIAMOND_AMULET) // Amulet of power
          )),
    LVL_5(spellId = 1187,
          level = 68,
          xp = 78.0,
          requirements = listOf(
              RuneRequirement(Rune.EARTH, 15),
              RuneRequirement(Rune.WATER, 15),
              RuneRequirement(Rune.COSMIC, 1)
          ),
          enchantMap = mapOf(
              1645 to EnchantItem(2572, Animation(718), Graphic(238), Sound.ENCHANT_DRAGON_RING),   // Ring of wealth
              1702 to EnchantItem(1704, Animation(720), Graphic(154, 100), Sound.ENCHANT_DRAGON_AMULET) // Amulet of glory
          )),
    LVL_6(spellId = 6003,
          level = 87,
          xp = 97.0,
          requirements = listOf(
              RuneRequirement(Rune.FIRE, 20),
              RuneRequirement(Rune.EARTH, 20),
              RuneRequirement(Rune.COSMIC, 1)
          ),
          enchantMap = mapOf(
              6575 to EnchantItem(6583, Animation(931), Graphic(238), Sound.ENCHANT_ONYX_RING),   // Ring of stone
              6581 to EnchantItem(6585, Animation(721), Graphic(452, 100), Sound.ENCHANT_ONYX_AMULET) // Amulet of fury
          ));

    companion object {

        /**
         * An immutable copy of [values].
         */
        val ALL = ImmutableList.copyOf(values())
    }
}