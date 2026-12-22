package game.bot.scripts

import api.bot.bank.BankFetch
import api.bot.bank.Supply.WhenNone
import api.bot.bank.Supplies
import game.content.demonSlayer.Delrith
import game.content.dwarfMulticannon.DwarfMulticannon
import api.predef.ext.totalItemAmount

import api.bot.action.trading.BotGearDemand
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTrainingSupplies
import api.bot.boss.BossTarget
import api.bot.boss.BossReadiness
import api.bot.boss.BossRecruitment
import api.bot.boss.BossTripSupplies
import api.bot.boss.BossFood
import api.bot.boss.BossAttendance
import api.bot.boss.BossEncounterLearning
import api.bot.boss.BossOutings
import api.bot.boss.BossOutingTravel
import api.bot.action.CombatLoadout
import api.bot.action.BotSupplySources
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotCombatMagic
import api.bot.action.BotEnchantedGem
import api.bot.action.BotLootActionHandler
import api.bot.action.BotActionHandler
import api.bot.action.BotPyramidTravel
import api.bot.action.MagicOnlyCombat
import api.bot.action.MagicSupplyPreparation
import api.bot.action.MagicSpellPolicy
import api.bot.action.PvmTactics
import api.bot.action.BotPotionActionHandler
import api.bot.action.BotPotionSupport
import api.bot.action.BotPotionTrip
import api.bot.action.BotWeaponPoison
import api.bot.action.NpcPotionPolicy
import io.luna.game.model.def.NpcCombatDefinition
import api.bot.Suspendable.delay
import api.bot.Suspendable.naturalDelay
import api.bot.Suspendable.waitFor
import api.bot.script.BotGoals
import api.bot.script.TargetingZonedBotScript
import api.bot.bank.TripKit
import api.bot.bank.Supply
import api.bot.social.CombatCampBehavior
import api.bot.social.SocialBotScript
import api.bot.script.ZonedBotScript.Companion.ZonedBotScriptData
import api.bot.zone.SubZone
import api.predef.*
import api.combat.death.DeathHookHandler.deathItems
import com.google.common.collect.ImmutableSet
import com.google.common.collect.ImmutableSetMultimap
import engine.controllers.Controllers.inWilderness
import com.google.common.collect.SetMultimap
import com.google.gson.JsonObject
import engine.bot.coordinator.CombatCoordinator
import engine.bot.coordinator.BotAimCombat
import engine.bot.coordinator.RangedTrainingPlan
import engine.bot.coordinator.skill.MagicScriptFactory
import engine.bot.gear.BotGearLocator
import engine.bot.gear.BotCombatGearScore
import engine.bot.gear.WeaponBotGear
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.controllers.WildernessLocatableController
import game.player.item.consume.food.Food
import game.player.item.consume.potion.Potion
import game.skill.slayer.EnchantedGem
import game.skill.slayer.Slayer.activeSlayerTask
import game.skill.slayer.SlayerMaster
import game.skill.slayer.SlayerTaskType
import game.bot.scripts.combat.NpcSafespotCombat
import game.bot.scripts.combat.PkBotScript
import game.bot.scripts.combat.RockCrabBotScript
import game.bot.scripts.combat.WineTheftLesson
import game.bot.scripts.combat.WildernessDefence
import game.bot.scripts.skills.EctofuntusBotScript
import game.combat.npcHooks.giantMole.GiantMole
import game.combat.npcHooks.chaosElemental.ChaosElementalAttack
import game.combat.spells.IbanStaff
import game.combat.npcHooks.zygomite.Zygomites
import game.combat.npcHooks.shades.MorttonShades
import game.content.mortton.ShadeRewards
import game.combat.npcHooks.wallBeast.WallBeasts
import game.combat.npcHooks.mogre.Mogres
import game.skill.firemaking.Firemaking
import game.skill.firemaking.lightSource.LightSource
import api.bot.webwalk.plan.BankAccess
import api.bot.webwalk.walk.crossing.RopeEntranceCrossing
import game.combat.npcHooks.giantMole.GiantMole.burrowing
import engine.combat.prayer.CombatPrayer
import io.luna.game.model.EntityState
import game.skill.fishing.catchFish.Fish
import game.skill.herblore.identifyHerb.Herb
import game.skill.magic.Magic
import game.skill.magic.SpellCost
import game.skill.magic.Staff
import game.skill.mining.Ore
import game.skill.mining.Pickaxe
import game.obj.entrances.IceQueenRockSlide
import game.obj.entrances.BrimhavenDungeonAccess
import game.skill.prayer.Bone
import game.skill.smithing.BarType
import game.skill.smithing.smithBar.SmithingTable
import game.skill.woodcutting.cutTree.Tree
import game.skill.woodcutting.cutTree.Axe
import api.bot.action.BotLightSources
import game.obj.entrances.SwampCaveEntrance.swampCavesRoped
import game.obj.entrances.EvilChickenLair
import game.obj.entrances.Zanaris
import game.content.quests.QuestGates
import io.luna.game.model.Position
import io.luna.game.model.area.SimpleBoxArea
import io.luna.game.model.def.CombatStyleDefinition
import io.luna.game.model.def.CombatSpellDefinition
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.def.WantedItemDefinition
import io.luna.game.model.def.WantedItemDefinition.WantedItemPriority
import io.luna.game.model.def.WantedItemDefinition.WantedItemTag
import io.luna.game.model.item.Item
import io.luna.game.model.mob.combat.AmmoType
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import io.luna.game.model.mob.combat.CombatAction
import io.luna.game.model.mob.combat.attack.CombatAttack
import io.luna.game.model.mob.combat.CombatStance
import io.luna.game.model.mob.combat.Weapon
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.util.GsonUtils
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.minutes

/**
 * Fights configured NPCs using owned melee, ranged or combat-magic supplies.
 * The existing targeting and banking lifecycle handles travel, replenishment and bounded target searches.
 * Varrock's sealed monk cage is excluded from fresh and restored sessions because its drops cannot be reached on foot.
 *
 * Dragon sessions require a one-handed weapon and an owned anti-dragon shield, equipped before travel.
 * Green dragon camps also admit Magic loadouts for terrain safespotting.
 * Losing that protection blocks further attack clicks and requests banking. Boss visits enforce separate solo
 * and group readiness and a boss-specific budget of physically owned healing food. Bones collected in the lair
 * are retained for profit instead of buried.
 * Specialist assignments replace ordinary outfit slots with mandatory owned protection: earmuffs for banshees
 * and a nose peg for aberrant spectres. Protection is equipped before travel and rechecked before every attack,
 * including after banking and restored sessions.
 * Gargoyle visits also retain an owned rock hammer in inventory. Weakened stone forms use native adjacent
 * finishing reach, releasing any ranged or magic safespot without changing the saved combat discipline.
 * Zygomite visits pick the dormant fungi in place, retain owned charged sprays and refills, and use the native
 * adjacent item finish without replacing the NPC or its assignment binding.
 * Fremennik assignments retain owned mirror shields, salt and antipoison as needed. Turoth and kurask trips select
 * their native spear, broad-arrow or Magic Dart loadout before equipment is chosen, with no ordinary-ammo fallback.
 * Giant Mole sessions retain a spade and a sealed lit light, wait through the native burrow and reacquire its live
 * position across the full lair. Their banking accepts group food through the shared boss-specific healing policy.
 * Remaining assignments share the same lifecycle: enclosed cave lights, worn specialist protection, cooler and
 * explosive stocks, source-native dormant-form attacks, exact wall-beast front tiles and owned Mogre throws.
 * Metal dragon trips retain owned antifire and stronger food.
 *
 * Magic sessions switch to their saved spell's book at the Ancient altar before preparing equipment. Ancient Magicks requires
 * combat level 60, a compatible staff and owned rune supplies.
 *
 * @property purpose The combat discipline retained throughout this session.
 * @property spell The combat spell selected for a Magic session, preserved when saving.
 * @property slayerTask Optional native assignment restricting this session to exact task NPC IDs.
 * @property slayerMaster The original assignee; an assignment change ends this combat session.
 * @property magicOnly Whether every attack must remain a native spell throughout preparation and interruptions.
 * @author lare96
 */
open class NpcCombatScript(bot: Bot,
                           duration: Duration,
                           zones: MutableList<SubZone>,
                           private val names: SetMultimap<SubZone, String> = ImmutableSetMultimap.of(),
                           val purpose: BotGearPurpose = BotGearPurpose.MELEE,
                           private var spell: CombatSpell? = null,
                           private val slayerTask: SlayerTaskType? = null,
                           private val slayerMaster: SlayerMaster? = null,
                           override val magicOnly: Boolean = false,
                           val monsterRequirement: SlayerTaskType? = null,
                           val groupBoss: Boolean = false,
                           private val exactSlayerCamp: Boolean = false) :
    TargetingZonedBotScript<Npc>(bot, duration,
        zones.filterNot { it == SubZone.VARROCK_ZAMORAK_TEMPLE }.toMutableList()), SocialBotScript, MagicOnlyCombat {

    override val actionSafety = ActionSafety.COMBAT

    internal val bossTarget: BossTarget? get() = BossTarget.entries.singleOrNull {
        originalZones.size == 1 && originalZones[0] == it.zone
    }

    internal var outingMembership: BossOutings.Member? = null
    private var bossSupplies: BossTripSupplies? = null
    private var bossSuppliesPrepared = false
    private var bossArrivalUntil = 0L
    private var bossCompanyEstablished = false
    private var leavingUnsupportedBoss = false
    private var companyObservedTick = Long.MIN_VALUE
    private var companyAvailable = false
    private var unsupportedFocus: Npc? = null
    private var unsupportedSpawn = -1
    private var creditedLootPending = false
    private var creditedBossAmmoPending = false
    private var recoveringBossAmmo = false
    private val failedAmmoPickups = HashMap<GroundItem, Long>()
    protected var plannedRangedRounds = 0
    protected var rangedCrystalInUse = false
    protected var rangedCrystalExhausted = false
    protected var cannonDisabledForVisit = false

    /**
     * The candidates remaining after removing camps whose required travel tools the bot doesn't own.
     */
    private var toolReadyZones: List<SubZone> = originalZones

    /**
     * Counts only an active, equipped and supplied encounter participant, excluding banking and defensive children.
     */
    internal fun countsForBossCompany(): Boolean {
        val boss = bossTarget ?: return false
        if (forceBanking || leavingUnsupportedBoss || isFinished() || isTerminated() || isPaused() || !isRunning() ||
            !BossReadiness.levelsReady(bot, boss, true, purpose) || bot.equipment.weapon == null ||
            BossFood.carriedHealing(bot, boss, groupBoss) <= 0) return false
        val selected = loadout ?: return false
        if (bot.combat.target is io.luna.game.model.mob.Player ||
            selected.gear.withIndex().any { (slot, id) ->
                id != null && slot != Equipment.AMMUNITION && bot.equipment[slot]?.id != id
            } || purpose == BotGearPurpose.MAGIC && selected.runes.any { (id, count) ->
                bot.inventory.computeAmountForId(id) < count
            }) return false
        if (purpose == BotGearPurpose.RANGED) {
            val ammunition = selected.gear[Equipment.AMMUNITION] ?: selected.gear[Equipment.WEAPON] ?: return false
            if (bot.equipment.computeAmountForId(ammunition) == 0) return false
        }
        return when (boss) {
            BossTarget.KBD -> bot.equipment.shield?.id == 1540
            BossTarget.MOLE -> GiantMoleTrip.carried(bot)
            BossTarget.KALPHITE_QUEEN -> KalphiteQueenTrip.canContinue(bot, true)
            BossTarget.CHAOS_ELEMENTAL -> loadout?.gear?.withIndex()?.all { (slot, id) ->
                id == null || bot.equipment[slot]?.id == id
            } == true
        }
    }

    /**
     * Keeps only an already engaged target when personal experience and carried healing support its remaining fight.
     */
    private fun supportedBossFight(boss: BossTarget): Boolean {
        if (!groupBoss || BossReadiness.readyAlone(bot, boss, purpose, loadout)) return true
        if (companyObservedTick != bot.world.currentTick) {
            companyObservedTick = bot.world.currentTick
            companyAvailable = BossAttendance.enough(bot, boss)
        }
        if (companyAvailable) {
            bossCompanyEstablished = true
            unsupportedFocus = null
            unsupportedSpawn = -1
            return true
        }
        val current = focus ?: bot.combat.target as? Npc ?: return false
        if (!current.isAlive || !boss.zone.area.contains(bot.position) ||
            current.def().name !in boss.bossNpcNames ||
            !bot.combat.inCombat() ||
            bot.combat.target !== current && bot.combat.lastCombatWith !== current) return false
        if (unsupportedFocus == null) {
            unsupportedFocus = current
            unsupportedSpawn = current.spawnCount
        }
        if (unsupportedFocus !== current || unsupportedSpawn != current.spawnCount) return false
        return BossEncounterLearning.canFinish(bot, boss, current)
    }

    override val allowsCombatResponse: Boolean get() = !magicOnly

    /**
     * Finite owned-supply outings cannot request shopping, optional cannon stock or unrelated potion refills.
     */
    protected open val ownedCombatSuppliesOnly: Boolean = false

    /**
     * An activity may withdraw its exact finite owned food basket instead of ordinary replenishment.
     */
    protected open suspend fun withdrawBoundedFood(): Boolean = false

    protected open fun combatActivityAllowed(): Boolean = true

    /**
     * Restricts deliberate attacks in a crowded multicombat encounter to the assigned NPCs.
     */
    protected open val exclusiveNpcIds: Set<Int>? get() = slayerCamp?.ids

    private val slayerCamp = if (exactSlayerCamp) SlayerTargetCamp.find(slayerTask, originalZones.singleOrNull()) else null

    private val encounterTask: SlayerTaskType? get() = monsterRequirement ?: slayerTask
    private val nativeMonsterRules: Boolean get() = monsterRequirement != null && slayerTask == null

    // todo zone selection should happen BEFORE equipment/banking. so that we can prepare for the zone to travel to
    companion object {

        /**
         * The coins a bot takes out for fares and tolls on top of the prices of the gear it buys back after a death
         * ([checkGearAfterDeath]): enough for a toll gate or a ship there and back.
         */
        private const val GEAR_FARE_SPARE = 100L

        /**
         * Mandatory task equipment shared by assignment selection, banking and live attack checks.
         * Entries override ordinary outfit choices; native monster mechanics remain authoritative.
         */
        private val SLAYER_EQUIPMENT = mapOf(
            SlayerTaskType.BANSHEE to mapOf(Equipment.HEAD to 4166),
            SlayerTaskType.ABERRANT_SPECTRE to mapOf(Equipment.HEAD to 4168),
            SlayerTaskType.COCKATRICE to mapOf(Equipment.SHIELD to 4156),
            SlayerTaskType.BASILISK to mapOf(Equipment.SHIELD to 4156),
            SlayerTaskType.WALL_BEAST to mapOf(Equipment.HEAD to WallBeasts.HELMET),
            SlayerTaskType.FEVER_SPIDER to mapOf(Equipment.HANDS to 6720),
            SlayerTaskType.DUST_DEVIL to mapOf(Equipment.HEAD to 4164),
            SlayerTaskType.KILLERWATT to mapOf(Equipment.BOOTS to 7159),
            SlayerTaskType.SKELETAL_WYVERN to mapOf(Equipment.SHIELD to 2890),
            SlayerTaskType.HARPIE_BUG_SWARM to mapOf(Equipment.SHIELD to LightSource.BUG_LANTERN.lit)
        )

        /**
         * Returns mandatory equipment slots for a supported specialist assignment, or none for ordinary combat.
         */
        internal fun requiredSlayerEquipment(task: SlayerTaskType?): Map<Int, Int> =
            task?.let { SLAYER_EQUIPMENT[it] }.orEmpty()

        /**
         * Minimum carried tool quantities for native specialist finishes. Rock hammers are reusable, while salt is
         * replenished in owned batches and rechecked after every native consumption.
         */
        private val SLAYER_INVENTORY = mapOf(
            SlayerTaskType.GARGOYLE to mapOf(4162 to 1),
            SlayerTaskType.ROCKSLUG to mapOf(4161 to 1),
            SlayerTaskType.LIZARD to mapOf(6696 to 1),
            SlayerTaskType.DESERT_LIZARD to mapOf(6696 to 1),
            SlayerTaskType.MOGRE to mapOf(Mogres.EXPLOSIVE to 1)
        )

        /**
         * Owned cure doses for poisonous cave crawlers, strongest first. Active immunity can finish its remaining
         * duration, but a fresh unprotected visit must carry a real dose before any attack is allowed.
         */
        private val SLAYER_ANTIPOISONS = Supplies.ANTIPOISONS

        /**
         * Native cave-slime poison and cave darkness need the same owned cure and sealed-light lifecycle.
         */
        private val POISONOUS_TASKS = setOf(SlayerTaskType.CAVE_CRAWLER, SlayerTaskType.CAVE_SLIME)

        /**
         * Tasks in the Lumbridge Swamp Caves, which are too dark to fight in without a sealed light.
         */
        private val DARK_CAVE_TASKS = setOf(SlayerTaskType.CAVE_BUG, SlayerTaskType.CAVE_SLIME, SlayerTaskType.WALL_BEAST)

        private val KALPHITE_LAIR_CAMPS = setOf(SubZone.KALPHITE_WORKERS, SubZone.KALPHITE_SOLDIERS,
            SubZone.KALPHITE_GUARDIANS)
        private val POISONOUS_CAMPS = (KALPHITE_LAIR_CAMPS - SubZone.KALPHITE_WORKERS) + SubZone.TAVERLEY_POISON_SPIDERS
        private val KALPHITE_UPPER_LAIR = SimpleBoxArea.of(3456, 9472, 3519, 9535, 2)
        private val WALL_BEAST_APPROACH_CAMPS = setOf(SubZone.LUMBRIDGE_SWAMP_CAVE_GOBLINS,
            SubZone.LUMBRIDGE_SWAMP_CAVE_ROCKSLUGS)
        private val DARK_CAVE_ZONES = WALL_BEAST_APPROACH_CAMPS + SubZone.LUMBRIDGE_SWAMP_CAVES
        private val ANTIFIRE_REQUIRED_CAMPS = setOf(SubZone.BRIMHAVEN_METAL, SubZone.EVIL_CHICKEN_ADULT_DRAGONS)

        /**
         * Source-native entry and high-damage supplies are checked without inspecting camp occupancy.
         */
        internal fun campSuppliesOwned(bot: Bot, zone: SubZone): Boolean {
            if (zone == SubZone.MORTTON_SURFACE) return MorttonSlayerSupplies.ownedReady(bot)
            if (BotPyramidTravel.leadsThroughPass(bot, zone) && !BotPyramidTravel.canSupplyPass(bot)) return false
            if (zone == SubZone.CHAOS_ELEMENTAL_WILDERNESS && !ChaosElementalTrip.ready(bot)) return false
            if (zone == SubZone.ICE_QUEEN_LAIR && zone !in bot.subZones &&
                (bot.mining.level < IceQueenRockSlide.LEVEL ||
                    Pickaxe.entries.none { bot.itemTracker.contains(it.id) })) return false
            if (zone == SubZone.BRIMHAVEN_UPPER_FIRE_GIANTS && zone !in bot.subZones &&
                (bot.woodcutting.level < BrimhavenDungeonAccess.Vine.FIRST.level ||
                    Axe.entries.none { bot.woodcutting.level >= it.level && bot.itemTracker.contains(it.id) })) return false
            if (zone == SubZone.TROLLHEIM_MOUNTAIN_TROLLS && !bot.itemTracker.contains(3105)) return false
            if (zone in DARK_CAVE_ZONES && !GiantMoleTrip.lightOwned(bot)) return false
            if (needsSpinyHelmet(zone) && (!bot.itemTracker.contains(WallBeasts.HELMET) ||
                    !equipDef(WallBeasts.HELMET).meetsAllRequirements(bot))) return false
            if (zone in ANTIFIRE_REQUIRED_CAMPS && !bot.status.isAntiFire() &&
                Potion.ANTI_FIRE_POTION.doses.none { bot.itemTracker.contains(it) }) return false
            if (zone in POISONOUS_CAMPS && !bot.status.isAntiPoison() &&
                SLAYER_ANTIPOISONS.none { bot.itemTracker.contains(it) }) return false
            return zone !in STRONG_FOOD_ZONES || Food.ID_TO_FOOD.filterValues { it.heal >= 16 }
                .keys.sumOf { bot.itemTracker.count(it).toLong() } >= 20
        }

        private fun needsSpinyHelmet(zone: SubZone): Boolean =
            zone in WALL_BEAST_APPROACH_CAMPS && io.luna.Luna.settings().skills().slayerEquipmentNeeded()

        /**
         * Waterfall chambers share the same rope crossing.
         */
        private val WATERFALL_ZONES = setOf(SubZone.WATERFALL_FIRE_GIANTS_WEST, SubZone.WATERFALL_FIRE_GIANTS_EAST)

        private val BRIMHAVEN_ZONES = setOf(SubZone.BRIMHAVEN_DUNGEON_FIRE_GIANTS,
            SubZone.BRIMHAVEN_UPPER_FIRE_GIANTS, SubZone.BRIMHAVEN_RED,
            SubZone.BRIMHAVEN_GREATER_DEMONS_NORTH, SubZone.BRIMHAVEN_GREATER_DEMONS_SOUTH,
            SubZone.BRIMHAVEN_METAL, SubZone.BRIMHAVEN_MOSS_GIANTS_SOUTH, SubZone.BRIMHAVEN_MOSS_GIANTS_WEST,
            SubZone.BRIMHAVEN_MOSS_GIANTS_CENTRAL, SubZone.BRIMHAVEN_MOSS_GIANTS_PASSAGE,
            SubZone.BRIMHAVEN_MOSS_GIANTS_NORTH)

        /**
         * Physical tools for entering a camp, excluding return-only travel from a camp already occupied.
         * Tied Swamp ropes are personal and permanent; Waterfall ropes are carried and reused. Brimhaven uses
         * the native current Woodcutting-level rule and keeps a usable worn axe instead of replacing the outfit.
         */
        internal fun travelTools(bot: Bot, zones: Collection<SubZone>): List<Item> {
            val entering = zones.filter { it !in bot.subZones }
            val tools = mutableListOf<Item>()
            if (entering.any { it in WATERFALL_ZONES } && bot.subZones.none { it in WATERFALL_ZONES } ||
                entering.any { it in DARK_CAVE_ZONES } && !bot.swampCavesRoped) tools += Item(954)
            if (SubZone.EVIL_CHICKEN_ADULT_DRAGONS in entering) {
                tools += Item(EvilChickenLair.RAW_CHICKEN)
                if (QuestGates.enabled() && bot.position !in SubZone.ZANARIS_MAIN.area &&
                    bot.equipment.weapon?.id != Zanaris.STAFF) tools += Item(Zanaris.STAFF)
            }
            if (SubZone.ICE_QUEEN_LAIR in entering) {
                // Carry a pickaxe even if the bot currently wields one. Its combat loadout may replace it.
                val pickaxe = Pickaxe.entries.lastOrNull { bot.itemTracker.contains(it.id) } ?: Pickaxe.BRONZE
                tools += Item(pickaxe.id)
            }
            if (entering.any { it in BRIMHAVEN_ZONES } && Axe.computeAxeType(bot) == null) {
                val axe = Axe.entries.filter { bot.woodcutting.level >= it.level && bot.itemTracker.contains(it.id) }
                    .maxByOrNull { it.level } ?: Axe.BRONZE
                tools += Item(axe.id)
            }
            return tools
        }

        /**
         * The travel tools of [zone] ([travelTools]) that the bot owns nowhere, bank included.
         *
         * @param want Whether the bot wants one of each, kept over logout, so that its errands get them. A want never
         * lowers one the bot already has.
         */
        internal fun missingTravelTools(bot: Bot, zone: SubZone, want: Boolean = false): List<Int> {
            val missing = travelTools(bot, listOf(zone)).map { it.id }.filterNot { bot.itemTracker.contains(it) }
            if (want) missing.forEach {
                val target = bot.preferences.getWantedItem(it)?.target ?: 1
                bot.preferences.raiseWantedItemTarget(it, maxOf(1, target))
            }
            return missing
        }

        /**
         * These stronger ordinary assignments retain the existing boss-food withdrawal policy.
         */
        private val STRONG_FOOD_ZONES = setOf(SubZone.BRIMHAVEN_METAL, SubZone.ASGARNIAN_WYVERNS,
            SubZone.DARK_BEAST_CAVE, SubZone.KALPHITE_GUARDIANS, SubZone.EVIL_CHICKEN_ADULT_DRAGONS)

        /**
         * Deliberate discovery belongs to the configured spawn footprint, even after a target wanders locally.
         * Self-defence against an existing opponent is handled before this discovery filter.
         */
        internal fun campSpawn(zone: SubZone, npc: Npc): Boolean = npc.basePosition in zone.area

        /**
         * Identifies missing assignment-specific equipment and consumables for native shopping.
         */
        internal fun slayerSupplyTargets(bot: Bot, task: SlayerTaskType): Map<Int, Int> {
            val remaining = bot.activeSlayerTask?.remaining ?: 1
            val consumables = setOf(4161, 6696, Mogres.EXPLOSIVE)
            val targets = requiredSlayerEquipment(task).values
                .filter { it != LightSource.BUG_LANTERN.lit && !bot.itemTracker.contains(it) }
                .associateWith { 1 }.toMutableMap()
            requiredSlayerInventory(task).forEach { (id, minimum) ->
                if (bot.itemTracker.count(id) < minimum) {
                    targets[id] = if (id in consumables) remaining.coerceIn(1, 50) else minimum
                }
            }
            if (task in setOf(SlayerTaskType.TUROTH, SlayerTaskType.KURASK) &&
                listOf(4158, 4160, 4170).none { bot.itemTracker.contains(it) }) targets[4158] = 1
            if (task in POISONOUS_TASKS && !bot.status.isAntiPoison() &&
                SLAYER_ANTIPOISONS.none { bot.itemTracker.contains(it) }) {
                val cure = SLAYER_ANTIPOISONS.firstOrNull { id ->
                    BotSupplySources.quote(bot, id, 1) != null
                }
                if (cure != null) targets[cure] = 1
            }
            return targets
        }

        internal suspend fun prepareSlayerSupplies(bot: Bot, task: SlayerTaskType): Boolean {
            val targets = slayerSupplyTargets(bot, task)
            if (targets.isNotEmpty()) {
                BotTradeIntentions.recordSupplies(bot, targets.map { (id, count) -> Item(id, count) })
                bot.actionHandler.shop.obtainWantedItems(targets)
                if (targets.any { (id, _) -> !bot.itemTracker.contains(id) }) return false
            }
            if (task in DARK_CAVE_TASKS && !GiantMoleTrip.lightOwned(bot)) {
                BotLightSources.want(bot)
                return false
            }
            if (task != SlayerTaskType.HARPIE_BUG_SWARM ||
                bot.itemTracker.contains(LightSource.BUG_LANTERN.lit)) return true
            val source = LightSource.BUG_LANTERN
            if (bot.firemaking.level < source.level || !bot.itemTracker.contains(source.unlit) ||
                !bot.itemTracker.contains(Firemaking.TINDERBOX)) {
                bot.preferences.addWantedItem(source.lit, 3)
                return false
            }
            val handler = bot.actionHandler
            if (!handler.banking.travelToBankDepositAll() ||
                !handler.banking.withdraw(Item(source.unlit)) ||
                !handler.banking.withdraw(Item(Firemaking.TINDERBOX)) ||
                !handler.widgets.clickCloseInterface() ||
                !handler.inventory.useItem(Firemaking.TINDERBOX).onItem(source.unlit)) return false
            return waitFor(3.seconds) { bot.inventory.contains(source.lit) }
        }

        /**
         * These dungeon assignments use the supplied Fremennik camp and require their real selected weapon to be
         * owned and usable even when a caller supplies an explicit loadout for admission.
         */
        private val FREMENNIK_TASKS = setOf(SlayerTaskType.CAVE_CRAWLER, SlayerTaskType.ROCKSLUG,
            SlayerTaskType.COCKATRICE, SlayerTaskType.PYREFIEND, SlayerTaskType.BASILISK,
            SlayerTaskType.JELLY, SlayerTaskType.TUROTH, SlayerTaskType.KURASK)

        /**
         * Validates the shared assignment kit before factory dispatch and script initialization. Supplies are owned;
         * this check never grants items, cancels assignments or replaces a selected weapon to make a shield fit.
         */
        internal fun acceptsSlayerLoadout(bot: Bot, purpose: BotGearPurpose, task: SlayerTaskType?,
                                         loadout: CombatLoadout, nativeRules: Boolean = false): Boolean {
            if (task == SlayerTaskType.ZYGOMITE && !ownsFungicide(bot)) return false
            if (monsterEquipment(task, nativeRules).any { (slot, id) -> loadout.gear[slot] != id ||
                    !bot.itemTracker.contains(id) || !equipDef(id).meetsAllRequirements(bot) }) return false
            if (monsterInventory(task, nativeRules).any { (id, amount) -> bot.itemTracker.count(id) < amount }) return false
            if (task in POISONOUS_TASKS && !bot.status.isAntiPoison() &&
                SLAYER_ANTIPOISONS.none { bot.itemTracker.contains(it) }) return false
            if (task in DARK_CAVE_TASKS && !GiantMoleTrip.lightOwned(bot)) return false
            val weapon = loadout.gear[Equipment.WEAPON]
            if (task in FREMENNIK_TASKS && (weapon == null || !bot.itemTracker.contains(weapon) ||
                    !equipDef(weapon).meetsAllRequirements(bot))) return false
            if (task in FREMENNIK_TASKS) {
                val definition = WeaponDefinition.ALL.get(weapon!!).orElse(null) ?: return false
                when (purpose) {
                    BotGearPurpose.MAGIC -> {
                        val cast = loadout.spell ?: return false
                        if (definition.type != Weapon.STAFF || bot.spellbook != cast.spellbook ||
                            !BotCombatActionHandler.mayGainExperience(bot, SKILL_MAGIC) ||
                            Magic.spellCost(bot.magic.level, bot.inventory + bot.bank + bot.equipment,
                                { it in loadout.gear }, weapon, cast.level, cast.required) !is SpellCost.Castable) return false
                    }
                    BotGearPurpose.RANGED -> {
                        val ammo = loadout.gear[Equipment.AMMUNITION] ?: weapon
                        if (!bot.itemTracker.contains(ammo) ||
                            (definition.type !in CombatLoadout.thrown &&
                                AmmoDefinition.ALL.values.none { ammo in it.ammo && weapon in it.weapons })) return false
                        if (BotCombatActionHandler.allowedStyles(bot, definition.typeDef.styles).isEmpty()) return false
                    }
                    BotGearPurpose.MELEE -> if (definition.type in CombatLoadout.thrown ||
                        definition.type in setOf(Weapon.SHORTBOW, Weapon.LONGBOW, Weapon.CROSSBOW) ||
                        BotCombatActionHandler.allowedStyles(bot, definition.typeDef.styles).isEmpty()) return false
                    else -> return false
                }
            }
            if (Equipment.SHIELD in monsterEquipment(task, nativeRules) &&
                (weapon == null || equipDef(weapon).isTwoHanded)) return false
            if (task !in setOf(SlayerTaskType.TUROTH, SlayerTaskType.KURASK) ||
                nativeRules && !io.luna.Luna.settings().skills().slayerEquipmentNeeded()) return true
            return when (purpose) {
                BotGearPurpose.MELEE -> weapon == 4158
                BotGearPurpose.RANGED -> weapon != null && loadout.gear[Equipment.AMMUNITION] == 4160 &&
                    bot.itemTracker.contains(4160) && equipDef(4160).meetsAllRequirements(bot) &&
                    AmmoDefinition.ALL.values.any { 4160 in it.ammo && weapon in it.weapons }
                BotGearPurpose.MAGIC -> weapon == 4170 && loadout.spell?.spell == CombatSpell.MAGIC_DART &&
                    loadout.runes.all { (id, amount) -> bot.itemTracker.count(id) >= amount }
                else -> false
            }
        }

        /**
         * Selects a compatible owned assignment loadout through the ordinary gear resolver. Mirror shields restrict
         * weapons before scoring. Turoth and kurask sessions explicitly select their spear, broad arrows or native
         * Magic Dart staff and rune requirements. Salt demand is a standing stock target, independent of trip size.
         */
        internal fun slayerLoadout(bot: Bot, purpose: BotGearPurpose, task: SlayerTaskType?,
                                   requested: CombatSpell? = null, nativeRules: Boolean = false,
                                   trainingSkill: Int? = null): CombatLoadout? {
            if (nativeRules && task != null && bot.slayer.level < task.level) return null
            monsterEquipment(task, nativeRules).values.forEach { id ->
                if (nativeRules) return@forEach
                if (!bot.itemTracker.contains(id)) bot.preferences.addWantedItem(id, 3)
            }
            if (task == SlayerTaskType.ZYGOMITE) {
                if (!ownsFungicide(bot)) bot.preferences.addWantedItem(Zygomites.FULL_SPRAY, 3)
                if (bot.itemTracker.count(Zygomites.FUNGICIDE) < 10)
                    bot.preferences.addWantedItem(Zygomites.FUNGICIDE, 100)
            }
            monsterInventory(task, nativeRules).forEach { (id, _) ->
                if (nativeRules) return@forEach
                if (bot.itemTracker.count(id) < 50) bot.preferences.addWantedItem(id,
                    if (id in setOf(4161, 6696, Mogres.EXPLOSIVE)) 500 else 3)
            }
            return ownedSlayerLoadout(bot, purpose, task, requested, nativeRules, trainingSkill)
        }

        internal fun ownedSlayerLoadout(bot: Bot, purpose: BotGearPurpose, task: SlayerTaskType?,
                                       requested: CombatSpell? = null, nativeRules: Boolean = false,
                                       trainingSkill: Int? = null): CombatLoadout? {
            val restricted = task in setOf(SlayerTaskType.TUROTH, SlayerTaskType.KURASK) &&
                (!nativeRules || io.luna.Luna.settings().skills().slayerEquipmentNeeded())
            val dart = restricted && purpose == BotGearPurpose.MAGIC
            if (dart && requested != null && requested != CombatSpell.MAGIC_DART) return null
            val equipment = monsterEquipment(task, nativeRules) + if (dart) mapOf(Equipment.WEAPON to 4170) else emptyMap()
            val loadout = CombatLoadout.find(bot, purpose, if (dart) CombatSpell.MAGIC_DART else requested,
                requiredEquipment = equipment,
                requiredAmmo = 4160.takeIf { restricted && purpose == BotGearPurpose.RANGED },
                allowedWeapons = if (restricted && purpose == BotGearPurpose.MELEE) setOf(4158) else emptySet(),
                trainingSkill = trainingSkill,
                allowUnarmed = task == null && trainingSkill != null && purpose == BotGearPurpose.MELEE)
                ?: return null
            return loadout.takeIf { acceptsSlayerLoadout(bot, purpose, task, it, nativeRules) }
        }

        /**
         * Native off-task encounters retain unconditional Wyvern protection and obey configured Slayer-item rules.
         * Assignment preparation keeps its existing conservative kit policy.
         */
        internal fun monsterEquipment(task: SlayerTaskType?, nativeRules: Boolean = true): Map<Int, Int> =
            if (nativeRules && task != SlayerTaskType.SKELETAL_WYVERN &&
                !io.luna.Luna.settings().skills().slayerEquipmentNeeded()) emptyMap() else requiredSlayerEquipment(task)

        internal fun monsterInventory(task: SlayerTaskType?, nativeRules: Boolean = true): Map<Int, Int> =
            if (nativeRules && !io.luna.Luna.settings().skills().slayerEquipmentNeeded()) emptyMap()
            else requiredSlayerInventory(task)

        /**
         * A charged spray, or an empty spray and refill, must exist in accessible owned stock.
         */
        private fun ownsFungicide(bot: Bot): Boolean {
            val stock = bot.inventory + bot.bank
            return stock.any { it != null && Zygomites.charges(it.id) > 0 } ||
                stock.any { it?.id == Zygomites.EMPTY_SPRAY } && stock.any { it?.id == Zygomites.FUNGICIDE }
        }

        /**
         * Shares carried-tool prerequisites between factory admission and the live inventory lifecycle.
         */
        internal fun requiredSlayerInventory(task: SlayerTaskType?): Map<Int, Int> =
            task?.let { SLAYER_INVENTORY[it] }.orEmpty()

        /**
         * Camps that require an equipped anti-dragon shield before fighting.
         */
        val DRAGON_ZONES = setOf(
            SubZone.GREEN_DRAGONS,
            SubZone.TAVERLY_DUNGEON_BLUE_DRAGONS,
            SubZone.EVIL_CHICKEN_ADULT_DRAGONS,
            SubZone.BRIMHAVEN_RED,
            SubZone.BRIMHAVEN_METAL,
            SubZone.KBD_LAIR
        )

        /**
         * Green dragons allow shield-equipped mages to use terrain safespots.
         */
        internal fun supportsDragonCampPurpose(zone: SubZone, purpose: BotGearPurpose): Boolean =
            purpose == BotGearPurpose.MELEE || zone == SubZone.GREEN_DRAGONS && purpose == BotGearPurpose.MAGIC

        /** Per-zone NPC restrictions must survive script persistence. */
        open class NpcCombatData : ZonedBotScriptData() {
            /** Exact NPC names accepted for deliberate target selection in each saved camp. */
            var names: SetMultimap<SubZone, String> = ImmutableSetMultimap.of()

            /** Legacy sessions default to melee; new sessions retain their discipline and spell. */
            var purpose: BotGearPurpose = BotGearPurpose.MELEE
            /** Optional elemental autocast spell; absent in older melee sessions. */
            var spell: CombatSpell? = null

            /**
             * Magic skill sessions retain their attack restriction across logout and interruption.
             */
            var magicOnly: Boolean = false

            /**
             * Optional native Slayer restriction; absent from legacy ordinary combat sessions.
             */
            var slayerTask: SlayerTaskType? = null
            /**
             * Master that assigned the saved task, used to reject a changed assignment on restoration.
             */
            var slayerMaster: SlayerMaster? = null
            var groupBoss = false

            /**
             * Independent native monster capability never creates or binds a Slayer assignment.
             */
            var monsterRequirement: SlayerTaskType? = null
            var exactSlayerCamp = false
            var plannedRangedRounds = 0
            var rangedCrystalInUse = false
            var rangedCrystalExhausted = false
            var cannonDisabledForVisit = false

            override fun load(data: JsonObject) {
                super.load(data)
                slayerTask = data.get("slayerTask")?.takeUnless { it.isJsonNull }?.asString?.let(SlayerTaskType::valueOf)
                slayerMaster = data.get("slayerMaster")?.takeUnless { it.isJsonNull }?.asString?.let(SlayerMaster::valueOf)
                monsterRequirement = data.get("monsterRequirement")?.takeUnless { it.isJsonNull }?.asString?.let(SlayerTaskType::valueOf)
                purpose = data.get("purpose")?.asString?.let(BotGearPurpose::valueOf) ?: BotGearPurpose.MELEE
                spell = data.get("spell")?.takeUnless { it.isJsonNull }?.asString?.let(CombatSpell::valueOf)
                magicOnly = data.get("magicOnly")?.asBoolean ?: false
                groupBoss = data.get("groupBoss")?.asBoolean ?: false
                exactSlayerCamp = data.get("exactSlayerCamp")?.asBoolean ?: false
                plannedRangedRounds = data.get("plannedRangedRounds")?.asInt?.coerceAtLeast(0) ?: 0
                rangedCrystalInUse = data.get("rangedCrystalInUse")?.asBoolean ?: false
                rangedCrystalExhausted = data.get("rangedCrystalExhausted")?.asBoolean ?: false
                cannonDisabledForVisit = data.get("cannonDisabledForVisit")?.asBoolean ?: false
                val builder = ImmutableSetMultimap.builder<SubZone, String>()
                val savedNames = data.get("names")?.takeUnless { it.isJsonNull }?.asJsonObject
                savedNames?.entrySet()?.forEach { (zoneName, npcs) ->
                    val zone = SubZone.fromSavedName(zoneName) ?: return@forEach
                    val targets = npcs.asJsonArray.map { it.asString }.toSet()
                    // Older ordinary outings saved cows alongside the hobgoblins here.
                    if (zone == SubZone.CRAFTING_GUILD_COW_FIELD && slayerTask == null &&
                        targets == setOf("Cow", "Cow calf", "Hobgoblin")) {
                        builder.put(zone, "Hobgoblin")
                    } else {
                        builder.putAll(zone, targets)
                    }
                }
                names = builder.build()
            }

            override fun save(data: JsonObject) {
                super.save(data)
                slayerTask?.let { data.addProperty("slayerTask", it.name) }
                slayerMaster?.let { data.addProperty("slayerMaster", it.name) }
                monsterRequirement?.let { data.addProperty("monsterRequirement", it.name) }
                data.addProperty("purpose", purpose.name)
                spell?.let { data.addProperty("spell", it.name) }
                if (magicOnly) data.addProperty("magicOnly", true)
                if (groupBoss) data.addProperty("groupBoss", true)
                if (exactSlayerCamp) data.addProperty("exactSlayerCamp", true)
                if (plannedRangedRounds > 0) data.addProperty("plannedRangedRounds", plannedRangedRounds)
                if (rangedCrystalInUse) data.addProperty("rangedCrystalInUse", true)
                if (rangedCrystalExhausted) data.addProperty("rangedCrystalExhausted", true)
                if (cannonDisabledForVisit) data.addProperty("cannonDisabledForVisit", true)
                val savedNames = JsonObject()
                names.asMap().forEach { (zone, npcs) ->
                    savedNames.add(zone.name, GsonUtils.toJsonTree(npcs))
                }
                data.add("names", savedNames)
            }
        }

        val ALL_LOOT_ITEMS = lazyVal { // and if cache value > 10_000
            val items =
                HashSet<Int>() // todo optional filter if high level and intelligent and only want higher resources
            items += BarType.ID_TO_BAR.keys
            items += Ore.ITEM_MAP.keys
            items += Tree.ALL.keys
            items += Herb.UNID_TO_HERB.keys
            items += SmithingTable.ID_TO_ITEM.values.filter { it.barType.level >= BarType.MITHRIL.level }
                .map { it.item.id }
            items += 4151 // Abyssal whip.
            items += Staff.ID_TO_STAFF.keys
            items += Fish.entries.map { it.id }
            items += BotGearSelector.ALL_GEAR.value.values().map { it.id }

            // Should always be last -- maps all noted variants.
            items += items.filter { itemDef(it).notedId.isPresent }.map { itemDef(it).notedId.asInt }
            items
        }

    }

    // Retain the base-data constructor so existing persisted scripts still load.
    constructor(bot: Bot, data: ZonedBotScriptData) : this(bot, data.duration, data.zones,
                                                           (data as? NpcCombatData)?.names ?: ImmutableSetMultimap.of(),
                                                           (data as? NpcCombatData)?.purpose ?: BotGearPurpose.MELEE,
                                                           (data as? NpcCombatData)?.spell,
                                                           (data as? NpcCombatData)?.slayerTask,
                                                           (data as? NpcCombatData)?.slayerMaster,
                                                           (data as? NpcCombatData)?.magicOnly ?: false,
                                                           (data as? NpcCombatData)?.monsterRequirement,
                                                            (data as? NpcCombatData)?.groupBoss ?: false,
                                                            (data as? NpcCombatData)?.exactSlayerCamp ?: false) {
        plannedRangedRounds = (data as? NpcCombatData)?.plannedRangedRounds ?: 0
        rangedCrystalInUse = (data as? NpcCombatData)?.rangedCrystalInUse ?: false
        rangedCrystalExhausted = (data as? NpcCombatData)?.rangedCrystalExhausted ?: false
        cannonDisabledForVisit = (data as? NpcCombatData)?.cannonDisabledForVisit ?: false
    }

    /**
     * Runtime identity rejects a replaced task even when its type and master happen to match.
     * Restored scripts bind to the independently persisted native assignment and validate its metadata.
     */
    private val assignment = if (slayerTask == null) null else bot.activeSlayerTask

    /**
     * Checks live assignment state without awarding credit or altering the native task.
     */
    internal fun assignmentActive(): Boolean = slayerTask == null ||
        (assignment != null && bot.activeSlayerTask === assignment && assignment.task == slayerTask &&
            assignment.assignee == slayerMaster && assignment.remaining > 0 && bot.slayer.level >= slayerTask.level)

    private fun assignmentCompleted(): Boolean = assignment?.remaining == 0 && bot.activeSlayerTask == null

    /**
     * Queues a pickup pass for the next safe point after native death processing awards the kill.
     */
    internal fun creditedKill(npc: Npc) {
        campBehavior.creditedKill(npc)
        creditedLootPending = true
        if (bossTarget?.bossNpcNames?.any { it.equals(npc.def().name, ignoreCase = true) } == true)
            creditedBossAmmoPending = true
    }

    /**
     * Keeps task NPC IDs authoritative even when several monsters share a camp or display name.
     */
    internal fun acceptsAssignment(npc: Npc): Boolean = assignmentActive() &&
        (slayerTask == null || assignmentNpcId(npc) in slayerTask.npcs) &&
        (monsterRequirement == null || bot.slayer.level >= monsterRequirement.level &&
            assignmentNpcId(npc) in monsterRequirement.npcs)

    /**
     * Maps only native dormant forms to the task's actual kill identity.
     */
    private fun assignmentNpcId(npc: Npc): Int = Zygomites.FORMS[npc.id]
        ?: MorttonShades.FORMS[npc.id]
        ?: if (npc.id == WallBeasts.DORMANT) WallBeasts.ACTIVE else npc.id

    /**
     * Eats and prays the way a player watching their hitpoints and prayer would; the Kalphite Queen trip keeps its own
     * supply and prayer rules.
     */
    protected val tactics = PvmTactics(bot)

    /** Selected owned gear; resumed sessions validate their actual equipment before attacking. */
    private var loadout: CombatLoadout? = null
    private val magicSupplies = MagicSupplyPreparation(bot)
    /** Style selection happens after gear is equipped, and is retained until the next bank visit. */
    private var combatConfigured = false

    /** The melee skill the bot was aiming for when its style was chosen, so a new aim chooses again. */
    private var styledForAim: Int? = null

    private val magicTactics = BotCombatMagic(bot, handler)
    private var ibanRechargeQueued = false

    /**
     * Temporary positioning state is rebuilt after banking or restoration and never persisted as a trusted spot.
     */
    val safespotCombat = NpcSafespotCombat(bot) {
        isRunning() && !isPaused() && !forceBanking && activeZone != null
    }

    /**
     * Saved assignment metadata selects the same protection after restoration; equipped items are checked live.
     */
    private val requiredSlayerGear get() = monsterEquipment(encounterTask, nativeMonsterRules)

    /**
     * Native finishing tools must remain carried, including after inventory deposits or saved-session restoration.
     */
    private val requiredSlayerItems get() = monsterInventory(encounterTask, nativeMonsterRules)

    private val needsAntipoison: Boolean
        get() = slayerTask in POISONOUS_TASKS || toolReadyZones.any { it in POISONOUS_CAMPS }

    /**
     * Access equipment is retained through initial gearing, bank deposits and saved-session restoration.
     */
    private var requiredCampGear = campGear()

    private fun campGear(): Map<Int, Int> = buildMap {
        if (SubZone.TROLLHEIM_MOUNTAIN_TROLLS in toolReadyZones) put(Equipment.BOOTS, 3105)
        if (toolReadyZones.any(::needsSpinyHelmet)) put(Equipment.HEAD, WallBeasts.HELMET)
    }

    private val queenTrip: Boolean get() = SubZone.KALPHITE_QUEEN in originalZones

    /**
     * Mole outings keep their owned light and digging tool through every bank visit and restored session.
     */
    private val moleTrip: Boolean get() = SubZone.GIANT_MOLE_LAIR in originalZones

    /**
     * Prepares dragon protection for the entire candidate set, before a work zone is selected.
     */
    private val dragonTrip: Boolean get() = toolReadyZones.any { it in DRAGON_ZONES }

    /**
     * Every swamp-cave assignment keeps an enclosed lit source through bank deposits and restoration.
     */
    private val darkCaveTrip: Boolean get() = toolReadyZones.any { it in DARK_CAVE_ZONES }
    private val needsAntifire: Boolean get() = toolReadyZones.any { it in ANTIFIRE_REQUIRED_CAMPS }

    private val chaosTrip: Boolean get() = SubZone.CHAOS_ELEMENTAL_WILDERNESS in originalZones

    /**
     * A native Madness disarm is observed before scheduling the same one-to-six-tick personality reaction as PK
     * switches. Only the session's actual inventory gear can be restored; missing supplies retain ordinary banking.
     */
    private var chaosGearReactionAt: Long? = null

    /**
     * Optional cannon supplies are selected once at each bank visit and never manufactured by this session.
     */
    private var cannonPrepared = false

    /**
     * The bot's death count when it last looked over its gear after a death ([checkGearAfterDeath]).
     */
    private var gearCheckedAtDeaths = -1L
    private val trainingStyleSkill: Int?
        get() = trainingGoal?.takeIf {
            it == SKILL_ATTACK || it == SKILL_STRENGTH || it == SKILL_DEFENCE || it == SKILL_RANGED
        }

    private val allowsCannon: Boolean
        get() = !cannonDisabledForVisit && !queenTrip && !ownedCombatSuppliesOnly && !magicOnly && slayerTask == null &&
            (trainingStyleSkill == null || cannonRangedTraining)

    private val cannonRangedTraining: Boolean
        get() = purpose == BotGearPurpose.RANGED && (trainingGoal == -1 || trainingGoal == SKILL_RANGED) &&
            BotCombatActionHandler.wantsToTrain(bot, SKILL_RANGED)

    private val fullRangedVisit: Boolean
        get() = purpose == BotGearPurpose.RANGED && bossTarget == null && encounterTask == null &&
            slayerTask == null && !ownedCombatSuppliesOnly &&
            (trainingGoal == null || trainingGoal == -1 || trainingGoal == SKILL_RANGED) &&
            BotCombatActionHandler.wantsToTrain(bot, SKILL_RANGED)

    /**
     * Ordinary camps, where bots chat and leave when other players crowd them out. A boss lair is crowded on
     * purpose when a party fights there, so no boss trip counts.
     */
    private val socialCamp: Boolean get() = !queenTrip && !chaosTrip && bossTarget == null &&
        activeZone != null && activeZone !in DRAGON_ZONES

    internal val campBehavior = CombatCampBehavior(this) { canAttack(it) }

    /**
     * Ordinary assignment trips carry an enchanted gem. Boss trips keep their inventory for the fight.
     */
    private val gemTrip: Boolean get() = slayerTask != null && bossTarget == null

    /**
     * The tick of this session's next enchanted gem check, or -1 until the bot has looted its first kill.
     */
    private var nextGemCheck = -1L

    override fun canSocialize(): Boolean = canTalkWhileWorking()

    override fun canTalkWhileWorking(): Boolean = socialCamp && isRunning() && !forceBanking && combatConfigured &&
        activeZone!!.area.contains(bot) && isActionSafe() &&
        bot.healthPercent > maxOf(50.0, 75.0 * (1.0 - bot.personality.confidence * 0.75)) &&
        bot.combat.target !is Player && (!bot.combat.inCombat() || bot.combat.lastCombatWith is Npc)

    override fun shouldLeaveTargetZone(): Boolean = socialCamp && campBehavior.shouldLeave()

    override fun retryCandidates(): List<SubZone> = toolReadyZones

    private val rangedCampTraining: Boolean
        get() = cannonRangedTraining && fullRangedVisit

    override fun placeQuality(zone: SubZone): Double {
        if (!rangedCampTraining) return super.placeQuality(zone)
        val selected = loadout ?: return super.placeQuality(zone)
        val targets = if (zone in RockCrabBotScript.CAMPS) listOf(RockCrabBotScript.NAME) else names[zone]
        return BotCombatGearScore.rangedCamp(bot, selected, targets).takeIf { it > 0.0 }
            ?: java.lang.Double.MIN_NORMAL
    }

    override fun selectWorkZone(): SubZone? {
        if (cannonRangedTraining && cannonPrepared) {
            zones.firstOrNull { it in CannonBotSupport.camps && it.entryBlocker(bot) == null }?.let { return it }
        }
        val preferred = (if (rangedCampTraining) zones.firstOrNull() else super.selectWorkZone()) ?: return null
        if (preferred !in CombatCoordinator.hillGiantCamps) return preferred
        // The session's shuffled order spreads arrivals even when several camps are empty.
        val camps = zones.filter { it in CombatCoordinator.hillGiantCamps && it.entryBlocker(bot) == null }
        if (camps.size < 2) return camps.firstOrNull() ?: preferred
        return camps.minByOrNull { camp ->
            val area = camp.area
            bot.world.locator.findPlayers(area.centerPosition, area.tileRadius) {
                it !== bot && it.isAlive && it.position in area
            }.size
        }
    }

    // Combat uses actual competition and progress, rather than the shared twenty-player fallback.
    override fun shouldLeaveCrowdedZone(visiblePlayers: Int): Boolean = false

    override fun orderTargets(options: MutableList<Npc>) {
        if (socialCamp) campBehavior.order(options) else super.orderTargets(options)
    }

    override suspend fun equipment(): BotGearLocator = BotGearLocator(bot, loadout!!.gear, clearUnselected = true)

    override suspend fun onEquipmentFailed(equipmentLocator: BotGearLocator) {
        stop()
    }

    override suspend fun onInit(resumed: Boolean): Boolean {
        if (!trainingPurposeNeeded()) return false
        // Gear selection and banking can suspend waiting for combat to end. Keep the normal
        // combat response available until this script is ready to handle an actual engagement.
        bot.reflex.isDisableCombatReflex = false
        if (magicOnly) {
            bot.combat.target = null
            bot.combat.autoRetaliateTarget = null
            bot.combat.setFirstAttack(null)
            clearMagic()
            if (purpose != BotGearPurpose.MAGIC || bot.preferences.isSkiller ||
                !BotCombatActionHandler.mayGainExperience(bot, SKILL_MAGIC)) return false
        }
        if (!assignmentActive()) return false
        if (resumed && diedSinceReady) checkGearAfterDeath()
        if (exactSlayerCamp && (slayerCamp == null || monsterRequirement != slayerCamp.encounter ||
                CombatCoordinator.combatReadiness(bot, purpose) < slayerCamp.minimum ||
                slayerCamp.projectileOnly && purpose == BotGearPurpose.MELEE)) return false
        if (monsterRequirement != null && bot.slayer.level < monsterRequirement.level) return false
        if (!cannonPrepared && !CannonBotSupport.recover(bot)) return false
        if(bot.personality.type == PersonalityTemplateType.SKILLER) {
            // Skillers do not engage in combat.
            handler.combat.fleeCombat()
            return false
        }

        bot.sendVarp(PersistentVarp.AUTO_RETALIATE, 1)

        val boss = bossTarget
        if (boss != null && !BossReadiness.levelsReady(bot, boss, groupBoss, purpose)) return false
        if (!dropToolless()) return false
        if (dragonTrip && (!bot.itemTracker.contains(1540) ||
                toolReadyZones.any { it in DRAGON_ZONES && !supportsDragonCampPurpose(it, purpose) })) return false

        if (purpose == BotGearPurpose.MAGIC) {
            if (usesOrdinaryMagicPolicy()) {
                var planned = ordinaryMagicLoadout()
                if (planned == null) {
                    if (!magicSupplies.obtain(mapOf(1381 to 1))) return failedMagicPreparation()
                    planned = ordinaryMagicLoadout() ?: return failedMagicPreparation()
                }
                loadout = planned
                spell = planned.spell?.spell ?: return false
            }
            val spellbook = spell?.def?.spellbook ?: bot.spellbook
            if (!handler.combat.switchSpellbook(spellbook)) return false
            if (slayerTask == null && !prepareMagicSupplies()) return failedMagicPreparation()
        }
        val wornCrystal = bot.equipment.weapon?.id?.takeIf {
            AmmoDefinition.NO_AMMO_WEAPONS[it]?.type == AmmoType.CRYSTAL_ARROW
        }
        val preparedRanged = if (fullRangedVisit && resumed && rangedCrystalInUse && !rangedCrystalExhausted &&
            wornCrystal != null)
            CombatLoadout.find(bot, purpose, trainingSkill = trainingStyleSkill, allowedWeapons = setOf(wornCrystal))
                ?: return false
        else if (fullRangedVisit && (!resumed || rangedCrystalExhausted))
            RangedTrainingPlan.stocked(bot, duration, allowCrystal = !rangedCrystalExhausted) ?: return false else null
        if (preparedRanged == null && purpose == BotGearPurpose.RANGED && boss == null &&
            encounterTask == null && !ownedCombatSuppliesOnly &&
            CombatLoadout.find(bot, purpose, trainingSkill = trainingStyleSkill) == null) {
            BotAimCombat.rememberRangedShortage(bot, trainingGoal != null)
            val ammunition = BotAimCombat.obtainableRangedAmmo(bot, trainingStyleSkill)
                ?: CombatLoadout.missingAmmunition(bot, trainingStyleSkill) ?: return false
            handler.shop.obtainWantedItems(mapOf(ammunition to 100))
            if (isPaused() || isTerminated()) return false
            if (CombatLoadout.find(bot, purpose, trainingSkill = trainingStyleSkill) == null) {
                bot.memory.diary.supplyFailure(SKILL_RANGED)
                return false
            }
        }
        if (boss != null && BossTripSupplies.supports(boss) && !bossSuppliesPrepared) {
            if (!stockBossSupplies(boss)) return false
            bossSuppliesPrepared = true
        }
        loadout = (preparedRanged ?: boss?.let { BossReadiness.loadout(bot, it, groupBoss, purpose) }
            ?: if (boss == null) {
                if (purpose == BotGearPurpose.MAGIC && usesOrdinaryMagicPolicy()) loadout
                else slayerLoadout(bot, purpose, encounterTask, spell, nativeMonsterRules, trainingStyleSkill)
            } else null) ?: return false
        if (!resumed && boss != null && !BossReadiness.ready(bot, boss, groupBoss, purpose)) return false
        if (darkCaveTrip && !GiantMoleTrip.lightOwned(bot)) {
            BotLightSources.want(bot)
            return false
        }
        if (toolReadyZones.any { zone -> boss?.zone != zone && !campSuppliesOwned(bot, zone) }) return false
        requiredCampGear.forEach { (slot, id) -> loadout!!.gear[slot] = id }
        if (loadout!!.gear[Equipment.SHIELD] != null) {
            val weapon = loadout!!.gear[Equipment.WEAPON] ?: return false
            if (equipDef(weapon).isTwoHanded) return false
        }
        if (queenTrip && (originalZones.size != 1 || purpose != BotGearPurpose.MELEE ||
                !KalphiteQueenTrip.levelsReady(bot, groupBoss) || !KalphiteQueenTrip.gearReady(loadout!!.gear) ||
                (!resumed && !KalphiteQueenTrip.ready(bot, loadout!!, groupBoss)))) return false
        if (moleTrip && (originalZones.size != 1 || !GiantMoleTrip.suppliesOwned(bot) ||
                (!resumed && !GiantMoleTrip.ready(bot, groupBoss)))) return false
        if (chaosTrip && (originalZones.size != 1 || !resumed && !ChaosElementalTrip.ready(bot, groupBoss))) return false
        if (dragonTrip) {
            val weapon = loadout!!.gear[Equipment.WEAPON] ?: return false
            if (equipDef(weapon).isTwoHanded || !bot.itemTracker.contains(1540)) return false
            loadout!!.gear[Equipment.SHIELD] = 1540
        }
        spell = loadout!!.spell?.spell
        if (purpose == BotGearPurpose.RANGED && plannedRangedRounds == 0 && loadout!!.rangedAmmunition != null) {
            loadout!!.gear[Equipment.WEAPON]?.let { plannedRangedRounds = rangedRoundTarget(it) }
        }
        if (resumed) {
            readyRangedAmmo()
            if (!configureCombat()) bankToPrepare("combat isn't set up after resuming")
        }
        if (preparedRanged != null) RangedTrainingPlan.started(bot)
        return true
    }

    /**
     * Drops the candidate zones that need a travel tool ([travelTools]) the bot owns nowhere, bank included, and has
     * the bot want one of each such tool. The want is kept over logout, so that the bot's errands get the tool before a
     * later session, whose candidates then include those zones again. This session carries on in the zones left.
     *
     * @return Whether a candidate zone is left.
     */
    private fun dropToolless(): Boolean {
        val dropped = ArrayList<SubZone>()
        val tools = LinkedHashSet<Int>()
        for (zone in toolReadyZones) {
            val missing = missingTravelTools(bot, zone, want = true)
            if (missing.isEmpty()) continue
            dropped += zone
            tools += missing
        }
        if (dropped.isEmpty()) return zones.isNotEmpty()
        toolReadyZones = toolReadyZones.filterNot { it in dropped }
        requiredCampGear = campGear()
        zones.removeAll(dropped)
        bot.log("Dropping candidate zones that need a tool the bot owns nowhere. zones=$dropped, " +
            "wanted=${tools.joinToString { itemName(it) }}, remainingCandidates=${zones.size}")
        return zones.isNotEmpty()
    }


    override suspend fun finish() {
        if (!isPaused()) outingMembership?.let { BossOutings.cancel(it) }
        safespotCombat.release()
        campBehavior.close()
        bot.reflex.isDisableCombatReflex = false
        tactics.stopAttending()
        if (magicOnly) {
            bot.combat.target = null
            bot.combat.autoRetaliateTarget = null
            bot.combat.setFirstAttack(null)
            clearMagic()
        }
        if (queenTrip && !bot.combat.inCombat()) bot.combat.prayers.deactivateAll()
        // A pause hands the fight to another script, which looks after the prayers from there.
        if (!queenTrip && !isPaused()) tactics.leaveFight()
        // Keep the spell through a pause, so the combat reflex can finish the fight with it.
        if (!isPaused()) {
            clearMagic()
        }
        if (coroutineContext.isActive) CannonBotSupport.recover(bot)
    }

    override suspend fun beforeLeavingZone(): Boolean {
        collectCreditedLoot()
        safespotCombat.release()
        bot.combat.target = null
        if (!CannonBotSupport.recover(bot)) return false
        campBehavior.leave()
        return true
    }

    override suspend fun find(searchBase: Position, searchRadius: Int): MutableCollection<Npc> {
        attend()
        if (!prepareCombat()) return mutableListOf()
        val opponent = bot.combat.lastCombatWith
        if (bot.combat.inCombat() && opponent is Npc && prefersCurrentOpponent(opponent)) {
            return opponent.takeIf { acceptsAssignment(it) }
                ?.let { mutableListOf(it) } ?: mutableListOf()
        }
        val options = world.locator.findNpcs(searchBase, searchRadius, true) {
            (activeZone?.let { zone -> campSpawn(zone, it) } != false) && canAttack(it) &&
                (slayerTask == SlayerTaskType.ZYGOMITE && it.id in Zygomites.FORMS ||
                slayerTask == SlayerTaskType.WALL_BEAST && it.id == WallBeasts.DORMANT || it.combat.isAttackable)
                    && bot.combat.checkMultiCombat(it)
                     // Bridged ground, such as the south of the Mole's lair, can be walked on but is flagged as blocked.
                     && (bossTarget != null || slayerCamp?.projectileOnly == true || it.id == WallBeasts.DORMANT ||
                         !ctx.cache.mapIndexTable.getTile(it.position).isBlocked)
        }

        return options
    }

    override fun wildernessNotingItems(): Set<Int> = handler.banking.wildernessLootIds() -
        requiredSlayerItems.keys - travelTools(bot, originalZones).map { it.id }

    override suspend fun onBankRequestedTargeting(initial: Boolean): Boolean {
        safespotCombat.release()
        campBehavior.close()
        bot.reflex.isDisableCombatReflex = false
        if (!queenTrip) tactics.leaveFight()
        combatConfigured = false
        bot.combat.target = null
        clearMagic()
        if (CannonBotSupport.needsRecovery(bot) && bot.emotions.isNervousAboutHp && bot.combat.inCombat()) {
            handler.banking.travelToNearestBank()
            return false
        }
        val hurt = bot.emotions.isNervousAboutHp
        if (CannonBotSupport.recover(bot)) return true
        // A hurt bot eats before it goes back for the cannon. Any other failure would hold the trip back for good.
        if (!initial && !hurt && !isPaused() && !isTerminated()) bankAttemptFailed()
        return false
    }

    /**
     * Gets what the trip may have to buy before the kit is topped up: a later boss visit's supplies, cannon hardware
     * and cannonballs, and a staff and runes for magic. Buying leaves the bank, and the bot comes back to the trip's
     * bank and puts its inventory away as the trip did ([reopenBank]). Then records what the settled loadout uses up
     * ([recordSupplies]). A ranged bot left with no ammunition to fight with ends the session here, and wants its
     * ammunition as the kit's top-up would have ([BotCombatKit.ammunition]).
     */
    override suspend fun beforeKitTopUp(initial: Boolean): Boolean {
        val boss = bossTarget
        if (!initial && boss != null && BossTripSupplies.supports(boss) &&
            !BossReadiness.ready(bot, boss, groupBoss, purpose)) {
            if (!stockBossSupplies(boss) || (!bot.bank.isOpen && !reopenBank())) {
                if (!isPaused()) stop()
                return false
            }
            loadout = BossReadiness.loadout(bot, boss, groupBoss, purpose)
        }
        if (allowsCannon && cannonRangedTraining && toolReadyZones.any { it in CannonBotSupport.camps }) {
            val cost = BuyCannonBotScript.trainingHardwareCost(bot)
            if (cost != null && (initial || cost == 0) && CannonAmmoSupply.supplyTraining(bot, cost) && cost > 0) {
                BuyCannonBotScript.buyForTraining(bot)
            }
            if (!bot.bank.isOpen && !reopenBank()) {
                stop()
                return false
            }
        } else if (allowsCannon && CannonBotSupport.canPrepare(bot, toolReadyZones, purpose) &&
            bot.totalItemAmount(DwarfMulticannon.CANNONBALL) < DwarfMulticannon.MAX_AMMO) {
            CannonAmmoSupply.restock(bot, CannonBotSupport.ammoTarget(bot))
        }

        if (purpose == BotGearPurpose.MAGIC && slayerTask == null) {
            if (!prepareMagicSupplies()) {
                if (!isPaused()) stop()
                return false
            }
            if (!bot.bank.isOpen && !reopenBank()) { stop(); return false }
            handler.banking.clickBankingMode(false)
        }
        if (purpose == BotGearPurpose.RANGED && encounterTask == null &&
            boss == null && !ownedCombatSuppliesOnly && !refreshRangedKit()) {
            if (!isPaused()) {
                val ammo = ammoSupply()
                if (ammo != null && ammo.isShort(bot) && !ammo.bankCovers(bot)) onBankCantHelp(ammo)
                else stop()
            }
            return false
        }
        loadout?.let(::recordSupplies)
        return true
    }

    /**
     * Records the runes of 28 casts and 100 rounds of ranged ammunition as supplies to trade for, and the rounds as
     * training supplies when the bot trains. Before the kit is topped up, so a visit that ends at the bank for a
     * missing supply still records them.
     */
    private fun recordSupplies(selected: CombatLoadout) {
        BotTradeIntentions.recordSupplies(bot,
            selected.runes.map { (id, amount) -> Item(id, amount * 28) }, stockTarget = 1_000)
        val ammo = selected.rangedAmmunition?.takeIf { purpose == BotGearPurpose.RANGED } ?: return
        val target = selected.gear[Equipment.WEAPON]?.let(::rangedRoundTarget) ?: return
        if (plannedRangedRounds == 0) plannedRangedRounds = target
        if (fullRangedVisit) {
            val weapon = selected.gear[Equipment.WEAPON] ?: return
            BotTrainingSupplies.rememberRangedSession(bot, if (weapon == ammo) mapOf(ammo to target)
                else mapOf(weapon to 1, ammo to target))
            return
        }
        val rounds = listOf(Item(ammo, target))
        BotTradeIntentions.recordSupplies(bot, rounds, stockTarget = target * 2)
        if (trainingGoal != null) BotTrainingSupplies.remember(bot, SKILL_RANGED, rounds)
    }

    override suspend fun onBankOpen(initial: Boolean) {
        val boss = bossTarget
        val selected = loadout ?: return
        if (slayerTask == SlayerTaskType.ZYGOMITE && !collectFungicide()) {
            stop()
            return
        }
        if (moleTrip && !GiantMoleTrip.collect(bot)) {
            stop()
            return
        }
        if (darkCaveTrip && !GiantMoleTrip.collectLight(bot)) {
            stop()
            return
        }
        val selectedWeapon = selected.gear[Equipment.WEAPON]
        val weapon = bankWeapon(selected)
        selected.gear[Equipment.WEAPON] = weapon
        val selectedAmmo = selected.rangedAmmunition.takeIf { purpose == BotGearPurpose.RANGED }
        val thrown = selectedAmmo != null && selectedAmmo == selectedWeapon
        val ammo = if (thrown) weapon else selectedAmmo
        if (purpose == BotGearPurpose.MAGIC && !usesOrdinaryMagicPolicy()) {
            for ((id, amount) in BotCombatMagic.optionalRuneStock(bot, selected.gear[Equipment.WEAPON], selected.gear)) {
                if (id !in bot.inventory && bot.inventory.computeRemainingSize() <= 20) continue
                val missing = amount - bot.inventory.computeAmountForId(id)
                if (missing > 0 && id in bot.bank) handler.banking.withdraw(Item(id, missing))
            }
        }
        if (dragonTrip && !handler.potions.withdrawAntifire() && needsAntifire && !bot.status.isAntiFire()) {
            stop()
            return
        }
        val foodTarget = bossTarget
        if (ownedCombatSuppliesOnly) {
            if (!withdrawBoundedFood()) { stop(); return }
        } else if (foodTarget != null) {
            if (!BossFood.withdraw(bot, foodTarget, groupBoss)) {
                bot.log("Owned boss food could not meet this trip's healing budget.")
                stop()
                return
            }
        } else if (SubZone.MORTTON_SURFACE in zones) {
            if (!MorttonSlayerSupplies.withdraw(bot)) {
                MorttonSlayerSupplies.requestFood(bot)
                bot.log("Mort'ton food could not meet the trip's healing budget.")
                stop()
                return
            }
        } else {
            val stocked = tripFood()?.fetch(bot, handler) { !isPaused() && !isTerminated() }
            if (stocked == false && toolReadyZones.any { it in STRONG_FOOD_ZONES }) {
                stop()
                return
            }
            if (!handler.inventory.hasAnyFood() && tactics.needsFood()) {
                // Without food it would turn back for the bank as soon as it arrived.
                bot.log("No food in the bank and too hurt to fight without it. Ending this session.")
                stop()
                return
            }
        }
        cannonPrepared = allowsCannon && CannonBotSupport.prepare(bot, toolReadyZones, purpose, cannonRangedTraining)
        if (!wieldAtBank(weapon, ammo, thrown) ||
            (slayerTask == SlayerTaskType.ZYGOMITE && !refillFungicide()) || !configureCombat()) {
            stop()
            return
        }
        if (queenTrip && !KalphiteQueenTrip.equipped(bot)) {
            stop()
            return
        }
        if (!queenTrip && !ownedCombatSuppliesOnly) prepareTripPotions()
        if (gemTrip && bot.bank.isOpen && bot.inventory.computeRemainingSize() > 0 &&
            EnchantedGem.ID !in bot.inventory && EnchantedGem.ID in bot.bank) {
            handler.banking.withdrawUnnoted(Item(EnchantedGem.ID))
        }
        if (groupBoss && boss != null && outingMembership == null && !isPaused() && !isTerminated()) {
            outingMembership = BossOutings.joinOrCreate(bot, boss, BossRecruitment.meetingBank(bot, boss))
            if (outingMembership == null) stop()
        }
    }

    private suspend fun stockBossSupplies(boss: BossTarget): Boolean {
        if (!BossReadiness.ready(bot, boss, groupBoss, purpose)) {
            if (!BossReadiness.levelsReady(bot, boss, groupBoss, purpose)) return false
            val supplies = bossSupplies ?: BossTripSupplies(bot).also { bossSupplies = it }
            supplies.prepare(boss, groupBoss, purpose) { !isPaused() && !isTerminated() }
        }
        val ready = BossReadiness.ready(bot, boss, groupBoss, purpose)
        if (ready) bossSupplies = null
        else if (!isPaused()) bot.log("Boss supplies unavailable for ${boss.zone}.")
        return ready
    }

    /**
     * Uses the next camp and real equipped outfit to forecast one outing after its essential kit is packed.
     */
    private suspend fun prepareTripPotions() {
        val camp = activeZone ?: toolReadyZones.firstOrNull()
        val target = camp?.let { zone ->
            world.locator.findNpcs(zone.inside, zone.area.tileRadius, true) { npc ->
                campSpawn(zone, npc) && npc.isAlive && (names[zone].let { it.isEmpty() || npc.def().name in it }) &&
                    (exclusiveNpcIds?.contains(npc.id) != false)
            }.firstOrNull()
        }
        val carriedFood = bot.inventory.filterNotNull().mapNotNull { item ->
            val food = Food.ID_TO_FOOD[item.id] ?: return@mapNotNull null
            if (food.heal > 0) item to food.heal else null
        }
        val healing = carriedFood.sumOf { (item, heal) -> heal * item.amount }
        val healingValue = carriedFood.sumOf { (item, _) -> world.economy.getPrice(item.id).coerceAtLeast(0L).toDouble() * item.amount } /
            healing.coerceAtLeast(1)
        val ticks = NpcPotionPolicy.expectedTicks(bot, target, healing,
            (duration.inWholeMilliseconds / 600L).coerceIn(0L, 1000L).toInt())
        val budget = (BotPotionTrip.coins(bot) / 20L).coerceAtMost(2_000L)
        val forecast = target?.let { tactics.expectedPrayers(it, melee = purpose == BotGearPurpose.MELEE) }.orEmpty()
        val poison = needsAntipoison || BotPotionActionHandler.inflictsPoison(target)
        val fire = BotPotionActionHandler.breathesFire(target) || camp in DRAGON_ZONES
        val supports = BotPotionSupport.combatNeeds(bot, ticks, poison, fire, forecast, budget,
            brews = bossTarget != null || camp in STRONG_FOOD_ZONES)
        val boosts = NpcPotionPolicy.boosts(bot, purpose, target, ticks, trainingGoal != null, healingValue, budget) { id ->
            if (this is NpcDropGatheringScript) id == itemId else id in ALL_LOOT_ITEMS.value
        }
        val slots = (bot.inventory.computeRemainingSize() - 2).coerceIn(0, 4)
        if ((supports.isNotEmpty() || boosts.isNotEmpty()) && slots > 0 && !bot.bank.isOpen &&
            !handler.banking.travelToBankOpen()) return
        BotPotionTrip.prepare(bot, supports + boosts, budget, slots,
            allowed = { !isPaused() && !isTerminated() })
    }

    private fun usesOrdinaryMagicPolicy(): Boolean = bossTarget == null && encounterTask == null &&
        !ownedCombatSuppliesOnly && this !is SalarinBotScript

    /**
     * The camp roster is known before supplying its kit, so profit can price a spell against its strongest camp.
     */
    private fun ordinaryMagicLoadout(): CombatLoadout? {
        val training = trainingGoal != null
        val readiness = CombatCoordinator.camps.filter { it.zone in toolReadyZones }.maxOfOrNull { it.minimum } ?: 0
        val score: (CombatSpellDefinition, Int) -> Double = { selected, staff ->
            if (training) MagicSpellPolicy.trainingScore(bot, selected, staff) *
                (magicSupplies.affordableCasts(selected, staff).toDouble() / 100.0)
            else MagicSpellPolicy.profitScore(bot, selected, staff)
        }
        val minimum = if (training) 0 else MagicSpellPolicy.profitMinimumHit(readiness)
        val maximum = if (training) Int.MAX_VALUE else MagicSpellPolicy.profitMaximumHit(readiness)
        val books = if (training || readiness >= 85) listOf(bot.spellbook, Spellbook.REGULAR, Spellbook.ANCIENT).distinct()
            else listOf(Spellbook.REGULAR)
        fun candidates(owned: Boolean, minHit: Int) = books.mapNotNull { book ->
            CombatLoadout.find(bot, BotGearPurpose.MAGIC, spellbook = book, requireRunes = owned,
                requiredEquipment = magicDragonProtection(),
                minimumSpellHit = minHit, maximumSpellHit = maximum, magicScore = score)
        }.maxByOrNull { score(it.spell!!, it.gear[Equipment.WEAPON]!!) }
        return if (training) {
            val planned = candidates(false, minimum)
            if (planned != null && score(planned.spell!!, planned.gear[Equipment.WEAPON]!!) > 0.0) planned
            else candidates(true, minimum) ?: planned
        } else candidates(true, minimum) ?: candidates(false, minimum)
    }

    private fun failedMagicPreparation(): Boolean {
        if (!isPaused() && !isTerminated()) {
            bot.memory.diary.supplyFailure(SKILL_MAGIC)
            if (magicOnly && trainingGoal == SKILL_MAGIC) {
                MagicScriptFactory.afterFailedCombat(bot, remainingDuration())?.let { bot.scriptStack.softPushHead(it) }
            }
        }
        return false
    }

    private fun magicDragonProtection(): Map<Int, Int> =
        if (dragonTrip) mapOf(Equipment.SHIELD to 1540) else emptyMap()

    /**
     * Prepares an ordinary staff and the chosen spell's actual rune costs before resolving or refilling a camp kit.
     * Specialty Slayer equipment retains its separate admission rules.
     */
    private suspend fun prepareMagicSupplies(): Boolean {
        var planned = if (usesOrdinaryMagicPolicy()) ordinaryMagicLoadout() ?: loadout
            else loadout
        if (planned == null) planned = CombatLoadout.find(bot, BotGearPurpose.MAGIC, spell, requireRunes = false,
            requiredEquipment = magicDragonProtection())
        if (planned == null) {
            if (!magicSupplies.obtain(mapOf(1381 to 1))) return false
            planned = CombatLoadout.find(bot, BotGearPurpose.MAGIC, spell, requireRunes = false,
                requiredEquipment = magicDragonProtection()) ?: return false
        }
        val staff = planned.gear[Equipment.WEAPON] ?: return false
        if (!bot.itemTracker.contains(staff) && !magicSupplies.obtain(mapOf(staff to 1))) return false
        val definition = planned.spell ?: return false
        if (!handler.combat.switchSpellbook(definition.spellbook)) return false
        val casts = magicSupplies.affordableCasts(definition, staff).coerceAtLeast(1)
        if (!magicSupplies.obtain(planned.runes.mapValues { it.value * casts }, planned.runes, replenish = true)) {
            if (isPaused() || isTerminated() || !usesOrdinaryMagicPolicy()) return false
            val fallback = CombatLoadout.find(bot, BotGearPurpose.MAGIC, spellbook = bot.spellbook,
                requiredEquipment = magicDragonProtection()) ?: return false
            loadout = fallback
            spell = fallback.spell?.spell
            return true
        }
        loadout = planned
        spell = definition.spell
        return true
    }

    /**
     * Food for one trip: what the bot keeps back for getting away, plus some to eat while fighting. A fixed amount can
     * be all reserve, which sends the bot back to the bank as soon as it arrives.
     */
    private fun restockFood(): Int {
        val heal = bot.bank.firstNotNullOfOrNull { it?.let { item -> Food.ID_TO_FOOD[item.id]?.heal } } ?: 0
        return tactics.foodToCarry(heal, fighting = 8)
    }

    private fun canTreatWeapon(): Boolean {
        if (purpose != BotGearPurpose.MELEE || bossTarget != null || ownedCombatSuppliesOnly ||
            Equipment.WEAPON in requiredSlayerGear || Equipment.WEAPON in requiredCampGear) return false
        val ids = (exclusiveNpcIds ?: encounterTask?.npcs).orEmpty()
        return ids.isEmpty() || ids.any { NpcCombatDefinition.ALL.get(it).orElse(null)?.isImmunePoison != true }
    }

    /**
     * Wields the session's weapon, ammunition, task protection and dragon shield after everything is withdrawn: an
     * equip click closes the bank, so a player closes it first and wields after.
     *
     * @return `false` if something couldn't be wielded, or the shield took the place of a two-handed weapon.
     */
    private suspend fun wieldAtBank(weapon: Int?, ammo: Int?, thrown: Boolean): Boolean {
        fun canTreat() = isActionSafe() && !isPaused() && !isTerminated()
        val upgrade = if (weapon != null && canTreatWeapon()) {
            BotWeaponPoison.collect(bot, weapon, ::canTreat)
        } else null
        val shield = dragonTrip && bot.equipment.shield?.id != 1540
        val unarmedTraining = trainingStyleSkill != null && weapon == null &&
            (bot.equipment.weapon != null || bot.equipment.shield != null)
        // More of the worn ammunition, or of a thrown weapon, in the pack joins the worn stack, as a player wields it.
        val carriedThrown = thrown && weapon != null && weapon in bot.inventory
        val extras = listOfNotNull(ammo?.takeIf {
            it != weapon && (bot.equipment.computeAmountForId(it) == 0 || it in bot.inventory)
        }) +
                (requiredSlayerGear + requiredCampGear).filter { (slot, id) -> bot.equipment[slot]?.id != id }.values +
                listOfNotNull(1540.takeIf { shield })
        val needsLight = (moleTrip && !GiantMoleTrip.carried(bot)) ||
            (darkCaveTrip && !GiantMoleTrip.lightCarried(bot))
        if (upgrade == null && (weapon == null || bot.equipment.weapon?.id == weapon && !carriedThrown) &&
            extras.isEmpty() && !needsLight && !unarmedTraining) return true
        if (!handler.widgets.clickCloseInterface()) return false
        val selectedWeapon = if (upgrade == null) weapon else BotWeaponPoison.apply(bot, upgrade, ::canTreat).also {
            loadout?.gear?.set(Equipment.WEAPON, it)
        }
        if (unarmedTraining && (!handler.equipment.unequip(Equipment.SHIELD) ||
                !handler.equipment.unequip(Equipment.WEAPON))) return false
        val wield = listOfNotNull(selectedWeapon?.takeIf {
            bot.equipment.weapon?.id != it || thrown && it in bot.inventory
        }) + extras
        for (id in wield) {
            val loaded = bot.equipment.computeAmountForId(id)
            if (!handler.equipment.equip(id) ||
                id == ammo && !waitFor(3.seconds) { bot.equipment.computeAmountForId(id) > loaded }) {
                if (id == selectedWeapon) bot.preferences.addWantedItem(id, if (thrown) 1000 else 3)
                if (id == ammo) bot.preferences.addWantedItem(id, 1000)
                return false
            }
        }
        if (moleTrip && !GiantMoleTrip.ensureLit(bot)) return false
        if (darkCaveTrip && !GiantMoleTrip.ensureLight(bot)) return false
        return !shield || bot.equipment.weapon != null
    }

    private fun rangedRoundTarget(weapon: Int): Int {
        val styles = WeaponDefinition.ALL.get(weapon).orElse(null)?.typeDef?.styles.orEmpty()
        val ticksPerShot = trainingStyles(styles).minOfOrNull { it.speed } ?: 4
        if (fullRangedVisit) return RangedTrainingPlan.rounds(remainingDuration(), ticksPerShot).coerceAtLeast(1)
        val tripTicks = (remainingDuration().inWholeMilliseconds / 600L).coerceIn(0L, 1_000L)
        return (tripTicks / ticksPerShot.coerceAtLeast(1)).coerceIn(1L, 500L).toInt()
    }

    /** Stops early only after the current kit, banked replacements and a funded local refill have been checked. */
    private suspend fun refreshRangedKit(): Boolean {
        val current = loadout ?: return false
        val weapon = current.gear[Equipment.WEAPON] ?: return false
        val equippedBow = bot.equipment.weapon?.id ?: -1
        if (weapon in WeaponBotGear.KARILS_CROSSBOW.ids && equippedBow in WeaponBotGear.KARILS_CROSSBOW.ids) {
            current.gear[Equipment.WEAPON] = equippedBow
        }
        val liveCrystal = AmmoDefinition.NO_AMMO_WEAPONS[weapon]?.type == AmmoType.CRYSTAL_ARROW &&
            AmmoDefinition.NO_AMMO_WEAPONS[equippedBow]?.type == AmmoType.CRYSTAL_ARROW
        if (fullRangedVisit && rangedCrystalInUse && equippedBow == -1 &&
            AmmoDefinition.NO_AMMO_WEAPONS[weapon]?.type == AmmoType.CRYSTAL_ARROW) rangedCrystalExhausted = true
        if (liveCrystal) {
            current.gear[Equipment.WEAPON] = equippedBow
            return true
        }
        val selected = if (fullRangedVisit) {
            val stocked = RangedTrainingPlan.stocked(bot, remainingDuration(), allowCrystal = !rangedCrystalExhausted)
            if (stocked == null && rangedCrystalExhausted &&
                AmmoDefinition.NO_AMMO_WEAPONS[weapon]?.type == AmmoType.CRYSTAL_ARROW) return false
            stocked ?: current
        } else CombatLoadout.find(bot, BotGearPurpose.RANGED, trainingSkill = trainingStyleSkill) ?: current
        loadout = selected
        val selectedWeapon = selected.gear[Equipment.WEAPON] ?: return false
        val rounds = selected.rangedAmmunition ?: return rangedStock(selectedWeapon) > 0
        val target = rangedRoundTarget(selectedWeapon)
        if (rangedStock(rounds) < target && (rounds == selectedWeapon || rangedStock(selectedWeapon) > 0)) {
            if (rangedStock(rounds) < target && BotSupplySources.reachableQuote(bot, rounds, 1) != null) {
                handler.shop.obtainWantedItems(mapOf(rounds to target))
            }
            if (rangedStock(rounds) >= (if (fullRangedVisit) target else 1) &&
                (bot.bank.isOpen || reopenBank())) {
                handler.banking.clickBankingMode(noted = false)
                return true
            }
        }
        if (rangedStock(rounds) >= (if (fullRangedVisit) target else 1) &&
            rangedStock(selectedWeapon) > 0 && bot.bank.isOpen) return true
        if (fullRangedVisit) {
            RangedTrainingPlan.plan(bot, CombatCoordinator.sessionDuration(bot))
            bot.log("Ranged visit ended: insufficient supplies for its remaining duration.")
            return false
        }
        val alternative = BotAimCombat.obtainableRangedAmmo(bot, trainingStyleSkill)
            ?: CombatLoadout.missingAmmunition(bot, trainingStyleSkill)
        if (alternative != null) {
            handler.shop.obtainWantedItems(mapOf(alternative to 100))
            val reloaded = CombatLoadout.find(bot, BotGearPurpose.RANGED, trainingSkill = trainingStyleSkill)
            if (reloaded != null && (bot.bank.isOpen || reopenBank())) {
                loadout = reloaded
                return true
            }
        }
        bot.log("Ranged outing ended: no usable kit after checking bank stock and native supply.")
        return false
    }

    private fun rangedStock(id: Int): Long = CombatLoadout.carried(bot, id).toLong() + bot.bank.computeAmountForId(id)
    /**
     * After a death, looks over the gear the bot fought in. A piece it owns no copy of, in its bank or still on the
     * ground where it died, is gone. A bright bot notices, wants each piece again and buys what the shops sell within its
     * gear budget before it gets ready to fight again: the weapon first, then the other pieces in slot order while the
     * budget lasts, wearing what it still carries on the way and taking out what they cost and a little for fares. A
     * piece no shop sells, or one the shopping runs out of time for, stays wanted. A dull bot doesn't notice and goes back to fight in what it has, and the rest notice
     * with a chance of their intelligence. Done once a death, so that a pause while shopping doesn't send the bot
     * shopping again.
     */
    private suspend fun checkGearAfterDeath() {
        val deaths = bot.memory.self.deaths()
        val foughtIn = loadout?.gear ?: return
        if (gearCheckedAtDeaths == deaths || ownedCombatSuppliesOnly || bot.inWilderness()) return
        gearCheckedAtDeaths = deaths
        val gone = foughtIn.withIndex().filter { (slot, id) -> id != null && slot != Equipment.AMMUNITION }
            .sortedBy { (slot) -> if (slot == Equipment.WEAPON) -1 else slot }.mapNotNull { it.value }
            .distinct().filter { id ->
                !itemDef(id).isStackable && bot.totalItemAmount(id) == 0 && bot.deathItems.none {
                    it.id == id && it.state == EntityState.ACTIVE &&
                        it.position.isWithinDistance(bot.position, Position.VIEWING_DISTANCE)
                }
            }
        if (gone.isEmpty()) return
        val names = gone.joinToString { itemName(it) }
        val personality = bot.personality
        if (!personality.isIntelligent && (personality.isDumb || !rand(personality.intelligence))) {
            bot.log("Lost $names in the death without noticing. Fighting in what is left.")
            return
        }
        bot.log("Lost $names in the death. Getting more before fighting again.")
        gone.forEach(::wantGear)
        val allowance = BotGearDemand.equipmentAllowance(bot)
        var budget = allowance.toLong()
        val prices = LinkedHashMap<Int, Long>()
        for (id in gone) {
            val ceiling = BotGearDemand.equipmentPriceCeiling(bot, id).coerceIn(0L, budget).toInt()
            val price = BotGearDemand.sourcePrice(bot, id, ceiling) ?: continue
            prices[id] = price
            budget -= price
        }
        if (prices.isEmpty()) {
            bot.log("No shop sells $names within the gear budget. Fighting in what is left.")
            return
        }
        wearCarried(foughtIn)
        // Each piece costs at most its quote, so the spare on top of their prices only ever pays the fares on the way.
        val coins = minOf(allowance.toLong(), prices.values.sum() + GEAR_FARE_SPARE).toInt()
        val bought = handler.shop.obtainWantedItems(prices.keys.associateWith { 1 }, coins, prices)
        bot.log("Bought back ${bought.joinToString { itemName(it) }.ifEmpty { "none" }} of $names.")
    }

    /**
     * Puts on the pieces of [gear] the bot carries, as the death left what it kept in its pack, so that it doesn't walk
     * to a shop in nothing.
     */
    private suspend fun wearCarried(gear: Array<Int?>) {
        for (id in gear.filterNotNull().distinct()) {
            if (id in bot.inventory && bot.equipment.computeAmountForId(id) == 0) handler.equipment.equip(id)
        }
    }

    /**
     * Has the bot want [id], a piece of combat gear it lost, as an urgent want, as a bot wants an upgrade it noticed
     * ([engine.bot.gear.BotGearProgression]).
     */
    private fun wantGear(id: Int) {
        val current = bot.preferences.getWantedItem(id)
        val tag = if (equipDef(id).index == Equipment.WEAPON) WantedItemTag.WEAPON else WantedItemTag.COMBAT_EQUIPMENT
        bot.preferences.addWantedItem(WantedItemDefinition(id, current?.min ?: -1, maxOf(1, current?.target ?: 1),
            current?.skill ?: -1, current?.maxLevel ?: -1, WantedItemPriority.URGENT,
            ImmutableSet.builder<WantedItemTag>().addAll(current?.tags ?: emptySet()).add(tag).build()))
    }

    override suspend fun onNewActiveZone(lastZone: SubZone?) {
        safespotCombat.release()
        if (socialCamp) campBehavior.tick(activeZone)
        if (activeZone == SubZone.MORTTON_SURFACE && !forceBanking) checkMorttonArrival()
        if (!forceBanking && activeZone in DRAGON_ZONES && 1540 !in bot.equipment &&
            (1540 !in bot.inventory || !handler.equipment.equip(1540) || bot.equipment.weapon == null)) {
            stop()
        }
    }

    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean {
        if (zone == SubZone.MORTTON_SURFACE) {
            if (!MorttonSlayerSupplies.hasArrivalFood(bot)) return false
            tactics.stopAttending()
            val arrived = super.travelToWorkZone(zone, bank)
            if (arrived && isActionSafe() && !isPaused() && !isTerminated()) checkMorttonArrival()
            return arrived
        }
        val missing = travelTools(bot, listOf(zone)).filterNot { bot.inventory.contains(it) }
        if (missingTravelTools(bot, zone, want = true).isNotEmpty() ||
            !bot.inventory.hasSpaceForAll(missing)) return false
        // A tool the bot wears comes off; the rest come from the bank.
        val banked = missing.filter { !bot.equipment.contains(it) || !handler.equipment.unequip(it.equipDef.index) }
        if (!BankFetch.fetch(bot, BankFetch.Route.OrHome) { take(banked) }.fetched) return false
        if (slayerCamp?.zone == zone) {
            return handler.webWalkTo(zone, radius = 0, attempts = 2, bank = bank, fallback = false)
        }
        val boss = bossTarget
        if (boss != null) {
            val previousOuting = outingMembership
            var token = previousOuting?.takeIf { BossOutings.member(bot) === it }
            if (token == null) {
                if (previousOuting != null && !bossCompanyEstablished && bossArrivalUntil == 0L) return false
                if (groupBoss && !BossReadiness.readyAlone(bot, boss, purpose, loadout) &&
                    !BossAttendance.enough(bot, boss)) {
                    if (!bossCompanyEstablished) return false
                    val meetingBank = previousOuting?.session?.bank ?: BossRecruitment.meetingBank(bot, boss)
                    token = BossOutings.joinOrCreate(bot, boss, meetingBank) ?: return false
                    outingMembership = token
                    bossCompanyEstablished = false
                    bossArrivalUntil = 0L
                }
            }
            if (token != null) {
                val arrived = BossOutingTravel.travel(bot, token, { !isTerminated() && !leavingUnsupportedBoss }) {
                    handler.webWalkTo(zone, radius = 0, bank = BankAccess.NONE, fallback = false)
                }
                if (arrived) bossArrivalUntil = System.currentTimeMillis() + 60_000
                return arrived
            }
        }
        if (zone in KALPHITE_LAIR_CAMPS && bot.position !in KALPHITE_UPPER_LAIR &&
            !handler.shop.obtainWantedItem(RopeEntranceCrossing.ROPE)) return false
        if (zone == SubZone.SMOKE_DUNGEON_FIRE_GIANTS_WEST || zone == SubZone.SMOKE_DUNGEON_FIRE_GIANTS_EAST ||
            zone in KALPHITE_LAIR_CAMPS || zone == SubZone.UZER_JACKALS || BotPyramidTravel.leadsThroughPass(bot, zone)) {
            val radius = if (zone in KALPHITE_LAIR_CAMPS) 0 else BotActionHandler.WEB_WALK_AREA_RADIUS
            return BotPyramidTravel.travel(bot, handler, zone.inside, bank, radius) {
                isActionSafe() && !isPaused() && !isTerminated()
            }
        }
        if (zone in CombatCoordinator.additionalBigBoneZones ||
            (zone in CombatCoordinator.hillGiantCamps || zone in CombatCoordinator.hobgoblinCamps) &&
            WildernessLocatableController.levelAt(zone.inside) > 0) {
            return handler.webWalkTo(zone, attempts = 2, bank = bank, fallback = false)
        }
        return super.travelToWorkZone(zone, bank)
    }

    /**
     * Heads back to restock if the approach leaves too little healing to start the assignment.
     */
    private suspend fun checkMorttonArrival() {
        if (MorttonSlayerSupplies.readyOnArrival(bot)) return
        retreatToBank("arrived in Mort'ton without enough health or food to start fighting")
    }
    // todo auto bury bones after each kill
    // todo use potions, etc. when available and needed
    // todo dumb bots collect all loot, smart bots only collect good loot

    // todo discard focus if not reachable.
    override suspend fun onExecuteInZone(searching: Boolean) {
        if (!prepareCombat()) return
        attend()
        if (forceBanking || (queenTrip && waitingForQueen()) || waitingForMole()) return
        val opponent = bot.combat.lastCombatWith
        if (opponent?.isAlive == true && prefersCurrentOpponent(opponent) && bot.combat.inCombat() &&
            !bot.actions.contains(CombatAction::class.java)
        ) {
            if (opponent is Npc && acceptsAssignment(opponent)) {
                interactWithTarget(3, opponent)
            } else if (slayerTask == null) {
                handler.interactions.interact(3, opponent)
            }
            if (queenTrip) {
                bot.naturalDelay()
            } else if (!tactics.watch()) {
                retreatToBank("unsafe to keep fighting")
            }
        } else if (focus?.isAlive != true) {
            lootItems()
            checkEnchantedGem()
        }
    }

    /**
     * Asks the assigning master how the task is going through a carried enchanted gem, every few minutes between
     * kills. A fight, a bank trip or a finished assignment puts the check off until a later kill.
     */
    private suspend fun checkEnchantedGem() {
        if (!gemTrip || forceBanking || EnchantedGem.ID !in bot.inventory) return
        val now = bot.world.currentTick
        if (nextGemCheck < 0) nextGemCheck = BotEnchantedGem.nextCheck(now)
        if (now < nextGemCheck || bot.combat.inCombat() || !isActionSafe() || !assignmentActive()) return
        nextGemCheck = BotEnchantedGem.nextCheck(now)
        BotEnchantedGem.checkProgress(bot) { isActionSafe() && !forceBanking && assignmentActive() }
    }

    private fun prefersCurrentOpponent(opponent: Mob): Boolean =
        !queenTrip && !moleTrip && exclusiveNpcIds == null || opponent is Npc && canAttack(opponent)

    /**
     * Keeps the known boss focus through its short native underground phase, then follows its updated position.
     */
    private fun waitingForMole(): Boolean = moleTrip && focus?.let {
        it.id == GiantMole.ID && it.burrowing
    } == true

    /**
     * Withdraws an owned spray and a small trip's refill stock; no finishing consumable is manufactured.
     */
    private suspend fun collectFungicide(): Boolean {
        if (Zygomites.carriedSpray(bot) == null && !bot.inventory.contains(Zygomites.EMPTY_SPRAY)) {
            val spray = (Zygomites.FULL_SPRAY..Zygomites.EMPTY_SPRAY).firstOrNull { bot.bank.contains(it) }
                ?: return false
            if (!handler.banking.withdraw(Item(spray)) || !bot.inventory.contains(spray)) return false
        }
        val refills = minOf(3, ((assignment?.remaining ?: 10) + 9) / 10,
            bot.itemTracker.count(Zygomites.FUNGICIDE))
        val missing = refills - bot.inventory.computeAmountForId(Zygomites.FUNGICIDE)
        if (missing > 0 && !handler.banking.withdraw(Item(Zygomites.FUNGICIDE, missing))) return false
        return Zygomites.carriedSpray(bot) != null ||
            bot.inventory.contains(Zygomites.EMPTY_SPRAY) && bot.inventory.contains(Zygomites.FUNGICIDE)
    }

    /**
     * Refills a real empty spray through the native item-on-item packet and checks its new charge state.
     */
    private suspend fun refillFungicide(): Boolean {
        if (Zygomites.carriedSpray(bot) != null) return true
        if (!bot.inventory.contains(Zygomites.EMPTY_SPRAY) || !bot.inventory.contains(Zygomites.FUNGICIDE) ||
            !handler.inventory.useItem(Zygomites.FUNGICIDE).onItem(Zygomites.EMPTY_SPRAY)) return false
        return waitFor(3.seconds) { Zygomites.carriedSpray(bot) != null }
    }

    override suspend fun onPrepareTargeting(): Boolean {
        readyRangedAmmo()
        if (WineTheftLesson.attempt(bot) { isRunning() && !forceBanking && isActionSafe() }) return false
        if (slayerTask == SlayerTaskType.ZYGOMITE && !refillFungicide()) {
            bankToPrepare("the fungicide spray is empty")
            bot.combat.target = null
            return false
        }
        if (encounterTask == SlayerTaskType.MOGRE && activeZone == SubZone.MUDSKIPPER_MOGRES &&
            !bot.combat.inCombat()) summonMogre()
        return true
    }

    /**
     * Throws a real owned explosive from a source-valid shore tile. Native pending/summon ownership prevents
     * duplicate throws; the shared target-search deadline bounds failed emergence without resetting the task.
     */
    private suspend fun summonMogre() {
        if (Mogres.liveMogre(bot) != null) return
        if (Mogres.pendingThrow(bot) != null) {
            waitFor(10.seconds) { Mogres.pendingThrow(bot) == null }
            return
        }
        if (!bot.inventory.contains(Mogres.EXPLOSIVE)) {
            bankToPrepare("out of fishing explosives")
            return
        }
        for ((id, position) in Mogres.SPOTS.entries.shuffled()) {
            if (!isActionSafe() || !assignmentActive() || forceBanking) return
            val spot = world.objects.findAll(position).filter { it.id == id }.findFirst().orElse(null) ?: continue
            val stand = (-Mogres.MAX_THROW..Mogres.MAX_THROW).flatMap { dx ->
                (-Mogres.MAX_THROW..Mogres.MAX_THROW).map { dy -> position.translate(dx, dy) }
            }.filter { tile -> tile in activeZone!!.area &&
                tile.computeLongestDistance(position) in Mogres.MIN_THROW..Mogres.MAX_THROW &&
                !world.collisionManager.isBlocked(tile, false) && world.collisionManager.raycast(tile, position)
            }.minByOrNull { bot.position.computeLongestDistance(it) } ?: continue
            if (!handler.webWalkTo(stand, bank = BankAccess.NONE) || bot.position != stand ||
                !isActionSafe() || !assignmentActive() || !Mogres.registeredSpot(bot, spot) ||
                Mogres.shoreTile(bot, position) == null) continue
            val index = bot.inventory.computeIndexForId(Mogres.EXPLOSIVE)
            if (index < 0) return
            bot.output.useItemOnObject(index, Mogres.EXPLOSIVE, spot)
            waitFor(10.seconds) { Mogres.liveMogre(bot) != null ||
                !assignmentActive() || !bot.inventory.contains(Mogres.EXPLOSIVE) && Mogres.pendingThrow(bot) == null }
            return
        }
    }

    override suspend fun refocus(): Boolean {
        if (!prepareCombat()) {
            safespotCombat.release()
            return true
        }
        attend()
        if (forceBanking) safespotCombat.release()
        if (queenTrip && (forceBanking || waitingForQueen())) return false
        if (waitingForMole()) {
            safespotCombat.release()
            return false
        }
        if (cannonPrepared && !forceBanking && (cannonRangedTraining || !safespotCombat.isHolding)) {
            if (fullRangedVisit && CannonBotSupport.exhausted(bot)) {
                cannonDisabledForVisit = true
                cannonPrepared = false
                safespotCombat.release()
                if (!CannonBotSupport.recover(bot)) {
                    bankToPrepare("recovering the empty cannon")
                    return true
                }
                bot.log("Cannon rounds exhausted; continuing the Ranged visit with the handheld kit.")
                return true
            }
            val zone = activeZone
            if (zone != null && !CannonBotSupport.maintain(bot, zone)) {
                bankToPrepare("the cannon can't be kept up")
                return true
            }
        }
        val weakened = focus
        if (weakened != null && weakened.isAlive && weakened.id in Zygomites.FORMS.values &&
            weakened.health <= Zygomites.FINISH_HEALTH) {
            safespotCombat.release()
            bot.combat.target = null
            return !interactWithTarget(3, weakened)
        }
        if (focus?.isAlive != true || !acceptsAssignment(focus!!)) {
            safespotCombat.release()
            lootItems()
            return true
        }
        if (needsFinishingReach(focus)) safespotCombat.release()
        if (safespotCombat.isHolding && !safespotCombat.maintain(focus, activeZone) {
                isActionSafe() && !forceBanking && acceptsAssignment(focus!!) && prepareCombat() &&
                    (slayerCamp == null || canAttack(focus!!)) &&
                    checkCombatAvailability(focus!!) && (!socialCamp || campBehavior.acceptsTarget(focus!!))
            }) return true
        if (bot.combat.target == focus && bot.actions.contains(CombatAction::class.java)) {
            return false
        }
        if (!checkCombatAvailability(focus!!)) {
            lastOptions.clear()
            if (bot.combat.lastCombatWith is Npc && bot.combat.inCombat() &&
                (!queenTrip || canAttack(bot.combat.lastCombatWith as Npc))) {
                lastOptions += bot.combat.lastCombatWith as Npc
            } else {
                handler.combat.fleeCombat()
            }
            return true
        }
        // Retry the current target through the same click path as a human, and abandon it on failure.
        return !interactWithTarget(3, focus!!)
    }

    override suspend fun onAssignFocus(newFocus: Npc): Boolean {
        if ((queenTrip || moleTrip || slayerCamp != null) && !canAttack(newFocus)) return false
        if (!acceptsAssignment(newFocus) || !checkCombatAvailability(newFocus)) {
            bot.log("Rejected combat target id=${newFocus.id} at ${newFocus.position}: multi-combat check failed.")
            return false
        }
        return !socialCamp || campBehavior.acceptsTarget(newFocus)
    }

    private fun checkCombatAvailability(target: Npc): Boolean {
        if (bot.combat.checkMultiCombat(target)) return true
        if (socialCamp) campBehavior.lost(target)
        return false
    }

    override val targetSearchTimeout: Duration
        get() = if (socialCamp && campBehavior.holdingConversation) Duration.INFINITE else 180.seconds

    override suspend fun interactionOption(target: Npc): Int? {
        attend()
        if (!prepareCombat() || !acceptsAssignment(target) || slayerCamp != null && !canAttack(target)) return null
        if (target.id in Zygomites.FORMS) return 1
        if (purpose == BotGearPurpose.MAGIC && !needsFinishingReach(target)) {
            val selected = loadout?.spell ?: return null
            if (!magicTactics.prepare(target, selected,
                    tactical = !usesOrdinaryMagicPolicy() && slayerTask !in setOf(SlayerTaskType.TUROTH, SlayerTaskType.KURASK))) return null
        }
        return 3
    }

    override fun targetApproachPolicy(target: Npc): InteractionPolicy =
        if (needsFinishingReach(target)) InteractionPolicy.STANDARD_SIZE
        else if (purpose == BotGearPurpose.RANGED || purpose == BotGearPurpose.MAGIC)
            bot.combat.getDefaultAttack(target).interactionPolicy else InteractionPolicy.STANDARD_SIZE

    /**
     * Native activation and finishing items require adjacent reach regardless of the saved combat discipline.
     */
    private fun needsFinishingReach(target: Npc?): Boolean = target?.let {
        it.id == 1611 || it.id in Zygomites.FORMS ||
            it.id in setOf(WallBeasts.DORMANT, WallBeasts.ACTIVE) ||
            (it.id in 2803..2808 && it.health <= 4) ||
            it.id in Zygomites.FORMS.values && it.health <= Zygomites.FINISH_HEALTH
    } == true

    override suspend fun interactWithTarget(option: Int, target: Npc): Boolean {
        if (slayerTask == SlayerTaskType.WALL_BEAST) {
            val front = WallBeasts.FRONTS.entries.firstOrNull { it.value == target.basePosition }?.key ?: return false
            val life = target.spawnCount
            if (bot.position != front && !handler.webWalkTo(front, bank = BankAccess.NONE)) return false
            if (bot.position != front || !isActionSafe() || !assignmentActive() || !prepareCombat()) return false
            if (!waitFor(5.seconds) { target.spawnCount != life || !target.isAlive ||
                    target.id == WallBeasts.ACTIVE && WallBeasts.permitsFight(bot, target) }) return false
            return target.spawnCount == life && target.isAlive &&
                handler.interactions.interact(3, target, InteractionPolicy.STANDARD_SIZE) {
                    isActionSafe() && assignmentActive() && prepareCombat() && bot.position == front &&
                        target.spawnCount == life && WallBeasts.permitsFight(bot, target)
                }
        }
        val expectedId = target.id
        val active = Zygomites.FORMS[expectedId]
        val life = target.spawnCount
        val nativeInteraction = active != null ||
            expectedId in Zygomites.FORMS.values && target.health <= Zygomites.FINISH_HEALTH
        val allowed = {
            isActionSafe() && !forceBanking && acceptsAssignment(target) && prepareCombat() &&
                (!moleTrip && slayerCamp == null || canAttack(target)) &&
                checkCombatAvailability(target) && (!socialCamp || campBehavior.acceptsTarget(target)) &&
                (!nativeInteraction || target.spawnCount == life &&
                    (target.id == expectedId || active != null && target.id == active && target.combat.target === bot))
        }
        if (nativeInteraction) {
            safespotCombat.release()
            if (target.combat.isExecutionPending) return true
            if (!handler.interactions.approach(target, InteractionPolicy.STANDARD_SIZE,
                    canContinue = allowed) || !allowed()) return false
            if (active != null && target.id == active) return true
            val sent = if (active != null) {
                handler.interactions.interact(1, target, InteractionPolicy.STANDARD_SIZE, allowed)
            } else {
                val spray = Zygomites.carriedSpray(bot) ?: return false
                val index = bot.inventory.computeIndexForId(spray)
                if (!allowed() || index < 0) return false
                bot.output.useItemOnNpc(index, spray, target)
                true
            }
            val completed = sent && waitFor(6.seconds) {
                !assignmentActive() || target.spawnCount != life || !target.isAlive ||
                    (active != null && target.id == active) || target.combat.isExecutionPending
            }
            return completed && assignmentActive() && target.spawnCount == life &&
                (active == null || target.id == active && target.combat.target === bot)
        }
        if (option == 3 && needsFinishingReach(target)) {
            safespotCombat.release()
            return handler.interactions.interact(option, target, InteractionPolicy.STANDARD_SIZE, allowed)
        }
        val zone = activeZone
        if (option == 3 && !queenTrip && zone != null &&
            purpose in setOf(BotGearPurpose.RANGED, BotGearPurpose.MAGIC)) {
            safespotCombat.engage(target, zone, allowed)?.let { return it }
        }
        if (slayerTask == null && !socialCamp && !moleTrip) return super.interactWithTarget(option, target)
        if (slayerCamp?.projectileOnly == true) {
            return handler.interactions.interact(option, target, targetApproachPolicy(target), allowed)
        }
        return handler.interactions.interact(option, target, allowed)
    }

    override fun snapshot(): NpcCombatData {
        val data = NpcCombatData()
        data.duration = duration
        data.zones = originalZones.toMutableList()
        data.names = ImmutableSetMultimap.copyOf(names)
        data.purpose = purpose
        data.spell = spell
        data.magicOnly = magicOnly
        data.groupBoss = groupBoss
        data.slayerTask = slayerTask
        data.slayerMaster = slayerMaster
        data.monsterRequirement = monsterRequirement
        data.exactSlayerCamp = exactSlayerCamp
        data.plannedRangedRounds = plannedRangedRounds
        data.rangedCrystalInUse = rangedCrystalInUse
        data.rangedCrystalExhausted = rangedCrystalExhausted || rangedCrystalInUse && bot.equipment.weapon == null &&
            AmmoDefinition.NO_AMMO_WEAPONS[loadout?.gear?.get(Equipment.WEAPON) ?: -1]?.type == AmmoType.CRYSTAL_ARROW
        data.cannonDisabledForVisit = cannonDisabledForVisit
        return data
    }

    // todo static set of valid npcs
    private fun canAttack(npc: Npc): Boolean {
        if (npc.baseId == Delrith.DEMON && (npc.id != npc.baseId || !Delrith.canFight(bot))) return false
        if (exclusiveNpcIds?.contains(npc.id) == false) return false
        if (unsupportedFocus != null && !companyAvailable &&
            (npc !== unsupportedFocus || npc.spawnCount != unsupportedSpawn)) return false
        if (!acceptsAssignment(npc)) return false
        if (chaosTrip) return npc.id == ChaosElementalAttack.CHAOS_ELEMENTAL
        if (encounterTask == SlayerTaskType.MOGRE && Mogres.liveMogre(bot) !== npc) return false
        if (npc.id in Zygomites.FORMS) return slayerTask == SlayerTaskType.ZYGOMITE
        if (queenTrip) return npc.id in setOf(1158, 1160) && KalphiteQueenTrip.canContinue(bot, groupBoss)
        if (moleTrip) return npc.id == GiantMole.ID && !npc.burrowing
        if (npc.id == 50) {
            return activeZone == SubZone.KBD_LAIR &&
                BossReadiness.levelsReady(bot, BossTarget.KBD, groupBoss, purpose) &&
                bot.equipment.shield?.id == 1540 && bot.equipment.weapon != null &&
                BossFood.carriedHealing(bot, BossTarget.KBD, groupBoss) > 0
        }
        slayerCamp?.let { return activeZone == it.zone && npc.basePosition in it.spawnArea }
        if (npc.combat.target == bot) {
            return true
        }
        val zone = activeZone
        if (zone != null) {
            val zoneNames = names[zone]
            if (zoneNames.isNotEmpty()) {
                val taskName = io.luna.game.model.def.NpcDefinition.ALL.get(assignmentNpcId(npc))
                    .orElse(null)?.name ?: npc.def().name
                return taskName in zoneNames
            }
        }

        return npc.combatLevel < 15 || npc.combatLevel / 2 < bot.combatLevel
    }

    /**
     * Determines if the bot should pick up [item] after a kill.
     */
    protected open fun isLoot(item: GroundItem): Boolean {
        return handler.loot.isRecoveryOrSeasonalLoot(item) ||
            (slayerTask == SlayerTaskType.SHADE && item.id in ShadeRewards.remains) ||
            TreasureTrailBotScript.wantsClue(bot, item.id) || ChampionsChallengeBotScript.wantsScroll(bot, item.id) ||
            ((item.npcLootRecipient === bot || handler.loot.isNearbyPublicNpcDrop(item)) &&
                (!item.def().isStackable || item.id in ALL_LOOT_ITEMS.value))
    }

    /**
     * Applies the activity's post-fight item filters to private and nearby public monster drops.
     */
    protected fun eligibleCombatLoot(item: GroundItem): Boolean =
        handler.loot.isPriorityNpcDrop(item, includePublic = true) || isLoot(item)

    /**
     * Fired projectiles are collected only by their own PvM visit, between fights and within the camp.
     */
    internal fun mayRecoverFiredAmmo(item: GroundItem): Boolean {
        if (purpose != BotGearPurpose.RANGED || item.rangedAmmoOwner !== bot || ownedCombatSuppliesOnly ||
            forceBanking || !isActionSafe() || isPaused() || isTerminated() || !isRunning() ||
            !assignmentActive() || focus?.isAlive == true || bot.combat.target?.isAlive == true ||
            bot.combat.autoRetaliateTarget?.isAlive == true ||
            bot.combat.inCombat() && bot.combat.lastCombatWith?.isAlive == true ||
            WildernessDefence.attackingPlayer(bot) != null || bot.scriptStack.scripts.any { it is PkBotScript } ||
            bossTarget != null && !recoveringBossAmmo || activeZone?.area?.contains(item.position) != true) return false
        val ammo = loadout?.rangedAmmunition ?: return false
        return ammo == item.id && RangedTrainingPlan.recoverRounds(CombatLoadout.carried(bot, ammo),
            plannedRangedRounds, item.isWithinDistance(bot, 1))
    }

    /**
     * Uses ordinary local pickup actions without interrupting a live fight or repeatedly chasing blocked piles.
     */
    private suspend fun recoverFiredAmmo() {
        if (purpose != BotGearPurpose.RANGED || bossTarget != null && !recoveringBossAmmo ||
            focus?.isAlive == true || bot.combat.target?.isAlive == true || forceBanking) return
        val now = world.currentTick
        failedAmmoPickups.entries.removeIf { (item, retry) -> item.state != EntityState.ACTIVE || retry <= now }
        val items = bot.viewableItems.filter { item -> item.state == EntityState.ACTIVE && item.isVisibleTo(bot) &&
            item !in failedAmmoPickups && mayRecoverFiredAmmo(item) }
            .sortedWith(compareBy<GroundItem> { bot.position.computeLongestDistance(it.position) }.thenByDescending { it.amount })
        for (item in items) {
            if (!mayRecoverFiredAmmo(item) || !handler.loot.canPickup(item, BotLootActionHandler.Purpose.RANGED_AMMO)) continue
            if (!tactics.check()) {
                retreatToBank("unsafe to recover ammunition")
                return
            }
            safespotCombat.release()
            if (!handler.loot.pickup(item, BotLootActionHandler.Purpose.RANGED_AMMO) { mayRecoverFiredAmmo(item) }) {
                failedAmmoPickups[item] = world.currentTick + LootItemReflexScript.FAILED_PICKUP_TICKS
            }
            attend()
            if (forceBanking) return
        }
    }

    /**
     * Unowned ammunition lying in the camp, which may be picked up between kills.
     */
    private fun firedRounds(item: GroundItem): Boolean =
        purpose == BotGearPurpose.RANGED && item.rangedAmmoOwner == null && item.id == loadout?.rangedAmmunition &&
            activeZone?.area?.contains(item.position) == true

    private fun safeForRounds(): Boolean =
        isActionSafe(ActionSafety.NON_COMBAT) && bot.combat.target?.isAlive != true && !tactics.needsFood() &&
            WildernessDefence.attackingPlayer(bot) == null

    /**
     * Lets resource-gathering combat sessions retain bones while ordinary combat keeps its prayer-training behavior.
     */
    protected open fun buryLootedBones(): Boolean = true

    /**
     * Collects training loot using the monster-combat priorities, checking actual capacity per drop.
     * Supply checks still run between attempts; an item that will not fit cannot hide a later compatible stack.
     */
    protected suspend fun lootItems() {
        safespotCombat.release()
        attend()
        if (queenTrip && forceBanking) return
        // Wait for the drop to appear.
        if (queenTrip) {
            delay(2.seconds, 4.seconds)
        } else if (!tactics.watch(2.seconds, 4.seconds)) {
            retreatToBank("unsafe to wait for the drop")
        }
        if (bossTarget == null) recoverFiredAmmo()
        val groundItems = world.locator.findViewableItems(bot) {
            it.isVisibleTo(bot) && (firedRounds(it) || eligibleCombatLoot(it) &&
                (slayerTask == null || handler.loot.isPriorityNpcDrop(it, includePublic = true) ||
                    handler.loot.isRecoveryOrSeasonalLoot(it) || handler.loot.meetsLootMinimum(it, 100) ||
                    slayerTask == SlayerTaskType.SHADE && it.id in ShadeRewards.remains))
        }
        val purpose = BotLootActionHandler.Purpose.NPC_COMBAT
        for (item in handler.loot.ordered(groundItems, purpose)) {
            if (!isActionSafe() || forceBanking || !assignmentActive()) return
            val rounds = firedRounds(item)
            fun wanted() = if (rounds) safeForRounds() else eligibleCombatLoot(item)
            if (!wanted()) continue
            if (!handler.loot.canPickup(item, purpose)) continue
            handler.loot.pickup(item, purpose) {
                isActionSafe() && !forceBanking && assignmentActive() && wanted()
            }
            attend()
            if (queenTrip && forceBanking) return
            bot.naturalDelay()
        }
        if (!buryLootedBones() || activeZone == SubZone.KBD_LAIR ||
            !BotCombatActionHandler.wantsToTrain(bot, SKILL_PRAYER)) return
        val reserve = EctofuntusBotScript.reservedBones(bot)
        for ((index, item) in bot.inventory.withIndex()) {
            if (item == null || item.id !in Bone.ID_TO_BONE) continue
            if (reserve != null && item.id == reserve.id &&
                bot.inventory.computeAmountForId(item.id) <= reserve.amount) continue
            handler.inventory.clickItem(1, item.id, index)
            break
        }
    }

    /**
     * Gives priority drops a chance before the next attack, restock or completed assignment exit.
     */
    protected suspend fun collectCreditedLoot() {
        fun safe() = isActionSafe() && !isPaused() && !isTerminated() &&
            (assignmentActive() || assignmentCompleted()) &&
            bot.combat.target?.isAlive != true &&
            (!bot.combat.inCombat() || bot.combat.lastCombatWith?.isAlive != true) &&
            WildernessDefence.attackingPlayer(bot) == null &&
            (!forceBanking || bossTarget == null && activeZone?.area?.contains(bot) == true)

        if (!creditedLootPending || !safe()) return
        creditedLootPending = false
        if (creditedBossAmmoPending) {
            creditedBossAmmoPending = false
            recoveringBossAmmo = true
            try {
                recoverFiredAmmo()
            } finally {
                recoveringBossAmmo = false
            }
        }
        val items = bot.viewableItems.filter {
            it.state == EntityState.ACTIVE && it.isVisibleTo(bot) && handler.loot.isPriorityNpcDrop(it)
        }
        if (items.isEmpty()) return
        safespotCombat.release()
        val purpose = BotLootActionHandler.Purpose.NPC_COMBAT
        for (item in handler.loot.ordered(items, purpose)) {
            if (!safe()) return
            if (!tactics.check()) {
                retreatToBank("unsafe to pick up the loot")
                return
            }
            if (bossTarget != null) attend()
            if (!safe()) return
            handler.loot.pickup(item, purpose) { safe() && handler.loot.isPriorityNpcDrop(item) }
        }
    }

    /**
     * Looks after the bot's hitpoints and prayer, and sends it to the bank when it runs out of what it needs.
     */
    private suspend fun attend() {
        if (queenTrip) {
            if (bot.health <= 65) BossFood.eat(bot, BossTarget.KALPHITE_QUEEN, groupBoss)
            if (!KalphiteQueenTrip.canContinue(bot, groupBoss)) retreatToBank("can't keep fighting the Kalphite Queen")
            return
        }
        if (activeZone == SubZone.KBD_LAIR &&
            (bot.equipment.shield?.id != 1540 ||
                BossFood.carriedHealing(bot, BossTarget.KBD, groupBoss) <= 0)) {
            retreatToBank("no anti-dragon shield or food left at the King Black Dragon")
        }
        if (!tactics.check()) {
            retreatToBank("unsafe to keep fighting")
        } else if (activeZone == SubZone.MORTTON_SURFACE && !MorttonSlayerSupplies.hasCombatFood(bot)) {
            retreatToBank("out of food in Mort'ton")
        }
        if (!ownedCombatSuppliesOnly && !forceBanking) {
            val target = focus ?: bot.combat.target as? Npc
            val engaging = target != null && target.isAlive && target.position.computeLongestDistance(bot.position) <= 8
            val dragonfire = engaging && BotPotionActionHandler.breathesFire(target) ||
                bot.combat.inCombat() && BotPotionActionHandler.breathesFire(bot.combat.lastCombatWith)
            val poison = engaging && (needsAntipoison || BotPotionActionHandler.inflictsPoison(target))
            val prayers = tactics.intendedPrayers + bot.combat.prayers.active
            handler.potions.drink(fighting = bot.combat.inCombat() || engaging, dragons = dragonfire,
                prayerBelow = BotPotionSupport.prayerFloor(bot, prayers), planned = BotPotionTrip.planned(bot),
                preemptPoison = poison, respectStyle = true)
        }
    }

    /**
     * Puts on ranged ammunition from the pack once the worn stack has run out, rather than going to the bank to wield
     * it: the loadout's own rounds or thrown weapon, or else, while no trip is under way and off slayer tasks and boss
     * trips, other carried rounds the worn weapon fires. Ammunition taken at the bank goes in the pack while some is
     * worn, and so does ammunition bought or picked up. It runs before the setup check ([configureCombat]), which goes
     * to the bank only for ammunition the pack doesn't hold.
     */
    private suspend fun readyRangedAmmo() {
        if (purpose != BotGearPurpose.RANGED) return
        val selected = loadout ?: return
        val rounds = selected.rangedAmmunition ?: return
        val weapon = selected.gear[Equipment.WEAPON] ?: return
        val equipped = bot.equipment.weapon?.id
        val spent = if (rounds == weapon) equipped == null
            else equipped == weapon && bot.equipment.computeAmountForId(rounds) == 0
        if (spent && rounds in bot.inventory) {
            if (handler.equipment.equip(rounds)) combatConfigured = false
            return
        }
        if (forceBanking || encounterTask != null || bossTarget != null || ownedCombatSuppliesOnly ||
            equipped == null || bot.equipment.computeAmountForId(rounds) > 0) return
        val next = rounds.takeIf { bot.inventory.contains(it) }
            ?: CombatLoadout.ammunition(bot, equipped, carriedOnly = true) ?: return
        if (handler.equipment.equip(next)) {
            selected.gear[Equipment.AMMUNITION] = next
            combatConfigured = false
        }
    }

    override suspend fun beforeZoneWork(): Boolean {
        if (!forceBanking && encounterTask == null && bossTarget == null && !ownedCombatSuppliesOnly) {
            val selected = loadout
            val equipped = bot.equipment.weapon?.id
            if (selected?.spell != null && equipped != null && purpose == BotGearPurpose.MAGIC &&
                Magic.checkRequirements(bot, selected.spell, true) == null) {
                val fallback = CombatLoadout.find(bot, purpose, carriedOnly = true,
                    allowedWeapons = setOf(equipped), spellbook = bot.spellbook)
                if (fallback != null) {
                    loadout = fallback
                    spell = fallback.spell?.spell
                    combatConfigured = false
                }
            }
        }
        val boss = bossTarget
        if (boss != null && groupBoss && !forceBanking && !BossReadiness.readyAlone(bot, boss, purpose, loadout) &&
            outingMembership?.let { BossOutings.member(bot) === it } != true &&
            (leavingUnsupportedBoss || !supportedBossFight(boss))) {
            bot.combat.target = null
            bot.combat.autoRetaliateTarget = null
            val waiting = !leavingUnsupportedBoss && !bossCompanyEstablished &&
                System.currentTimeMillis() < bossArrivalUntil && !bot.combat.inCombat()
            if (waiting) return true

            bot.reflex.isDisableCombatReflex = true
            if (!leavingUnsupportedBoss && bossCompanyEstablished && activeZone == boss.zone) {
                retreatToBank("boss group fell below its fight quorum")
                if (bot.combat.inCombat()) handler.combat.fleeCombat()
                return true
            }
            leavingUnsupportedBoss = true
            handler.combat.fleeCombat()
            handler.webWalkTo(BossRecruitment.meetingBank(bot, boss), bank = BankAccess.NONE, fallback = false)
            stop()
            return true
        }
        if (forceBanking || !bot.isAlive || !isRunning()) safespotCombat.release()
        collectCreditedLoot()
        if (boss == null) recoverFiredAmmo()
        if (!assignmentActive()) {
            bot.combat.target = null
            stop()
            return true
        }
        if (chaosTrip && !forceBanking && !restoreChaosGear()) return true
        if (!queenTrip) {
            campBehavior.tick(activeZone)
            if (campBehavior.holdingConversation && duration < 60.seconds) duration = 60.seconds
            return false
        }
        val inChamber = bot.position.z == 0 && SubZone.KALPHITE_QUEEN.area.contains(bot)
        bot.reflex.isDisableCombatReflex = inChamber
        if (bot.health <= 65) BossFood.eat(bot, BossTarget.KALPHITE_QUEEN, groupBoss)
        handler.potions.drink(fighting = bot.combat.inCombat(), dragons = false, prayerBelow = 31)
        if (!KalphiteQueenTrip.canContinue(bot, groupBoss) || bot.inventory.isFull) retreatToBank("leaving the Kalphite Queen")
        if (forceBanking) {
            bot.combat.target = null
            if (inChamber) {
                // Use native travel to leave the chamber without re-engaging.
                handler.webWalkTo(SubZone.HOME, bank = BankAccess.NONE, fallback = false)
                if (waitFor(6.seconds) { bot.position.y < 9000 }) bot.combat.prayers.deactivateAll()
                return true
            }
            return false
        }
        if (inChamber) bot.combat.prayers.activateIfOff(CombatPrayer.PROTECT_FROM_MAGIC)
        return inChamber && waitingForQueen()
    }

    /**
     * Re-equips only the selected owned outfit after a real disarm. Confusion displacement retains the existing
     * focused-target web approach; recovery never teleports back onto the boss or adds replacement equipment.
     */
    private suspend fun restoreChaosGear(): Boolean {
        val gear = loadout?.gear ?: return true
        val missing = gear.indices.filter { slot -> gear[slot]?.let { bot.equipment[slot]?.id != it } == true }
        if (missing.isEmpty()) {
            chaosGearReactionAt = null
            return true
        }
        if (missing.any { slot -> gear[slot]?.let { it !in bot.inventory } == true }) {
            bankToPrepare("Chaos Elemental gear is missing")
            return false
        }
        val now = bot.world.currentTick
        val reaction = chaosGearReactionAt ?: (now + handler.combat.pkSwitchDelay().inWholeMilliseconds / 600)
            .also { chaosGearReactionAt = it }
        if (now < reaction) return false
        for (slot in missing) {
            val id = gear[slot] ?: continue
            if (!isActionSafe() || !handler.equipment.equip(id) || bot.equipment[slot]?.id != id) return false
        }
        chaosGearReactionAt = null
        return true
    }

    /**
     * Retains the same NPC through its first death animation instead of treating it as a completed kill.
     */
    private fun waitingForQueen(): Boolean = focus?.let {
        it.id == 1158 && it.state == EntityState.ACTIVE && !it.isAlive
    } == true

    /** Clears pending manual spells and autocast so another script cannot inherit this session's spell. */
    private fun clearMagic() {
        bot.combat.magic.selectedSpell = CombatSpellDefinition.NONE
        bot.combat.magic.autocastSpell = CombatSpellDefinition.NONE
        bot.combat.magic.isAutocasting = false
        bot.combat.magic.refreshAutocast()
    }

    /**
     * Validates actual equipment, dragon protection and one attack's supplies before permitting attack clicks.
     */
    internal fun prepareCombat(): Boolean {
        if (!combatActivityAllowed()) {
            bot.combat.target = null
            stop()
            return false
        }
        if (monsterRequirement != null && (bot.slayer.level < monsterRequirement.level || nativeMonsterRules && loadout?.let {
                !acceptsSlayerLoadout(bot, purpose, monsterRequirement, it, nativeRules = true)
            } == true)) {
            bot.combat.target = null
            stop()
            return false
        }
        val boss = bossTarget
        if (leavingUnsupportedBoss || boss != null && groupBoss &&
            (forceBanking || !BossReadiness.readyAlone(bot, boss, purpose, loadout) && !supportedBossFight(boss))) {
            bot.combat.target = null
            bot.combat.autoRetaliateTarget = null
            return false
        }
        if (!trainingPurposeNeeded()) {
            bot.combat.target = null
            clearMagic()
            stop()
            return false
        }
        if (magicOnly && (purpose != BotGearPurpose.MAGIC || bot.preferences.isSkiller)) {
            bot.combat.target = null
            clearMagic()
            stop()
            return false
        }
        if (magicOnly && forceBanking) {
            bot.combat.target = null
            clearMagic()
            return false
        }
        if (purpose == BotGearPurpose.MAGIC && loadout?.spell?.spell == CombatSpell.IBAN_BLAST &&
            IbanStaff.remaining(bot) == 0) {
            clearMagic()
            if (!ibanRechargeQueued) {
                ibanRechargeQueued = true
                bot.scriptStack.softPushHead(RechargeIbanBotScript(bot, 10.minutes))
            }
            stop()
            return false
        }
        if (!assignmentActive()) {
            bot.combat.target = null
            clearMagic()
            bot.reflex.isDisableCombatReflex = false
            if (!assignmentCompleted()) stop()
            return false
        }
        if (!magicOnly && WildernessDefence.attackingPlayer(bot) != null) {
            // A player attacking the bot is answered by the combat reflex, the way a player turns from the monster.
            bot.combat.target = null
            bot.reflex.isDisableCombatReflex = false
            return false
        }
        val opponent = bot.combat.lastCombatWith
        if (slayerTask != null && bot.combat.inCombat() && opponent != null &&
            (opponent !is Npc || !acceptsAssignment(opponent))) {
            // Unrelated aggression belongs to the normal defensive reflex, not task target selection.
            bot.reflex.isDisableCombatReflex = false
            return false
        }
        if (bot.preferences.isSkiller) return false
        val camp = activeZone
        if (camp != null && camp in DRAGON_ZONES && (!supportsDragonCampPurpose(camp, purpose) ||
                bot.equipment.shield?.id != 1540 || bot.equipment.weapon?.let {
                    equipDef(it.id).isTwoHanded
                } != false)) {
            bot.combat.target = null
            clearMagic()
            retreatToBank("no anti-dragon shield or compatible one-handed weapon among dragons")
            bot.reflex.isDisableCombatReflex = false
            return false
        }
        val queenLost = queenTrip && !KalphiteQueenTrip.canContinue(bot, groupBoss)
        if (queenTrip && (forceBanking || queenLost)) {
            bot.combat.target = null
            if (queenLost) retreatToBank("can't keep fighting the Kalphite Queen")
            bot.reflex.isDisableCombatReflex = true
            return false
        }
        val ready = configureCombat()
        if (magicOnly && !ready) bot.combat.target = null
        // A missing weapon, ammunition or spell cost sends us to a non-combat bank operation.
        // Let the existing combat reflex take over if we are attacked during that preparation.
        bot.reflex.isDisableCombatReflex = ready
        return ready
    }

    override fun permitsMagicAttack(attack: CombatAttack<*>): Boolean {
        val selected = loadout
        val ready = purpose == BotGearPurpose.MAGIC && !forceBanking && selected != null &&
            selected.gear[Equipment.WEAPON] != null && selected.gear[Equipment.WEAPON] == bot.equipment.weapon?.id &&
            BotCombatActionHandler.isNativeMagicAttack(bot, attack)
        if (!ready) {
            bot.combat.target = null
            combatConfigured = false
            clearMagic()
            bankToPrepare("not set up for a magic attack")
        }
        return ready
    }

    /**
     * The trip's own supplies ([BotCombatKit]) are topped up at each trip: a slayer antipoison, the weapon and
     * ammunition, or a Chaos Elemental trip's outfit, and the selected spell's runes. When the bank holds too few of
     * the ammunition, the runes or the antipoison for a use, the bot leaves the camp all the same and gives up at the
     * bank ([WhenNone.Retreat]), as it always has: stopping where it fights would leave it there. The trip's food is
     * on the kit so the bot keeps it at the bank, and [onBankOpen] tops it up ([tripFood]). The kit is never the whole
     * restock, since [onBankOpen] also takes the antifire, spare runes and potions.
     */
    override fun tripKit(): TripKit? {
        val fixed = BotCombatKit.fixed(bot, shield = dragonTrip,
            tools = travelTools(bot, toolReadyZones).map { it.id },
            slayerItems = requiredSlayerItems, killsLeft = assignment?.remaining,
            gear = (requiredSlayerGear + requiredCampGear).values,
            kbdCure = bossTarget == BossTarget.KBD && !bot.status.isAntiPoison(), queen = queenTrip)
        val supplies = fixed + listOfNotNull(antipoisonSupply()) + loadoutSupplies(fixed) + runeSupplies() +
            listOfNotNull(tripFood())
        return if (supplies.isEmpty()) null else TripKit(supplies, coversRestock = false)
    }

    /**
     * The food of an ordinary trip ([BotCombatKit.food]): strong food for the camps that need it, or else as many
     * pieces as the bot's eating asks for. `null` for a trip that takes its food its own way: one on owned supplies
     * only, a boss trip or Mort'ton.
     */
    protected open fun tripFood(): Supply? =
        if (ownedCombatSuppliesOnly || bossTarget != null || SubZone.MORTTON_SURFACE in zones) null
        else BotCombatKit.food(strong = toolReadyZones.any { it in STRONG_FOOD_ZONES }, pieces = restockFood())

    private fun ammoSupply(): Supply? {
        val selected = loadout ?: return null
        val ammo = selected.rangedAmmunition?.takeIf { purpose == BotGearPurpose.RANGED } ?: return null
        val weapon = selected.gear[Equipment.WEAPON] ?: return null
        return BotCombatKit.ammunition(ammo, rangedRoundTarget(weapon))
    }

    /**
     * What the loadout fights with: a Chaos Elemental trip's whole outfit, or else the weapon and the ranged
     * ammunition.
     *
     * @param listed The kit's other entries, which may already have the weapon.
     */
    private fun loadoutSupplies(listed: List<Supply>): List<Supply> {
        val selected = loadout ?: return emptyList()
        val ammunition = selected.rangedAmmunition.takeIf { purpose == BotGearPurpose.RANGED }
        if (chaosTrip) return BotCombatKit.chaosGear(selected.gear, ammunition)
        val listedIds = listed.flatMapTo(mutableSetOf()) { it.ids }
        val weapon = bankWeapon(selected)?.let { BotCombatKit.weapon(it, ammunition, listedIds) }
        return listOfNotNull(weapon, ammoSupply())
    }

    /**
     * The weapon the bot takes from the bank: the strongest poisoned form of the loadout's weapon the account owns,
     * when it may poison it ([canTreatWeapon]), or else the loadout's own. It reads only the loadout and what the
     * account owns, so the kit and [onBankOpen] agree on it.
     */
    private fun bankWeapon(selected: CombatLoadout): Int? = selected.gear[Equipment.WEAPON]?.let { id ->
        if (canTreatWeapon()) BotWeaponPoison.preferredOwnedForm(bot, id) else id
    }

    private fun runeSupplies(): List<Supply> = BotCombatKit.runes(loadout?.runes.orEmpty())

    private fun antipoisonSupply(): Supply? =
        if (needsAntipoison) BotCombatKit.antipoison(safe = bot.status.isAntiPoison()) else null

    private fun configureCombat(): Boolean {
        val noAntipoison = needsAntipoison && !bot.status.isAntiPoison() &&
            SLAYER_ANTIPOISONS.none { bot.inventory.contains(it) }
        val missing = (moleTrip && !GiantMoleTrip.carried(bot)) ||
            (darkCaveTrip && !GiantMoleTrip.lightCarried(bot)) ||
            requiredSlayerGear.any { (slot, id) -> bot.equipment[slot]?.id != id } ||
            requiredCampGear.any { (slot, id) -> bot.equipment[slot]?.id != id } ||
            (needsAntifire && !bot.status.isAntiFire() &&
                Potion.ANTI_FIRE_POTION.doses.none { bot.inventory.contains(it) }) ||
            requiredSlayerItems.any { (id, amount) -> bot.inventory.computeAmountForId(id) < amount &&
                !(id == Mogres.EXPLOSIVE && encounterTask == SlayerTaskType.MOGRE &&
                    (Mogres.liveMogre(bot) != null || Mogres.pendingThrow(bot) != null)) } ||
            (slayerTask == SlayerTaskType.ZYGOMITE && Zygomites.carriedSpray(bot) == null)
        if (missing || noAntipoison) {
            combatConfigured = false
            bot.combat.target = null
            clearMagic()
            val cure = antipoisonSupply()
            if (!missing && cure != null) bankFor(cure) else bankToPrepare("slayer gear or items are missing")
            return false
        }
        // Existing melee callers retain their click behavior before initialization.
        val selected = loadout ?: return purpose == BotGearPurpose.MELEE && bot.equipment.weapon != null
        val equippedWeapon = bot.equipment.weapon?.id
        if (purpose == BotGearPurpose.RANGED && selected.gear[Equipment.WEAPON] in WeaponBotGear.KARILS_CROSSBOW.ids &&
            equippedWeapon in WeaponBotGear.KARILS_CROSSBOW.ids) {
            selected.gear[Equipment.WEAPON] = equippedWeapon
        }
        val weapon = selected.gear[Equipment.WEAPON]
        if (weapon == null && (trainingStyleSkill == null || purpose != BotGearPurpose.MELEE)) {
            bot.combat.target = null
            stop()
            return false
        }
        if (weapon == null && (bot.equipment.weapon != null || bot.equipment.shield != null)) {
            combatConfigured = false
            bankToPrepare("the weapon and shield come off for an unarmed style")
            bot.combat.target = null
            return false
        }
        if (fullRangedVisit && AmmoDefinition.NO_AMMO_WEAPONS[weapon ?: -1]?.type == AmmoType.CRYSTAL_ARROW) {
            if (AmmoDefinition.NO_AMMO_WEAPONS[bot.equipment.weapon?.id ?: -1]?.type == AmmoType.CRYSTAL_ARROW)
                rangedCrystalInUse = true
            else if (rangedCrystalInUse && bot.equipment.weapon == null) rangedCrystalExhausted = true
        }
        if (weapon != null && bot.equipment.weapon?.id != weapon &&
            !(purpose == BotGearPurpose.RANGED &&
                AmmoDefinition.NO_AMMO_WEAPONS[weapon]?.type == AmmoType.CRYSTAL_ARROW &&
                AmmoDefinition.NO_AMMO_WEAPONS[bot.equipment.weapon?.id ?: -1]?.type == AmmoType.CRYSTAL_ARROW)) {
            combatConfigured = false
            clearMagic()
            if (chaosTrip && weapon in bot.inventory) return false
            bankToPrepare("the wrong weapon is wielded")
            return false
        }
        if (purpose == BotGearPurpose.MAGIC) {
            if (!BotCombatActionHandler.mayGainExperience(bot, SKILL_MAGIC)) {
                bot.combat.target = null
                clearMagic()
                stop()
                return false
            }
            val definition = selected.spell ?: return false
            if (magicOnly && bot.combat.stance == CombatStance.DEFENSIVE) {
                val style = bot.combat.weapon.typeDef.styles.firstOrNull { it.stance != CombatStance.DEFENSIVE }
                    ?: return false
                bot.combat.weapon.changeStyle(style.button)
            }
            if (bot.spellbook != definition.spellbook || bot.magic.level < definition.level ||
                !BotCombatActionHandler.canUseSpellbook(bot, definition.spellbook)) {
                clearMagic()
                stop()
                return false
            }
            if (Magic.checkRequirements(bot, definition, true) == null) {
                combatConfigured = false
                clearMagic()
                // A spell can fail for more than its runes, and a trip for runes the bot has would be dropped.
                val short = runeSupplies().filter { it.isShort(bot) }
                if (short.isNotEmpty()) bankFor(*short.toTypedArray()) else bankToPrepare("the spell can't be cast")
                return false
            }
            if (definition.button == -1) {
                bot.combat.magic.isAutocasting = false
                bot.combat.magic.autocastSpell = CombatSpellDefinition.NONE
                combatConfigured = true
                return true
            }
            if (!combatConfigured || !bot.combat.magic.isAutocasting || bot.combat.magic.autocastSpell != definition) {
                combatConfigured = handler.combat.setAutocastSpell(definition)
            }
            return combatConfigured
        }
        if (!combatConfigured) clearMagic()
        val ammo = selected.rangedAmmunition.takeIf { purpose == BotGearPurpose.RANGED }
        if (ammo != null && bot.equipment.computeAmountForId(ammo) == 0) {
            // Ammunition still in the inventory is wielded at the bank, which the kit can't tell is short.
            val need = ammoSupply()
            if (need != null && need.isShort(bot)) bankFor(need) else bankToPrepare("ammunition to wield")
            return false
        }
        // Recheck after level changes as well as equipment changes.
        val allowed = trainingStyles(bot.combat.weapon.typeDef.styles)
        if (allowed.isEmpty()) {
            bot.combat.target = null
            stop()
            return false
        }
        val aim = BotGoals.meleeAim(bot)
        if (!combatConfigured || bot.combat.weapon.styleDef !in allowed || aim != styledForAim) {
            styledForAim = aim
            bot.combat.weapon.changeStyle(selectCombatStyle(allowed).button)
            combatConfigured = true
        }
        return true
    }

    private fun trainingPurposeNeeded(): Boolean = when (val goal = trainingGoal) {
        -1 -> BotCombatActionHandler.trainingPurposeEligible(bot, purpose)
        in 0..6 -> BotCombatActionHandler.wantsToTrain(bot, goal!!) && when (purpose) {
            BotGearPurpose.MAGIC -> goal == SKILL_MAGIC || goal == SKILL_HITPOINTS
            BotGearPurpose.RANGED -> goal == SKILL_RANGED || goal == SKILL_DEFENCE || goal == SKILL_HITPOINTS
            BotGearPurpose.MELEE -> goal in setOf(SKILL_ATTACK, SKILL_STRENGTH, SKILL_DEFENCE, SKILL_HITPOINTS)
            else -> false
        }
        else -> true
    }

    /**
     * Prefers styles advancing the selected combat goal, retaining incidental Hitpoints as a valid fallback.
     * Profit and non-combat goals such as Slayer retain every account-compatible native style.
     */
    fun trainingStyles(styles: Iterable<CombatStyleDefinition>): List<CombatStyleDefinition> {
        val allowed = BotCombatActionHandler.allowedStyles(bot, styles)
        val goal = trainingGoal ?: return allowed
        if (goal !in -1..6) return allowed
        val wanted = if (goal == -1) BotCombatActionHandler.wantedCombatSkills(bot)
            else setOf(goal).filterTo(HashSet()) { BotCombatActionHandler.wantsToTrain(bot, it) }
        val unfinished = allowed.filter { style -> style.exp.any { it in wanted } }
        return unfinished.ifEmpty { if (SKILL_HITPOINTS in wanted) allowed else emptyList() }
    }

    private fun selectCombatStyle(styles: List<CombatStyleDefinition>): CombatStyleDefinition {
        val weaponId = bot.equipment.weapon?.id
        val ammoId = bot.equipment[Equipment.AMMUNITION]?.id
        trainingStyleSkill?.let { skill ->
            val focused = styles.filter { it.exp.size == 1 && skill in it.exp }
            if (focused.isNotEmpty()) {
                return weaponId?.let { BotCombatGearScore.bestStyle(bot, it, purpose, ammoId, focused) }
                    ?: focused.first()
            }
        }
        if (queenTrip) {
            val weapon = bot.equipment.weapon?.id?.let(::equipDef)
            return styles.maxBy { weapon?.getBonus(it.bonus.index) ?: 0 }
        }
        if (purpose == BotGearPurpose.RANGED) {
            return weaponId?.let { BotCombatGearScore.bestStyle(bot, it, purpose, ammoId, styles) }
                ?: styles.first()
        }

        fun getDefaultStyle(): CombatStyleDefinition {
            return if (bot.personality.isIntelligent && randBoolean() && bot.strength.staticLevel < 99)
                styles.firstOrNull { it.exp.contains(Skill.STRENGTH) } ?: styles.random() else styles.random()
        }

        // A bot working toward a melee level mostly trains that skill alone.
        val aim = BotGoals.meleeAim(bot)
        if (aim != null && rand(bot.memory.goals.focus())) {
            styles.firstOrNull { it.exp.size == 1 && aim in it.exp }?.let { return it }
        }

        // Intelligent bots are more likely to use the controlled style.
        if (rand(bot.personality.intelligence) && randBoolean()) {
            val controlled = styles.firstOrNull { it.stance == CombatStance.CONTROLLED }
            if (controlled != null) {
                return controlled
            }
        }

        // Otherwise selection is based on current static levels if intelligent enough.
        if (bot.personality.isIntelligent || rand(bot.personality.intelligence)) {
            var (lowestSkill, level) = Pair(SKILL_ATTACK, bot.attack.staticLevel)
            if (level > bot.strength.staticLevel) {
                level = bot.strength.staticLevel
                lowestSkill = SKILL_STRENGTH
            }
            if (level > bot.defence.staticLevel) {
                lowestSkill = SKILL_DEFENCE
            }
            return styles.firstOrNull { it.exp.contains(lowestSkill) } ?: getDefaultStyle()
        }

        // Lastly, select the default style.
        return getDefaultStyle()
    }
}
