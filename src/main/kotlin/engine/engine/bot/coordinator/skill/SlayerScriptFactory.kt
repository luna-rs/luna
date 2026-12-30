package engine.bot.coordinator.skill

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatActionHandler
import engine.bot.economy.BotProductionMetrics
import engine.bot.economy.BotProductionMetrics.SlayerStage
import api.bot.action.CombatLoadout
import api.bot.action.BotSupplySources
import api.bot.action.trading.BotCashBudget
import api.bot.script.BotScript
import api.bot.script.BotScript.ActionSafety
import api.bot.script.findsDangerous
import api.bot.zone.SubZone
import api.predef.*
import com.google.common.collect.HashMultimap
import engine.bot.coordinator.BotAimCombat
import engine.bot.coordinator.CombatCoordinator
import engine.bot.coordinator.CombatCoordinator.Companion.Camp
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.controllers.Controllers.inWilderness
import game.bot.scripts.CannonBotSupport
import api.bot.boss.KalphiteQueenTrip
import game.bot.scripts.NpcCombatScript
import game.bot.scripts.combat.RockCrabBotScript
import game.bot.scripts.skills.SlayerBotScript
import game.bot.scripts.combat.npc.CampRules
import game.bot.scripts.combat.npc.MorttonSlayerSupplies
import game.bot.scripts.combat.npc.SlayerKit
import game.bot.scripts.combat.npc.SlayerTargetCamp
import game.skill.slayer.ActiveSlayerTask
import game.skill.slayer.Slayer.activeSlayerTask
import game.skill.slayer.SlayerMaster
import game.skill.slayer.SlayerTaskType
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Dispatches native Slayer assignments through skilling and general outings.
 * Assignment rolls, streaks and experience remain owned by native Slayer. Existing combat camps
 * supply readiness thresholds and names; exact task NPC IDs remain authoritative during attacks.
 * Boss alternatives reuse ordinary combat preparation: black-dragon tasks may use KBD with an owned one-handed
 * melee loadout and anti-dragon shield, while Kalphite Queen trips require their complete owned melee kit/supplies.
 * Queen sessions contain only the Queen camp so the shared script's entrance and two-form lifecycle remain intact.
 * Additional ordinary assignments use existing mapped mines, sewers, towns and combat areas without changing the
 * general combat coordinator's training or profit distribution. Their sessions retain the same owned supply checks.
 * Assignments blocked by combat level or camp coverage can be replaced through Turael's dialogue.
 *
 * @author lare96
 */
object SlayerScriptFactory : SkillingScriptFactory(SKILL_SLAYER) {
    private var Bot.slayerRetryAt by Attr.long()

    internal fun coolingDown(bot: Bot): Boolean = bot.slayerRetryAt > System.currentTimeMillis()

    internal fun delayRetry(bot: Bot, reason: SlayerStage) {
        bot.slayerRetryAt = System.currentTimeMillis() + 5 * 60_000L
        BotProductionMetrics.recordSlayer(reason)
    }

    /**
     * Verified master destinations. Unmapped masters stay unavailable until their subzones are supplied.
     * Assignment dialogue and level eligibility are shared by all five native masters.
     */
    internal val masterZones = mapOf(
        SlayerMaster.TURAEL to SubZone.TURAEL,
        SlayerMaster.MAZCHNA to SubZone.CANIFIS_MAIN,
        SlayerMaster.VANNAKA to SubZone.EDGEVILLE_DUNGEON,
        SlayerMaster.CHAELDAR to SubZone.ZANARIS_MAIN,
        SlayerMaster.DURADEL to SubZone.SHILO_VILLAGE
    )

    /**
     * Assignment-only camps verified against native task IDs, cache names and the configured spawn footprints.
     * Shared dungeons retain conservative readiness limits for their other inhabitants: bats in the ogre dungeon
     * or Karamja do not make those areas low-level destinations. Tower banshees require owned earmuffs and aberrant
     * spectres require a nose peg through the shared combat script's task-equipment policy. Other unsupported
     * specialist assignments remain unavailable.
     * Native bears already inhabit the mapped East Edgeville woods and Legends' Guild mine; exact assignment IDs
     * keep nearby guards, townspeople and spiders out of these visits without changing ordinary combat selection.
     * The northern Edgeville Dungeon's Black Demons require readiness 110 for their level-172 melee encounters
     * in the Wilderness section; native Wilderness rules and normal combat recovery remain authoritative.
     * Infernal Mage visits use the Tower's first upper floor and native spellcasting, with no special equipment
     * or scripted finishing action beyond the normal owned combat kit and supplies.
     * Gargoyle visits require an owned rock hammer carried through every bank visit; the native finishing attack
     * remains responsible for the kill and its task credit.
     * Bloodvelds share the first upper floor and require no specialist item; their native attack checks magic
     * defence while the bot retains its selected owned combat discipline.
     * Abyssal demons share the second upper floor and use native teleport reactions; sessions retain ordinary
     * target recovery rather than assuming a verified terrain safespot can hold them away.
     * Nechryael use that floor's native summoned death spawns. Canifis assignments include both citizen and wolf
     * names so the same target remains eligible through its native transformation.
     * Fremennik assignments share the supplied dungeon footprint and keep their individual readiness thresholds.
     * The shared combat preparation policy requires owned protection, finishing supplies and specialist weapons.
     */
    private val assignmentCamps: List<Camp> by lazy { listOf(
        Camp(SubZone.SLAYER_TOWER_GROUND, 15, setOf("Crawling Hand")),
        Camp(SubZone.SLAYER_TOWER_GROUND, 35, setOf("Banshee")),
        Camp(SubZone.SLAYER_TOWER_FIRST_FLOOR, 75, setOf("Infernal Mage")),
        Camp(SubZone.SLAYER_TOWER_FIRST_FLOOR, 80, setOf("Bloodveld")),
        Camp(SubZone.SLAYER_TOWER_FIRST_FLOOR, 90, setOf("Aberrant specter")),
        Camp(SubZone.SLAYER_TOWER_SECOND_FLOOR, 100, setOf("Gargoyle")),
        Camp(SubZone.SLAYER_TOWER_SECOND_FLOOR, 110, setOf("Nechryael")),
        Camp(SubZone.SLAYER_TOWER_SECOND_FLOOR, 110, setOf("Abyssal demon")),
        Camp(SubZone.CANIFIS_MAIN, 80, setOf("Man", "Woman", "Wolfman", "Wolfwoman")),
        Camp(SubZone.FREMENNIK_SLAYER_DUNGEON, 40, setOf("Cave crawler")),
        Camp(SubZone.FREMENNIK_SLAYER_DUNGEON, 45, setOf("Rockslug")),
        Camp(SubZone.FREMENNIK_SLAYER_DUNGEON, 50, setOf("Cockatrice")),
        Camp(SubZone.FREMENNIK_SLAYER_DUNGEON, 55, setOf("Pyrefiend")),
        Camp(SubZone.FREMENNIK_SLAYER_DUNGEON, 70, setOf("Basilisk")),
        Camp(SubZone.FREMENNIK_SLAYER_DUNGEON, 80, setOf("Jelly")),
        Camp(SubZone.FREMENNIK_SLAYER_DUNGEON, 90, setOf("Turoth")),
        Camp(SubZone.FREMENNIK_SLAYER_DUNGEON, 100, setOf("Kurask")),
        Camp(SubZone.EAST_EDGEVILLE_TREES, 25, setOf("Bear")),
        Camp(SubZone.LEGENDS_GUILD_MINE, 25, setOf("Bear")),
        Camp(SubZone.YANILLE_DUNGEON_CHAOS_DRUIDS, 30, setOf("Giant bat")),
        Camp(SubZone.CHAOS_DRUID_TOWER_DUNGEON, 55, setOf("Giant bat")),
        Camp(SubZone.KARAMJA_DUNGEON, 65, setOf("Giant bat")),
        Camp(SubZone.AL_KHARID_MINE, 25, setOf("Scorpion")),
        Camp(SubZone.DWARVEN_MINE, 35, setOf("Scorpion")),
        Camp(SubZone.CRAFTING_GUILD_COW_FIELD, 35, setOf("Cow", "Cow calf"), tasks = setOf(SlayerTaskType.COW)),
        Camp(SubZone.ROCK_CRABS, 45, setOf("Hobgoblin")),
        Camp(SubZone.DRAYNOR_MANOR_GHOSTS, 13, setOf("Ghost"), tasks = setOf(SlayerTaskType.GHOST)),
        Camp(SubZone.VARROCK_SEWERS, 50, setOf("Ghost")),
        Camp(SubZone.UZER_JACKALS, 15, setOf("Jackal"), tasks = setOf(SlayerTaskType.DOG)),
        Camp(SubZone.ARDOUGNE_SQUARE_THIEVING, 50, setOf("Guard dog")),
        Camp(SubZone.KALPHITE_WORKERS, 15, setOf("Kalphite Worker"), tasks = setOf(SlayerTaskType.KALPHITE)),
        Camp(SubZone.KALPHITE_SOLDIERS, 75, setOf("Kalphite Soldier"), tasks = setOf(SlayerTaskType.KALPHITE)),
        Camp(SubZone.KALPHITE_GUARDIANS, 100, setOf("Kalphite Guardian"), tasks = setOf(SlayerTaskType.KALPHITE)),
        Camp(SubZone.ZANARIS_MAIN, 65, setOf("Otherworldly being")),
        Camp(SubZone.ZANARIS_MAIN, 85, setOf("Zygomite")),
        Camp(SubZone.NORTH_SEERS_VILLAGE_MAPLES, 75, setOf("Wolf")),
        Camp(SubZone.EDGEVILLE_DUNGEON, 110, setOf("Black Demon")),
        taskCamp(SubZone.MUSA_POINT_MONKEYS, 10, SlayerTaskType.MONKEY),
        taskCamp(SubZone.DESERT_LIZARDS_SOUTHWEST, 50, SlayerTaskType.LIZARD, SlayerTaskType.DESERT_LIZARD),
        taskCamp(SubZone.DESERT_LIZARDS_NORTHWEST, 50, SlayerTaskType.LIZARD, SlayerTaskType.DESERT_LIZARD),
        taskCamp(SubZone.DESERT_LIZARDS_CENTRAL, 50, SlayerTaskType.LIZARD, SlayerTaskType.DESERT_LIZARD),
        taskCamp(SubZone.DESERT_LIZARDS_EAST, 50, SlayerTaskType.LIZARD, SlayerTaskType.DESERT_LIZARD),
        taskCamp(SubZone.ELID_CROCODILES_WEST_BANK, 65, SlayerTaskType.CROCODILE),
        taskCamp(SubZone.ELID_CROCODILES_EAST_BANK, 65, SlayerTaskType.CROCODILE),
        taskCamp(SubZone.TROLLHEIM_MOUNTAIN_TROLLS, 90, SlayerTaskType.TROLL),
        taskCamp(SubZone.KARAMJA_HARPIE_SWARMS, 65, SlayerTaskType.HARPIE_BUG_SWARM),
        taskCamp(SubZone.ASGARNIAN_ICE, 45, SlayerTaskType.ICE_WARRIOR),
        taskCamp(SubZone.ASGARNIAN_ICE, 50, SlayerTaskType.ICE_GIANT),
        taskCamp(SubZone.LEGENDS_SHADOW, 65, SlayerTaskType.SHADOW_WARRIOR),
        taskCamp(SubZone.BRIMHAVEN_RED, 95, SlayerTaskType.RED_DRAGON),
        taskCamp(SubZone.BRIMHAVEN_GREATER_DEMONS_NORTH, 75, SlayerTaskType.GREATER_DEMON),
        taskCamp(SubZone.BRIMHAVEN_GREATER_DEMONS_SOUTH, 75, SlayerTaskType.GREATER_DEMON),
        taskCamp(SubZone.BRIMHAVEN_METAL, 110, SlayerTaskType.IRON_DRAGON),
        taskCamp(SubZone.BRIMHAVEN_METAL, 120, SlayerTaskType.STEEL_DRAGON),
        taskCamp(SubZone.MORTTON_SURFACE, 30, SlayerTaskType.SHADE),
        taskCamp(SubZone.KILLERWATT_REALM, 85, SlayerTaskType.KILLERWATT),
        taskCamp(SubZone.BRAINDEATH_FEVER, 80, SlayerTaskType.FEVER_SPIDER),
        taskCamp(SubZone.SMOKE_DUNGEON, 100, SlayerTaskType.DUST_DEVIL),
        taskCamp(SubZone.ASGARNIAN_WYVERNS, 115, SlayerTaskType.SKELETAL_WYVERN),
        taskCamp(SubZone.DARK_BEAST_CAVE, 120, SlayerTaskType.DARK_BEAST),
        taskCamp(SubZone.MUDSKIPPER_MOGRES, 65, SlayerTaskType.MOGRE),
        taskCamp(SubZone.LUMBRIDGE_SWAMP_CAVES, 40, SlayerTaskType.CAVE_BUG),
        taskCamp(SubZone.LUMBRIDGE_SWAMP_CAVES, 45, SlayerTaskType.CAVE_SLIME),
        taskCamp(SubZone.LUMBRIDGE_SWAMP_CAVES, 65, SlayerTaskType.WALL_BEAST),
        taskCamp(SubZone.LIGHTHOUSE_DAGANNOTHS, 100, SlayerTaskType.DAGANNOTH),
        taskCamp(SubZone.CANIFIS_NORTH_GHOULS, 30, SlayerTaskType.GHOUL),
        taskCamp(SubZone.CANIFIS_SOUTH_GHOULS, 30, SlayerTaskType.GHOUL)
    ) }

    /**
     * Uses the native assignment's cache names for a verified footprint, including active names of dormant forms.
     * Runtime selection still binds every deliberate attack to the assignment's exact NPC IDs.
     */
    private fun taskCamp(zone: SubZone, minimum: Int, vararg tasks: SlayerTaskType): Camp =
        Camp(zone, minimum, tasks.flatMap { it.npcs }.mapNotNull {
            NpcDefinition.ALL.get(it).orElse(null)?.name
        }.toSet(), tasks = tasks.toSet())

    /**
     * Applies every native master's combat and Slayer thresholds before considering travel or dialogue.
     */
    internal fun eligibleMasters(combatLevel: Int, slayerLevel: Int): List<SlayerMaster> =
        SlayerMaster.entries.filter { combatLevel >= it.combatLevel && slayerLevel >= it.slayerLevel }

    /**
     * Uses the existing factory personality selection over eligible, mapped masters. Intelligent and
     * dextrous bots prefer the strongest available master; other personalities retain lower-tier choices.
     */
    internal fun selectMaster(bot: Bot): SlayerMaster? {
        if (!canTrain(bot)) return null
        val available = eligibleMasters(bot.combatLevel, bot.slayer.level).filter { it in masterZones }
        val ready = available.filter { master -> master.types.any { task ->
            bot.slayer.level >= task.level && task.hasAccess(bot) && task.difficulty(bot) && hasReadyCamp(bot, task)
        } }
        return getBestActivity(bot, bot.combatLevel, { it.combatLevel }, ready.ifEmpty { available })
    }

    override fun getTrainingScript(bot: Bot, level: Int, zones: MutableList<SubZone>): BotScript =
        SlayerBotScript(bot, getDuration(bot, skillId))

    override fun getProfitScript(bot: Bot, level: Int, zones: MutableList<SubZone>): BotScript =
        SlayerBotScript(bot, getDuration(bot, skillId))

    /**
     * Excludes level-three skillers and skiller templates before any travel or task request.
     */
    internal fun canTrain(bot: Bot): Boolean = !bot.preferences.isSkiller &&
        bot.personality.type != PersonalityTemplateType.SKILLER

    /**
     * Requires an owned, usable discipline before asking a master for an assignment.
     * The loadout selector also enforces permanent PK build experience restrictions.
     */
    internal fun hasLoadout(bot: Bot): Boolean = hasLoadout(bot, readyOnly = false)

    internal fun hasLoadout(bot: Bot, readyOnly: Boolean): Boolean = canTrain(bot) &&
        disciplines.any { purpose ->
            val loadout = CombatLoadout.find(bot, purpose)
            loadout != null && (!readyOnly || loadout.gear[Equipment.WEAPON] != null)
        }

    /**
     * Preflights an outing without requesting supplies or changing the active assignment.
     */
    internal fun generalOuting(bot: Bot, duration: Duration): SlayerBotScript? {
        if (duration <= Duration.ZERO || !canStartGeneral(bot) || coolingDown(bot)) return null
        val task = bot.activeSlayerTask
        val ready = if (task == null) {
            eligibleMasters(bot.combatLevel, bot.slayer.level).any { it in masterZones } && hasLoadout(bot, readyOnly = true)
        } else {
            canAttemptOuting(bot, task)
        }
        return if (ready) SlayerBotScript(bot, duration, readyOnly = true) else null
    }

    internal fun canStartGeneral(bot: Bot): Boolean = canTrain(bot) && ActionSafety.NON_COMBAT.allows(bot) &&
        !bot.inWilderness() && !CannonBotSupport.hasCannonOut(bot)

    /**
      * The first visit after a completion also handles a fresh account. The native empty assignment survives
      * logout, so there is no second saved task or dialogue to reconcile. A short visit can still finish a hunt.
     */
    internal fun hasTime(duration: Duration, needsMaster: Boolean): Boolean =
        duration >= (if (needsMaster) 3.minutes else 1.minutes)

    internal fun combatOuting(bot: Bot, duration: Duration, training: Boolean, goal: Int? = null): SlayerBotScript? {
        if (duration <= Duration.ZERO || !canStartGeneral(bot)) return null
        if (coolingDown(bot)) return skip(SlayerStage.BACKOFF)
        val task = bot.activeSlayerTask
        if (!hasTime(duration, task == null || shouldReplaceAtTurael(bot, task))) return skip(SlayerStage.SHORT_SESSION)
        if (task == null) {
            if (eligibleMasters(bot.combatLevel, bot.slayer.level).none { it in masterZones })
                return skip(SlayerStage.NO_MASTER)
            if (!hasLoadout(bot, readyOnly = true)) return skip(SlayerStage.NO_LOADOUT)
        } else {
            if (!canAttemptOuting(bot, task, training)) return skip(SlayerStage.NOT_READY)
            // Keep an assignment for another build-compatible discipline rather than replacing it for a style goal.
            if (goal != null && !shouldReplaceAtTurael(bot, task) &&
                !hasReadyCamp(bot, task.task, training = true, goal = goal) && hasReadyCamp(bot, task.task))
                return skip(SlayerStage.STYLE_CONFLICT)
        }
        BotProductionMetrics.recordSlayer(when {
            goal != null -> SlayerStage.NAMED_COMBAT
            training -> SlayerStage.TRAINING_COMBAT
            else -> SlayerStage.PROFIT_COMBAT
        })
        return SlayerBotScript(bot, duration, readyOnly = true).also { if (training) it.trainingGoal = goal ?: -1 }
    }

    private fun skip(reason: SlayerStage): SlayerBotScript? {
        BotProductionMetrics.recordSlayer(reason)
        return null
    }

    private fun canAttemptOuting(bot: Bot, task: ActiveSlayerTask, training: Boolean = false): Boolean {
        if (task.remaining <= 0 || bot.slayer.level < task.task.level && bot.slayer.staticLevel >= task.task.level)
            return false
        if (training && disciplines.none { BotCombatActionHandler.trainingPurposeEligible(bot, it) }) return false
        if (shouldReplaceAtTurael(bot, task)) return hasLoadout(bot, readyOnly = true)
        return hasReadyCamp(bot, task.task, training) || hasLoadout(bot, readyOnly = true)
    }

    internal fun hasReadyCamp(bot: Bot, task: SlayerTaskType, training: Boolean = false, goal: Int? = null): Boolean =
        bot.slayer.level >= task.level && disciplines.any { purpose ->
            (goal == null || BotAimCombat.aimDiscipline(bot, goal) == purpose) &&
            (!training || BotCombatActionHandler.trainingPurposeEligible(bot, purpose)) &&
                campOptions(bot, task, purpose, readyOnly = true, goal = goal).available
        }

    /**
     * Uses stable levels and mapped camps to distinguish an assignment the bot cannot do from a
     * temporary supply shortage, drained level or interrupted trip.
     */
    internal fun assignmentBlocked(bot: Bot, task: SlayerTaskType): Boolean =
        bot.slayer.staticLevel < task.level || !task.hasAccess(bot) ||
            (ordinaryCamps(task).none { it.first.minimum <= bot.combatLevel } &&
                SlayerTargetCamp.byTask[task].orEmpty().none { camp ->
                    camp.minimum <= bot.combatLevel && (camp.encounter?.level ?: 1) <= bot.slayer.staticLevel
                })

    internal fun canPrepareAssignment(bot: Bot, task: SlayerTaskType): Boolean {
        if (assignmentBlocked(bot, task) || SlayerKit.gear(task).values.any {
                !equipDef(it).meetsAllRequirements(bot)
            }) return false
        val targets = SlayerKit.missing(bot, task)
        if (targets.isEmpty()) return false
        var cash = BotCashBudget.optionalCoins(bot)
        for (id in targets.keys) {
            val quote = BotSupplySources.reachableQuote(bot, id, 1) ?: return false
            if (quote.quantity < 1 || quote.totalCoins > cash) return false
            cash -= quote.totalCoins
        }
        return true
    }

    internal fun shouldReplaceAtTurael(bot: Bot, task: ActiveSlayerTask): Boolean =
        task.remaining > 0 && (assignmentBlocked(bot, task.task) || task.repeatedlyBlocked())

    private fun ordinaryCamps(task: SlayerTaskType): Sequence<Pair<Camp, Set<String>>> {
        val taskNames = task.npcs.mapNotNull { NpcDefinition.ALL.get(it).orElse(null)?.name }.toSet()
        return (CombatCoordinator.camps.asSequence() + assignmentCamps.asSequence())
            .filter { it.tasks.isEmpty() || task in it.tasks }
            .mapNotNull { camp -> camp.names.intersect(taskNames).takeIf { it.isNotEmpty() }?.let { camp to it } }
    }

    /**
     * Matches native task IDs to configured ordinary camps without inheriting the combat coordinator's
     * preference for high tiers: a strong bot must still be able to finish an assigned chicken task.
     * Specialist readiness uses the selected owned loadout, rather than rejecting all dragon assignments or
     * dispatching an unusable ranged/Magic Queen trip. Missing equipment preserves the existing assignment.
     * Matching entries in a shared subzone contribute all of their assignment names instead of replacing one another.
     */
    private fun camps(bot: Bot, task: SlayerTaskType, purpose: BotGearPurpose,
                      loadout: CombatLoadout): Map<SubZone, Set<String>> {
        if (!SlayerKit.accepts(bot, purpose, task, loadout)) return emptyMap()
        val readiness = CombatCoordinator.combatReadiness(bot, purpose)
        val hasDragonShield = CampRules.ownsDragonShield(bot, loadout)
        val queenReady = purpose == BotGearPurpose.MELEE && KalphiteQueenTrip.ready(bot, loadout)
        return ordinaryCamps(task).filter { (camp, _) ->
            camp.minimum <= readiness && CombatCoordinator.canUseCamp(camp.zone, purpose, hasDragonShield, queenReady) &&
                camp.zone.entryBlocker(bot) == null && CampRules.suppliesOwned(bot, camp.zone)
        }.groupBy({ it.first.zone }, { it.second }).mapValues { (_, names) -> names.flatten().toSet() }
    }

    /**
     * @param wantTools Whether the bot wants the travel tools a camp needs that it owns nowhere, once the camp's level,
     * entry and supply checks pass, so that its errands get them ([CampRules.missingTravelTools]). Only an actual
     * dispatch asks for this, never the preflight.
     */
    private fun exactCamps(bot: Bot, task: SlayerTaskType, purpose: BotGearPurpose, loadout: CombatLoadout?, readyOnly: Boolean,
                           wantTools: Boolean = false, goal: Int? = null)
        : List<Pair<SlayerTargetCamp, CombatLoadout>> {
        val readiness = CombatCoordinator.combatReadiness(bot, purpose)
        return SlayerTargetCamp.byTask[task].orEmpty().mapNotNull { camp ->
            if (camp.minimum > readiness || camp.projectileOnly && purpose == BotGearPurpose.MELEE ||
                camp.zone.entryBlocker(bot) != null || !CampRules.suppliesOwned(bot, camp.zone) ||
                CampRules.missingTravelTools(bot, camp.zone, wantTools).isNotEmpty()) {
                return@mapNotNull null
            }
            val kit = if (camp.encounter == null) loadout else {
                if (bot.slayer.level < camp.encounter.level) return@mapNotNull null
                campLoadout(bot, purpose, camp.encounter, readyOnly, goal)
            } ?: return@mapNotNull null
            (camp to kit).takeIf {
                CombatCoordinator.canUseCamp(camp.zone, purpose, CampRules.ownsDragonShield(bot, kit))
            }
        }
    }

    /**
     * A discipline's candidates, shared by the side-effect-free preflight and actual dispatch.
     *
     * @author lare96
     */
    private data class CampOptions(
        val loadout: CombatLoadout?,
        val ordinary: Map<SubZone, Set<String>>,
        val exact: List<Pair<SlayerTargetCamp, CombatLoadout>>
    ) {
        val available get() = ordinary.isNotEmpty() || exact.isNotEmpty()
    }

    private fun campOptions(bot: Bot, task: SlayerTaskType, purpose: BotGearPurpose, readyOnly: Boolean,
                            wantTools: Boolean = false, goal: Int? = null): CampOptions {
        val loadout = campLoadout(bot, purpose, task, readyOnly, goal)
        val ordinary = loadout?.let { camps(bot, task, purpose, it) }.orEmpty()
            .let { choices -> if (readyOnly) choices.filterKeys { travelReady(bot, it) } else choices }
        val exact = if (SubZone.KALPHITE_QUEEN in ordinary) emptyList()
                    else exactCamps(bot, task, purpose, loadout, readyOnly, wantTools, goal)
        return CampOptions(loadout, ordinary,
            if (readyOnly) exact.filter { (camp, _) -> travelReady(bot, camp.zone) } else exact)
    }

    private fun campLoadout(bot: Bot, purpose: BotGearPurpose, task: SlayerTaskType, readyOnly: Boolean,
                            goal: Int?): CombatLoadout? =
        if (readyOnly) SlayerKit.ownedLoadout(bot, purpose, task, trainingSkill = goal)
            ?.takeIf { it.gear[Equipment.WEAPON] != null }
        else SlayerKit.loadout(bot, purpose, task, trainingSkill = goal)

    private fun travelReady(bot: Bot, zone: SubZone): Boolean =
        !bot.findsDangerous(zone) &&
            (zone in bot.subZones || zone.entryItem?.let { bot.itemTracker.contains(it) } != false) &&
            CampRules.travelTools(bot, listOf(zone)).all { bot.itemTracker.contains(it.id) }

    /**
     * Builds one assignment-bound session using the shared gear, food, ammunition and rune lifecycle.
     * Recovering a blocked assignment is handled separately at the Slayer master.
     */
    internal suspend fun combatScript(bot: Bot, duration: Duration, readyOnly: Boolean = false,
                                      training: Boolean = false, goal: Int? = null): NpcCombatScript? {
        if (!canTrain(bot) || readyOnly && !canStartGeneral(bot)) return null
        val task = bot.activeSlayerTask ?: return null
        if (task.remaining <= 0 || bot.slayer.level < task.task.level) return null
        val remaining = task.remaining
        if (!readyOnly && !SlayerKit.prepare(bot, task.task)) return null
        if (bot.activeSlayerTask !== task || task.remaining != remaining || !canStartGeneral(bot)) return null
        val focus = goal?.let { BotAimCombat.aimDiscipline(bot, it) }
        if (goal != null && focus == null) return null
        for (purpose in disciplines.shuffled().sortedByDescending { CombatCoordinator.combatReadiness(bot, it) }) {
            if (focus != null && purpose != focus) continue
            if (training && !BotCombatActionHandler.trainingPurposeEligible(bot, purpose)) continue
            val (loadout, camps, exact) = campOptions(bot, task.task, purpose, readyOnly, wantTools = !readyOnly, goal = goal)
            if (exact.isNotEmpty()) {
                val choice = rand(exact.size + camps.size - 1)
                if (choice < exact.size) {
                    val (camp, kit) = exact.minBy { bot.position.computeLongestDistance(it.first.zone.inside) }
                    return NpcCombatScript(bot, duration, mutableListOf(camp.zone), purpose = purpose,
                        spell = kit.spell?.spell, slayerTask = task.task, slayerMaster = task.assignee,
                        monsterRequirement = camp.encounter, exactSlayerCamp = true, magicOnly = goal == SKILL_MAGIC)
                }
            }
            if (camps.isEmpty()) continue
            // The Queen's native entrance, supplies and form transition are one dedicated outing.
            var selected = if (SubZone.KALPHITE_QUEEN in camps) {
                mapOf(SubZone.KALPHITE_QUEEN to camps.getValue(SubZone.KALPHITE_QUEEN))
            } else camps
            // Rock crabs sit disguised as rocks, so they need a script that waits for them to wake. The ordinary
            // script trains at the task's other camps, if it has any.
            val crabCamps = selected.filter { (zone, targets) ->
                zone in RockCrabBotScript.CAMPS && RockCrabBotScript.NAME in targets
            }
            if (crabCamps.isNotEmpty()) {
                if (rand(selected.size - 1) < crabCamps.size) {
                    return RockCrabBotScript(bot, duration, purpose, loadout?.spell?.spell, task.task, task.assignee,
                        crabCamps.keys.toMutableList(), magicOnly = goal == SKILL_MAGIC)
                }
                selected = selected - crabCamps.keys
            }
            val names = HashMultimap.create<SubZone, String>()
            selected.forEach { (zone, targets) -> names.putAll(zone, targets) }
            return NpcCombatScript(bot, duration, selected.keys.toMutableList(), names, purpose,
                loadout?.spell?.spell, task.task, task.assignee, magicOnly = goal == SKILL_MAGIC)
        }
        if (!readyOnly) {
            ordinaryCamps(task.task).map { it.first }.filter { it.minimum <= bot.combatLevel &&
                it.zone.entryBlocker(bot) == null && !bot.findsDangerous(it.zone) }
                .firstOrNull { CampRules.missingTravelTools(bot, it.zone).isNotEmpty() }
                ?.let { CampRules.missingTravelTools(bot, it.zone, want = true) }
        }
        if (!readyOnly && task.task == SlayerTaskType.SHADE && !MorttonSlayerSupplies.ownedReady(bot)) {
            MorttonSlayerSupplies.requestFood(bot)
        }
        return null
    }

    /**
     * Disciplines supported by the existing NPC combat script and owned loadout resolver.
     */
    private val disciplines = listOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC)

}
