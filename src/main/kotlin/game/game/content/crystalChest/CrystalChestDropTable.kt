package game.content.crystalChest

import api.drops.DropTable
import api.drops.DropTableHandler
import api.drops.DropTableItem
import api.drops.DropTableItemList
import api.drops.ProbabilityTable
import api.predef.*
import api.predef.ext.*
import io.luna.game.model.Entity
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Player
import io.luna.game.model.def.ItemDefinition

/**
 * A [DropTable] implementation for a crystal chest.
 *
 * @author lare96
 */
object CrystalChestDropTable : DropTable() {

    /**
     * The table of items always dropped.
     */
    val ALWAYS_TABLE = DropTableHandler.createList {
        noted {
            "Uncut dragonstone" x 1 chance ALWAYS
        }
    }

    /**
     * The spinach roll table.
     */
    val SPINACH_ROLL_TABLE = DropTableHandler.createList {
        noted {
            "Spinach roll" x 1 chance ALWAYS
        }
        "Coins" x 2_000 chance ALWAYS
    }

    /**
     * The runes table.
     */
    val RUNE_TABLE = DropTableHandler.createList {
        "Air rune" x 50 chance ALWAYS
        "Water rune" x 50 chance ALWAYS
        "Earth rune" x 50 chance ALWAYS
        "Fire rune" x 50 chance ALWAYS
        "Body rune" x 50 chance ALWAYS
        "Mind rune" x 50 chance ALWAYS
        "Chaos rune" x 10 chance ALWAYS
        "Death rune" x 10 chance ALWAYS
        "Cosmic rune" x 10 chance ALWAYS
        "Nature rune" x 10 chance ALWAYS
        "Law rune" x 10 chance ALWAYS
    }

    /**
     * The gem table.
     */
    val GEM_TABLE = DropTableHandler.createList {
        noted {
            "Ruby" x 2 chance ALWAYS
            "Diamond" x 2 chance ALWAYS
        }
    }

    /**
     * The runite bar table.
     */
    val RUNITE_BAR_TABLE = DropTableHandler.createList {
        noted {
            "Runite bar" x 3 chance ALWAYS
        }
    }

    /**
     * The crystal key halves table.
     */
    val CRYSTAL_KEY_TABLE = DropTableHandler.createList {
        noted {
            985 x 1 chance (1 of 2) // Crystal key half.
            987 x 1 chance (1 of 2) // Crystal key half.
        }
        "Coins" x 750 chance ALWAYS
    }

    /**
     * The iron ore table.
     */
    val IRON_ORE_TABLE = DropTableHandler.createList {
        noted {
            "Iron ore" x 150 chance ALWAYS
        }
    }

    /**
     * The coal table.
     */
    val COAL_TABLE = DropTableHandler.createList {
        noted {
            "Coal" x 100 chance ALWAYS
        }
    }

    /**
     * The raw swordfish table.
     */
    val RAW_SWORDFISH_TABLE = DropTableHandler.createList {
        noted {
            "Raw swordfish" x 5 chance ALWAYS
        }
        "Coins" x 1000 chance ALWAYS
    }

    /**
     * The adamant sq shield table.
     */
    val ADAMANT_SQ_SHIELD_TABLE = DropTableHandler.createList {
        noted {
            "Adamant sq shield" x 1 chance ALWAYS
        }
    }

    /**
     * The rune platelegs/plateskirt table.
     */
    val RUNE_LEGS_OR_SKIRT_TABLE: (Player?) -> DropTableItemList = {
        DropTableHandler.createList {
            noted {
                if (it == null) { // No player, we just need a list of all possible items.
                    "Rune platelegs" x 1 chance ALWAYS
                    "Rune plateskirt" x 1 chance ALWAYS
                } else if (it.appearance.isMale) { // Male, so drop normal legs.
                    "Rune platelegs" x 1 chance ALWAYS
                } else if (it.appearance.isFemale) { // Female, so drop a skirt.
                    "Rune plateskirt" x 1 chance ALWAYS
                }
            }
        }
    }

    override fun computeTable(mob: Mob?, source: Entity?): DropTableItemList {
        if (mob is Player) {
            val itemList = ArrayList(ALWAYS_TABLE)
            val plr = mob.asPlr()

            // Determine which drop table will be rolled using a rational table.
            val nodeTable = ProbabilityTable(bonusTables(plr))

            // Pick the drop table.
            val rollTable = nodeTable.roll()
            if (rollTable != null) {
                itemList += rollTable
            }
            return itemList
        }
        return emptyList()
    }

    private fun bonusTables(player: Player) = listOf(
                (34 of 128) to SPINACH_ROLL_TABLE,
                (12 of 128) to RUNE_TABLE,
                (12 of 128) to GEM_TABLE,
                (12 of 128) to RUNITE_BAR_TABLE,
                (10 of 128) to CRYSTAL_KEY_TABLE,
                (10 of 128) to IRON_ORE_TABLE,
                (10 of 128) to COAL_TABLE,
                (8 of 128) to RAW_SWORDFISH_TABLE,
                (2 of 128) to ADAMANT_SQ_SHIELD_TABLE,
                (1 of 128) to RUNE_LEGS_OR_SKIRT_TABLE(player),
                (17 of 128) to DropTableHandler.createList { nothing(1 of 7) })

    /**
     * Mean quantity of each underlying item per opening, using the same weighted tables as the native roll.
     */
    fun expectedRewards(player: Player): Map<Int, Double> {
        val expected = LinkedHashMap<Int, Double>()
        for ((probability, table) in listOf(1.0 to ALWAYS_TABLE) + bonusTables(player)) {
            val randomWeight = table.filter { it.chance < 1.0 }.sumOf { it.chance }.coerceAtLeast(1.0)
            for (drop in table) {
                if (drop.isNothing()) continue
                val id = ItemDefinition.ALL.retrieve(drop.id).unnotedId.orElse(drop.id)
                val chance = if (drop.chance >= 1.0) 1.0 else drop.chance / randomWeight
                val amount = (drop.amount.first.toDouble() + drop.amount.last) / 2.0
                expected.merge(id, probability * chance * amount, Double::plus)
            }
        }
        return expected
    }

    /**
     * Maximum extra inventory slots any single roll could need, accounting for stacks already carried.
     */
    fun maximumRewardSlots(player: Player): Int {
        fun dropSlots(drop: DropTableItem): Int {
            if (drop.isNothing()) return 0
            val definition = ItemDefinition.ALL.retrieve(drop.id)
            if (!definition.isStackable) return drop.amount.last
            return if (player.inventory.contains(drop.id)) 0 else 1
        }
        fun tableSlots(table: DropTableItemList): Int =
            table.filter { it.chance >= 1.0 }.sumOf(::dropSlots) +
                (table.filter { it.chance < 1.0 }.maxOfOrNull(::dropSlots) ?: 0)
        return tableSlots(ALWAYS_TABLE) + bonusTables(player).maxOf { tableSlots(it.second) }
    }

    override fun computePossibleItems(): DropTableItemList = ALWAYS_TABLE + SPINACH_ROLL_TABLE + RUNE_TABLE +
            GEM_TABLE + RUNITE_BAR_TABLE + CRYSTAL_KEY_TABLE + IRON_ORE_TABLE + COAL_TABLE + RAW_SWORDFISH_TABLE +
            ADAMANT_SQ_SHIELD_TABLE + RUNE_LEGS_OR_SKIRT_TABLE(null)
}
