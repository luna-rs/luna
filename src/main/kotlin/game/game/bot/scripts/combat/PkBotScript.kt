package game.bot.scripts.combat

import api.bot.Suspendable.delay
import api.bot.action.BotCombatActionHandler
import api.bot.action.PkCombatObservations
import api.bot.action.PkLoadoutPreparation
import api.bot.isRealBot
import engine.bot.coordinator.PkCoverage
import engine.bot.coordinator.PkRuneRestocking
import engine.bot.coordinator.ScavengingCoordinator
import engine.bot.event.BotEventParticipant
import api.bot.action.PkClanPolicy
import api.bot.script.BotScript
import api.bot.social.BotFriendships
import api.bot.social.BotSocialInteractions
import api.bot.social.BotWildernessLures
import api.bot.script.BotScriptData
import api.bot.script.recentEscape
import api.bot.webwalk.plan.BankAccess
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.*
import engine.bot.gear.BotGearPurpose
import engine.bot.speech.BotReactionSpeechPool
import engine.bot.speech.BotReactionSpeechPool.ReactionSpeech
import com.google.common.collect.ImmutableList
import com.google.gson.JsonObject
import engine.controllers.Controllers.inWilderness
import engine.controllers.MultiCombatAreaListener
import engine.controllers.WildernessLocatableController.levelAt
import io.luna.game.model.EntityState
import io.luna.game.model.LocatableDistanceComparator
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.SkullIcon
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPkPreference.Purpose
import io.luna.game.model.mob.bot.speech.BotSpeech
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

/**
 * Wilderness PK bot behaviour script.
 *
 * This script sends a bot into the Wilderness, moves it through configured PK hotspots, searches for valid player
 * targets, and reacts to combat encounters. Once the configured [duration] expires, the bot attempts to flee the
 * Wilderness and finish safely.
 *
 * Movement reuses verified anchors and existing travel helpers. Recreational SKILL sessions stay in low Edgeville;
 * their geographic restriction belongs to this session rather than the account's ordinary combat activities.
 *
 * @param bot The bot controlled by this script.
 * @param duration The maximum amount of time this script should actively PK before fleeing.
 * @param soloClanOuting One outing's confidence-based permission to hunt without another online clanmate.
 * @param purpose The purpose of this outing. A clan call can change the trip without changing the saved profile.
 * @author lare96
 */
class PkBotScript(bot: Bot, val duration: Duration,
                  val soloClanOuting: Boolean = PkClanPolicy.chooseSolo(bot),
                  internal val purpose: Purpose? = bot.preferences.pk?.purpose()) : BotScript(bot) {

    /**
     * Restores the outing's remaining duration, solo decision and current destination without rerolling identity.
     */
    constructor(bot: Bot, data: PkData) :
        this(bot, data.duration, data.soloClanOuting, data.purpose ?: bot.preferences.pk?.purpose()) {
        patrolArea = data.patrolArea
        patrolDestination = data.patrolDestination?.takeIf { it in outingPatrolGroups().flatten() &&
            allowsHuntingAt(it) && bot.recentEscape?.avoids(it) != true }
    }

    override val actionSafety = ActionSafety.COMBAT

    /**
     * Shared native eligibility checks, also used by the combat child's equipment-switch loop.
     */
    private val combatPolicy = BotCombatActionHandler(bot, handler)
    private val observations = PkCombatObservations(bot)
    private val preparation = PkLoadoutPreparation(bot, handler)
    private val clan = PkClanPolicy(bot, purpose)
    private val clanDepth by lazy { clanHuntingDepth(clan.cape) }

    /**
     * Runtime preparation state. Reloaded sessions rebuild their kit; normal combat pauses keep the current pack.
     * Restocking suppresses owned pursuits and clears native auto-attacks while escape or banking is in progress.
     */
    private var preparationState = PreparationState.NOT_PREPARED
        set(value) {
            field = value
            if (value == PreparationState.PREPARING || value == PreparationState.RESTOCKING ||
                value == PreparationState.LEAVING) bot.combat.target = null
        }

    /**
     * Bounds a prepared clan outing's wait for nearby hunting company.
     */
    private var clanRallyStartedAt: Long? = null
    private var nextClanCallAt = 0L

    /**
     * Separates our reviews from other members and gives a fresh focus time to launch before switching again.
     */
    private var reviewedClanFocus: Player? = null
    private var nextClanFocusReview = 0L

    /**
     * One recently unreachable opponent, retained briefly so patrol does not immediately restart the same chase.
     */
    private var stalledTarget: Pair<Long, Long>? = null

    /**
     * Keeps a rune-short hybrid on its prepared physical styles until it packs its next kit.
     */
    private var allowMagic = true
    private var event: BotEventParticipant? = null
    private var eventFightQueued = false

    /**
     * Keeps resupply separate from a final departure, so an aborted trip cannot restart after prices change.
     *
     * @author lare96
     */
    private enum class PreparationState { NOT_PREPARED, PREPARING, READY, RESTOCKING, LEAVING }

    /**
     * Leaves escape and bank preparation with the parent instead of repeatedly queuing defensive combat children.
     */
    fun isRestocking(): Boolean = preparationState == PreparationState.PREPARING ||
        preparationState == PreparationState.RESTOCKING || preparationState == PreparationState.LEAVING

    /**
     * Counts a ready wilderness parent even while its ordinary combat child is running.
     */
    internal fun coverageActive(now: Long): Boolean = event == null && !isTerminated() && !isFinished() &&
        preparationState == PreparationState.READY && now < expireAt && bot.inWilderness() &&
        insidePatrolArea(bot.position) && (!isGroupOuting() || clanReadyToHunt() || bot.combat.target is Player)

    /**
     * Identifies a live departure that can reserve coverage while normal preparation and travel finish.
     */
    internal fun coverageIncoming(now: Long): Boolean = event == null && !isTerminated() && !isFinished() &&
        preparationState != PreparationState.RESTOCKING && preparationState != PreparationState.LEAVING &&
        now < expireAt && !coverageActive(now)

    internal var patrolArea: PkPatrolArea? = null

    internal fun coveragePurpose(): Purpose? = purpose.takeUnless { it == Purpose.CLAN && soloClanOuting }

    internal fun readyForClanPatrol(): Boolean = isGroupOuting() && preparationState == PreparationState.READY &&
        insidePatrolArea(bot.position)

    /**
     * Shared PK bot constants.
     */
    companion object {

        /**
         * How long a patrol that ran out of the Wilderness waits before going back in.
         */
        private val REENTRY_HOLD = 1.minutes

        internal fun forEvent(bot: Bot, participant: BotEventParticipant, area: PkPatrolArea): PkBotScript =
            PkBotScript(bot, Duration.ZERO, soloClanOuting = true, purpose = Purpose.VALUE).apply {
                event = participant
                expireAt = Long.MAX_VALUE
                patrolArea = area
                preparationState = PreparationState.READY
            }

        /**
         * Shared patrol groups for hunting and supply-starved scavenging.
         */
        internal fun patrolGroups(bot: Bot, area: PkPatrolArea? = null,
                                  purpose: Purpose? = bot.preferences.pk?.purpose()): List<List<Position>> {
            return if (purpose == Purpose.SKILL) {
                if (area != null && area != PkPatrolArea.EDGEVILLE) return emptyList()
                listOf(PkArea.LOW_LEVEL.anchors.filter { it.regionId == PkPatrolArea.EDGEVILLE_REGION &&
                    levelAt(it) > 0 && bot.recentEscape?.avoids(it) != true }).filter { it.isNotEmpty() }
            } else hotspotGroups(bot, area, purpose)
        }

        /**
         * Solo hunters have several lower Wilderness routes. Clan routes are shared by cape and spread between
         * the shallower multi-combat areas and deeper camps.
         */
        internal fun hotspotGroups(bot: Bot, area: PkPatrolArea? = null,
                                    purpose: Purpose? = bot.preferences.pk?.purpose()): List<List<Position>> {
            if (purpose == Purpose.SKILL) return emptyList()
            val clanDepth = if (purpose == Purpose.CLAN) clanHuntingDepth(PkClanPolicy(bot, purpose).cape) else 0
            val groups = mutableListOf(
                PkArea.LOW_LEVEL.anchors.filter { it.regionId == PkPatrolArea.EDGEVILLE_REGION },
                PkArea.GREEN_DRAGONS.anchors)
            if (clanDepth in 1..29) {
                return listOf(PkArea.LOW_LEVEL.anchors, PkArea.CHAOS_TEMPLE_LVL_10.anchors, PkArea.BANDIT_CAMP.anchors,
                    LOW_LEVEL_ANCHOR_POINTS.filter { it.x in 3008..3071 && it.y in 3600..3647 },
                    PkArea.GRAVEYARD_OF_SHADOWS.anchors).map { anchors ->
                    anchors.filter { levelAt(it) in clanDepth..29 && MultiCombatAreaListener.inside(it) &&
                        bot.recentEscape?.avoids(it) != true && (area == null || PkPatrolArea.at(it) == area) }
                }.filter { it.isNotEmpty() }
            }
            if (purpose == Purpose.GENERIC) groups += listOf(
                PkArea.ABYSS_ENTRY_MAGE.anchors, PkArea.EDGEVILLE_DUNGEON.anchors, PkArea.GREEN_DRAGONS_WEST.anchors,
                PkArea.GREEN_DRAGONS_EAST.anchors, PkArea.BANDIT_CAMP.anchors, PkArea.CHAOS_TEMPLE_LVL_10.anchors)
            if (purpose == Purpose.CLAN) groups += listOf(
                PkArea.RUINS_LVL_30.anchors, PkArea.GREEN_DRAGONS_NORTH.anchors, PkArea.RED_DRAGONS.anchors)
            if (purpose == Purpose.CLAN || bot.combatLevel >= 70) groups += listOf(
                listOfNotNull(SubZone.WILDERNESS_AGILITY.entrance(bot)),
                listOfNotNull(SubZone.KBD_LAIR.entrance(bot)),
                listOf(SubZone.DEEP_WILDERNESS_RUNITE_ROCKS.inside),
                PkArea.DEMONIC_RUINS.anchors)
            val minimumDepth = maxOf(1, clanDepth)
            val escape = bot.recentEscape
            return groups.map { group -> group.filter { it.z == 0 && levelAt(it) >= minimumDepth &&
                escape?.avoids(it) != true && (area == null || PkPatrolArea.at(it) == area) } }
                .filter { it.isNotEmpty() }
        }

        /**
         * Keeps some clans on deep patrols while other clans contest the lower multi-combat camps.
         * Every member of a clan uses the same depth policy, including members who answer a call.
         */
        private fun clanHuntingDepth(cape: Int?): Int =
            if (cape != null && ((cape - 4315) / 2) % 5 != 0) 5 else 30

        private fun capeIndex(bot: Bot): Int = ((PkClanPolicy(bot).cape ?: 4315) - 4315) / 2

        internal fun clanRallyAnchor(bot: Bot): Position? {
            val groups = hotspotGroups(bot, purpose = Purpose.CLAN)
            if (groups.isEmpty()) return null
            val index = capeIndex(bot)
            val anchors = groups[index % groups.size]
            return anchors[index / groups.size % anchors.size]
        }

        private const val MIN_TRAVEL_SEARCH_CYCLES = 4
        private const val MAX_TRAVEL_SEARCH_CYCLES = 8
        private const val TRAVEL_SEARCH_LIMIT = 8

        /**
         * Low-level Wilderness anchor points used for entering, escaping, and returning toward safer Wilderness levels.
         *
         * These are spread across the lower Wilderness so bots do not always enter or escape through the exact same
         * tile.
         */
        val LOW_LEVEL_ANCHOR_POINTS = listOf(
            Position(2978, 3607, 0),
            Position(3030, 3611, 0),
            Position(3079, 3620, 0),
            Position(3100, 3633, 0),
            Position(3164, 3616, 0),
            Position(3198, 3618, 0),
            Position(3234, 3637, 0),
            Position(3274, 3612, 0),
            Position(3331, 3640, 0),
            Position(3367, 3641, 0),
            Position(3162, 3668, 0),
            Position(3251, 3662, 0),
            Position(3310, 3672, 0),
            Position(3060, 3662, 0),
            Position(3020, 3667, 0),
            Position(2987, 3672, 0),
            Position(2969, 3667, 0),
            Position(3102, 3671, 0),
            Position(3143, 3677, 0)
        )

        class PkData : BotScriptData() {
            var duration = Duration.ZERO
            var soloClanOuting = false
            var purpose: Purpose? = null
            var patrolDestination: Position? = null
            internal var patrolArea: PkPatrolArea? = null
            override fun load(data: JsonObject) {
                duration = data.get("duration").asLong.milliseconds
                soloClanOuting = data.get("soloClanOuting")?.asBoolean ?: false
                purpose = Purpose.entries.firstOrNull { it.name == data.get("purpose")?.asString }
                val savedArea = data.get("patrolArea")?.takeIf { it.isJsonPrimitive }?.asString
                patrolArea = PkPatrolArea.staffed.firstOrNull { it.name == savedArea }
                patrolDestination = data.getAsJsonObject("patrol")?.let {
                    Position(it.get("x").asInt, it.get("y").asInt, it.get("z").asInt)
                }
            }

            override fun save(data: JsonObject) {
                data.addProperty("duration", duration.inWholeMilliseconds)
                data.addProperty("soloClanOuting", soloClanOuting)
                purpose?.let { data.addProperty("purpose", it.name) }
                patrolArea?.let { data.addProperty("patrolArea", it.name) }
                patrolDestination?.let { position ->
                    data.add("patrol", JsonObject().apply {
                        addProperty("x", position.x)
                        addProperty("y", position.y)
                        addProperty("z", position.z)
                    })
                }
            }
        }
    }

    /**
     * Common Wilderness PK areas that bots can travel through while looking for targets.
     *
     * Each area contains a set of region ids used for rough location grouping and a list of anchor points used for
     * wandering, routing, and hotspot selection.
     *
     * @property regions The map region ids covered by this PK area.
     * @property anchors Known walkable anchor points inside or near this PK area.
     */
    enum class PkArea(val regions: Set<Int>, val anchors: List<Position>) {

        /**
         * Runecrafters approaching the Wilderness Mage of Zamorak for native Abyss entry.
         */
        ABYSS_ENTRY_MAGE(regions = setOf(SubZone.ABYSS_ENTRY_MAGE.inside.regionId),
                         anchors = listOf(SubZone.ABYSS_ENTRY_MAGE.inside)),

        /**
         * Chaos-druid herb hunters in the Wilderness section of Edgeville Dungeon.
         * Reuses the gathering subzone's entrance anchor and the shared dungeon web-walking route.
         */
        EDGEVILLE_DUNGEON(regions = setOf(12443),
                          anchors = listOf(SubZone.EDGEVILLE_DUNGEON_CHAOS_DRUIDS.inside)),

        /**
         * Lower Wilderness routes near the ditch and early Wilderness combat levels.
         */
        LOW_LEVEL(regions = setOf(11831, 12087, 12343, 12599, 12855, 13111),
                  anchors = listOf(Position(2962, 3558, 0),
                                   Position(2984, 3563, 0),
                                   Position(2998, 3567, 0),
                                   Position(3023, 3570, 0),
                                   Position(3039, 3561, 0),
                                   Position(3052, 3549, 0),
                                   Position(3067, 3542, 0),
                                   Position(3088, 3542, 0),
                                   Position(3096, 3547, 0),
                                   Position(3091, 3528, 0),
                                   Position(3106, 3529, 0),
                                   Position(3131, 3543, 0),
                                   Position(3163, 3533, 0),
                                   Position(3193, 3533, 0),
                                   Position(3209, 3548, 0),
                                   Position(3182, 3554, 0),
                                   Position(3194, 3571, 0),
                                   Position(3221, 3558, 0),
                                   Position(3234, 3542, 0),
                                   Position(3254, 3548, 0),
                                   Position(3275, 3556, 0),
                                   Position(3287, 3539, 0),
                                   Position(3300, 3552, 0),
                                   Position(3308, 3566, 0))),

        /**
         * Level-10 Chaos Temple area and the nearby low-to-mid Wilderness routes.
         */
        CHAOS_TEMPLE_LVL_10(regions = setOf(12856),
                            anchors = listOf(Position(3207, 3587, 0),
                                             Position(3210, 3610, 0),
                                             Position(3217, 3629, 0),
                                             Position(3234, 3638, 0),
                                             Position(3255, 3632, 0),
                                             Position(3238, 3620, 0),
                                             Position(3239, 3612, 0),
                                             Position(3238, 3600, 0),
                                             Position(3227, 3609, 0),
                                             Position(3229, 3587, 0))),

        /**
         * Graveyard of Shadows hotspot and surrounding level-20s Wilderness movement routes.
         */
        GRAVEYARD_OF_SHADOWS(regions = setOf(12601),
                             anchors = listOf(Position(3140, 3705, 0),
                                              Position(3151, 3697, 0),
                                              Position(3160, 3707, 0),
                                              Position(3176, 3695, 0),
                                              Position(3189, 3699, 0),
                                              Position(3193, 3676, 0),
                                              Position(3192, 3655, 0),
                                              Position(3182, 3651, 0),
                                              Position(3145, 3654, 0),
                                              Position(3144, 3668, 0),
                                              Position(3154, 3670, 0),
                                              Position(3163, 3670, 0),
                                              Position(3178, 3671, 0),
                                              Position(3172, 3678, 0),
                                              Position(3185, 3672, 0))),

        /**
         * Green dragon hotspot routes near the western level-20s Wilderness.
         */
        GREEN_DRAGONS(regions = setOf(12345, 12601),
                      anchors = listOf(Position(3078, 3707, 0),
                                       Position(3100, 3707, 0),
                                       Position(3102, 3698, 0),
                                       Position(3120, 3699, 0),
                                       Position(3118, 3685, 0),
                                       Position(3132, 3695, 0),
                                       Position(3143, 3701, 0),
                                       Position(3155, 3706, 0),
                                       Position(3153, 3699, 0),
                                       Position(3170, 3708, 0),
                                       Position(3176, 3696, 0),
                                       Position(3188, 3699, 0),
                                       Position(3082, 3681, 0))),

        /**
         * Green dragon hunters in the western level-13 Wilderness camp.
         */
        GREEN_DRAGONS_WEST(regions = setOf(11832),
                           anchors = listOf(Position(2977, 3611), Position(2982, 3618))),

        /**
         * Green dragon hunters north of the Lava Maze's southern approach.
         */
        GREEN_DRAGONS_NORTH(regions = setOf(12347),
                            anchors = listOf(Position(3098, 3821), Position(3118, 3820))),

        /**
         * Green dragon hunters in the eastern Wilderness camp.
         */
        GREEN_DRAGONS_EAST(regions = setOf(13369),
                           anchors = listOf(Position(3339, 3694), Position(3346, 3707))),

        /**
         * Red dragon hunters on Red Dragon Isle.
         */
        RED_DRAGONS(regions = setOf(12603, 12859, 12604),
                    anchors = listOf(Position(3190, 3834), Position(3180, 3850),
                                     Position(3213, 3819), Position(3222, 3829))),

        /**
         * Bandit Camp and nearby west Wilderness routes.
         */
        BANDIT_CAMP(regions = setOf(12089),
                    anchors = listOf(Position(3016, 3657, 0),
                                     Position(3016, 3674, 0),
                                     Position(3017, 3702, 0),
                                     Position(3056, 3660, 0),
                                     Position(3068, 3666, 0),
                                     Position(3068, 3691, 0),
                                     Position(3039, 3698, 0),
                                     Position(3030, 3705, 0),
                                     Position(3050, 3708, 0),
                                     Position(3037, 3673, 0),
                                     Position(3038, 3653, 0))),

        /**
         * Forgotten Cemetery hotspot and surrounding level-30s Wilderness routes.
         */
        THE_FORGOTTEN_CEMETERY(regions = setOf(11834),
                               anchors = listOf(Position(2958, 3718, 0),
                                                Position(2973, 3723, 0),
                                                Position(2989, 3716, 0),
                                                Position(2999, 3718, 0),
                                                Position(3003, 3731, 0),
                                                Position(3003, 3744, 0),
                                                Position(3002, 3769, 0),
                                                Position(2966, 3772, 0),
                                                Position(2953, 3754, 0),
                                                Position(2966, 3750, 0),
                                                Position(2984, 3752, 0),
                                                Position(2976, 3735, 0),
                                                Position(2981, 3734, 0))),

        /**
         * Western level-20 ruins routes.
         */
        RUINS_LVL_20(regions = setOf(11833),
                     anchors = listOf(Position(2960, 3653, 0),
                                      Position(2969, 3656, 0),
                                      Position(2993, 3653, 0),
                                      Position(3000, 3664, 0),
                                      Position(3000, 3676, 0),
                                      Position(2993, 3695, 0),
                                      Position(2980, 3705, 0),
                                      Position(2967, 3695, 0),
                                      Position(2997, 3701, 0),
                                      Position(2981, 3668, 0))),

        /**
         * Central level-30 ruins routes near Web Chasm.
         */
        RUINS_LVL_30(regions = setOf(12602),
                     anchors = listOf(Position(3142, 3715, 0),
                                      Position(3159, 3725, 0),
                                      Position(3167, 3727, 0),
                                      Position(3179, 3734, 0),
                                      Position(3161, 3742, 0),
                                      Position(3146, 3751, 0),
                                      Position(3148, 3762, 0),
                                      Position(3154, 3767, 0),
                                      Position(3179, 3765, 0),
                                      Position(3188, 3754, 0),
                                      Position(3167, 3755, 0),
                                      Position(3192, 3743, 0),
                                      Position(3191, 3730, 0),
                                      Position(3193, 3719, 0),
                                      Position(3179, 3717, 0),
                                      Position(3162, 3715, 0),
                                      Position(3154, 3715, 0))),

        /**
         * Lava Maze and surrounding deep Wilderness routes.
         */
        LAVA_MAZE(regions = setOf(12092, 12348, 12091, 12347),
                  anchors = listOf(Position(3021, 3875, 0),
                                   Position(3040, 3887, 0),
                                   Position(3030, 3894, 0),
                                   Position(3047, 3895, 0),
                                   Position(3059, 3889, 0),
                                   Position(3045, 3876, 0),
                                   Position(3067, 3894, 0),
                                   Position(3084, 3900, 0),
                                   Position(3082, 3886, 0),
                                   Position(3101, 3893, 0),
                                   Position(3103, 3900, 0),
                                   Position(3119, 3894, 0),
                                   Position(3128, 3889, 0),
                                   Position(3123, 3873, 0),
                                   Position(3126, 3862, 0),
                                   Position(3131, 3846, 0),
                                   Position(3130, 3829, 0),
                                   Position(3120, 3823, 0),
                                   Position(3118, 3815, 0),
                                   Position(3115, 3793, 0),
                                   Position(3100, 3785, 0),
                                   Position(3091, 3797, 0),
                                   Position(3094, 3806, 0),
                                   Position(3095, 3816, 0),
                                   Position(3079, 3804, 0),
                                   Position(3076, 3808, 0),
                                   Position(3075, 3787, 0),
                                   Position(3065, 3794, 0),
                                   Position(3064, 3800, 0),
                                   Position(3065, 3813, 0),
                                   Position(3046, 3820, 0),
                                   Position(3020, 3820, 0),
                                   Position(3025, 3804, 0),
                                   Position(3035, 3790, 0),
                                   Position(3039, 3800, 0),
                                   Position(3026, 3829, 0))),

        /**
         * Demonic Ruins routes in the north-east deep Wilderness.
         */
        DEMONIC_RUINS(regions = setOf(13116),
                      anchors = listOf(Position(3271, 3894, 0),
                                       Position(3283, 3897, 0),
                                       Position(3298, 3895, 0),
                                       Position(3310, 3887, 0),
                                       Position(3322, 3877, 0),
                                       Position(3278, 3867, 0),
                                       Position(3277, 3875, 0),
                                       Position(3276, 3879, 0),
                                       Position(3277, 3886, 0)));

        // TODO@1.0 Add deep wilderness locations once doors/gates are completed.

        /**
         * Immutable list of all configured PK areas.
         */
        companion object {
            val ALL = ImmutableList.copyOf(values())
        }
    }

    /**
     * Absolute script expiry time in milliseconds.
     *
     * Once this time is reached, the bot stops hunting and attempts to flee the Wilderness.
     */
    var expireAt: Long = System.currentTimeMillis() + duration.toLong(DurationUnit.MILLISECONDS)

    /**
     * Retains the current patrol goal through combat pauses and snapshots. Short loiter periods allow local searches.
     */
    internal var patrolDestination: Position? = null
        private set
    private var nextPatrolCycle = 0L

    /**
     * Only this parent's structured hunting walk may yield to an ordinary target search.
     * Search offsets rotate through the local view, bounding candidate policy work in crowded areas.
     */
    private var huntingTravel = false
    private var huntingTravelInterrupted = false
    private var nextTravelSearchCycle = 0L
    private var travelSearchOffset = 0

    /**
     * Only this parent's clan travel may be interrupted by formation checks during a suspended web walk.
     */
    private var clanTravelDestination: Position? = null
    private var clanTravelLeader: Bot? = null
    private var clanTravelInterrupted = false

    /**
     * Restricts recreational PK trips, without changing this account's NPC training or other coordinators.
     */
    private val isSkillSession: Boolean get() = purpose == Purpose.SKILL

    /**
     * Checks the session's hunting boundary. SKILL sessions stay on the surface north of Edgeville;
     * their combat-level matchups still use the ordinary two-sided Wilderness range.
     */
    internal fun allowsHuntingAt(position: Position): Boolean = when {
        event != null -> PkPatrolArea.at(position) == patrolArea
        isSkillSession -> PkPatrolArea.at(position) == PkPatrolArea.EDGEVILLE
        else -> true
    }

    internal fun insidePatrolArea(position: Position): Boolean {
        if (purpose != Purpose.CLAN) return allowsHuntingAt(position)
        if (position.z != 0 || position.y >= 6400) return false
        val depth = levelAt(position)
        return depth >= clanDepth && (depth >= 30 || MultiCombatAreaListener.inside(position))
    }

    /**
     * Keeps both ends of an owned pursuit inside the hunting area, including after equipment suspensions.
     * Kind GENERIC fights also require a skull or a continuing defensive reason.
     * Uncertain non-kind GENERIC bots only engage a current or recently received attacker.
     * Current death loss must remain affordable after stock, skull, prayer or equipment changes.
     * Defensive combat started by another coordinator does not inherit this session boundary.
     */
    internal fun allowsPursuit(target: Player): Boolean = permitsPursuit(target) && riskAffordable()

    private fun riskAffordable(): Boolean = event != null || combatPolicy.pkRiskBudget().withinBudget

    private fun patrolReady(): Boolean = event != null || preparation.ready(allowMagic)

    private fun mayStartFight(): Boolean = event?.canStart?.invoke() != false

    /**
     * Allows a stocked Magic outing to use its remaining casts while keeping a melee fallback on melee.
     */
    internal fun allowsCombatPurpose(purpose: BotGearPurpose): Boolean = allowMagic || purpose != BotGearPurpose.MAGIC

    /**
     * Keeps target-independent risk valuation outside bounded travel scans. A synchronous clan snapshot may
     * be shared within one scan; ordinary pursuit and combat children continue to check the live clan policy.
     */
    private fun permitsPursuit(target: Player, clanReady: Boolean? = null): Boolean {
        if (BotCombatActionHandler.isRuneRunner(target) || isRestocking() || System.currentTimeMillis() >= expireAt) return false
        if (isAvoidedStalledTarget(target) && !combatPolicy.canRetaliateAgainst(target)) return false
        if (sparesFriend(target)) return false
        if (huntsLuredTarget(target)) return clan.wearingCape()
        if (!allowsHuntingAt(bot.position) || !allowsHuntingAt(target.position)) return false
        if (clan.enabled) {
            if (!clan.wearingCape()) return false
            if (clan.apparentAlly(target) && !observations.canDefendClanAgainst(target) &&
                !combatPolicy.canRetaliateAgainst(target)) return false
            if (clan.clanOuting) return (clanReady ?: clanReadyToHunt()) ||
                combatPolicy.canRetaliateAgainst(target)
        }
        if (!isGenericSession()) return true
        if (isKindGenericSession()) return target.skullIcon != SkullIcon.NONE ||
            observations.canProtectAgainst(target) || combatPolicy.canRetaliateAgainst(target) || avenges(target) ||
            defendsFriend(target)
        return !bot.personality.isUncertain || combatPolicy.canRetaliateAgainst(target) || avenges(target) ||
            defendsFriend(target)
    }

    /**
     * Whether the bot holds a grudge against [target] that it acts on when a patrol runs into them. A grudge only
     * widens who a GENERIC patrol may start on and who is picked first; the bot never travels to find anyone.
     * Event fights and skillers are left out, and so is somebody the bot was only warned about.
     */
    private fun avenges(target: Player): Boolean = event == null && !bot.preferences.isSkiller &&
        bot.memory.people.holdsGrudge(target.username) && !bot.memory.people.isHearsay(target.username)

    /**
     * Whether the bot leaves [target] alone because they are friends. It still fights back, and event fights have rules
     * of their own.
     */
    internal fun sparesFriend(target: Player): Boolean = event == null && BotFriendships.areFriends(bot, target) &&
        !combatPolicy.canRetaliateAgainst(target)

    /**
     * Whether [target] is a skulled player who is fighting a friend of the bot right now. The skull tells that the
     * friend did not start it, unless both have one.
     */
    internal fun defendsFriend(target: Player): Boolean {
        if (event != null || bot.preferences.isSkiller || target.skullIcon == SkullIcon.NONE) return false
        val victim = target.combat.target as? Player ?: return false
        return victim !== bot && victim.skullIcon == SkullIcon.NONE && target.combat.inCombat() &&
            BotFriendships.areFriends(bot, victim)
    }

    /**
     * The players this patrol has already told why it is after them.
     */
    private val revengeSaid = HashSet<String>()

    /**
     * Gives patrol a minute to choose another opponent after a fight made no attack progress.
     */
    internal fun avoidStalledTarget(target: Player, now: Long = System.currentTimeMillis()) {
        stalledTarget = target.usernameHash to now + 1.minutes.inWholeMilliseconds
    }

    /**
     * Forgets the previous failed chase once its short cooldown expires.
     */
    internal fun isAvoidedStalledTarget(target: Player, now: Long = System.currentTimeMillis()): Boolean {
        val (username, until) = stalledTarget ?: return false
        if (now >= until) {
            stalledTarget = null
            return false
        }
        return target.usernameHash == username
    }

    /**
     * Enables local observations for GENERIC PK sessions without changing the permanent purpose or style identity.
     */
    internal fun isGenericSession(): Boolean = purpose == Purpose.GENERIC &&
        !bot.preferences.isSkiller

    /**
     * Uses the established kindness threshold; saved PK purpose remains separate from the personality template.
     */
    internal fun isKindGenericSession(): Boolean = isGenericSession() && bot.personality.isKind

    /**
     * Clanmates may be anywhere online. A solo decision belongs to this outing and never changes saved allegiance.
     */
    internal fun clanCanHunt(): Boolean = !clan.clanOuting || soloClanOuting || clan.onlineMembers(activePkOnly = false).isNotEmpty()

    /**
     * Excludes independent, departing and resupplying trips from group leadership and following.
     */
    internal fun isGroupOuting(): Boolean = clan.clanOuting && !soloClanOuting && !isRestocking() &&
        System.currentTimeMillis() < expireAt

    internal fun canSupportClanOuting(): Boolean = clan.clanOuting && !soloClanOuting &&
        preparationState != PreparationState.LEAVING && System.currentTimeMillis() < expireAt

    internal fun hasNearbyClanSupport(): Boolean = isGroupOuting() && clan.inFormation()

    private fun clanReadyToHunt(): Boolean = soloClanOuting || hasNearbyClanSupport() || clan.hasOutingSupport()

    /**
     * Ends a clan outing after five minutes without nearby company or another member on the outing.
     * Progress towards the rally, combat and bank preparation reset the wait.
     */
    internal fun clanRallyExpired(now: Long = System.currentTimeMillis()): Boolean {
        if (preparationState != PreparationState.READY || !isGroupOuting() || !bot.inWilderness() ||
            !insidePatrolArea(bot.position) ||
            bot.combat.inCombat() || clanReadyToHunt()) {
            clanRallyStartedAt = null
            return false
        }
        val startedAt = clanRallyStartedAt ?: now.also { clanRallyStartedAt = it }
        return now - startedAt >= 5.minutes.inWholeMilliseconds
    }

    /**
     * Enables fresh attack evidence for kind protection and cape-based clan infighting.
     */
    internal fun observesEncounters(): Boolean = isGenericSession() || clan.enabled

    /**
     * Leaves active patrol/escape paths intact and stops incidental NPC auto-attacks. Only an idle PK parent
     * nudges away, within its hunting boundary; another coordinator's NPC training retains normal combat ownership.
     */
    fun avoidNpcCombat(npc: Npc) {
        if (bot.combat.target is Player) return
        if (bot.combat.target is Npc) bot.combat.target = null
        combatPolicy.stepAwayFrom(npc) { allowsHuntingAt(it) && levelAt(it) > 0 }
    }

    /**
     * Applies purpose-specific initiation. Kind GENERIC bots may challenge idle skulled players or protect a
     * witnessed victim, including against an unskulled aggressor. Unknown ongoing fights are left alone.
     * Non-kind uncertain bots only retaliate. Other non-kind bots can initiate, with vulnerability preference
     * applied separately unless they are stupidly confident. Clan sessions challenge other capes and witnessed
     * friendly initiators, requiring their own cape and an online clanmate unless this is a solo outing.
     * Any GENERIC bot may start on a player it holds a grudge against, or who attacks a friend of it. No bot starts on
     * a friend.
     */
    internal fun wantsToAttack(target: Player): Boolean = wantsToAttack(target, null)

    private fun wantsToAttack(target: Player, clanReady: Boolean?): Boolean {
        if (BotCombatActionHandler.isRuneRunner(target)) return false
        if (huntsLuredTarget(target)) return true
        if (clan.apparentAlly(target) && !observations.canDefendClanAgainst(target)) return false
        return when (purpose) {
            Purpose.SKILL -> BotCombatActionHandler.isPkParticipant(target)
            Purpose.VALUE -> true
            Purpose.CLAN -> clan.enabled && clan.wearingCape() &&
                (clanReady ?: clanReadyToHunt()) &&
                insidePatrolArea(bot.position) && insidePatrolArea(target.position) &&
                (!clan.apparentAlly(target) || observations.canDefendClanAgainst(target))
            Purpose.GENERIC -> avenges(target) || defendsFriend(target) || if (isKindGenericSession()) observations.canProtectAgainst(target) ||
                (target.skullIcon != SkullIcon.NONE && !target.combat.inCombat() && target.combat.target == null)
                else !bot.personality.isUncertain && !bot.preferences.isSkiller
            else -> false
        }
    }

    /**
     * Revealed victims are local opportunities for any ordinary PK outing. Native range, visibility, combat
     * ownership, kit, and risk are checked by the usual selection and combat paths.
     */
    internal fun huntsLuredTarget(target: Player): Boolean = event == null && bot.isRealBot() &&
        !bot.isEventBot && !bot.preferences.isSkiller && purpose != null && target !== bot &&
        BotWildernessLures.isHunted(target)

    /**
     * Records only attack starts visible during this session; a later damage impact supplies no new evidence.
     */
    internal fun observeAttack(attacker: Player, victim: Player) {
        if (isKindGenericSession() || clan.enabled) observations.attackStarted(attacker, victim, clan::apparentAlly)
    }

    /**
     * Maintains consecutive visible movement samples while this session or a combat child is active.
     */
    internal fun observeMovement(players: Collection<Player>) {
        if (observesEncounters()) observations.observe(players)
        maintainClanFormation()
    }

    /**
     * Preserves ordinary patrol ordering for reckless challengers. Other non-kind GENERIC bots prefer visible
     * vulnerability, while kind bots prioritize a witnessed victim's aggressor over ordinary skull challenges.
     * This ranks an already legal candidate list; it never grants permission to interfere in single combat.
     * Outside a clan outing, a player who attacks a friend comes before everyone else, and then one the bot holds a
     * grudge against.
     */
    internal fun orderTargets(targets: List<Player>): List<Player> = when {
        clan.clanOuting -> {
            val assisting = clan.onlineMembers().filter { clan.apparentAlly(it) }
                .mapNotNull { it.combat.target as? Player }.groupingBy { it }.eachCount()
            targets.sortedWith(compareByDescending<Player> { observations.canDefendClanAgainst(it) }
                .thenByDescending { assisting[it] ?: 0 })
        }
        isKindGenericSession() -> targets.sortedByDescending { observations.canProtectAgainst(it) }
        bot.preferences.pk?.purpose() == Purpose.VALUE -> targets.sortedBy { BotCombatActionHandler.isPkParticipant(it) }
        isGenericSession() && !bot.personality.isStupidlyConfident && !bot.personality.isUncertain ->
            targets.sortedByDescending { combatPolicy.pkTargetVulnerability(it, observations.isFleeing(it)) }
        else -> targets
    }.let { ordered -> if (clan.clanOuting) ordered else ordered.sortedByDescending(::avenges).sortedByDescending(::defendsFriend) }
        .let { ordered -> if (ordered.any(::huntsLuredTarget)) ordered.sortedByDescending(::huntsLuredTarget) else ordered }

    /**
     * Cooperates with nearby clanmates during a multi fight. Losing the old focus can expose a replacement at
     * once. Voluntary switches wait for the bot's own review interval and a stronger attack or defence cue.
     */
    internal fun reassessClanFocus(current: Player, now: Long = world.currentTick): Player? {
        if (!isGroupOuting() || !clan.wearingCape() || !MultiCombatAreaListener.inside(bot.position)) return null
        val currentVisible = current.state == EntityState.ACTIVE && current.isAlive && current.isViewableFrom(bot)
        if (currentVisible && (!MultiCombatAreaListener.inside(current.position) || bot.status.isImmobilized())) return null
        val interval = 4 + (bot.usernameHash % 4).toInt()
        if (reviewedClanFocus !== current) {
            reviewedClanFocus = current
            nextClanFocusReview = now + interval
        }
        if (currentVisible && now < nextClanFocusReview) return null
        nextClanFocusReview = now + interval
        val nearby = world.locator.findViewablePlayers(bot)
        val support = clan.combatSupport(nearby, now)
        val threats = observations.clanThreats().filter { it in nearby }
        if (support.isEmpty() && (threats.isEmpty() ||
            nearby.none { clan.near(it, PkClanPolicy.GROUP_RADIUS) && clan.combatAlly(it) })) return null
        val eligible = (support.keys + threats).filter {
            it !== current && it.isWithinDistance(bot, PkClanPolicy.GROUP_RADIUS) &&
                MultiCombatAreaListener.inside(it.position) && permitsPursuit(it) && wantsToAttack(it) &&
                combatPolicy.canAttackWildernessPlayer(it)
        }
        if (eligible.isEmpty() || !combatPolicy.pkRiskBudget().withinBudget) return null
        val newFocus = PkClanPolicy.selectFocus(current.takeIf { currentVisible }, eligible, support,
            observations::canDefendClanAgainst) ?: return null
        reviewedClanFocus = newFocus
        bot.log("Clan focus changed from ${current.username} to ${newFocus.username}.")
        return newFocus
    }

    /**
     * Excludes verified group members from this bot's incidental Ancient damage. Direct exchanges and visible
     * clan infighting retain native eligibility. Other spellcasters and apparent allies retain native behavior.
     */
    internal fun protectsClanSplash(target: Player): Boolean = isGroupOuting() && clan.wearingCape() &&
        clan.combatAlly(target) && bot.combat.target !== target &&
        !observations.canDefendClanAgainst(target) && !combatPolicy.canRetaliateAgainst(target)

    /**
     * Prioritizes a known aggressor over ordinary patrol travel, without interrupting another active fight.
     * Native single-combat rules may prevent intervention even when the bot witnessed an attack.
     */
    internal fun protectObservedPlayer(): Boolean {
        if ((!isKindGenericSession() && !clan.clanOuting) || bot.scriptStack.current() !== this || bot.combat.inCombat() ||
            System.currentTimeMillis() >= expireAt) return false
        val attacker = world.locator.findViewablePlayers(bot).firstOrNull {
            (if (clan.clanOuting) observations.canDefendClanAgainst(it) else observations.canProtectAgainst(it)) &&
                allowsPursuit(it) && combatPolicy.canAttackWildernessPlayer(it)
        } ?: return false
        queueFight(attacker)
        return true
    }

    /**
     * SKILL stays in low Edgeville. Other hunters visit Edgeville and the Graveyard green dragons, with
     * agility, KBD, runite and eastern greater demon destinations from combat level 70 onward.
     * Travel is delegated to the shared walker.
     */
    internal fun patrolAnchors(): List<Position> {
        return outingPatrolGroups().randomOrNull().orEmpty()
    }

    private fun outingPatrolGroups(): List<List<Position>> {
        val area = patrolArea ?: return patrolGroups(bot, purpose = purpose)
        val groups = patrolGroups(bot, area, purpose)
        if (groups.isNotEmpty() || event != null) return groups
        patrolArea = null
        return patrolGroups(bot, purpose = purpose)
    }

    /**
     * Ordinary clan outings rally on their leader's actual position instead of chasing a distant shared goal.
     * Without an available patrol member, they wait at a stable clan rally point rather than roaming alone.
     */
    internal fun selectPatrolDestination(): Position? {
        if (isGroupOuting()) {
            val members = clan.patrolMembers()
            val leader = clan.patrolLeader(members)
            if (leader !== bot) return leader.position.takeUnless { bot.recentEscape?.avoids(it) == true }
            val groups = outingPatrolGroups()
            if (groups.isEmpty()) return null
            val index = capeIndex(bot)
            val anchors = groups[index % groups.size]
            return if (members.isEmpty()) anchors[index / groups.size % anchors.size] else anchors.randomOrNull()
        }
        return patrolAnchors().randomOrNull()
    }

    /**
     * Rechecks suspended clan travel each game cycle. Leaders need nearby company and followers stop close by
     * or replan when their leader moves. Banking, escape and combat children retain their own movement.
     */
    internal fun maintainClanFormation() {
        val destination = clanTravelDestination ?: return
        if (!isGroupOuting() || bot.scriptStack.current() !== this || bot.combat.inCombat() ||
            !insidePatrolArea(bot.position)) return
        val members = clan.patrolMembers()
        val leader = clan.patrolLeader(members)
        val stop = leader !== clanTravelLeader ||
            if (leader === bot) members.isNotEmpty() && !clan.inFormation(members) else
                clan.near(leader, PkClanPolicy.FOLLOW_RADIUS) || destination.z != leader.position.z ||
                    destination.computeLongestDistance(leader.position) > PkClanPolicy.FOLLOW_RADIUS
        if (stop) {
            clanTravelInterrupted = true
            bot.navigator.cancel()
            bot.walking.clear()
        }
    }

    /**
     * A cancelled formation walk must return to the patrol loop without a recovery teleport or bank detour.
     */
    private suspend fun walkWithClan(destination: Position, radius: Int): Boolean {
        clanTravelDestination = destination
        clanTravelLeader = clan.patrolLeader()
        clanTravelInterrupted = false
        return try {
            walkHuntingRoute(destination, radius, fallback = false)
        } finally {
            clanTravelDestination = null
            clanTravelLeader = null
        }
    }

    /**
     * Races only the parent's own hunting route against a small local search. The route is fully cancelled
     * before a combat child is queued, so walker cleanup restores reflex state before the child can run.
     * Banking, fleeing, preparation and another script's movement never enter this scope.
     */
    internal suspend fun walkHuntingRoute(destination: Position, radius: Int = 0,
                                         fallback: Boolean = true): Boolean {
        if (bot.recentEscape?.avoids(destination) == true) {
            patrolDestination = null
            preparationState = PreparationState.LEAVING
            return false
        }
        huntingTravel = true
        huntingTravelInterrupted = false
        return try {
            coroutineScope {
                val travel = async {
                    handler.webWalkTo(destination, radius = radius, bank = BankAccess.NONE, fallback = fallback)
                }
                val scouting = async {
                    var target: Player? = null
                    while (target == null) {
                        delay(travelSearchCycles().ticks)
                        target = findTravelTarget()
                    }
                    target
                }
                try {
                    select {
                        travel.onAwait { it }
                        scouting.onAwait { target ->
                            huntingTravelInterrupted = true
                            travel.cancelAndJoin()
                            if (canSearchWhileTravelling() && patrolReady() && checkTarget(target)) {
                                queueFight(target)
                                coroutineContext.ensureActive()
                            }
                            false
                        }
                    }
                } finally {
                    travel.cancel()
                    scouting.cancel()
                }
            }
        } finally {
            huntingTravel = false
        }
    }

    /**
     * Rejects queued, paused and child-owned sessions before evaluating supplies or player policies.
     */
    private fun canSearchWhileTravelling(): Boolean = huntingTravel && isRunning() &&
        bot.scriptStack.current() === this && preparationState == PreparationState.READY &&
        System.currentTimeMillis() < expireAt && mayStartFight() && isActionSafe() && !bot.combat.inCombat() &&
        bot.combat.target == null && bot.inWilderness()

    /**
     * More intelligent hunters notice nearby opportunities sooner, ranging from eight to four game cycles.
     * Invalid traits use the neutral six-cycle cadence without allowing out-of-range scheduling.
     */
    private fun travelSearchCycles(): Int {
        val intelligence = bot.personality.intelligence.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.5
        return (MAX_TRAVEL_SEARCH_CYCLES -
            (MAX_TRAVEL_SEARCH_CYCLES - MIN_TRAVEL_SEARCH_CYCLES) * intelligence).roundToInt()
    }

    /**
     * Checks at most eight nearby players every four to eight cycles. The offset advances even when all candidates are
     * ineligible, so a crowded local view cannot permanently hide later players. Risk and clan availability
     * are shared only inside this synchronous poll; handoff checks them again after the route has unwound.
     */
    internal fun findTravelTarget(): Player? {
        if (!canSearchWhileTravelling() || bot.cycles < nextTravelSearchCycle) return null
        nextTravelSearchCycle = bot.cycles + travelSearchCycles()
        val nearby = world.locator.findViewablePlayers(bot).filter { it !== bot }
        if (nearby.isEmpty()) return null
        val count = minOf(TRAVEL_SEARCH_LIMIT, nearby.size)
        val offset = travelSearchOffset % nearby.size
        travelSearchOffset = (offset + count) % nearby.size
        val local = List(count) { nearby[(offset + it) % nearby.size] }
        val clanReady = !clan.clanOuting || clanReadyToHunt()
        val ordinaryHuntingArea = insidePatrolArea(bot.position)
        val eligible = local.filter { (ordinaryHuntingArea || huntsLuredTarget(it)) &&
            permitsPursuit(it, clanReady) && wantsToAttack(it, clanReady) &&
            combatPolicy.canAttackWildernessPlayer(it) }
        if (eligible.isEmpty() || !patrolReady() || !riskAffordable()) return null
        return orderTargets(eligible).firstOrNull()
    }

    /**
     * Shares ordinary patrol eligibility with travel handoff, including a fresh native legality and risk check.
     */
    private fun checkTarget(other: Player): Boolean = other !== bot && allowsPursuit(other) &&
        wantsToAttack(other) && combatPolicy.canAttackWildernessPlayer(other) &&
        (!huntsLuredTarget(other) || patrolReady())

    private fun queueFight(target: Player) {
        val participant = event
        if (avenges(target) && revengeSaid.add(target.username)) {
            BotReactionSpeechPool.take(bot, ReactionSpeech.REVENGE)?.let { bot.speechStack.pushHead(BotSpeech(it, 0)) }
        }
        val fight = when {
            participant != null -> {
                if (!participant.canStart()) return
                eventFightQueued = true
                CombatBotScript(bot, target, pkSession = this, allowPlayerRetargeting = false,
                    targetAllowed = { participant.canStart() ||
                        (bot.combat.inCombat() && bot.combat.lastCombatWith === target) })
            }
            huntsLuredTarget(target) -> CombatBotScript(bot, target, pkSession = this, allowPlayerRetargeting = false,
                targetAllowed = { BotWildernessLures.isHunted(target) && levelAt(bot.position) > 0 })
            else -> CombatBotScript(bot, target, pkSession = this)
        }
        bot.scriptStack.pushHead(fight)
    }

    override suspend fun init(resumed: Boolean): Boolean {
        if (!bot.preferences.canChooseActivity(io.luna.game.model.mob.bot.brain.BotActivity.PKING)) return true
        return false
    }

    override fun paused() {
        BotSocialInteractions.cancel(bot)
        bot.navigator.cancel()
        bot.walking.clear()
    }

    override suspend fun finish() {
        BotSocialInteractions.cancel(bot)
        if (!isPaused()) observations.clear()
    }

    override suspend fun run(): Boolean {
        if (event != null) return runEvent()
        if (BotSocialInteractions.participate(bot)) {
            delay(1.seconds)
            return false
        }
        if (!bot.preferences.canChooseActivity(io.luna.game.model.mob.bot.brain.BotActivity.PKING)) return true
        if (!clan.ensureCape() || !clanCanHunt()) {
            if (preparationState != PreparationState.LEAVING) PkCoverage.live.recordFailure(bot, PkCoverage.Failure.CLAN)
            preparationState = PreparationState.LEAVING
        }
        if (System.currentTimeMillis() > expireAt) {
            preparationState = PreparationState.LEAVING
        }
        if (preparationState == PreparationState.LEAVING) {
            return handler.combat.fleeWilderness()
        }
        val now = System.currentTimeMillis()
        if (clan.clanOuting && !soloClanOuting && now >= nextClanCallAt) {
            nextClanCallAt = now + 1.minutes.inWholeMilliseconds
            PkCoverage.live.requestClanmates(bot, this, now)
        }
        if (preparationState != PreparationState.READY || !preparation.ready(allowMagic)) {
            preparationState = if (preparationState == PreparationState.NOT_PREPARED ||
                preparationState == PreparationState.PREPARING) PreparationState.PREPARING else PreparationState.RESTOCKING
            if (bot.inWilderness()) {
                handler.combat.fleeWilderness()
                return false
            }
            if (!ActionSafety.NON_COMBAT.allows(bot)) return false
            fun preparing() = bot.scriptStack.current() === this && !isPaused() && !isTerminated() &&
                System.currentTimeMillis() <= expireAt
            val escapeDepth = outingPatrolGroups().asSequence().flatten().map { levelAt(it) }
                .filter { it > 0 }.minOrNull()
            if (!preparation.prepare(optionalPotions = true, escapeDepth = escapeDepth, potionShopUntil = expireAt,
                    allowed = ::preparing)) {
                if (!preparing() || !ActionSafety.NON_COMBAT.allows(bot)) return false
                val needsRunes = preparation.magicRestockRequired()
                PkCoverage.live.recordFailure(bot, if (needsRunes) PkCoverage.Failure.RUNES else PkCoverage.Failure.KIT)
                preparationState = PreparationState.LEAVING
                if (needsRunes) {
                    PkRuneRestocking.getScript(bot, preparation.magicSupplyRequirements().orEmpty())
                        ?.let { bot.scriptStack.softPushHead(it) }
                } else {
                    ScavengingCoordinator.detour(bot, preparation)?.let { bot.scriptStack.softPushHead(it) }
                }
                return if (bot.inWilderness()) handler.combat.fleeWilderness() else true
            }
            allowMagic = preparation.hasCarriedMagicForDeparture()
            preparationState = PreparationState.READY
            return false
        }
        if (clanRallyExpired()) {
            PkCoverage.live.recordFailure(bot, PkCoverage.Failure.CLAN)
            bot.log("Clan did not regroup within five minutes. Ending this outing.")
            preparationState = PreparationState.LEAVING
            return handler.combat.fleeWilderness()
        }
        val risk = combatPolicy.pkRiskBudget()
        if (!risk.withinBudget) {
            PkCoverage.live.recordFailure(bot, PkCoverage.Failure.RISK)
            preparationState = PreparationState.LEAVING
            bot.log(if (risk.hasProtectedCosmetics) "Banking protected cosmetics before another PK outing." else
                "PK death loss ${risk.deathLoss} exceeds allowance ${risk.maximumLoss}. Ending the trip safely.")
            return handler.combat.fleeWilderness()
        }

        if (bot.inventory.isFull && !bot.combat.inCombat()) {
            val noted = handler.banking.noteWildernessItems(handler.banking.wildernessLootIds(), canVisit = ::allowsHuntingAt) {
                !isTerminated() && !isPaused() && System.currentTimeMillis() <= expireAt &&
                    preparationState == PreparationState.READY && preparation.ready(allowMagic) &&
                    combatPolicy.pkRiskBudget().withinBudget
            }
            if (!noted && bot.inventory.isFull) preparationState = PreparationState.RESTOCKING
            return false
        }

        return patrol()
    }

    private suspend fun runEvent(): Boolean {
        if (!mayStartFight() || !bot.isAlive) return true
        if (!bot.combat.inCombat() && (eventFightQueued || isRestocking())) return true
        if (!eventFightQueued) return patrol()
        // Supply replacement waits until the native combat window has ended, including incoming attacks.
        val attacker = bot.combat.lastCombatWith as? Player
        if (attacker != null && attacker.combat.target === bot && checkTarget(attacker)) queueFight(attacker)
        delay(1.seconds)
        return false
    }

    private suspend fun patrol(): Boolean {
        if (checkCombat()) {
            bot.log("checkCombat handled current state.")
            delay(1.seconds, 3.seconds)
            return false
        }

        if (!enterWild()) {
            bot.log("enterWild returned false.")
            delay(1.seconds, 3.seconds)
            return false
        }

        if (searchAndAttack()) return false
        travelToNewArea()

        if (!searchAndAttack()) {
            bot.log("No target found. Delaying before retry.")
            delay(1.seconds, 3.seconds)
            return false
        }

        bot.log("Target found. Combat script should now be active.")
        // The paused parent must resume after its combat child; selecting a fight does not complete the session.
        return false
    }

    override fun snapshot(): PkData {
        val remaining = expireAt - System.currentTimeMillis()
        val data = PkData()
        data.duration = remaining.coerceAtLeast(0).milliseconds
        data.soloClanOuting = soloClanOuting
        data.purpose = purpose
        data.patrolDestination = patrolDestination
        data.patrolArea = patrolArea
        return data
    }

    /**
     * Handles the bot's current combat state.
     *
     * If the bot is attacked outside the Wilderness, it routes back to safety. Wilderness NPC combat retains
     * existing travel or takes an idle local retreat step. Wilderness player combat pushes a dedicated
     * [CombatBotScript] so the bot can fight back using combat-specific behaviour.
     *
     * @return `true` if combat state was handled this tick, otherwise `false`.
     */
    suspend fun checkCombat(): Boolean {
        val attacker = bot.combat.lastCombatWith

        if (bot.combat.inCombat() && attacker != null) {
            bot.log(
                "In combat. attacker=${attacker.javaClass.simpleName}, " +
                        "inWilderness=${bot.inWilderness()}, attacker=$attacker"
            )

            if (!bot.inWilderness()) {
                if (event != null) return true
                bot.log("Bot is in combat outside wilderness. Routing to safety.")
                handler.webWalkTo(SubZone.HOME, bank = BankAccess.NONE, fallback = false)
                return true
            } else if (attacker is Npc) {
                avoidNpcCombat(attacker)
                return allowsHuntingAt(bot.position)
            } else if (attacker is Player) {
                if (event != null && (!mayStartFight() || !checkTarget(attacker))) return true
                bot.log("Player attacker detected. Pushing CombatBotScript for $attacker")
                if (event == null && WildernessDefence.attackingPlayer(bot) === attacker) {
                    // Defending itself is not a hunt: answer the way any bot does, outside the patrol's rules.
                    bot.scriptStack.pushHead(CombatBotScript(bot, attacker, WildernessDefence.respond(bot, attacker),
                        WildernessDefence.defenceSession(this, attacker)))
                    return true
                }
                queueFight(attacker)
                return true
            }
        }

        return false
    }

    /**
     * Searches nearby viewable players and queues a combat child for the first eligible target.
     *
     * Candidates must pass the shared Wilderness, visibility, combat-level, controller and single-combat checks.
     * If multiple candidates are found, the bot may sort them by distance or health. The child owns equipment
     * readiness, reaction timing and the first attack; this patrol never attacks directly.
     *
     * @return `true` if a combat child was queued, otherwise `false`.
     */
    fun searchAndAttack(): Boolean {
        if (!mayStartFight()) return false

        if (bot.combat.inCombat()) {
            bot.log("Skipping target search because bot is already in combat.")
            return false
        }

        if (!bot.inWilderness()) {
            bot.log("Skipping target search because bot is not in wilderness.")
            return false
        }

        val targets = ArrayList<Player>()
        for (other in world.locator.findViewablePlayers(bot)) {
            if (checkTarget(other)) {
                targets += other
            }
        }

        bot.log("Found ${targets.size} candidate targets in view.")

        if (targets.size > 1) {
            if (rand(1 of 3)) {
                bot.log("Sorting candidate targets by distance.")
                targets.sortWith(LocatableDistanceComparator(bot))
            } else if (rand(1 of 4)) {
                bot.log("Sorting candidate targets by health percent.")
                targets.sortBy { it.healthPercent }
            } else {
                bot.log("Leaving candidate targets unsorted.")
            }
        }

        for (other in orderTargets(targets)) {
            if (checkTarget(other)) {
                bot.log("Selected target $other. Pushing CombatBotScript.")
                // The child owns the first attack, after its reaction delay and carried-supply checks.
                queueFight(other)
                return true
            }
        }

        bot.log("No valid target selected after filtering.")
        return false
    }

    /**
     * Keeps an unfinished patrol goal, then loiters for 8–20 cycles after arrival before selecting another.
     * Active walking/navigation is never replaced. Nearby opponents are searched before this travel begins.
     */
    internal suspend fun travelToNewArea() {
        if (isGroupOuting() && !bot.combat.inCombat() && bot.inWilderness() &&
            !bot.navigator.isActive && bot.walking.isEmpty) {
            val members = clan.patrolMembers()
            val leader = clan.patrolLeader(members)
            if (leader !== bot) {
                patrolDestination = null
                if (!clan.near(leader, PkClanPolicy.FOLLOW_RADIUS)) {
                    walkWithClan(leader.position, PkClanPolicy.FOLLOW_RADIUS)
                }
                return
            }
            if (members.isNotEmpty() && !clan.inFormation(members)) return
            if (members.isEmpty()) {
                val rally = selectPatrolDestination() ?: run {
                    PkCoverage.live.recordFailure(bot, PkCoverage.Failure.TRAVEL)
                    preparationState = PreparationState.LEAVING
                    return
                }
                patrolDestination = rally
                if (bot.position.computeLongestDistance(rally) > PkClanPolicy.FOLLOW_RADIUS) {
                    walkWithClan(rally, PkClanPolicy.FOLLOW_RADIUS)
                }
                return
            }
        }
        if (!bot.combat.inCombat() &&
            bot.inWilderness() &&
            !bot.navigator.isActive &&
            bot.walking.isEmpty && bot.cycles >= nextPatrolCycle
        ) {
            val anchor = patrolDestination ?: selectPatrolDestination()?.also { patrolDestination = it } ?: run {
                if (event == null) PkCoverage.live.recordFailure(bot, PkCoverage.Failure.TRAVEL)
                preparationState = PreparationState.LEAVING
                return
            }
            bot.log("Travelling to PK patrol anchor=$anchor")
            val reached = if (isGroupOuting()) walkWithClan(anchor, 2) else
                walkHuntingRoute(anchor, fallback = event == null)
            if (reached && bot.position.z == anchor.z && bot.position.computeLongestDistance(anchor) <= 2) {
                patrolDestination = null
                nextPatrolCycle = bot.cycles + rand(8, 20)
            } else {
                if (!huntingTravelInterrupted && (!isGroupOuting() || !clanTravelInterrupted)) patrolDestination = null
                nextPatrolCycle = bot.cycles + 8
            }
        }
    }

    /**
     * Ensures the bot is inside the Wilderness before searching for targets.
     *
     * A SKILL session starting elsewhere in the Wilderness also returns to low Edgeville before hunting.
     * Other solo hunters usually enter at a hotspot appropriate to their combat level.
     * The existing walking helper owns travel; reaching a destination must satisfy the live hunting boundary.
     *
     * @return `true` if the bot is in the Wilderness, otherwise `false`.
     */
    internal suspend fun enterWild(): Boolean {
        if (!riskAffordable() || !clan.wearingCape() || !clanCanHunt()) return false
        val escape = bot.recentEscape
        if (!bot.inWilderness() && event == null && escape != null &&
            System.currentTimeMillis() - escape.time < REENTRY_HOLD.inWholeMilliseconds) {
            // A bot that just ran out of the Wilderness catches its breath before going back in.
            return false
        }
        if (!bot.inWilderness() || !insidePatrolArea(bot.position)) {
            val anchor = patrolDestination?.takeUnless { bot.recentEscape?.avoids(it) == true } ?: when {
                isGroupOuting() -> selectPatrolDestination()
                isSkillSession || patrolArea != null -> patrolAnchors().randomOrNull()
                rand(2 of 3) -> hotspotGroups(bot, purpose = purpose).randomOrNull()?.randomOrNull() ?: patrolAnchors().randomOrNull()
                else -> patrolAnchors().randomOrNull()
            } ?: run {
                if (event == null) PkCoverage.live.recordFailure(bot, PkCoverage.Failure.TRAVEL)
                preparationState = PreparationState.LEAVING
                return false
            }
            patrolDestination = anchor

            bot.log("Bot is outside hunting area. Walking to entry anchor $anchor")
            val radius = if (isGroupOuting()) PkClanPolicy.FOLLOW_RADIUS else 0
            var reached = if (isGroupOuting()) walkHuntingRoute(anchor, radius, fallback = false)
                else walkHuntingRoute(anchor, fallback = event == null)
            if (!reached && !huntingTravelInterrupted && !bot.inWilderness()) {
                // The hunting route spends only carried coins, so a bot that banked them behind a paid exit (the Shilo
                // Village cart) has no way out. It tries once more with its banked coins for fares, outside the race.
                reached = handler.webWalkTo(anchor, radius = radius, bank = BankAccess.COINS, fallback = false)
            }
            if (!reached && !huntingTravelInterrupted) {
                if (event == null) PkCoverage.live.recordFailure(bot, PkCoverage.Failure.TRAVEL)
                patrolDestination = null
            }

            if (!bot.inWilderness() || !insidePatrolArea(bot.position) || !clan.wearingCape() || !clanCanHunt() ||
                !riskAffordable()) {
                bot.log("Reached anchor but bot is still not in wilderness. position=${bot.position}")
                return false
            }

            bot.log("Bot entered wilderness successfully at position=${bot.position}")
        }
        return true
    }
}
