package game.bot.scripts

import api.bot.Suspendable.waitFor
import api.bot.Suspendable.delay
import api.bot.script.BotScript.ActionSafety
import api.bot.script.ReflexBotScript
import api.predef.world
import game.content.randomEvents.RandomEvents
import game.content.randomEvents.RandomEvents.Kind
import game.content.randomEvents.RandomEventEncounter
import game.content.randomEvents.CandlelightRandomEvent
import game.content.randomEvents.LocalVisitorRandomEvent
import game.content.randomEvents.SkillGuardianRandomEvent
import game.content.randomEvents.StrangePlantRandomEvent
import game.content.randomEvents.VisitorRandomEvent
import game.bot.scripts.combat.CombatBotScript
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.NpcDialogue
import io.luna.game.model.mob.dialogue.OptionDialogue
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * Gives visitors a brief pause in ordinary work and uses native clicks for their dialogue.
 * Armed visitors can be answered during their own attacks. The Evil Chicken uses normal bot
 * combat and escape behavior. Saved Candlelight encounters keep the puzzle response.
 *
 * @author lare96
 */
class RandomEventReflexScript @JvmOverloads constructor(
    bot: Bot,
    private val random: Random = Random.Default
) : ReflexBotScript(bot) {
    companion object {
        /**
         * Probability of deliberately ignoring a visitor, using normalized personality traits.
         * Luna considers dexterity of at least 0.7 dexterous. Below that threshold, both traits
         * continuously reduce the chance from a maximum of 10 percent.
         */
        internal fun ignoreChance(intelligence: Double, dexterity: Double): Double {
            val intelligenceScore = intelligence.coerceIn(0.0, 1.0)
            val dexterityScore = dexterity.coerceIn(0.0, 1.0)
            if (dexterityScore >= 0.7) return 0.0
            return 0.1 * (1.0 - intelligenceScore) * (1.0 - dexterityScore / 0.7)
        }

        /**
         * How far a bot goes back for a strange plant, in tiles. It can walk this far within one response.
         */
        internal const val PLANT_REACH = 4
    }

    /**
     * The exact visitor instance owns the decision. Retries cannot reroll an ignored encounter;
     * replacement encounters receive their own decision even when they have the same NPC type.
     */
    private var observed: RandomEventEncounter? = null
    private var combatResponse: RandomEventEncounter? = null
    private var ignoring = false

    /**
     * Earliest response tick, also used to space failed interaction retries without new decisions.
     */
    private var respondAt = 0L

    override fun shouldReact(): Boolean {
        val encounter = RandomEvents.encounter(bot)
            ?.takeIf { (it.awaitingResponse || isCombatEncounter(it)) && it.npc.state == EntityState.ACTIVE }
        if (encounter == null) {
            observed = null
            combatResponse = null
            return false
        }
        if (isCombatEncounter(encounter)) {
            observed = encounter
            return combatResponse !== encounter && canRespondToCombat(encounter)
        }
        combatResponse = null
        if (observed !== encounter) {
            observed = encounter
            val intelligence = bot.personality.intelligence
            val dexterity = bot.personality.dexterity
            ignoring = encounter !is CandlelightRandomEvent && random.nextDouble() < ignoreChance(intelligence, dexterity)
            val maximumDelay = (6 - 3 * dexterity - 2 * intelligence).roundToInt().coerceIn(2, 6)
            respondAt = world.currentTick + random.nextInt(1, maximumDelay + 1)
        }
        if (visitorAttacking(encounter) && ignoring) {
            ignoring = false
            respondAt = world.currentTick
        }
        return (encounter is CandlelightRandomEvent || !ignoring && world.currentTick >= respondAt) && canRespond(encounter)
    }

    override suspend fun run(): Boolean {
        val encounter = observed ?: return true
        if (isCombatEncounter(encounter)) {
            if (canRespondToCombat(encounter)) {
                combatResponse = encounter
                bot.scriptStack.pushHead(CombatBotScript(bot, encounter.npc, bot.emotions.getCombatResponse(encounter.npc),
                    targetAllowed = { ownsCombatTarget(encounter) }, lootOnVictory = true, allowPlayerRetargeting = false))
            }
            return true
        }
        if (encounter is CandlelightRandomEvent) {
            if (!canRespond(encounter)) return true
            if (world.currentTick < respondAt) delay(1.seconds)
            else CandlelightBotSupport.step(bot, encounter, random)
            return !canRespond(encounter)
        }
        if (ignoring || !canRespond(encounter)) return true
        respondAt = world.currentTick + 2
        withTimeoutOrNull(6.seconds) {
            val visitor = encounter as? LocalVisitorRandomEvent
            if (bot.overlays.hasWindow() && responseOption(visitor) == null) {
                output.sendCloseInterface()
                waitFor(2.seconds) { !bot.overlays.hasWindow() || !canRespond(encounter) }
            }
            if (canRespond(encounter) && !bot.overlays.hasWindow()) {
                handler.interactions.interactLocally(1, encounter.npc, 3.seconds) {
                    canRespond(encounter) && !bot.overlays.hasWindow()
                }
            }
            if (visitor != null && visitor.kind != Kind.CAPN_HAND && visitor.kind != Kind.RICK_TURPENTINE) {
                answerVisitorDialogue(visitor)
            }
        }
        return true
    }

    /**
     * Rechecks ownership, native response eligibility and urgent safety after every suspension.
     * Eating and combat recovery retain priority over collecting a gift. Talking ends an armed visitor's attack.
     */
    private fun canRespond(encounter: RandomEventEncounter): Boolean =
        bot.state == EntityState.ACTIVE && RandomEvents.encounter(bot) === encounter &&
            encounter.awaitingResponse && encounter.npc.state == EntityState.ACTIVE && inReach(encounter) &&
            (if (visitorAttacking(encounter)) ActionSafety.COMBAT.allows(bot) && !fightingPlayer()
            else ActionSafety.NON_COMBAT.allows(bot))

    /**
     * Whether the visitor is close enough to answer. Most visitors follow the bot. A strange plant stays where it grew,
     * and its fruit ripens so late that a bot on its way somewhere has often left it behind.
     */
    private fun inReach(encounter: RandomEventEncounter): Boolean {
        val reach = if (encounter is StrangePlantRandomEvent) PLANT_REACH else Position.VIEWING_DISTANCE
        return encounter.npc.position.isWithinDistance(bot.position, reach)
    }

    /**
     * Whether the encounter is currently trying to attack the bot.
     */
    private fun visitorAttacking(encounter: RandomEventEncounter): Boolean = when (encounter) {
        is LocalVisitorRandomEvent -> encounter.canAttack(bot)
        is VisitorRandomEvent -> encounter.kind == Kind.DRUNKEN_DWARF && encounter.npc.combat.target === bot
        else -> false
    }

    private fun isCombatEncounter(encounter: RandomEventEncounter): Boolean = when (encounter) {
        is SkillGuardianRandomEvent -> encounter.kind == SkillGuardianRandomEvent.Kind.EVIL_CHICKEN
        is LocalVisitorRandomEvent -> encounter.isHyde
        else -> false
    }

    private fun ownsCombatTarget(encounter: RandomEventEncounter): Boolean = when (encounter) {
        is SkillGuardianRandomEvent -> encounter.canFight(bot)
        is LocalVisitorRandomEvent -> encounter.canFightHyde(bot)
        else -> false
    }

    private fun canRespondToCombat(encounter: RandomEventEncounter): Boolean =
        RandomEvents.encounter(bot) === encounter && encounter.npc.combat.target === bot && ownsCombatTarget(encounter) &&
            ActionSafety.COMBAT.allows(bot) && !fightingPlayer()

    private fun fightingPlayer(): Boolean =
        bot.combat.inCombat() && (bot.combat.target is Player || bot.combat.lastCombatWith is Player)

    private fun responseOption(visitor: LocalVisitorRandomEvent?): String? =
        visitor?.responseOption(bot.overlays.getOverlay(DialogueInterface::class.java))

    private suspend fun answerVisitorDialogue(visitor: LocalVisitorRandomEvent) {
        if (!waitFor(2.seconds) { responseOption(visitor) != null || !canRespond(visitor) }) return
        val page = bot.overlays.getOverlay(DialogueInterface::class.java)
        val answer = visitor.responseOption(page) ?: return
        if (!canRespond(visitor)) return
        if (page is NpcDialogue) {
            output.sendContinueDialogue()
            if (!waitFor(2.seconds) { !canRespond(visitor) || bot.overlays.has(OptionDialogue::class.java) }) return
        }
        if (canRespond(visitor) && responseOption(visitor) == answer && handler.widgets.clickDialogueOption(answer)) {
            waitFor(2.seconds) { !visitor.awaitingResponse || responseOption(visitor) == null }
        }
    }
}
