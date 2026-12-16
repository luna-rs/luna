package game.bot.scripts.skills

import api.bot.script.TripKit
import api.bot.script.TripNeed
import io.luna.game.model.mob.bot.memory.BotPlacesMemory
import io.luna.game.model.mob.bot.Bot
import api.bot.script.BotScriptData
import api.bot.script.ZonedBotScript.Companion.ZonedBotScriptData
import api.bot.skill.SkillingBotScript
import api.bot.zone.SubZone
import api.predef.*
import com.google.gson.JsonObject
import engine.bot.gear.BotGearLocator
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import engine.bot.gear.BotGearSet
import game.skill.thieving.searchForTraps.ThievingChest
import game.content.randomEvents.ChestGasRandomEvent
import game.bot.scripts.RandomEventReflexScript
import io.luna.game.model.Direction
import io.luna.game.model.Position
import io.luna.game.model.`object`.GameObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Handles bots that thieve chests by searching them for traps.
 *
 * This script targets one or more configured [ThievingChest] definitions. The base [SkillingBotScript] handles
 * searching for chest objects, walking to them, and interacting with them. This class adds chest-specific target
 * lookup, survival food logic, personality-based interaction mistakes, and save/restore support.
 *
 * Bots with higher intelligence or dexterity are more likely to use the correct "Search for traps" option. Less
 * intelligent or less dextrous bots can accidentally click the first option, making chest thieving less robotic.
 * The shared intelligence/dexterity event policy determines whether a bot notices its own chest gas. Bots that
 * notice step out of the damaging row and leave this visit; an ignored hazard retains all native consequences.
 *
 * @property chests The chest definitions this script is allowed to target.
 *
 * @author lare96
 */
class SearchBotScript(
    bot: Bot,
    val chests: Set<ThievingChest>,
    duration: Duration,
    zones: MutableList<SubZone>
) : SkillingBotScript<GameObject>(bot, duration, zones, bot.thieving) {

    companion object {

        /**
         * Serializable data used to save and restore a [SearchBotScript].
         *
         * This extends [ZonedBotScriptData] with the configured thieving chest set, allowing the script to resume with
         * the same target chests, remaining duration, and candidate zones.
         */
        class SearchData : ZonedBotScriptData() {

            /**
             * The chest definitions this script is allowed to target.
             */
            var chests = emptySet<ThievingChest>()

            override fun load(data: JsonObject) {
                super.load(data)
                chests = loadEnumSet("chests", data) { ThievingChest.valueOf(it) }
            }

            override fun save(data: JsonObject) {
                super.save(data)
                saveEnumSet("chests", data, chests)
            }
        }
    }

    /**
     * Recreates a search-for-traps bot script from saved script data.
     *
     * @param bot The bot that owns this script.
     * @param data The previously saved search-for-traps script data.
     */
    constructor(bot: Bot, data: SearchData) : this(bot, data.chests, data.duration, data.zones)

    /**
     * The object ids belonging to the configured [chests].
     */
    private val chestIds = run {
        val ids = HashSet<Int>()
        for (chest in chests) {
            ids.add(chest.id)
        }
        ids
    }

    // Move on if chests stay unavailable or unreachable, rather than waiting until the entire script expires.
    override val targetSearchTimeout: Duration = 180.seconds
    override val resource = BotPlacesMemory.Resource.CHESTS

    /**
     * One personality decision belongs to each actual gas object, including after later transformations.
     */
    private var observedGas: GameObject? = null
    private var ignoresGas = false

    override suspend fun beforeZoneWork(): Boolean {
        val gas = ChestGasRandomEvent.hazard(bot) ?: return false
        if (observedGas !== gas) {
            observedGas = gas
            ignoresGas = kotlin.random.Random.nextDouble() < RandomEventReflexScript.ignoreChance(
                bot.personality.intelligence, bot.personality.dexterity)
        }
        if (ignoresGas) return false
        bot.actions.interruptWeak()
        bot.navigator.cancel()
        bot.walking.clear()
        if (bot.position.y == gas.position.y && bot.position.isWithinDistance(gas.position, 1)) {
            Direction.ALL_EXCEPT_NONE.filter { bot.position.translate(1, it).y != gas.position.y }
                .any { bot.navigator.step(it) }
        }
        stop()
        return true
    }

    override suspend fun onExecuteSkilling(searching: Boolean) {
        if (bot.emotions.isNervousAboutHp && !handler.inventory.eatAnyFood()) {
            bot.log("No food in inventory, banking for more.")
            bankFor(TripNeed.Food())
        }
    }

    override val mayFindArrivalTargets = true

    /**
     * Food for getting hurt, about a sixth of the free space. The bot steals without it when the bank has none,
     * and only needs it once it is hurt ([bankFor]), or when it starts out hurt.
     */
    override fun tripKit() = TripKit(TripNeed.Food(fill = (bot.inventory.computeRemainingSize() * 0.15).toInt(),
                                                   required = bot.emotions.isNervousAboutHp))
    override suspend fun equipment(): BotGearLocator? {
        return BotGearSelector.find(bot, BotGearSet.ROGUE).fillAll(setOf(BotGearPurpose.SKILLING)).buildLocator()
    }

    override suspend fun find(searchBase: Position, searchRadius: Int): MutableCollection<GameObject> {
        return world.locator.findObjects(searchBase, searchRadius, true) { it.id in chestIds }
    }

    /**
     * Returns the object interaction option this bot should use.
     *
     * Most capable bots use option `2`, which should be the "Search for traps" option. Less intelligent or less
     * dextrous bots can accidentally use option `1`, simulating a misclick or poor game knowledge.
     */
    override suspend fun interactionOption(target: GameObject): Int =
        if (bot.personality.isIntelligent || bot.personality.isDextrous ||
            rand(bot.personality.intelligence) || rand(bot.personality.dexterity)) 2
        else 1

    override fun levelRequired(): Int = chests.maxOfOrNull { it.level } ?: 0

    override fun snapshot(): BotScriptData {
        val data = SearchData()
        data.chests = chests
        data.duration = duration
        data.zones = originalZones.toMutableList()
        return data
    }
}
