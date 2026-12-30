package game.bot.scripts.skills

import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.memory.BotPlacesMemory
import api.bot.script.rememberCrowding
import api.bot.script.BotAim
import api.bot.script.BotScriptData
import api.bot.script.ProductionMode
import api.bot.script.ProfitGatheringGoal
import engine.bot.economy.BotProductionMetrics
import engine.bot.economy.BotProductionMetrics.RunecraftingStage
import api.bot.action.trading.BotTradeIntentions
import game.skill.runecrafting.craftRune.CraftableRune
import api.bot.Suspendable.delay
import api.bot.Suspendable.waitFor
import api.bot.script.ZonedBotScript.Companion.ZonedBotScriptData
import api.bot.skill.SkillingBotScript
import api.bot.skill.SkillingTool
import api.bot.action.BotGatheringTools
import api.bot.social.BotConversations
import api.bot.social.SocialBotScript
import api.bot.zone.SubZone
import api.bot.webwalk.plan.BankAccess
import engine.bot.gear.BotGearLocator
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.content.craftingGuild.CraftingGuild
import io.luna.game.model.item.Equipment
import api.predef.*
import com.google.gson.JsonObject
import engine.bot.coordinator.skill.RunecraftingScriptFactory
import engine.bot.coordinator.skill.SmithingScriptFactory
import engine.bot.speech.BotMiningSpeechPool
import engine.bot.speech.BotMiningSpeechPool.Reaction
import engine.bot.speech.MiningVoice
import game.bot.scripts.skills.MiningBehavior.Style
import game.skill.mining.Ore
import game.skill.mining.Pickaxe
import game.content.randomEvents.MiningRandomEvents
import game.bot.scripts.RandomEventReflexScript
import game.bot.scripts.LootItemReflexScript
import game.skill.mining.mineOre.MineOreAction
import game.content.miningGuild.MiningGuild
import game.content.coalTrucks.CoalTrucks
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.`object`.GameObject
import java.util.*
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A [SkillingBotScript] that trains Mining by mining configured ore types inside selected zones.
 *
 * This script supplies the Mining-specific pieces required by [SkillingBotScript], including valid rock object ids,
 * pickaxe selection, real acquisition of missing tools, level requirements, and serialization data.
 *
 * Prefers configured ores within a small cluster, uses fallback ores when they are unavailable or contested, and
 * widens its visible search before scouting or moving mines. Kind, mean, complaining, and power-mining styles govern
 * competition, patience, reactions, and training inventory handling. Active mining is never interrupted just because
 * another rock becomes available.
 * Crafting Guild sessions reserve the chest slot for an owned brown apron and recheck
 * the native entry requirements before every work-zone trip, including return travel after banking.
 *
 * @param bot The bot running this script.
 * @param ores The ore types this bot is allowed to mine.
 * @param duration How long this script should continue running before completing normally.
 * @param zones The candidate zones this script may operate in.
 * @param preferredOres Preferred ores; other configured ores are fallbacks, ordered by their Mining requirement.
 * @param powerMining Whether this is an iron-training session that may discard ore through normal drop clicks.
 * @param profitMining Whether this session collects resources for profit and may collect nearby public ore.
 *
 * @author lare96
 */
class MineBotScript(bot: Bot, val ores: Set<Ore>, duration: Duration, zones: MutableList<SubZone>,
                    preferredOres: Set<Ore> = ores, powerMining: Boolean = false, val profitMining: Boolean = false) :
    SkillingBotScript<GameObject>(bot, duration, zones, bot.mining), SocialBotScript {

    /** Other configured ores are fallbacks, ordered from the highest requirement down. */
    val preferredOres: Set<Ore> = preferredOres.intersect(ores).ifEmpty { ores }
    internal val behavior = MiningBehavior(bot.personality, this.preferredOres, ores)
    /** Only factory-selected iron training sessions discard ore; resource collection keeps banking. */
    val powerMining = powerMining && behavior.style == Style.POWER_MINER && ores == setOf(Ore.IRON)
    /** How this bot talks at the rocks; it follows the mining style, and iron power miners brag about dropping. */
    internal val voice = when (behavior.style) {
        Style.KIND -> MiningVoice.KIND
        Style.MEAN -> MiningVoice.MEAN
        Style.COMPLAINER -> MiningVoice.COMPLAINER
        Style.POWER_MINER -> if (this.powerMining) MiningVoice.IRON_TRAINER else MiningVoice.POWER_MINER
        Style.BALANCED -> MiningVoice.BALANCED
    }
    override val targetSearchTimeout = behavior.searchTimeout
    override val resource = BotPlacesMemory.Resource.ROCKS
    override val crowdedSearchLimit = behavior.crowdedSearchLimit
    override val reuseTargetOptions = false

    override fun wildernessNotingItems(): Set<Int> = ores.mapTo(HashSet()) { it.item }

    private var runeResume: CraftableRune? = null
    private var runeResumeMillis = 0L
    private var runeTraining = false
    private var runeMode: ProductionMode? = null
    private var runeEssence = -1
    private var runeStockTarget = 0
    private var runeOpeningStock = 0L
    private var pureOpeningStock = Long.MAX_VALUE

    internal fun resumeRunecrafting(rune: CraftableRune, duration: Duration, training: Boolean,
                                    mode: ProductionMode?, essence: Int, stockTarget: Int) {
        runeResume = rune
        runeResumeMillis = duration.inWholeMilliseconds
        runeTraining = training
        runeMode = mode
        runeEssence = essence
        runeStockTarget = stockTarget
        runeOpeningStock = ProfitGatheringGoal.physical(bot, essence)
        pureOpeningStock = ProfitGatheringGoal.physical(bot, Ore.PURE_ESSENCE.item)
    }

    private var cluster: Position? = null
    private var surveyZone: SubZone? = null
    private var sites: List<MiningSites.Rock> = emptyList()
    private val startingSites = ArrayDeque<MiningSites.Rock>()
    private val surveyed = HashSet<Position>()
    private var startingSitePending = true
    private val retryAfter = HashMap<Position, Long>()
    private var frustrations = 0
    private var dropFailures = 0
    private var attemptedRock: GameObject? = null
    /** Set when mining starts, until the bot has noticed that it stopped. */
    private var noticePending = false
    private var attemptExperience = 0.0
    private var profitOreContext: ProfitOrePickupContext? = null
    private val coalTrucks = CoalTruckMining(bot, handler) { !isTerminated() && !isPaused() }

    /**
     * A visible transformation receives one shared intelligence/dexterity decision. Noticing it interrupts the
     * hazardous continuation once, then ordinary local search can choose another rock in the same mine.
     */
    private var observedGas: GameObject? = null
    private var ignoresGas = false

    internal val miningZone: SubZone? get() = activeZone

    /**
     * The actual ore and work zone interrupted by an opportunistic ore pickup. Neither changes when the targeting
     * layer clears its focus and active zone during a reflex pause.
     *
     * @author lare96
     */
    internal class ProfitOrePickupContext(val zone: SubZone, val ore: Ore)

    /**
     * Captures the native mining action before the reflex pauses it. Between swings, the last successfully started
     * rock supplies the ore; configured preferences and the bot's maximum Mining level do not determine its tier.
     */
    internal fun profitOrePickupContext(): ProfitOrePickupContext? {
        if (!profitMining || powerMining || duration <= Duration.ZERO || forceBanking || coalTrucks.haulPending ||
            bot.state != EntityState.ACTIVE || bot.scriptStack.current() !== this ||
            bot.isConnectedPlayer && !bot.isAutomationActive || !isActionSafe() || bot.combat.target != null ||
            !isRunning() && !isPaused()) return null
        val reflex = bot.reflex.activeReflex
        if (reflex != null && reflex !is LootItemReflexScript) return null
        val zone = activeZone ?: interruptedZone?.takeIf { isPaused() } ?: return null
        if (!inProfitWorkArea(zone, bot.position) ||
            zone == SubZone.MINING_GUILD && bot.mining.level < MiningGuild.REQUIRED_LEVEL ||
            zone == SubZone.CRAFTING_GUILD_MINE && !CraftingGuild.canEnter(bot)) return null
        val action = bot.actions.first(MineOreAction::class.java)
        if (action != null) {
            if (action.ore !in ores || !inProfitWorkArea(zone, action.rockObj.position)) return null
            rememberProfitOre(zone, action.ore)
        }
        return profitOreContext?.takeIf { it.zone == zone }
    }

    /**
     * Rechecks the captured work context and a public ordinary ore after movement or another suspension. Mining
     * requirements apply to rocks, so a higher-tier ground item needs no Mining level or pickaxe check here.
     */
    internal fun canPickupProfitOre(context: ProfitOrePickupContext, item: GroundItem): Boolean {
        if (profitOrePickupContext() !== context || item.state != EntityState.ACTIVE || !item.view.isGlobal ||
            !item.isVisibleTo(bot) || !inProfitWorkArea(context.zone, item.position)) return false
        val ore = profitPickupOre(item.id) ?: return false
        return ore.level >= context.ore.level
    }

    private fun rememberProfitOre(zone: SubZone, ore: Ore) {
        if (!profitMining) {
            profitOreContext = null
        } else if (profitOreContext?.let { it.zone == zone && it.ore == ore } != true) {
            profitOreContext = ProfitOrePickupContext(zone, ore)
        }
    }

    private fun inProfitWorkArea(zone: SubZone, position: Position): Boolean = zone.area.contains(position) &&
        (zone == SubZone.MINING_GUILD || !SubZone.MINING_GUILD.area.contains(position))

    override fun canSocialize(): Boolean = canTalkWhileWorking()

    override fun profitGatheringReady(): Boolean {
        val goal = profitGathering
        if (goal != null && Ore.RUNE_ESSENCE in ores) {
            val actual = if (bot.mining.level >= Ore.PURE_ESSENCE.level) Ore.PURE_ESSENCE.item
                else Ore.RUNE_ESSENCE.item
            if (actual != goal.itemId) return false
            // End a personal resupply after at least one load only when the remaining clock cannot fund the surplus.
            // A goal errand or a merchant lot has its own quantity and continuation owner.
            if (runeResume != null && runeStockTarget > 0 && goal.deadline - System.currentTimeMillis() <= 600_000L &&
                ProfitGatheringGoal.physical(bot, actual) >= runeOpeningStock + 27L) return false
        }
        return super.profitGatheringReady()
    }

    override fun canTalkWhileWorking(): Boolean = !forceBanking && !bot.inventory.isFull &&
        bot.combat.target == null && !bot.combat.inCombat() &&
        duration > Duration.ZERO && cluster != null && activeZone?.area?.contains(bot.position) == true

    companion object {

        private val ordinaryProfitOres = setOf(Ore.COPPER, Ore.TIN, Ore.IRON, Ore.SILVER, Ore.COAL,
            Ore.GOLD, Ore.MITHRIL, Ore.ADAMANT, Ore.RUNE)
        private val profitOresByItem = ordinaryProfitOres.associateBy { it.item }

        /**
         * Resolves ordinary ore and its native noted variant, excluding essence, gems and special rock materials.
         */
        internal fun profitPickupOre(itemId: Int): Ore? = profitOresByItem[itemId] ?:
            profitOresByItem[itemDef(itemId).unnotedId.orElse(itemId)]

        /**
         * Serializable data used to save and restore a [MineBotScript].
         *
         * This extends [ZonedBotScriptData] with the configured Mining ore set, allowing the script to resume with the
         * same target ores, remaining duration, and candidate zones.
         */
        class MineData : ZonedBotScriptData() {

            /**
             * The ore types this script is allowed to mine.
             */
            var ores = emptySet<Ore>()
            var preferredOres = emptySet<Ore>()
            var powerMining = false
            var profitMining = false
            var coalTruckHaulPending = false
            var coalTruckRetryAt = 0L
            var runeResume: CraftableRune? = null
            var runeResumeMillis = 0L
            var runeTraining = false
            var runeMode: ProductionMode? = null
            var runeEssence = -1
            var runeStockTarget = 0
            var runeOpeningStock = 0L
            var pureOpeningStock = Long.MAX_VALUE

            override fun load(data: JsonObject) {
                super.load(data)
                ores = loadEnumSet("ores", data) { Ore.valueOf(it) }
                // Older saves gave every configured ore equal priority.
                preferredOres = if (data.has("preferredOres"))
                    loadEnumSet("preferredOres", data) { Ore.valueOf(it) }.intersect(ores).ifEmpty { ores }
                else ores
                powerMining = data.get("powerMining")?.asBoolean ?: false
                profitMining = data.get("profitMining")?.asBoolean ?: false
                coalTruckHaulPending = data.get("coalTruckHaulPending")?.asBoolean ?: false
                coalTruckRetryAt = data.get("coalTruckRetryAt")?.asLong ?: 0L
                runeResume = data.get("rune_resume")?.asString?.let(CraftableRune::valueOf)
                runeResumeMillis = data.get("rune_resume_millis")?.asLong ?: 0L
                runeTraining = data.get("rune_training")?.asBoolean ?: false
                runeMode = data.get("rune_mode")?.asString?.let(ProductionMode::valueOf)
                runeEssence = data.get("rune_essence")?.asInt ?: -1
                runeStockTarget = data.get("rune_stock_target")?.asInt ?: 0
                pureOpeningStock = data.get("pure_opening_stock")?.asLong ?: Long.MAX_VALUE
                runeOpeningStock = data.get("rune_opening_stock")?.asLong ?: 0L
            }

            override fun save(data: JsonObject) {
                super.save(data)
                saveEnumSet("ores", data, ores)
                saveEnumSet("preferredOres", data, preferredOres)
                data.addProperty("powerMining", powerMining)
                data.addProperty("profitMining", profitMining)
                data.addProperty("coalTruckHaulPending", coalTruckHaulPending)
                data.addProperty("coalTruckRetryAt", coalTruckRetryAt)
                runeResume?.let {
                    data.addProperty("rune_resume", it.name)
                    data.addProperty("rune_resume_millis", runeResumeMillis)
                    data.addProperty("rune_training", runeTraining)
                    runeMode?.let { mode -> data.addProperty("rune_mode", mode.name) }
                    data.addProperty("rune_essence", runeEssence)
                    data.addProperty("rune_stock_target", runeStockTarget)
                    data.addProperty("pure_opening_stock", pureOpeningStock)
                    data.addProperty("rune_opening_stock", runeOpeningStock)
                }
            }
        }
    }

    /**
     * Creates a [MineBotScript] from persisted script data.
     *
     * @param bot The bot running this script.
     * @param data The saved Mining script data to restore from.
     */
    constructor(bot: Bot, data: MineData) : this(bot, data.ores, data.duration, data.zones, data.preferredOres,
        data.powerMining, data.profitMining) {
        coalTrucks.haulPending = data.coalTruckHaulPending
        coalTrucks.retryAt = data.coalTruckRetryAt
        runeResume = data.runeResume
        runeResumeMillis = data.runeResumeMillis
        runeTraining = data.runeTraining
        runeMode = data.runeMode
        runeEssence = data.runeEssence
        runeStockTarget = data.runeStockTarget
        pureOpeningStock = data.pureOpeningStock
        runeOpeningStock = data.runeOpeningStock
    }

    /**
     * The rock object ids that match the configured [ores].
     *
     * These ids are precomputed once so [find] can quickly test nearby objects without rebuilding the target id set on
     * every search cycle.
     */
    private var rockObjectIds: Set<Int> = run {
        val ids = HashSet<Int>()
        for (ore in ores) {
            ids.addAll(Ore.ORE_MAP[ore])
        }
        bot.log("Mining ores: $ores; preferred=$preferredOres; style=${behavior.style}; powerMining=$powerMining")
        ids
    }

    override suspend fun equipment(): BotGearLocator? = super.equipment()?.also {
        if (SubZone.CRAFTING_GUILD_MINE in originalZones && bot.itemTracker.contains(CraftingGuild.BROWN_APRON)) {
            it.equipment[Equipment.CHEST] = CraftingGuild.BROWN_APRON
        }
    }

    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean {
        if (zone == SubZone.CRAFTING_GUILD_MINE && !CraftingGuild.canEnter(bot)) return false
        if (zone == SubZone.MINING_GUILD && bot.mining.level < MiningGuild.REQUIRED_LEVEL) return false
        return super.travelToWorkZone(zone, bank)
    }

    override fun selectWorkZone(): SubZone? = originalZones.firstOrNull {
        it in zones && (it != SubZone.MINING_GUILD || bot.mining.level >= MiningGuild.REQUIRED_LEVEL)
    }

    override suspend fun onNewActiveZone(lastZone: SubZone?) {
        BotConversations.cancel(bot)
        surveyZone = null
        resetSearch()
    }

    override suspend fun onBankOpenSkilling(initial: Boolean) {
        BotConversations.cancel(bot)
        dropFailures = 0
        resetSearch()
    }

    private fun resetSearch() {
        profitOreContext = null
        cluster = null
        surveyed.clear()
        startingSitePending = true
        retryAfter.clear()
        behavior.settle()
    }

    override fun allowsLoot(item: GroundItem): Boolean = !powerMining || item.id != Ore.IRON.item

    override suspend fun handleFullInventory(): Boolean {
        if (!powerMining && activeZone == SubZone.COAL_TRUCKS_MINE && Ore.COAL in ores) {
            BotConversations.cancel(bot)
            profitOreContext = null
            val handled = coalTrucks.handleFullInventory()
            if (!SubZone.COAL_TRUCKS_MINE.area.contains(bot.position)) resetSearch()
            return handled
        }
        if (!powerMining || dropFailures >= 3) return false
        if (!isActionSafe() || bot.actions.first(MineOreAction::class.java) != null) return true
        // Use normal inventory clicks, one ore at a time. Keep the pickaxe, gems, and every other item.
        repeat(28) {
            if (!isActionSafe()) return true
            val before = bot.inventory.computeAmountForId(Ore.IRON.item)
            if (before == 0) {
                dropFailures = 0
                return !bot.inventory.isFull
            }
            val dropped = handler.inventory.dropItem(Ore.IRON.item)
            if (!isActionSafe()) return true
            if (!dropped || bot.inventory.computeAmountForId(Ore.IRON.item) >= before) {
                dropFailures++
                return dropFailures < 3 // Failed native drops eventually fall back to banking.
            }
            dropFailures = 0
        }
        return !bot.inventory.isFull
    }

    override suspend fun find(searchBase: Position, searchRadius: Int): MutableCollection<GameObject> {
        if (!isActionSafe() || forceBanking || bot.inventory.isFull) return mutableListOf()
        val zone = activeZone ?: return mutableListOf()
        if (zone == SubZone.MINING_GUILD && bot.mining.level < MiningGuild.REQUIRED_LEVEL) return mutableListOf()
        if (surveyZone != zone) {
            sites = MiningSites.inZone(zone).filter { it.ore in ores }
            startingSites.clear()
            surveyZone = zone
        }
        if (startingSitePending) {
            startingSitePending = false
            // Each eligible starting rock gets a turn across bank trips; bots spread across the whole mine.
            startingSites.removeIf { it.ore.level > bot.mining.level }
            if (startingSites.isEmpty()) {
                val eligible = sites.filter { it.ore.level <= bot.mining.level }
                val preferred = eligible.filter { it.ore in preferredOres }.ifEmpty { eligible }
                val starts = preferred.shuffled().toMutableList()
                if (behavior.style == Style.POWER_MINER) {
                    starts.sortWith(compareByDescending<MiningSites.Rock> { site ->
                        preferred.count { it.position.isWithinDistance(site.position, 4) }
                    }.thenBy { bot.position.computeLongestDistance(it.position) })
                }
                startingSites.addAll(starts)
            }
            startingSites.pollFirst()?.let { visitSite(zone, it) }
            if (!isActionSafe() || bot.inventory.isFull) return mutableListOf()
        }
        observeSites()
        val origin = cluster?.takeIf { it.isWithinDistance(bot.position, Position.VIEWING_DISTANCE) }
            ?: bot.position.also { cluster = it; behavior.settle() }
        val now = System.nanoTime()
        retryAfter.entries.removeIf { it.value <= now }
        val miners = visibleMiners()
        val visibleRocks = world.locator.findObjects(bot.position, Position.VIEWING_DISTANCE) { rock ->
            validRock(rock) && rock.position.isWithinDistance(origin, behavior.radius) &&
                    rock.position !in retryAfter
        }
        val contestedPreferred = visibleRocks.firstOrNull { rock ->
            val ore = Ore.ROCK_MAP.getValue(rock.id)
            ore in preferredOres && ore.respawnTicks != null && (miners[rock.position] ?: 0) > 0
        }
        if (contestedPreferred != null) {
            MiningArguments.consider(bot, contestedPreferred)
            val ore = Ore.ROCK_MAP.getValue(contestedPreferred.id)
            if (behavior.style == Style.KIND) BotMiningSpeechPool.react(bot, Reaction.YIELD, voice, ore)
            else if (++frustrations >= behavior.complaintThreshold)
                BotMiningSpeechPool.react(bot, Reaction.CROWDED, voice, ore)
        }
        val candidates = visibleRocks.mapNotNull { rock ->
            val score = behavior.score(Ore.ROCK_MAP.getValue(rock.id), miners[rock.position] ?: 0,
                                      bot.position.computeLongestDistance(rock.position))
            score?.let { rock to it }
        }.shuffled().sortedBy { it.second }.mapTo(mutableListOf()) { it.first }
        if (candidates.isNotEmpty()) return candidates
        if (behavior.expand()) {
            bot.log("No suitable rocks in my cluster; expanding mining search to ${behavior.radius} tiles.")
        } else {
            scout(zone)
        }
        return mutableListOf()
    }

    override fun orderTargets(options: MutableList<GameObject>) = Unit

    override suspend fun refocus(): Boolean = bot.actions.first(MineOreAction::class.java) == null

    override suspend fun beforeZoneWork(): Boolean {
        val continuation = MiningRandomEvents.continuation(bot)
        val gas = continuation ?: (attemptedRock ?: focus)?.position?.let { MiningRandomEvents.hazardAt(it) }
        if (gas != null && observedGas !== gas) {
            observedGas = gas
            ignoresGas = kotlin.random.Random.nextDouble() < RandomEventReflexScript.ignoreChance(
                bot.personality.intelligence, bot.personality.dexterity)
            if (!ignoresGas) {
                MiningRandomEvents.cancelContinuation(bot, gas)
                noticePending = false
                return true
            }
        }
        if (ignoresGas && continuation != null && continuation === observedGas) return true
        BotConversations.tick(bot)
        if (bot.actions.first(MineOreAction::class.java) != null) return true
        finishMiningAttempt()
        if (noticePending) {
            noticePending = false
            val reaction = behavior.reactionTicks()
            if (reaction > 0) {
                delay(600.milliseconds * reaction)
                return true
            }
        }
        val coalMine = activeZone == SubZone.COAL_TRUCKS_MINE ||
                activeZone == null && originalZones.firstOrNull() == SubZone.COAL_TRUCKS_MINE
        if (!powerMining && Ore.COAL in ores && coalMine && CoalTrucks.storedCoal(bot) >= CoalTrucks.CAPACITY)
            coalTrucks.haulPending = true
        if (coalTrucks.haulPending && coalTrucks.ready()) {
            BotConversations.cancel(bot)
            coalTrucks.haul()
            resetSearch()
            return true
        }
        if (powerMining && bot.inventory.isFull && !forceBanking) return handleFullInventory()
        return false
    }

    override suspend fun beforeLeavingZone(): Boolean {
        BotConversations.cancel(bot)
        profitOreContext = null
        // Leaving from inside the mine with time left means the rock search gave up, not the session ending. It is only
        // packed if others are mining it: alone, the bot was waiting on respawns or couldn't reach a rock.
        val zone = activeZone
        if (zone != null && duration > Duration.ZERO && !forceBanking && zone.area.contains(bot.position) &&
            visibleMiners().keys.any { zone.area.contains(it) }) {
            bot.rememberCrowding(zone, BotPlacesMemory.Resource.ROCKS)
            bot.log("Leaving $zone without a free rock while others mine it; remembering it as packed.")
        }
        if (!powerMining && Ore.COAL in ores && (zone == SubZone.COAL_TRUCKS_MINE || coalTrucks.haulPending) &&
            (CoalTrucks.storedCoal(bot) > 0 || coalTrucks.haulPending) && coalTrucks.ready()) {
            coalTrucks.haul()
        }
        return super.beforeLeavingZone()
    }

    override suspend fun finish() {
        BotConversations.cancel(bot)
        if (coalTrucks.haulPending) output.sendCloseInterface()
        super.finish()
    }

    /** An accepted click can still lose the ore to another miner several swings later. */
    private fun finishMiningAttempt() {
        val rock = attemptedRock ?: return
        attemptedRock = null
        if (bot.mining.experience > attemptExperience) {
            if (Ore.ROCK_MAP[rock.id] in preferredOres) frustrations = 0
        } else if (rock.state != EntityState.ACTIVE && ++frustrations >= behavior.complaintThreshold) {
            lostRock(rock)
        }
    }

    /** Said by every style once it has lost enough rocks, each in its own voice. */
    private fun lostRock(rock: GameObject) {
        val ore = Ore.ROCK_MAP[rock.id] ?: return
        BotMiningSpeechPool.react(bot, Reaction.LOST_ROCK, voice, ore)
    }

    private fun validRock(rock: GameObject): Boolean {
        val zone = activeZone ?: return false
        val ore = Ore.ROCK_MAP[rock.id] ?: return false
        if (rock.state != EntityState.ACTIVE || rock.id !in rockObjectIds || ore.level > bot.mining.level ||
            !zone.area.contains(rock.position) || !bot.position.isViewable(rock.position)) return false
        if (zone == SubZone.MINING_GUILD) return bot.mining.level >= MiningGuild.REQUIRED_LEVEL
        // The Dwarven Mine bounding box touches the separately gated guild chamber.
        return !SubZone.MINING_GUILD.area.contains(rock.position)
    }

    /** Actual mining actions identify competitors, including human players; standing beside a rock doesn't claim it. */
    private fun visibleMiners(): Map<Position, Int> =
        world.locator.findPlayers(bot.position, Position.VIEWING_DISTANCE) {
            it !== bot && it.state == EntityState.ACTIVE && it.position.isViewable(bot.position)
        }.mapNotNull { player -> player.actions.first(MineOreAction::class.java)?.rockObj }
            .filter { it.state == EntityState.ACTIVE && it.position.isViewable(bot.position) }
            .groupingBy { it.position }.eachCount()

    private fun canStart(rock: GameObject): Boolean =
        isActionSafe() && !bot.inventory.isFull && validRock(rock) &&
                behavior.score(Ore.ROCK_MAP.getValue(rock.id), visibleMiners()[rock.position] ?: 0, 0) != null

    override suspend fun onAssignFocus(newFocus: GameObject): Boolean =
        newFocus.position !in retryAfter && canStart(newFocus)

    override suspend fun interactWithTarget(option: Int, target: GameObject): Boolean {
        val experience = bot.mining.experience
        val clicked = handler.interactions.interact(option, target) { canStart(target) && profitGatheringReady() }
        // A click can reach the rock without starting mining. Confirm the native action, not an ore success deadline.
        if (clicked) {
            waitFor(3.seconds) {
                bot.actions.first(MineOreAction::class.java)?.rockObj === target ||
                        MiningRandomEvents.continuation(bot, target) != null ||
                        bot.mining.experience > experience || target.state != EntityState.ACTIVE || !isActionSafe()
            }
        }
        val started = clicked && (bot.actions.first(MineOreAction::class.java)?.rockObj === target ||
                MiningRandomEvents.continuation(bot, target) != null || bot.mining.experience > experience)
        if (started) {
            activeZone?.let { rememberProfitOre(it, Ore.ROCK_MAP.getValue(target.id)) }
            cluster = target.position
            behavior.settle()
            attemptedRock = target
            attemptExperience = experience
            noticePending = true
            MiningArguments.consider(bot, target)
            if (bot.actions.first(MineOreAction::class.java) == null) finishMiningAttempt()
            if (behavior.style == Style.MEAN && (visibleMiners()[target.position] ?: 0) > 0)
                BotMiningSpeechPool.react(bot, Reaction.CONTEST, voice, Ore.ROCK_MAP.getValue(target.id))
        } else if (isActionSafe() && !bot.inventory.isFull && target.state == EntityState.ACTIVE) {
            retryAfter[target.position] = System.nanoTime() + 20.seconds.inWholeNanoseconds
        } else if (isActionSafe() && target.state != EntityState.ACTIVE &&
            ++frustrations >= behavior.complaintThreshold) {
            lostRock(target)
        }
        return started
    }

    /** Remember inspected map locations, including rocks that are currently depleted. */
    private fun observeSites() {
        sites.filter { it.position.isViewable(bot.position) }.forEach { surveyed += it.position }
    }

    /** Inspect the next unvisited rock cluster, using map geography without reading distant live ore states. */
    private suspend fun scout(zone: SubZone) {
        if (!isActionSafe() || forceBanking || bot.inventory.isFull) return
        val next = sites.filter { it.position !in surveyed && it.ore.level <= bot.mining.level }
            .minWithOrNull(compareBy<MiningSites.Rock> { if (it.ore in preferredOres) 0 else 1 }
                .thenBy { bot.position.computeLongestDistance(it.position) }) ?: return
        visitSite(zone, next)
    }

    /** Native interaction geometry supplies legal stands for both 1x1 rocks and the 5x5 essence rocks. */
    private suspend fun visitSite(zone: SubZone, site: MiningSites.Rock) {
        if (!isActionSafe() || forceBanking || bot.inventory.isFull) return
        val rock = site.placement.toGameObject(ctx)
        val stands = handler.interactions.interactionStands(rock, InteractionPolicy.STANDARD_SIZE).filter {
            zone.area.contains(it) &&
                    (zone == SubZone.MINING_GUILD || !SubZone.MINING_GUILD.area.contains(it)) &&
                    !world.collisionManager.isBlocked(it, false)
        }
        // An unreachable site is tried once per trip; the normal unsuccessful-search deadline still applies.
        surveyed += site.position
        val reached = stands.isNotEmpty() &&
                withTimeoutOrNull(45.seconds) { handler.webWalkToAny(stands) } == true
        if (!isActionSafe()) {
            surveyed -= site.position
            return
        }
        if (reached) {
            cluster = bot.position
            behavior.settle()
            observeSites()
            bot.log("Inspecting mining rocks near ${site.position} in $zone; ${surveyed.size}/${sites.size} sites checked.")
        }
    }

    override fun tools(): TreeSet<SkillingTool> =
        Pickaxe.ID_TO_PICKAXE.values
            .mapTo(TreeSet<SkillingTool>()) { SkillingTool(it.id, it.level) }

    override suspend fun recoverMissingTool() {
        BotGatheringTools.recoverHead(bot, MiningRandomEvents.HANDLE,
            MiningRandomEvents.Parts.entries.associate { it.head to it.pickaxe.id },
            ores.map { it.item }.filter { it >= 0 }.toSet())
    }

    override fun levelRequired(): Int = ores.maxOfOrNull { it.level } ?: 0

    override fun snapshot(): BotScriptData {
        val data = MineData()
        data.ores = ores
        data.preferredOres = preferredOres
        data.powerMining = powerMining
        data.profitMining = profitMining
        data.coalTruckHaulPending = coalTrucks.haulPending
        data.coalTruckRetryAt = coalTrucks.retryAt
        data.runeResume = runeResume
        data.runeResumeMillis = runeResumeMillis
        data.runeTraining = runeTraining
        data.runeMode = runeMode
        data.runeEssence = runeEssence
        data.runeStockTarget = runeStockTarget
        data.pureOpeningStock = pureOpeningStock
        data.runeOpeningStock = runeOpeningStock
        data.duration = duration
        data.zones = originalZones.toMutableList()
        return data
    }

    override fun completedProfitGathering(goal: ProfitGatheringGoal) {
        val rune = runeResume
        if (rune == null) {
            super.completedProfitGathering(goal)
            return
        }
        if (BotAim.ownsStep(bot, this) || runeResumeMillis <= 0 || runeEssence != goal.itemId) return
        val stock = ProfitGatheringGoal.physical(bot, runeEssence)
        // A level gained during the outing changes the ore produced by the mine.
        val switchedTier = runeEssence == Ore.RUNE_ESSENCE.item && bot.mining.level >= Ore.PURE_ESSENCE.level &&
            ProfitGatheringGoal.physical(bot, Ore.PURE_ESSENCE.item) > pureOpeningStock
        if (stock <= runeOpeningStock && !switchedTier) {
            BotProductionMetrics.recordRunecrafting(RunecraftingStage.RESTOCK_EMPTY)
            return
        }
        if (stock < runeStockTarget) BotProductionMetrics.recordRunecrafting(RunecraftingStage.PARTIAL_STOCK)
        BotTradeIntentions.recordStockTarget(bot, if (switchedTier) Ore.PURE_ESSENCE.item else runeEssence, runeStockTarget)
        runeResume = null
        RunecraftingScriptFactory.resumeEssence(bot, rune, runeResumeMillis.milliseconds,
            runeTraining, runeMode)?.let {
            bot.scriptStack.softPushHead(it)
            BotProductionMetrics.recordRunecrafting(RunecraftingStage.RETURN_QUEUED)
        }
    }

    override suspend fun completed() {
        if (BotAim.ownsStep(bot, this)) return
        if (powerMining || ores.all { it in setOf(Ore.GEM_ROCK, Ore.LIMESTONE, Ore.SANDSTONE, Ore.GRANITE) }) return
        // Chance to queue a smelting, smithing, or runecrafting script.
        if (rand(bot.personality.intelligence) || bot.personality.isDextrous) {
            val script =
                if (ores.contains(Ore.PURE_ESSENCE) || ores.contains(Ore.RUNE_ESSENCE))
                    RunecraftingScriptFactory.getScript(bot,
                                                        bot.runecrafting.staticLevel,
                                                        mutableListOf(),
                                                        randBoolean())
                else
                    SmithingScriptFactory.getScript(bot, bot.smithing.staticLevel, mutableListOf(), randBoolean())
            bot.scriptStack.pushTail(script, 2)
        }
    }

}
