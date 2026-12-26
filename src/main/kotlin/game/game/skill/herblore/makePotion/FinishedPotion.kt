package game.skill.herblore.makePotion

import com.google.common.collect.ImmutableSet
import io.luna.game.model.item.Item

/**
 * Recipes registered by the player finished-potion mixing script.
 * Each operation consumes one unfinished potion and one secondary ingredient, producing the configured
 * three-dose potion or preparation oil. The gameplay action checks current Herblore level and awards XP.
 * Ingredient IDs correspond to [game.skill.herblore.makeUnfPotion.UnfPotion]; drinkable outputs agree
 * with [game.player.item.consume.potion.Potion].
 *
 * @property id Finished product item ID.
 * @property unf Required unfinished-potion item ID.
 * @property secondary Consumed secondary ingredient item ID.
 * @property level Current Herblore level required to mix the recipe.
 * @property exp Herblore experience awarded for each successful operation.
 *
 * @author lare96
 */
enum class FinishedPotion(val id: Int,
                          val unf: Int,
                          val secondary: Int,
                          val level: Int,
                          val exp: Double) {

    RELICYMS_BALM(id = 4844, unf = 4840, secondary = 1526, level = 8, exp = 40.0),
    ATTACK_POTION(id = 121,
                  unf = 91,
                  secondary = 221,
                  level = 1,
                  exp = 25.0),
    ANTIPOISON(id = 175,
               unf = 93,
               secondary = 235,
               level = 5,
               exp = 37.5),
    STRENGTH_POTION(id = 115,
                    unf = 95,
                    secondary = 225,
                    level = 8,
                    exp = 50.0),
    SERUM_207(id = 3410,
              unf = 95,
              secondary = 592,
              level = 15,
              exp = 50.0),
    SERUM_207_ASHES_FIRST(id = 3410,
                          unf = 3406,
                          secondary = 253,
                          level = 15,
                          exp = 50.0),
    RESTORE_POTION(id = 127,
                   unf = 97,
                   secondary = 223,
                   level = 22,
                   exp = 62.5),
    BLAMISH_OIL(id = 1582,
                unf = 97,
                secondary = 1581,
                level = 25,
                exp = 80.0),
    ENERGY_POTION(id = 3010,
                  unf = 97,
                  secondary = 1975,
                  level = 26,
                  exp = 67.5),
    DEFENCE_POTION(id = 133,
                   unf = 99,
                   secondary = 239,
                   level = 30,
                   exp = 75.0),
    AGILITY_POTION(id = 3034,
                   unf = 3002,
                   secondary = 2152,
                   level = 34,
                   exp = 80.0),
    PRAYER_POTION(id = 139,
                  unf = 99,
                  secondary = 231,
                  level = 38,
                  exp = 87.5),
    SUPER_ATTACK(id = 145,
                 unf = 101,
                 secondary = 221,
                 level = 45,
                 exp = 100.0),
    SUPER_ANTIPOISON(id = 181,
                     unf = 101,
                     secondary = 235,
                     level = 48,
                     exp = 106.3),
    FISHING_POTION(id = 151,
                   unf = 103,
                   secondary = 231,
                   level = 50,
                   exp = 112.5),
    SUPER_ENERGY(id = 3018,
                 unf = 103,
                 secondary = 2970,
                 level = 52,
                 exp = 117.5),
    SUPER_STRENGTH(id = 157,
                   unf = 105,
                   secondary = 225,
                   level = 55,
                   exp = 125.0),
    WEAPON_POISON(id = 187,
                  unf = 105,
                  secondary = 241,
                  level = 60,
                  exp = 137.5),
    SUPER_RESTORE(id = 3026,
                  unf = 3004,
                  secondary = 223,
                  level = 63,
                  exp = 142.5),
    SUPER_DEFENCE(id = 163,
                  unf = 107,
                  secondary = 239,
                  level = 66,
                  exp = 150.0),
    ANTIFIRE_POTION(id = 2454,
                    unf = 2483,
                    secondary = 241,
                    level = 69,
                    exp = 157.5),
    RANGING_POTION(id = 169,
                   unf = 109,
                   secondary = 245,
                   level = 72,
                   exp = 162.5),
    WEAPON_POISON_EXTRA_STRONG(id = 5937,
                               unf = 5936,
                               secondary = 223,
                               level = 73,
                               exp = 165.0),
    MAGIC_POTION(id = 3042,
                 unf = 2483,
                 secondary = 3138,
                 level = 76,
                 exp = 172.5),
    ZAMORAK_BREW(id = 189,
                 unf = 111,
                 secondary = 247,
                 level = 78,
                 exp = 175.0),
    WEAPON_POISON_SUPER_STRONG(id = 5940,
                               unf = 5939,
                               secondary = 6018,
                               level = 82,
                               exp = 190.0),
    SARADOMIN_BREW(id = 6687,
                   unf = 3002,
                   secondary = 6693,
                   level = 81,
                   exp = 180.0);

    companion object {

        /**
         * Immutable copy of [values].
         */
        val ALL  = ImmutableSet.copyOf(values())
    }

    /**
     * The potion item.
     */
    val idItem = Item(id)

    /**
     * The unf. potion item.
     */
    val unfItem = Item(unf)

    /**
     * The secondary ingredient item.
     */
    val secondaryItem = Item(secondary)
}