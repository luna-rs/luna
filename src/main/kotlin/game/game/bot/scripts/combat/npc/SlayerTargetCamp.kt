package game.bot.scripts.combat.npc

import api.bot.zone.SubZone
import api.bot.zone.SubZone.*
import game.skill.slayer.SlayerTaskType
import game.skill.slayer.SlayerTaskType.*
import io.luna.game.model.area.SimpleBoxArea

/**
 * Slayer-only target IDs and readiness for verified spawn groups. A specialist encounter can supply its own
 * equipment and actions while the original assignment retains kill credit.
 *
 * @author lare96
 */
internal class SlayerTargetCamp(
    val zone: SubZone,
    val minimum: Int,
    val task: SlayerTaskType,
    vararg npcIds: Int,
    val encounter: SlayerTaskType? = null,
    val projectileOnly: Boolean = false,
    val spawnArea: SimpleBoxArea = zone.area
) {
    val ids: Set<Int> = npcIds.toSet()

    init {
        require(ids.isNotEmpty() && ids.all { it in task.npcs && (encounter == null || it in encounter.npcs) })
    }

    companion object {
        val byTask = listOf(
            SlayerTargetCamp(TAVERLY_DUNGEON_BLUE_DRAGONS, 75, BLUE_DRAGON, 52, 55),
            SlayerTargetCamp(BRIMHAVEN_DUNGEON_FIRE_GIANTS, 65, DOG, 1593, 1594,
                spawnArea = SimpleBoxArea.of(2632, 9473, 2670, 9508)),
            SlayerTargetCamp(ICE_MOUNTAIN, 30, DWARF, 3276, 3277, 3278, 3279),
            SlayerTargetCamp(CANIFIS_NORTH_GHOULS, 30, GHOST, 1218),
            SlayerTargetCamp(CANIFIS_SOUTH_GHOULS, 30, GHOST, 1218),
            SlayerTargetCamp(DRAYNOR_SEWERS, 25, RAT, 47),
            SlayerTargetCamp(DWARVEN_MINE, 35, SCORPION, 107, 144,
                spawnArea = SimpleBoxArea.of(3035, 9765, 3055, 9785)),
            SlayerTargetCamp(EAST_DRAYNOR_YEWS, 3, SPIDER, 61),
            SlayerTargetCamp(KARAMJA_DUNGEON, 65, SPIDER, 63),
            SlayerTargetCamp(EDGEVILLE_DUNGEON_ZOMBIES, 40, ZOMBIE, 74),
            SlayerTargetCamp(EVIL_CHICKEN_ADULT_DRAGONS, 120, BLACK_DRAGON, 54),
            SlayerTargetCamp(TAVERLEY_CHAOS_DWARVES, 65, DWARF, 119),
            SlayerTargetCamp(LUMBRIDGE_SWAMP_CAVE_GOBLINS, 65, GOBLIN, 1822, 1823, 1824, 1825),
            SlayerTargetCamp(EDGEVILLE_DUNGEON_RATS, 25, RAT, 47, 86),
            SlayerTargetCamp(LUMBRIDGE_SWAMP_CAVE_ROCKSLUGS, 65, ROCKSLUG, 1622, 1623),
            SlayerTargetCamp(LEGENDS_PIT_SCORPIONS, 65, SCORPION, 109),
            SlayerTargetCamp(EDGEVILLE_DUNGEON_SKELETONS, 45, SKELETON, 91),
            SlayerTargetCamp(KARAMJA_DUNGEON_SKELETONS, 75, SKELETON, 93),
            SlayerTargetCamp(VARROCK_SEWERS_SPIDERS, 50, SPIDER, 60, 61),
            SlayerTargetCamp(TAVERLEY_POISON_SPIDERS, 85, SPIDER, 134),
            SlayerTargetCamp(LUMBRIDGE_RIVER, 3, BIRD, 44, 45, projectileOnly = true),
            SlayerTargetCamp(MUDSKIPPER_MOGRES, 65, OGRE, 2801, encounter = MOGRE),
            SlayerTargetCamp(BRAINDEATH_FEVER, 80, SPIDER, 2850, encounter = FEVER_SPIDER)
        ).groupBy { it.task }

        fun find(task: SlayerTaskType?, zone: SubZone?): SlayerTargetCamp? =
            byTask[task]?.firstOrNull { it.zone == zone }
    }
}
