package api.bot.action

import api.bot.isRealBot
import api.bot.boss.BossOutings

import engine.bot.coordinator.PkCoverage
import engine.bot.gear.BotGearPurpose
import io.luna.game.model.item.Equipment.EquipmentBonus
import io.luna.game.model.mob.Player
import io.luna.util.RandomUtils
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.math.roundToInt
import api.bot.Suspendable.waitFor
import api.bot.script.BotScript.ActionSafety
import api.bot.script.BotScript
import api.bot.zone.Zone
import api.bot.webwalk.plan.BankAccess
import api.combat.death.PlayerDeathItems
import io.luna.Luna
import api.predef.*
import engine.controllers.Controllers.inWilderness
import engine.controllers.WildernessLocatableController.levelAt
import game.bot.scripts.WitnessedPkEscapeBotScript
import game.bot.scripts.PlayerRuneRunnerBotScript
import game.bot.scripts.RuneRunnerBotScript
import game.bot.scripts.combat.PkBotScript
import game.skill.magic.Magic
import game.skill.magic.Staff
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.Skill
import io.luna.game.model.def.CombatStyleDefinition
import io.luna.game.model.def.CombatSpellDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.EntityState
import io.luna.game.model.Direction
import io.luna.game.model.EntityType
import io.luna.game.model.Position
import io.luna.game.model.mob.SkullIcon
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.attack.CombatAttack
import io.luna.game.model.mob.combat.attack.PlayerMagicCombatAttack
import io.luna.game.model.mob.combat.CombatStance
import io.luna.game.model.mob.combat.state.CombatContext.COMBAT_TIMER_TICKS
import io.luna.game.model.mob.combat.Weapon
import kotlin.time.Duration.Companion.seconds
import java.util.function.Predicate

/**
 * Handles combat-related bot actions that are not part of the core combat engine itself.
 *
 * @author lare96
 */
class BotCombatActionHandler(private val bot: Bot, private val handler: BotActionHandler) {

    private val threatAssessment = BotCombatThreat(bot)

    /**
     * Bounded transient witnessed-fight cues, consumed separately from this bot's personal combat state.
     */
    private val pvpAwareness = BotPvpAwareness(bot)

    /**
     * Shared account-build policy for combat and incidental experience choices.
     *
     * @author lare96
     */
    companion object {
        private val MAGIC_ONLY_SESSION = Predicate<BotScript> { it is MagicOnlyCombat && it.magicOnly }
        private val WITNESSED_ESCAPE_SESSION = Predicate<BotScript> { it is WitnessedPkEscapeBotScript }

        /**
         * Recognizes an escape owner before its first coroutine and while a custom reflex pauses it.
         * Idle future work does not own escape, and finished or stopped owners cannot suppress later combat.
         * Native combat may query this during bot construction before the script stack has been initialized.
         */
        @JvmStatic
        fun hasWitnessedEscapeOwner(bot: Bot): Boolean {
            if (bot.isConnectedPlayer && !bot.isAutomationActive) return false
            val scripts = bot.scriptStack ?: return false
            val current = scripts.current()
            if (current is WitnessedPkEscapeBotScript && !current.isTerminated() && !current.isFinished()) return true
            return scripts.findActiveMatching(WITNESSED_ESCAPE_SESSION).isPresent
        }

        /**
         * Suppresses native launches throughout a witnessed escape, including before startup and reflex pauses.
         * Otherwise enforces a Magic skill session, including paused parents and retaliation.
         * Other sessions and human-controlled players retain their existing attack behavior.
         */
        @JvmStatic
        fun permitsAttack(bot: Bot, attack: CombatAttack<*>): Boolean {
            if (bot.isConnectedPlayer && !bot.isAutomationActive) return true
            if (hasWitnessedEscapeOwner(bot)) return false
            val scripts = bot.scriptStack ?: return true
            val current = scripts.current()
            val session: MagicOnlyCombat = if (current is MagicOnlyCombat && current.magicOnly &&
                !current.isTerminated() && !current.isFinished()) current else
                scripts.findActiveMatching(MAGIC_ONLY_SESSION).orElse(null) as? MagicOnlyCombat ?: return true
            return session.permitsMagicAttack(attack)
        }

        /**
         * Rechecks native spell identity, casting state and real costs without consuming supplies.
         * Manual casts can be unarmed; autocasting still requires its compatible staff.
         * Magic training uses an offensive stance so a saved defensive staff style cannot train Defence.
         */
        internal fun isNativeMagicAttack(bot: Bot, attack: CombatAttack<*>): Boolean {
            val definition = (attack as? PlayerMagicCombatAttack)?.spellEffect ?: return false
            val magic = bot.combat.magic
            return !bot.preferences.isSkiller && mayGainExperience(bot, SKILL_MAGIC) &&
                definition != CombatSpellDefinition.NONE && definition.spellbook == bot.spellbook &&
                canUseSpellbook(bot, definition.spellbook) && bot.magic.level >= definition.level &&
                bot.combat.stance != CombatStance.DEFENSIVE &&
                (magic.selectedSpell == definition || bot.combat.weapon.type == Weapon.STAFF &&
                    magic.isAutocasting && magic.autocastSpell == definition &&
                    magic.canAutocast(definition)) && Magic.checkRequirements(bot, definition, true) != null
        }

        /**
         * Notifies the active training owner after a real native spell has paid its costs.
         */
        @JvmStatic
        fun recordMagicCast(player: Player) {
            if (player is Bot && (!player.isConnectedPlayer || player.isAutomationActive)) {
                (player.scriptStack?.current() as? MagicOnlyCombat)?.onMagicCast()
            }
        }

        /**
         * The minimum combat level for bots to select or cast Ancient Magicks.
         */
        const val MIN_ANCIENT_COMBAT_LEVEL = 60

        /**
         * Keeps Ancient Magicks unavailable to bots below the combat-level cutoff.
         * Native spell levels, equipment, runes and account-build rules remain separate requirements.
         */
        @JvmStatic
        fun canUseAncients(bot: Bot): Boolean = bot.combatLevel >= MIN_ANCIENT_COMBAT_LEVEL

        /**
         * Checks the bot-specific spellbook restriction without changing live spell or equipment state.
         */
        @JvmStatic
        fun canUseSpellbook(bot: Bot, spellbook: Spellbook): Boolean =
            spellbook != Spellbook.ANCIENT || canUseAncients(bot)

        /**
         * Determines whether training [skill] still advances this bot's permanent account build.
         * Non-combat training stops at 99, except skiller templates pursue the maximum experience in those skills.
         * Skiller templates reject every combat skill.
         * Static levels avoid temporary boosts or drains changing the decision.
         */
        @JvmStatic
        fun wantsToTrain(bot: Bot, skill: Int): Boolean {
            if (!Skill.isCombatSkill(skill)) {
                val current = bot.skill(skill)
                return current.staticLevel < 99 ||
                    (bot.preferences.isSkiller && current.experience < SkillSet.MAXIMUM_EXPERIENCE)
            }
            if (bot.preferences.isSkiller || bot.preferences.scavenging.isIntroductory) return false
            val target = bot.preferences.pk?.build()?.targetLevel(skill) ?: 99
            return bot.skill(skill).staticLevel < target
        }

        /**
         * Returns the combat skills still below their desired training levels.
         */
        @JvmStatic
        fun wantedCombatSkills(bot: Bot): Set<Int> = (0..6).filter { wantsToTrain(bot, it) }.toSet()

        /**
         * Selects combat disciplines that can advance an unfinished offensive skill or incidental Hitpoints.
         * Prayer needs its own training activity rather than another already-completed attack discipline.
         */
        @JvmStatic
        fun trainingPurposeEligible(bot: Bot, purpose: BotGearPurpose): Boolean {
            val wanted = wantedCombatSkills(bot)
            return when (purpose) {
                BotGearPurpose.MAGIC -> SKILL_MAGIC in wanted || SKILL_HITPOINTS in wanted
                BotGearPurpose.RANGED -> SKILL_RANGED in wanted || SKILL_HITPOINTS in wanted
                BotGearPurpose.MELEE -> setOf(SKILL_ATTACK, SKILL_STRENGTH, SKILL_DEFENCE, SKILL_HITPOINTS)
                    .any { it in wanted }
                else -> false
            }
        }

        /**
         * Allows incidental experience in unrestricted skills, including skills already at 99.
         * A deliberately capped skill must still be below its target. This selects actions;
         * it never removes native experience or resets levels.
         */
        @JvmStatic
        fun mayGainExperience(bot: Bot, skill: Int): Boolean {
            if (!Skill.isCombatSkill(skill)) return true
            if (bot.preferences.isSkiller || bot.preferences.scavenging.isIntroductory) return false
            val target = bot.preferences.pk?.build()?.targetLevel(skill) ?: 99
            return target == 99 || bot.skill(skill).staticLevel < target
        }

        /**
         * Limits one native XP award to the remaining experience needed for a permanent build target.
         * Called by Skill.addExperience after multiplier selection, including for delayed attacks and rewards.
         * Capped skills stop exactly at their target's XP threshold. Existing excess XP is never removed;
         * level-99 targets and non-combat skills retain normal experience gains beyond the level threshold.
         * Skiller templates receive no combat XP, including incidental Hitpoints XP.
         */
        @JvmStatic
        fun limitExperience(bot: Bot, skill: Skill, amount: Double): Double {
            if (!Skill.isCombatSkill(skill.id)) return amount
            if (bot.preferences.isSkiller || bot.preferences.scavenging.isIntroductory) return 0.0
            val target = bot.preferences.pk?.build()?.targetLevel(skill.id) ?: return amount
            if (target == 99) return amount
            val remaining = (SkillSet.experienceForLevel(target) - skill.experience).coerceAtLeast(0.0)
            return amount.coerceAtMost(remaining)
        }

        /**
         * Filters every XP-bearing skill, so controlled and defensive ranged modes cannot train a capped Defence.
         */
        @JvmStatic
        fun allowedStyles(bot: Bot, styles: Iterable<CombatStyleDefinition>): List<CombatStyleDefinition> =
            styles.filter { style -> style.exp.isNotEmpty() && style.exp.all { mayGainExperience(bot, it) } }

        /**
         * Recognizes runtime PvP participants for targeting, separately from permanent PKER account identity.
         * Bots qualify through their PKER template or an active PK session, including a paused parent beneath combat.
         * A saved build alone does not imply current PK activity, and a bot's skull is not a substitute for intent.
         * Human players are recognized by their native skull icon.
         */
        @JvmStatic
        fun isPkParticipant(player: Player): Boolean = if (player.isRealBot()) {
            !player.preferences.isSkiller && (player.personality.type == PersonalityTemplateType.PKER ||
                player.scriptStack.containsActive(PkBotScript::class.java))
        } else player.skullIcon != SkullIcon.NONE

        /**
         * Recognizes either paid rune-running activity while it owns the bot's script stack.
         */
        @JvmStatic
        fun isRuneRunner(player: Player): Boolean = player.isRealBot() &&
            (player.scriptStack.containsActive(PlayerRuneRunnerBotScript::class.java) ||
                player.scriptStack.containsActive(RuneRunnerBotScript::class.java))

        /**
         * Delivers launched PvP danger cues before the fresh-initiator filter used by protection and clan observers.
         * Existing PvP remains visible danger but cannot establish who started a fight. Prior NPC combat does not
         * hide a new player aggressor; NPC attacks themselves do not call this hook.
         */
        @JvmStatic
        fun observePvpAttack(attacker: Player, victim: Player) {
            if (attacker === victim) return
            val fresh = !(attacker.combat.inCombat() && attacker.combat.lastCombatWith !is Npc) &&
                !(victim.combat.inCombat() && victim.combat.lastCombatWith !is Npc)
            if (fresh && attacker.isRealBot()) PkCoverage.live.recordFight(attacker, victim)
            val witnessedDanger = BotPvpAwareness.canWitnessAttack(attacker, victim)
            if (!fresh && !witnessedDanger) return
            val players = attacker.world.locator.findViewablePlayers(attacker)
            if (witnessedDanger) {
                BotPvpAwareness.notifyObservers(attacker, players) {
                    it.actionHandler.combat.pvpAwareness.observeAttack(attacker, victim)
                }
            }
            if (!fresh) return
            for (player in players) {
                val observer = player as? Bot ?: continue
                observer.scriptStack.findActive(PkBotScript::class.java).orElse(null)?.observeAttack(attacker, victim)
            }
        }

        /**
         * Consumes one coalesced witnessed attack at the safe bot update boundary, without polling nearby players.
         */
        @JvmStatic
        fun respondToWitnessedPvp(bot: Bot): Boolean = bot.actionHandler.combat.pvpAwareness.respond()

        /**
         * Samples protection and clan sessions each game cycle, including while patrol travel is suspended.
         * All GENERIC personalities may observe fleeing; kind and clan sessions can protect witnessed victims.
         */
        @JvmStatic
        fun observePvpMovement(bot: Bot) {
            val session = bot.scriptStack.findActive(PkBotScript::class.java).orElse(null) ?: return
            if (!session.observesEncounters()) return
            session.observeMovement(bot.world.locator.findViewablePlayers(bot))
            session.protectObservedPlayer()
        }

        /**
         * How far from its attacker, in tiles, a running bot tries to get. An NPC stops chasing a target it can no
         * longer see.
         */
        private const val ESCAPE_DISTANCE = Position.VIEWING_DISTANCE + 3

        /**
         * How many tiles past an NPC's leash a running bot tries to get, so that a step or two back toward its work
         * doesn't put it in reach again.
         */
        private const val LEASH_MARGIN = 3

        /**
         * How far, in tiles, a running bot looks for a place to run to.
         */
        private const val ESCAPE_SEARCH_RADIUS = 32
    }

    /**
     * Rechecks player combat eligibility before selection and after suspendable equipment actions.
     * Wilderness level difference uses the shallower endpoint, matching the Lost City PvP rule.
     * Positional levels avoid relying on a cached controller attribute during boundary movement.
     * Outside Wilderness, native controllers retain ownership of rules such as duelling.
     * This checks legality only; the PK purpose and personality decide whether to initiate.
     */
    fun canAttackPlayer(target: Player): Boolean {
        if (target === bot || isRuneRunner(target) || BossOutings.allies(bot, target) || bot.preferences.isSkiller || !bot.isAlive || !target.isAlive ||
            bot.state != EntityState.ACTIVE || target.state != EntityState.ACTIVE ||
            bot.position.z != target.position.z || !target.isViewableFrom(bot) ||
            bot.combat.isDisabled || !bot.combat.isAttackable || !target.combat.isAttackable) return false
        val attackerLevel = levelAt(bot.position)
        val targetLevel = levelAt(target.position)
        if (attackerLevel > 0 || targetLevel > 0) {
            if (attackerLevel == 0 || targetLevel == 0 ||
                kotlin.math.abs(bot.combatLevel - target.combatLevel) > minOf(attackerLevel, targetLevel)) return false
        }
        return bot.combat.checkMultiCombat(target) && bot.controllers.checkCombat(target)
    }

    /**
     * Restricts a PK patrol candidate to two players currently inside the Wilderness.
     * Defensive combat elsewhere can use [canAttackPlayer] under its native controller instead.
     */
    fun canAttackWildernessPlayer(target: Player): Boolean = levelAt(bot.position) > 0 &&
        levelAt(target.position) > 0 && canAttackPlayer(target)

    /**
     * Recognizes a current attack attempt against this bot or its latest received attack during active combat.
     * A received hit must match the current opponent and the native combat timeout. Old hits cannot authorize
     * retaliation just because unrelated combat has started later. A current incoming attempt remains sufficient.
     * Callers must independently enforce native player combat legality.
     *
     * @param target The proposed player aggressor.
     * @param nowTick The world tick used to check the received attack's launch time.
     * @return `true` if a current attempt or matching recent attack permits retaliation, otherwise `false`.
     */
    fun canRetaliateAgainst(target: Player, nowTick: Long = bot.world.currentTick): Boolean {
        if (target.combat.target === bot) return true
        if (!bot.combat.inCombat() || bot.combat.lastCombatWith !== target) return false
        val received = bot.combat.lastAttackReceived ?: return false
        return received.attacker === target && received.launchTick >= 0 &&
            nowTick - received.launchTick in 0 until COMBAT_TIMER_TICKS.toLong()
    }

    /**
     * Counts visible advantages for opportunistic GENERIC target preference, with one point per signal.
     * Lower health percentage, lower combat level, lower worn equipment tier and observed fleeing each add one.
     * Ties retain the patrol's existing ordering. This is a preference, not a win prediction or a legality bypass.
     */
    fun pkTargetVulnerability(target: Player, fleeing: Boolean): Int =
        listOf(target.healthPercent < bot.healthPercent, target.combatLevel < bot.combatLevel,
            wornCombatTier(target) < wornCombatTier(bot), fleeing).count { it }

    /**
     * Uses the same highest-equipment-requirement tier proxy as the gear selector, once per worn slot.
     * Unknown definitions contribute zero; bank stock, inventory, ammunition quantity and item prices are ignored.
     */
    private fun wornCombatTier(player: Player): Int = player.equipment.filterNotNull().sumOf {
        EquipmentDefinition.ALL.get(it.id).orElse(null)?.highestRequirement ?: 0
    }

    /**
     * Returns this bot's desired combat training skills for coordinators and content scripts.
     */
    fun wantedCombatSkills(): Set<Int> = wantedCombatSkills(bot)

    /**
     * Values current death loss against this bot's personality-based share of its owned wealth.
     * Bank preparation and patrol entry must recheck after changes to stock, skulls or active Protect Item.
     */
    fun pkRiskBudget(): PkRiskBudget = PkRiskBudget.assess(bot,
        PlayerDeathItems.losesItems(bot, Luna.settings().game().betaMode()))

    /**
     * Checks a training choice against the saved account build and skiller restriction.
     */
    fun wantsToTrain(skill: Int): Boolean = wantsToTrain(bot, skill)

    /**
     * Revalidates the equipped weapon after swaps or level changes, keeping a safe current style when possible.
     * Returns false when no style can respect the build; callers must stop attacking in that case.
     */
    fun prepareTrainingStyle(): Boolean {
        val magic = bot.combat.magic
        if ((magic.isAutocasting && magic.autocastSpell != CombatSpellDefinition.NONE &&
                !canUseSpellbook(bot, magic.autocastSpell.spellbook)) ||
            (magic.selectedSpell != CombatSpellDefinition.NONE && !canUseSpellbook(bot, magic.selectedSpell.spellbook))) {
            magic.isAutocasting = false
            magic.autocastSpell = CombatSpellDefinition.NONE
            magic.selectedSpell = CombatSpellDefinition.NONE
            magic.refreshAutocast()
            return false
        }
        if (bot.preferences.pk == null && !bot.preferences.isSkiller) return true
        if (bot.combat.magic.isAutocasting || bot.combat.magic.selectedSpell != CombatSpellDefinition.NONE) {
            return mayGainExperience(bot, Skill.MAGIC)
        }
        val styles = allowedStyles(bot, bot.combat.weapon.typeDef.styles)
        if (styles.isEmpty()) return false
        val selected = styles.firstOrNull { it == bot.combat.weapon.styleDef } ?: styles.first()
        if (selected != bot.combat.weapon.styleDef) bot.combat.weapon.changeStyle(selected.button)
        return true
    }

    /**
     * Identifies a chosen discipline and whether it came from the ordinary armour comparison.
     *
     * @author lare96
     */
    internal data class PkStyleDecision(val purpose: BotGearPurpose, val armourDriven: Boolean)

    /**
     * Chooses a discipline from supply-ready options allowed by the saved PK profile.
     */
    fun selectPkStyle(target: Player, available: Set<BotGearPurpose>,
                      mistakeRoll: Double = RandomUtils.nextDouble()): BotGearPurpose? =
        selectPkStyleDecision(target, available, mistakeRoll)?.purpose

    /**
     * Chooses a discipline and classifies the decision for the fight's equipment switcher.
     * Callers supply only disciplines whose owned equipment, ammunition and damage spells are usable.
     * This policy does not equip items, initiate fights, select targets, or authorize risk from bank stock.
     * Eligible, supplied Ancient Magicks receives a 95% preference before normal counter selection.
     * Otherwise lowest armour defence wins; ties retain the current discipline to avoid pointless switching.
     * Intelligence and dexterity reduce the chance of choosing a weaker available counter.
     * Reaction timing is supplied separately by [pkSwitchDelay].
     */
    internal fun selectPkStyleDecision(target: Player, available: Set<BotGearPurpose>,
                                      mistakeRoll: Double = RandomUtils.nextDouble()): PkStyleDecision? {
        if (bot.preferences.isSkiller) return null
        val styles = bot.preferences.pk?.styles() ?: return null
        val options = listOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC).filter { purpose ->
            purpose in available && when (purpose) {
                BotGearPurpose.MELEE -> styles.uses(Skill.ATTACK) &&
                    listOf(Skill.ATTACK, Skill.STRENGTH, Skill.DEFENCE).any { mayGainExperience(bot, it) }
                BotGearPurpose.RANGED -> styles.uses(Skill.RANGED) && mayGainExperience(bot, Skill.RANGED)
                BotGearPurpose.MAGIC -> styles.uses(Skill.MAGIC) && mayGainExperience(bot, Skill.MAGIC)
                else -> false
            }
        }
        if (options.isEmpty()) return null
        if (BotGearPurpose.MAGIC in options && bot.spellbook == Spellbook.ANCIENT && canUseAncients(bot) &&
            mistakeRoll >= 0.05) return PkStyleDecision(BotGearPurpose.MAGIC, armourDriven = false)
        val current = when {
            bot.combat.magic.isAutocasting -> BotGearPurpose.MAGIC
            bot.combat.weapon.isRanged -> BotGearPurpose.RANGED
            else -> BotGearPurpose.MELEE
        }
        fun defence(purpose: BotGearPurpose): Int = when (purpose) {
            BotGearPurpose.MELEE -> listOf(EquipmentBonus.STAB_DEFENCE, EquipmentBonus.SLASH_DEFENCE,
                EquipmentBonus.CRUSH_DEFENCE).minOf { target.equipment.getBonus(it) }
            BotGearPurpose.RANGED -> target.equipment.getBonus(EquipmentBonus.RANGED_DEFENCE)
            else -> target.equipment.getBonus(EquipmentBonus.MAGIC_DEFENCE)
        }
        val best = options.minWith(compareBy<BotGearPurpose> { defence(it) }.thenBy { it != current })
        val intelligence = bot.personality.intelligence.coerceIn(0.0, 1.0)
        val dexterity = bot.personality.dexterity.coerceIn(0.0, 1.0)
        val errorChance = 0.30 * (1.0 - intelligence) * (1.0 - dexterity / 2.0)
        val selected = if (mistakeRoll < errorChance) options.filter { it != best }.randomOrNull() ?: best else best
        return PkStyleDecision(selected, armourDriven = selected == best)
    }

    /**
     * Proposed decision cadence: one to six native 600-ms ticks, scaled by intelligence and dexterity.
     * The session controller must retain the current choice until this reaction delay has elapsed.
     */
    fun pkSwitchDelay(): Duration {
        val competence = (bot.personality.intelligence.coerceIn(0.0, 1.0) +
                bot.personality.dexterity.coerceIn(0.0, 1.0)) / 2.0
        return ((1 + ((1.0 - competence) * 5).roundToInt()) * 600).milliseconds
    }

    /**
     * Determines whether a matchup is dangerous for the caller's purpose. Live decisions include current endurance
     * and retain warnings through small changes; recovery and achievement decisions compare full-health capability.
     * Personality and native combat permission remain the caller's responsibility.
     *
     * @param mob The mob being evaluated.
     * @param context The purpose of the assessment.
     * @return Whether the matchup meets the context's danger threshold.
     */
    @JvmOverloads
    fun isThreat(mob: Mob, context: BotCombatThreat.Context = BotCombatThreat.Context.COMBAT): Boolean =
        threatAssessment.isThreat(mob, context)

    /**
     * Exposes the current danger score for inspection without changing the live attack/flee warning.
     *
     * @param mob The mob being evaluated.
     * @param context The purpose of the assessment.
     * @return The instantaneous score and contributing estimates.
     */
    @JvmOverloads
    fun assessThreat(mob: Mob, context: BotCombatThreat.Context = BotCombatThreat.Context.COMBAT): BotCombatThreat.Assessment =
        threatAssessment.assess(mob, context)

    /**
     * Configures [spell] as the bot's active autocast spell.
     *
     * The bot must be using the correct spellbook, wielding a valid staff, and currently meet all spell requirements.
     *
     * @return `true` if autocasting was configured successfully.
     */
    fun setAutocastSpell(spell: CombatSpellDefinition): Boolean {
        if (spell == CombatSpellDefinition.NONE || spell.spellbook != bot.spellbook ||
            !canUseSpellbook(bot, spell.spellbook) || !mayGainExperience(bot, SKILL_MAGIC)) {
            return false
        }
        if (!bot.combat.magic.canAutocast(spell)) return false

        val weaponId = bot.equipment.weapon?.id ?: return false
        if (bot.combat.weapon.type != Weapon.STAFF) {
            return false
        }

        if (bot.spellbook == Spellbook.ANCIENT && weaponId !in Staff.AUTOCAST_ANCIENTS) {
            return false
        }

        if (Magic.checkRequirements(bot, spell, true) == null) {
            return false
        }

        val magic = bot.combat.magic
        magic.selectedSpell = CombatSpellDefinition.NONE
        magic.autocastSpell = spell
        magic.isAutocasting = true
        magic.refreshAutocast()
        return true
    }

    /**
     * Changes books through the native pyramid altar and waits for the click to change the actual book.
     */
    suspend fun switchSpellbook(spellbook: Spellbook): Boolean {
        fun safe(): Boolean = bot.state == EntityState.ACTIVE && bot.isAlive &&
            !bot.client.isPendingLogout && ActionSafety.NON_COMBAT.allows(bot) &&
            !bot.inWilderness() && canUseSpellbook(bot, spellbook)
        if (bot.state != EntityState.ACTIVE || !bot.isAlive || !canUseSpellbook(bot, spellbook)) return false
        if (bot.spellbook == spellbook) return true
        if (!BotPyramidTravel.travel(bot, handler, BotPyramidTravel.altarStand, BankAccess.ALL, allowed = ::safe)) return false
        if (bot.spellbook == spellbook) return true
        val altar = bot.world.objects.findAll(BotPyramidTravel.altarPosition)
            .filter { it.id == BotPyramidTravel.ALTAR }.findFirst().orElse(null) ?: return false
        bot.combat.target = null
        if (!handler.interactions.interact(1, altar) { safe() && bot.spellbook != spellbook }) return false
        return waitFor(6.seconds) { bot.spellbook == spellbook || !safe() } && bot.spellbook == spellbook
    }

    /**
     * Queues one collision-checked retreat step only when no navigator request or walking path already owns movement.
     * Prefer distance from the threat's centre, trying lateral steps when a direct retreat is blocked. Never step
     * closer or outside the caller's permitted area; a boxed-in bot waits instead of clipping or replacing its path.
     */
    fun stepAwayFrom(threat: Mob, accepts: (Position) -> Boolean = { true }): Boolean =
        stepAwayFrom(threat, retraceHistory = true, accepts = accepts)

    /**
     * Applies the same retreat policy to callers that require a direct step and a strict tile bound.
     */
    internal fun stepAwayFrom(threat: Mob, retraceHistory: Boolean, accepts: (Position) -> Boolean): Boolean {
        if (bot.state != EntityState.ACTIVE || !bot.isAlive || bot.isLocked || bot.walking.isLocked ||
            bot.navigator.isActive || !bot.walking.isEmpty || threat.state != EntityState.ACTIVE || !threat.isAlive ||
            bot.position.z != threat.position.z || !threat.isViewableFrom(bot)) return false
        val origin = bot.position
        val centreX = threat.position.x * 2L + threat.size() - 1
        val centreY = threat.position.y * 2L + threat.size() - 1
        fun distance(position: Position): Long {
            val x = position.x * 2L - centreX
            val y = position.y * 2L - centreY
            return x * x + y * y
        }
        val before = distance(origin)
        return Direction.ALL_EXCEPT_NONE.map { it to origin.translate(1, it) }
            .filter { (_, next) -> accepts(next) && distance(next) > before }
            .sortedByDescending { (_, next) -> distance(next) }
            .any { (direction, _) -> bot.navigator.step(direction, retraceHistory) }
    }

    /**
     * Returns the mob the bot is fighting: the last mob it traded blows with, while that mob is alive and still
     * fighting the bot. Both sides are set when an attack is made, so a new attacker is named before its first hit
     * lands. The last attack received only changes when a hit lands, so until then it still names the previous
     * attacker. A respawned NPC is the same object on its next life, but no longer fighting the bot.
     *
     * @return The opponent, or `null` if there is none.
     */
    fun opponent(): Mob? = bot.combat.lastCombatWith?.takeIf {
        it.isAlive && (it.combat.lastCombatWith == bot || it.combat.target == bot)
    }

    /**
     * Starts the bot running from [threat], to the nearest tile where it gives up the chase: past its leash
     * ([outsideLeash]), or at least [ESCAPE_DISTANCE] tiles away. The bot walks the route that was searched rather
     * than one from the pathfinder, which doesn't know about [threat]: the route never comes closer to [threat] than
     * the bot is now (up to 3 tiles), and passes next to it only while the bot is still next to it, so the bot never
     * doubles back past it. A bot that is already clear of [threat] stops where it is.
     *
     * @param threat The mob to run from.
     * @return The tile the bot runs to, or `null` if there is none within [ESCAPE_SEARCH_RADIUS] tiles.
     */
    fun runFrom(threat: Mob): Position? {
        val start = bot.position
        val near = threat.position
        val farX = near.x + threat.size() - 1
        val farY = near.y + threat.size() - 1
        fun gap(tile: Position) = maxOf(near.x - tile.x, tile.x - farX, near.y - tile.y, tile.y - farY)
        val closest = minOf(gap(start), 3)
        val cameFrom = hashMapOf(start to start)
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            var tile = queue.removeFirst()
            if (outsideLeash(threat, tile) || !threat.isWithinDistance(tile, ESCAPE_DISTANCE - 1)) {
                val destination = tile
                val route = java.util.ArrayDeque<Position>()
                while (tile != start) {
                    route.addFirst(tile)
                    tile = cameFrom.getValue(tile)
                }
                bot.navigator.cancel()
                bot.walking.isRunning = true
                bot.walking.replacePath(route)
                return destination
            }
            for (direction in Direction.ALL_EXCEPT_NONE) {
                val next = tile.translate(1, direction)
                val gap = gap(next)
                if (gap >= closest && (gap >= 2 || gap(tile) <= 1) && next !in cameFrom &&
                    next.isWithinDistance(start, ESCAPE_SEARCH_RADIUS) &&
                    world.collisionManager.traversable(tile, EntityType.PLAYER, direction)) {
                    cameFrom[next] = tile
                    queue.addLast(next)
                }
            }
        }
        return null
    }

    /**
     * Determines if [tile] is at least [LEASH_MARGIN] tiles past the leash of [threat]. An NPC that keeps to its spawn
     * drops a target that leaves its leash, and won't attack or chase it there. Players, and NPCs that chase anywhere,
     * have no leash.
     *
     * @param threat The mob the bot runs from.
     * @param tile The tile to check.
     * @return `true` if [threat] gives up on a bot at [tile].
     */
    fun outsideLeash(threat: Mob, tile: Position): Boolean {
        if (threat !is Npc) return false
        val policy = threat.combat.retreatPolicy
        if (policy == RetreatPolicy.NONE || policy == RetreatPolicy.LOW_HEALTH) return false
        val spawn = threat.basePosition
        if (tile.z != spawn.z) return true
        val movement = threat.combatDef().movement
        val leash = movement.maxRange() + maxOf(movement.attackRange(), 1)
        return maxOf(Math.abs(tile.x - spawn.x), Math.abs(tile.y - spawn.y)) > leash + LEASH_MARGIN
    }

    /**
     * Whether the canonical handler currently owns a native Wilderness escape, including a suspended walk.
     */
    var isFleeingWilderness = false
        private set

    /**
     * Uses the web-walker to reach the safe Edgeville anchor using walking or available native teleports,
     * without bank access or forced zone teleportation.
     * Actual Wilderness membership determines success. Combat and wandering flags are restored on every exit,
     * including cancellation; native attacks stay disabled throughout a pending escape.
     */
    suspend fun fleeWilderness(): Boolean {
        if (!bot.inWilderness()) return true
        fun active(): Boolean = bot.state == EntityState.ACTIVE && bot.isAlive
        if (!active()) return false
        val previousDisabled = bot.combat.isExplicitlyDisabled
        val previousWandering = bot.isWandering
        val previouslyFleeing = isFleeingWilderness
        try {
            isFleeingWilderness = true
            bot.walking.isRunning = true
            bot.isWandering = false
            bot.combat.target = null
            bot.combat.isDisabled = true
            if (!active()) return false
            handler.webWalkTo(Zone.EDGEVILLE.anchor, bank = BankAccess.NONE, fallback = false)
            if (!active()) return false
            return !bot.inWilderness()
        } finally {
            bot.combat.isDisabled = previousDisabled
            bot.isWandering = previousWandering
            isFleeingWilderness = previouslyFleeing
        }
    }

    /**
     * Attempts to flee from the bot's current combat situation.
     *
     * Wilderness combat uses the dedicated Wilderness escape behaviour. Elsewhere a bot that is nearly dead runs from
     * its attacker until it is clear of it ([runFrom]), and any other bot steps away from it.
     */
    suspend fun fleeCombat() {
        bot.walking.isRunning = true
        bot.combat.target = null

        if (bot.inWilderness()) {
            handler.combat.fleeWilderness()
            return
        }
        val attacker = opponent() ?: bot.combat.lastAttackReceived?.attacker ?: return
        if (bot.healthPercent >= 15 || !attacker.isAlive || !attacker.isViewableFrom(bot) || runFrom(attacker) == null) {
            stepAwayFrom(attacker)
        }
    }

    /**
     * Selects a combat spell for the bot if the bot meets the spell requirements.
     *
     * This only selects the spell on the bot's combat magic state. It does not cast the spell by itself.
     *
     * @param spell The combat spell to select.
     * @return `true` if the spell was selected, otherwise `false`.
     */
    fun selectAndUseSpell(spell: CombatSpell): Boolean {
        if (spell.def.spellbook == bot.spellbook && canUseSpellbook(bot, spell.def.spellbook) &&
            mayGainExperience(bot, SKILL_MAGIC) && Magic.checkRequirements(bot, spell.def, false) != null) {
            bot.combat.magic.selectedSpell = spell.def
            return true
        }
        return false
    }
}
