package engine.combat.drops

import com.google.gson.annotations.SerializedName

/**
 * Represents all static drop data for a single NPC.
 *
 * This contains the NPC identity, any generic rare drop table linkage, and the concrete list of explicit drop entries
 * loaded from JSON.
 *
 * @property ids The NPC IDs this drop table belongs to.
 * @property name The NPC display name from the source data.
 * @property rare The optional generic rare drop table key, for tables without [gemChance] or [rareChance].
 * @property gemChance The optional chance of a roll on the gem drop table.
 * @property rareChance The optional chance of a roll on the rare drop table.
 * @property drops The explicit drop entries for this NPC.
 *
 * @author lare96
 */
class StaticNpcDropTable(
    val ids: List<Int>,
    val name: String,
    val rare: String?,
    @SerializedName("gem_chance") val gemChance: Double? = null,
    @SerializedName("rare_chance") val rareChance: Double? = null,
    val drops: List<StaticNpcDrop>
)