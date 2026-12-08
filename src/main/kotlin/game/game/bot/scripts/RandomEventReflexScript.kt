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
import game.content.randomEvents.VisitorRandomEvent
import io.luna.game.model.EntityState
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * Responds to helpful personal random-event interactions, including ripe plants, through the normal NPC handler.
 * Intelligence and dexterity determine one ignore decision per optional visitor. Dexterous bots
 * always intend to respond; danger, locks and unreachable visitors can still prevent success.
 * Reaction time passes while normal work continues, then the reflex briefly pauses that work.
 * Ignored visitors keep their native warnings and consequences, except a Drunken Dwarf that has started throwing
 * stones: running never shakes off a visitor, so the bot answers him, in combat too, the way a stoned player gives in.
 * Candlelight always pauses ordinary work in its forced church. Bots solve this mandatory puzzle after their
 * reaction delay, using the native lighter panel until Pete returns them without a recovery-teleport escape.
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
         * continuously reduce the chance from a maximum of 90 percent.
         */
        internal fun ignoreChance(intelligence: Double, dexterity: Double): Double {
            val intelligenceScore = intelligence.coerceIn(0.0, 1.0)
            val dexterityScore = dexterity.coerceIn(0.0, 1.0)
            if (dexterityScore >= 0.7) return 0.0
            return 0.9 * (1.0 - intelligenceScore) * (1.0 - dexterityScore / 0.7)
        }
    }

    /**
     * The exact visitor instance owns the decision. Retries cannot reroll an ignored encounter;
     * replacement encounters receive their own decision even when they have the same NPC type.
     */
    private var observed: RandomEventEncounter? = null
    private var ignoring = false

    /**
     * Earliest response tick, also used to space failed interaction retries without new decisions.
     */
    private var respondAt = 0L

    override fun shouldReact(): Boolean {
        val encounter = RandomEvents.encounter(bot)
            ?.takeIf { it.awaitingResponse && it.npc.state == EntityState.ACTIVE }
        if (encounter == null) {
            observed = null
            return false
        }
        if (observed !== encounter) {
            observed = encounter
            val intelligence = bot.personality.intelligence
            val dexterity = bot.personality.dexterity
            ignoring = encounter !is CandlelightRandomEvent && random.nextDouble() < ignoreChance(intelligence, dexterity)
            val maximumDelay = (9 - 4 * dexterity - 2 * intelligence).roundToInt().coerceIn(2, 9)
            respondAt = world.currentTick + random.nextInt(2, maximumDelay + 1)
        }
        if (ignoring && dwarfAttacking(encounter)) ignoring = false
        return (encounter is CandlelightRandomEvent || !ignoring && world.currentTick >= respondAt) && canRespond(encounter)
    }

    override suspend fun run(): Boolean {
        val encounter = observed ?: return true
        if (encounter is CandlelightRandomEvent) {
            if (!canRespond(encounter)) return true
            if (world.currentTick < respondAt) delay(1.seconds)
            else CandlelightBotSupport.step(bot, encounter, random)
            return !canRespond(encounter)
        }
        if (ignoring || !canRespond(encounter)) return true
        respondAt = world.currentTick + 3
        withTimeoutOrNull(6.seconds) {
            if (bot.overlays.hasWindow()) {
                output.sendCloseInterface()
                waitFor(2.seconds) { !bot.overlays.hasWindow() || !canRespond(encounter) }
            }
            if (canRespond(encounter) && !bot.overlays.hasWindow()) {
                handler.interactions.interact(1, encounter.npc) {
                    canRespond(encounter) && !bot.overlays.hasWindow()
                }
            }
        }
        return true
    }

    /**
     * Rechecks ownership, native response eligibility and urgent safety after every suspension.
     * Eating and combat recovery retain priority over collecting a visitor's gift, but not over answering a dwarf
     * that is attacking the bot: talking to him is what ends the attack.
     */
    private fun canRespond(encounter: RandomEventEncounter): Boolean =
        bot.state == EntityState.ACTIVE && RandomEvents.encounter(bot) === encounter &&
            encounter.awaitingResponse && encounter.npc.state == EntityState.ACTIVE &&
            (if (dwarfAttacking(encounter)) ActionSafety.COMBAT.allows(bot)
            else ActionSafety.NON_COMBAT.allows(bot) &&
                (encounter is CandlelightRandomEvent || !bot.emotions.isNervousAboutHp))

    /**
     * Whether the encounter is a Drunken Dwarf that is attacking the bot.
     */
    private fun dwarfAttacking(encounter: RandomEventEncounter): Boolean =
        encounter is VisitorRandomEvent && encounter.kind == Kind.DRUNKEN_DWARF && encounter.npc.combat.target === bot
}
