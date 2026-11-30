package engine.bot.event

import engine.bot.gear.BotGearSet
import engine.bot.gear.BotGearSet.*
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlin.random.Random

/**
 * Gear sets for temporary event kits. Activities provide the weapons and ammunition their scripts use.
 *
 * @author lare96
 */
internal enum class BotEventOutfit(private vararg val sets: BotGearSet) {
    MELEE(ADAMANT_FULL_LEGS, ADAMANT_FULL_SKIRT, RUNE_FULL_LEGS, RUNE_FULL_SKIRT,
        RUNE_TRIMMED_LEGS, RUNE_GOLD_SKIRT, RUNE_SARADOMIN_LEGS, RUNE_GUTHIX_SKIRT,
        RUNE_ZAMORAK_LEGS, DRAGON_FULL_LEGS, DRAGON_FULL_SKIRT, ROCKSHELL),
    RANGED(BLUE_DHIDE, RED_DHIDE, BLACK_DHIDE, SPINED),
    MAGIC(WIZARD_DARK, MYSTIC_LIGHT, MYSTIC_DARK, AHRIMS, SPLITBARK, INFINITY),
    CASUAL(MIME, LEDERHOSEN, FROG_PRINCE, FROG_PRINCESS, PIRATE_A, PIRATE_B, PIRATE_C,
        PIRATE_D, BARKER_GREY_ROBES, BARKER_RED_ROBES, BARKER_YELLOW_ROBES,
        BARKER_TEAL_ROBES, BARKER_PURPLE_ROBES, ROGUE);

    /**
     * Controls how closely an outfit follows its source set.
     *
     * @author lare96
     */
    private enum class Mode {
        STRICT, RANDOMIZED, VARIED
    }

    /**
     * Gives the roster all three styles and keeps each bot's choices stable across kit refreshes.
     */
    fun generate(bot: Bot, participant: BotEventParticipant, excludedSlots: Set<Int>): Map<Int, Item> {
        val random = Random(bot.usernameHash)
        val modeCount = Mode.entries.size
        val mode = Mode.entries[(participant.index + participant.index / modeCount) % modeCount]
        val reservedSlots = excludedSlots + setOf(Equipment.WEAPON, Equipment.AMMUNITION)
        val eligibleSets = sets.map { set ->
            set.equipment.mapNotNull { EquipmentDefinition.ALL[it].orElse(null) }
                .filter { it.index !in reservedSlots && it.meetsAllRequirements(bot) }
                .groupBy({ it.index }, { it.id() })
        }.filter { Equipment.CHEST in it && Equipment.LEGS in it }
        val base = eligibleSets.randomOrNull(random) ?: return emptyMap()
        val candidates = eligibleSets.flatMap { it.entries }.groupBy({ it.key }, { it.value })
            .mapValues { (_, ids) -> ids.flatten().distinct() }
        val outfit = when (mode) {
            Mode.STRICT -> base.mapValues { (_, ids) -> ids.first() }
            Mode.RANDOMIZED -> candidates.mapValues { (_, ids) -> ids.random(random) }
            Mode.VARIED -> base.mapValues { (_, ids) -> ids.first() }.toMutableMap().apply {
                val alternatives = candidates.filter { (slot, ids) ->
                    slot in this && ids.any { it != getValue(slot) }
                }
                alternatives.keys.randomOrNull(random)?.let { slot ->
                    this[slot] = alternatives.getValue(slot).filter { it != getValue(slot) }.random(random)
                }
            }
        }
        return outfit.mapValues { (_, id) -> Item(id) }
    }
}
