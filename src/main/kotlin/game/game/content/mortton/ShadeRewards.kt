package game.content.mortton

import api.predef.itemDef
import game.content.treasureTrails.TrailClues
import game.content.treasureTrails.TrailTier
import game.content.treasureTrails.TreasureTrails
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import kotlin.random.Random

/**
 * Cremation offerings and the catacomb chests their keys open.
 *
 * @author lare96
 */
object ShadeRewards {
    const val LOAR_REMAINS = 3396
    const val PHRIN_REMAINS = 3398
    const val FINE_CLOTH = 3470
    const val COINS = 995
    const val SWAMP_PASTE = 1941
    const val RIYL_REMAINS = 3400
    const val ASYN_REMAINS = 3402
    const val FIYR_REMAINS = 3404
    val remains = setOf(LOAR_REMAINS, PHRIN_REMAINS, RIYL_REMAINS, ASYN_REMAINS, FIYR_REMAINS)

    fun heatRequired(remains: Int) = when (remains) {
        RIYL_REMAINS -> 1
        ASYN_REMAINS -> 2
        FIYR_REMAINS -> 3
        else -> 0
    }

    fun prayerXp(remains: Int) = when (remains) {
        LOAR_REMAINS -> 25.0
        PHRIN_REMAINS -> 37.5
        RIYL_REMAINS -> 52.5
        ASYN_REMAINS -> 70.0
        FIYR_REMAINS -> 90.0
        else -> error("Unsupported shade remains: $remains")
    }
    val bronzeKeys = 3450..3454
    val steelKeys = 3455..3459
    val blackKeys = 3460..3464
    val silverKeys = 3465..3469
    val keys = bronzeKeys.first..silverKeys.last
    private const val FIRST_CHEST = 4111
    val chests = FIRST_CHEST..(FIRST_CHEST + keys.count() - 1)

    fun keyForChest(chest: Int): Int = keys.first + chest - FIRST_CHEST

    fun chestForKey(key: Int): Int = FIRST_CHEST + key - keys.first

    fun cremation(remains: Int, random: Random = Random.Default): Item {
        val roll = random.nextInt(1000)
        return when (remains) {
            LOAR_REMAINS -> if (roll < 790) Item(random.nextInt(3450, 3453))
                            else Item(COINS, random.nextInt(400, 501))
            PHRIN_REMAINS -> when {
                roll < 665 -> Item(random.nextInt(3455, 3458))
                roll < 790 -> Item(random.nextInt(3453, 3455))
                else -> Item(COINS, random.nextInt(600, 701))
            }
            RIYL_REMAINS -> when {
                roll < 665 -> Item(random.nextInt(3460, 3463))
                roll < 790 -> Item(random.nextInt(3458, 3460))
                else -> Item(COINS, random.nextInt(700, 801))
            }
            ASYN_REMAINS -> when {
                roll < 508 -> Item(random.nextInt(3465, 3468))
                roll < 790 -> Item(random.nextInt(3463, 3465))
                else -> Item(COINS, random.nextInt(800, 901))
            }
            FIYR_REMAINS -> if (roll < 790) Item(random.nextInt(3465, 3470))
                            else Item(COINS, random.nextInt(2200, 3201))
            else -> error("Unsupported shade remains: $remains")
        }
    }

    fun chest(player: Player, key: Int): List<Item> {
        val ring = 2572 in player.equipment
        if (key in bronzeKeys || key in steelKeys) return chest(key, ring)

        val silver = key in silverKeys
        val trim = (key - keys.first) % 5 + 1 + if (ring) 2 else 0
        val random = Random.Default
        val maximum = if (silver) 153 else 142
        var roll = random.nextInt(maximum) + 1 - trim
        val trail = when {
            silver && roll in 80..81 -> TrailTier.HARD
            !silver && roll in 70..73 -> TrailTier.MEDIUM
            else -> null
        }
        val clue = trail?.let { tier ->
            val template = TrailClues.all.first { it.tier == tier }
            TreasureTrails.nativeDrop(player, -1, Item(template.id))
        }
        if (trail != null && clue == null) roll = random.nextInt(if (silver) 80 else 64) + 1 - trim
        val treasure = clue ?: if (silver) silverTreasure(roll, random) else blackTreasure(roll, random)
        val value = if (silver) random.nextInt(3600, 7001) else random.nextInt(1500, 2001)
        val coins = (value - itemDef(treasure.id).value * treasure.amount) / 3
        return buildList {
            add(treasure)
            if (coins > 0) add(Item(COINS, coins))
            add(Item(SWAMP_PASTE, random.nextInt(25, 41)))
        }
    }

    private fun blackTreasure(roll: Int, random: Random): Item {
        val id = when {
            roll < 7 -> FINE_CLOTH
            roll < 8 -> 1387
            roll < 9 -> 1385
            roll < 10 -> 1383
            roll < 11 -> 1381
            roll < 13 -> 1145
            roll < 15 -> 1109
            roll < 17 -> 1071
            roll < 19 -> 1197
            roll < 23 -> 1077
            roll < 29 -> 1181
            roll < 34 -> 1107
            roll < 40 -> 1159
            roll < 46 -> 1195
            roll < 48 -> 1313
            roll < 50 -> 1287
            roll < 52 -> 1331
            roll < 54 -> 1369
            roll < 56 -> 1343
            roll < 58 -> 1315
            roll < 64 -> 1428
            roll < 75 -> 3678
            roll < 77 -> 1727
            roll < 79 -> 1165
            roll < 86 -> 1179
            roll < 88 -> 1329
            roll < 91 -> 1367
            roll < 101 -> 1357
            roll < 107 -> 1299
            roll < 114 -> 1641
            roll < 120 -> 1083
            roll < 126 -> return Item(if (random.nextInt(10) < 6) 561 else 560, random.nextInt(10, 30))
            else -> return Item(if (random.nextInt(10) < 6) 1520 else 1516, 10)
        }
        return Item(id)
    }

    private fun silverTreasure(roll: Int, random: Random): Item {
        val id = when {
            roll < 18 -> FINE_CLOTH
            roll < 19 -> 1113
            roll < 20 -> 1303
            roll < 22 -> 1333
            roll < 25 -> 1289
            roll < 28 -> 1147
            roll < 30 -> 1123
            roll < 40 -> 1161
            roll < 49 -> 1391
            roll < 52 -> 1091
            roll < 55 -> 1073
            roll < 58 -> 1317
            roll < 61 -> 1199
            roll < 63 -> 1121
            roll < 66 -> 1111
            roll < 69 -> 1371
            roll < 72 -> 1345
            roll < 76 -> 1125
            roll < 78 -> 1183
            roll < 80 -> 1731
            roll < 86 -> 1643
            roll < 93 -> 1161
            roll < 97 -> 3678
            roll < 100 -> 1301
            roll < 115 -> return Item(if (random.nextInt(10) < 6) 560 else 565, random.nextInt(10, 30))
            roll < 119 -> 1085
            roll < 130 -> 1259
            roll < 141 -> 1245
            roll < 148 -> 1241
            else -> return Item(if (random.nextInt(10) < 6) 1516 else 1514, random.nextInt(5, 15))
        }
        return Item(id)
    }

    fun chest(key: Int, ringOfWealth: Boolean, random: Random = Random.Default): List<Item> {
        require(key in bronzeKeys || key in steelKeys)
        val steel = key in steelKeys
        val trim = if (steel) key - steelKeys.first + 1 else key - bronzeKeys.first + 1
        val bonus = if (ringOfWealth) 2 else 0
        val treasure = if (steel) {
            when (random.nextInt(135) - trim - bonus) {
                in Int.MIN_VALUE..0 -> Item(FINE_CLOTH)
                in 1..9 -> Item(1601) // Diamond
                in 10..29 -> Item(2361, 3) // Adamantite bars
                in 30..55 -> Item(1159) // Mithril full helm
                in 56..79 -> Item(1369) // Mithril battleaxe
                in 80..105 -> Item(561, random.nextInt(10, 30)) // Nature runes
                else -> Item(1520, random.nextInt(5, 15)) // Noted willow logs
            }
        } else {
            when (random.nextInt(102) - trim - bonus) {
                in Int.MIN_VALUE..0 -> Item(1637) // Sapphire ring
                in 1..10 -> Item(2359, 3) // Mithril bars
                in 11..21 -> Item(2357, 3) // Gold bars
                in 22..41 -> Item(562, random.nextInt(10, 30)) // Chaos runes
                in 42..64 -> Item(1325) // Steel scimitar
                in 65..82 -> Item(1729) // Amulet of defence
                else -> Item(1353) // Steel axe
            }
        }
        val paste = if (steel) random.nextInt(15, 31) else random.nextInt(5, 11)
        return listOf(treasure, Item(SWAMP_PASTE, paste))
    }
}
