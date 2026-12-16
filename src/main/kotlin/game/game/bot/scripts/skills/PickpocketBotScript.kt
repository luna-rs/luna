package game.bot.scripts.skills

import api.bot.script.TripKit
import api.bot.script.TripNeed
import io.luna.game.model.mob.bot.Bot
import api.bot.script.BotScriptData
import api.bot.script.ZonedBotScript.Companion.ZonedBotScriptData
import api.bot.skill.SkillingBotScript
import api.bot.zone.SubZone
import api.bot.webwalk.plan.BankAccess
import api.predef.*
import api.predef.ext.allSuitableFood
import com.google.gson.JsonObject
import engine.bot.gear.BotGearLocator
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import engine.bot.gear.BotGearSet
import engine.bot.coordinator.MerchantingCoordinator
import engine.controllers.Controllers.inWilderness
import game.skill.thieving.pickpocketNpc.ThievingNpcType
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Trains Thieving by pickpocketing configured NPC types inside selected zones.
 *
 * The script searches for nearby visible NPCs whose definitions expose a `Pickpocket` action and whose names match
 * one of the configured [ThievingNpcType] aliases. When a valid target is found, the bot repeatedly uses the
 * pickpocket interaction option on that NPC. Searches retain the bot's current floor so upper-floor Watchmen
 * are discovered alongside the existing ground-floor targets.
 *
 * The script also performs basic food management. If the bot becomes nervous about its current hitpoints, it will
 * attempt to eat food from its inventory. If no food is available, the script forces a banking trip and withdraws
 * more food before continuing.
 * Outdoor Wilderness rogue visits check the existing death-loss budget before travel and leave if their loot
 * exceeds that budget. Shared targeting still approaches each selected NPC with the movement navigator.
 *
 * @property bot The bot running this script.
 * @property npcs The thieving NPC types this script is allowed to pickpocket.
 * @property duration The maximum amount of time the bot should spend running this script.
 * @property zones The subzones where the bot may train.
 * @property sellOnCompletion Offer saleable surplus when this is a profit outing.
 *
 * @author lare96
 */
class PickpocketBotScript(
    bot: Bot,
    val npcs: Set<ThievingNpcType>,
    duration: Duration,
    zones: MutableList<SubZone>,
    val sellOnCompletion: Boolean = false
) : SkillingBotScript<Npc>(bot, duration, zones, bot.thieving) {

    // Move on if no eligible NPC can be selected, rather than waiting until the entire script expires.
    override val targetSearchTimeout: Duration = 180.seconds

    override fun wildernessNotingItems(): Set<Int> = handler.banking.wildernessLootIds()

    companion object {

        /**
         * Persistent script data for [PickpocketBotScript].
         *
         * This stores the normal zoned-script settings inherited from [ZonedBotScriptData], along with the set of
         * [ThievingNpcType] values that the bot is allowed to pickpocket.
         */
        class PickpocketData : ZonedBotScriptData() {

            /**
             * The NPC types that should be restored when this script is reconstructed from saved data.
             */
            var npcs = emptySet<ThievingNpcType>()

            /**
             * Whether a completed profit outing should offer its surplus for sale.
             */
            var sellOnCompletion = false

            override fun load(data: JsonObject) {
                super.load(data)
                npcs = loadEnumSet("npcs", data) { ThievingNpcType.valueOf(it) }
                sellOnCompletion = data.get("sell_on_completion")?.asBoolean ?: false
            }

            override fun save(data: JsonObject) {
                super.save(data)
                saveEnumSet("npcs", data, npcs)
                data.addProperty("sell_on_completion", sellOnCompletion)
            }
        }
    }

    /**
     * Creates a [PickpocketBotScript] from persistent script data.
     *
     * @param bot The bot running this script.
     * @param data The saved pickpocket script settings.
     */
    constructor(bot: Bot, data: PickpocketData) : this(bot, data.npcs, data.duration, data.zones,
        data.sellOnCompletion)

    /**
     * The normalized set of NPC names accepted as valid pickpocket targets.
     *
     * Each [ThievingNpcType] may expose multiple possible NPC names. This set flattens those aliases into one lookup
     * table so target filtering can quickly check whether a visible NPC belongs to the configured target pool.
     */
    private var npcNames = run {
        val names = HashSet<String>()
        for (type in npcs) {
            names.addAll(type.names)
        }
        names
    }

    override suspend fun onExecuteSkilling(searching: Boolean) {
        if (bot.emotions.isNervousAboutHp && !handler.inventory.eatAnyFood()) {
            bot.log("No food in inventory, banking for more.")
            bankFor(TripNeed.Food())
        } else if (focus != null) {
            handler.interactions.interact(2, focus)
        }
    }

    override val mayFindArrivalTargets = true

    /**
     * Food for getting hurt, about a quarter of the free space. The bot steals without it when the bank has none,
     * and only needs it once it is hurt ([bankFor]), or when it starts out hurt.
     */
    override fun tripKit() = TripKit(TripNeed.Food(fill = (bot.inventory.computeRemainingSize() * 0.25).toInt(),
                                                   required = bot.emotions.isNervousAboutHp))

    override suspend fun onBankCantHelp(need: TripNeed) {
        if (need is TripNeed.Food) bot.preferences.allSuitableFood().forEach { bot.preferences.addWantedItem(it.id, 750) }
        super.onBankCantHelp(need)
    }

    override suspend fun equipment(): BotGearLocator {
        return BotGearSelector.find(bot, BotGearSet.ROGUE).fillAll(setOf(BotGearPurpose.SKILLING)).buildLocator()
    }

    override suspend fun refocus(): Boolean {
        return false
    }

    override suspend fun interactionOption(target: Npc): Int = 2

    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean =
        (zone != SubZone.WILDERNESS_ROGUE_CAMP || handler.combat.pkRiskBudget().withinBudget) &&
            super.travelToWorkZone(zone, bank)

    override suspend fun beforeZoneWork(): Boolean {
        if (ThievingNpcType.ROGUE in npcs && bot.inWilderness() && !handler.combat.pkRiskBudget().withinBudget) {
            handler.combat.fleeWilderness()
            stop()
            return true
        }
        return false
    }

    override suspend fun completed() {
        if (sellOnCompletion) {
            MerchantingCoordinator.getSellingScript(bot)?.let { bot.scriptStack.softPushHead(it) }
        }
    }

    override fun snapshot(): BotScriptData {
        val data = PickpocketData()
        data.npcs = npcs
        data.sellOnCompletion = sellOnCompletion
        data.duration = duration
        data.zones = originalZones.toMutableList()
        return data
    }

    override suspend fun find(searchBase: Position, searchRadius: Int): MutableCollection<Npc> {
        return world.locator.findNpcs(searchBase.setZ(bot.position.z), searchRadius, true) {
            val def = it.def()
            def.actions.elementAtOrNull(2)?.equals("Pickpocket") == true && def.name in npcNames
        }
    }

    override fun levelRequired(): Int = npcs.maxOfOrNull { it.level } ?: 0
}
