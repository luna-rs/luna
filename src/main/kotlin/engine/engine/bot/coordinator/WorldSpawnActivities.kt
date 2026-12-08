package engine.bot.coordinator

import api.bot.action.PkRiskBudget
import api.bot.script.BotScript.ActionSafety
import api.bot.script.findsDangerous
import api.bot.script.recentEscape
import api.bot.zone.SubZone
import api.combat.death.PlayerDeathItems
import api.predef.ext.totalItemAmount
import engine.bot.gear.BotEquipmentPreferences
import engine.bot.gear.BotGearSet
import engine.controllers.Controllers.inWilderness
import engine.spawn.PersistentGroundItem
import game.bot.scripts.CollectGroundItemBotScript
import io.luna.Luna
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Schedules personal stock runs for public item respawns.
 * Each camp caps the amount gathered per visit. Gear preferences can opt a bot into collecting a set.
 *
 * @author lare96
 */
internal object WorldSpawnActivities {
    private const val STEEL_PLATEBODY = 1119

    /**
     * A collection location and the maximum amount of each item to pick up in one visit.
     *
     * @author lare96
     */
    private data class Camp(val zone: SubZone, val batches: Map<Int, Int>, val gearSet: BotGearSet? = null)

    private val camps = listOf(
        Camp(SubZone.EDGEVILLE_MONASTERY_ROBES, BotGearSet.MONK_ROBES.equipment.associateWith { 2 },
            BotGearSet.MONK_ROBES),
        Camp(SubZone.LUMBRIDGE_CHICKEN_COOP, mapOf(1944 to 12)), // Egg
        Camp(SubZone.VARROCK_SEWERS_RUNES, mapOf(558 to 8, 559 to 8)), // Mind and body runes
        Camp(SubZone.WATERBIRTH_SNAPE_GRASS, mapOf(231 to 14)), // Snape grass
        Camp(SubZone.LAVA_MAZE_STEEL_PLATEBODY, mapOf(STEEL_PLATEBODY to 1))
    )

    fun select(bot: Bot, duration: Duration): CollectGroundItemBotScript? {
        if (!ActionSafety.NON_COMBAT.allows(bot) || bot.inWilderness()) return null
        for (camp in camps.shuffled()) {
            if (camp.zone.entryBlocker(bot) != null || bot.findsDangerous(camp.zone) ||
                bot.recentEscape?.avoids(camp.zone) == true) continue
            val targets = stockTargets(bot, camp)
            if (targets.isNotEmpty()) {
                if (camp.zone == SubZone.LAVA_MAZE_STEEL_PLATEBODY && !canCollectPlatebody(bot)) continue
                return CollectGroundItemBotScript(bot, targets, minOf(duration, 15.minutes),
                    mutableListOf(camp.zone), persistentOnly = true)
            }
        }
        return null
    }

    private fun canCollectPlatebody(bot: Bot): Boolean {
        val spawn = SubZone.LAVA_MAZE_STEEL_PLATEBODY.inside
        if (bot.world.locator.findItemsOnTile(spawn) {
                it.id == STEEL_PLATEBODY && it is PersistentGroundItem && it.state == EntityState.ACTIVE
            }.isEmpty()) return false
        val share = PkRiskBudget.basisPoints(bot.personality.confidence, bot.personality.intelligence,
            bot.preferences.activities[BotActivity.PKING] ?: 0.0)
        val assessment = PkRiskBudget.assessor(bot, PlayerDeathItems.losesItems(bot, Luna.settings().game().betaMode()),
            share)
        return assessment(bot.inventory.filterNotNull() + Item(STEEL_PLATEBODY), bot.equipment.filterNotNull(),
            true).withinBudget
    }

    private fun stockTargets(bot: Bot, camp: Camp): Map<Int, Int> = buildMap {
        val gearSet = camp.gearSet
        val prefersSet = gearSet != null && (gearSet in bot.preferences.gear ||
            gearSet.equipment.any { BotEquipmentPreferences.prefers(bot, it) })
        for ((id, batch) in camp.batches) {
            val target = bot.preferences.explicitWantedItemTargets[id]
                ?: if (prefersSet) bot.preferences.getWantedItem(id)?.target() ?: 1 else continue
            val owned = bot.totalItemAmount(id)
            if (owned < target) {
                put(id, owned + minOf(batch, target - owned))
            }
        }
    }
}
