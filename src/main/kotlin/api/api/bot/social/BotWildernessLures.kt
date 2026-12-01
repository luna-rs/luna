package api.bot.social

import api.attr.Attr
import api.bot.Suspendable.waitFor
import api.bot.action.BotCombatActionHandler
import api.bot.action.PkClanPolicy
import api.bot.action.PkRiskBudget
import api.bot.action.trading.BotMarketplace
import api.bot.isRealBot
import api.bot.script.BotScript
import api.combat.death.PlayerDeathItems
import api.predef.*
import engine.bot.speech.BotReactions
import engine.bot.speech.BotScamSpeechPool
import engine.bot.speech.BotScamSpeechPool.ScamSpeech
import engine.controllers.WildernessController
import engine.controllers.WildernessLocatableController.levelAt
import game.bot.scripts.combat.CombatBotScript
import game.bot.scripts.combat.PkBotScript
import game.bot.scripts.scams.PkScamBotScript
import game.bot.scripts.trading.TradeBotScript
import io.luna.Luna
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.MobReference
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.memory.BotKnowHowMemory.Lesson
import io.luna.game.model.mob.bot.memory.BotOutlookMemory
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Event
import io.luna.game.model.mob.combat.state.CombatContext.COMBAT_TIMER_TICKS
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.path.Pathfinders
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import java.math.BigInteger
import java.util.concurrent.CompletableFuture
import kotlin.time.Duration.Companion.seconds

/**
 * Bot-only Wilderness invitations and travel conversations. Clan bots recognize the travellers, can answer a
 * human attack that foils the trip, and ordinary PK outings can hunt the victim once the pair reaches its trap.
 * Temporary encounter state leaves native combat, death loss and escape in control.
 *
 * @author lare96
 */
object BotWildernessLures {
    private var Bot.nextLure by Attr.long()
    private var Bot.lureJourney: Journey? by Attr.nullableObj(Journey::class)
    private var Bot.lureHunt: Hunt? by Attr.nullableObj(Hunt::class)
    private var Bot.foiledLureUntil by Attr.long()
    private var Bot.lureDefence: DefenceCues? by Attr.nullableObj(DefenceCues::class)

    private const val MAX_DEFENCE_CUES = 8
    private const val MAX_LINK_STEPS = 48
    private const val STEPS_PER_LEG = 7
    private val WALK_LIMIT = 12.seconds
    private val CATCH_UP_LIMIT = 12.seconds

    /**
     * Distinguishes refusal on the native death quote from the later trust and consent roll.
     *
     * @author lare96
     */
    internal enum class Risk { NO_LOSS, EXCESSIVE, ACCEPTABLE }

    /**
     * Compares prospective native death loss with the victim's carried value. Low intelligence permits full risk;
     * smarter victims refuse an excessive exposure rather than being banked or stripped by the lurer.
     */
    internal fun acceptsRisk(intelligence: Double, carried: BigInteger, loss: BigInteger): Boolean {
        if (loss.signum() <= 0) return false
        if (intelligence <= 0.0) return true
        if (carried.signum() <= 0) return false
        val share = (BotTradeScams.riskFraction(intelligence) * 10_000).toLong()
        return loss * BigInteger.valueOf(10_000) <= carried * BigInteger.valueOf(share)
    }

    /**
     * Takes a fresh read-only native retention quote. Bank contents never count as victim risk or travel supplies.
     */
    internal fun risk(victim: Bot): Risk {
        if (!PlayerDeathItems.losesItems(victim, Luna.settings().game().betaMode())) return Risk.NO_LOSS
        val loss = PkRiskBudget.assess(victim, losesItems = true).deathLoss
        if (loss.signum() <= 0) return Risk.NO_LOSS
        val carried = (victim.inventory.filterNotNull() + victim.equipment.filterNotNull()).fold(BigInteger.ZERO) { sum, item ->
            if (!item.itemDef.isTradeable) sum else sum + BigInteger.valueOf(
                if (item.id == 995) 1 else victim.world.economy.getPrice(item.unnotedItemDef.id()).coerceAtLeast(0)) *
                    BigInteger.valueOf(item.amount.toLong())
        }
        return if (acceptsRisk(victim.personality.intelligence, carried, loss)) Risk.ACCEPTABLE else Risk.EXCESSIVE
    }

    internal fun canRecruit(victim: Bot): Boolean = BotConversations.availableFor(victim) { script ->
        if (script is TradeBotScript) script.canHearLureAt(BotMarketplace.EDGEVILLE) else script.canSocialize()
    }

    /**
     * Recruits an available victim and reserves the pair for a route from Edgeville to a Wilderness trap.
     * Nearby hunters are discovered by ordinary patrols only after arrival.
     */
    fun approach(actor: Bot, victim: Bot): Boolean {
        val now = System.currentTimeMillis()
        if (!actor.isRealBot() || !victim.isRealBot() || actor.isEventBot || victim.isEventBot ||
            !actor.preferences.isScammer || actor === victim ||
            now < actor.nextLure || now < victim.nextLure ||
            isHunted(actor) || isHunted(victim) ||
            !BotConversations.available(actor) || !canRecruit(victim) ||
            victim.preferences.getFeelingsToward(actor.username) < 0.4
        ) return false
        val checkpoints = BotWildernessLureRoutes.choose(actor) ?: return false
        val lines = BotScamSpeechPool.exchange(ScamSpeech.LURE_PITCH) ?: return false
        val session = Journey(actor, victim, checkpoints)
        if (!BotSocialInteractions.claim(session.bots, session)) return false
        if (!session.pitch(lines)) {
            session.close()
            return false
        }
        actor.lureJourney = session
        victim.lureJourney = session
        actor.nextLure = now + 5 * 60_000
        victim.nextLure = now + 15 * 60_000
        return true
    }

    /**
     * A clan member treats either traveller as an ally during the shared Wilderness journey.
     */
    internal fun isTravelling(player: Player): Boolean = player.isRealBot() &&
        player.lureJourney?.let { inWilderness(player) && it.travellingToTrap() } == true

    /**
     * Prevents clan bots from initiating a native attack on protected travellers, including incidental spell hits.
     */
    @JvmStatic
    fun protectsTraveller(bot: Bot, player: Player): Boolean = bot.isRealBot() && !bot.isEventBot &&
        isTravelling(player) && inWilderness(bot) && PkClanPolicy(bot).cape != null &&
        !bot.actionHandler.combat.canRetaliateAgainst(player)

    /**
     * Reveals a victim to nearby PK outings until its native Wilderness session ends.
     */
    internal fun isHunted(player: Player): Boolean = player.isRealBot() && player.lureHunt != null && inWilderness(player)

    /**
     * Receives only committed PvP attacks. A human can foil a travelling lure; PK attacks after the reveal
     * establish the native participants that can earn death credit.
     */
    @JvmStatic
    fun onPvpAttack(attacker: Player, victim: Player) {
        if (!victim.isRealBot() || attacker === victim) return
        if (attacker.isRealBot()) {
            val hunt = victim.lureHunt ?: return
            if (inWilderness(victim) && inWilderness(attacker) &&
                attacker.scriptStack.findActive(PkBotScript::class.java).orElse(null)?.huntsLuredTarget(victim) == true) {
                attacker.reference?.let { hunt.attackers.add(it) }
            }
            return
        }
        val journey = victim.lureJourney
        val now = victim.world.currentTick
        if (journey?.victim !== victim && now >= victim.foiledLureUntil) return
        if (!inWilderness(attacker) || !inWilderness(victim)) return
        if (journey?.victim === victim && journey.travellingToTrap()) {
            if (journey.atTrap()) {
                journey.reveal()
                return
            }
            journey.foil()
            victim.foiledLureUntil = now + COMBAT_TIMER_TICKS
        }
        if (now >= victim.foiledLureUntil) return
        val attackerId = attacker.reference ?: return
        val victimId = victim.reference ?: return
        for (player in victim.world.locator.findViewablePlayers(victim)) {
            if (!player.isRealBot() || player === victim || player.isEventBot || !inWilderness(player) ||
                !attacker.isViewableFrom(player) || !victim.isViewableFrom(player) || PkClanPolicy(player).cape == null) continue
            val cues = player.lureDefence ?: DefenceCues().also { player.lureDefence = it }
            cues.victims.remove(attackerId)
            if (cues.victims.size >= MAX_DEFENCE_CUES) cues.victims.remove(cues.victims.keys.first())
            cues.victims[attackerId] = victimId
        }
    }

    /**
     * Responds on the ordinary bot reflex cycle. A local cue may wait for native single-combat ownership to clear.
     * Once a legal response starts, the normal combat script owns survival and attack decisions.
     */
    @JvmStatic
    fun defendFoiledLure(bot: Bot): Boolean {
        val cues = bot.lureDefence ?: return false
        val now = bot.world.currentTick
        if (!inWilderness(bot) || PkClanPolicy(bot).cape == null) {
            bot.lureDefence = null
            return false
        }
        cues.victims.entries.removeIf { (attackerId, victimId) ->
            val attacker = attackerId.resolve() as? Player
            val victim = victimId.resolve() as? Bot
            attacker == null || victim == null || now >= victim.foiledLureUntil ||
                !inWilderness(attacker) || !inWilderness(victim) ||
                !attacker.isViewableFrom(bot) || !victim.isViewableFrom(bot)
        }
        if (cues.victims.isEmpty()) bot.lureDefence = null
        val parent = bot.scriptStack.current() ?: return false
        val combat = bot.actionHandler.combat
        if (cues.victims.isEmpty() || bot.combat.inCombat() || parent is CombatBotScript || !parent.allowsCombatResponse ||
            bot.emotions.isNervousAboutHp || !BotScript.ActionSafety.COMBAT.allows(bot) ||
            combat.isFleeingWilderness || BotCombatActionHandler.hasWitnessedEscapeOwner(bot)) return false
        val target = cues.victims.keys.asSequence().mapNotNull { it.resolve() as? Player }
            .firstOrNull(combat::canAttackWildernessPlayer) ?: return false
        cues.victims.remove(target.reference)
        if (cues.victims.isEmpty()) bot.lureDefence = null
        bot.scriptStack.pushHead(CombatBotScript(bot, target,
            targetAllowed = { combat.canAttackWildernessPlayer(target) }, allowPlayerRetargeting = false))
        return true
    }

    /**
     * Leaving the Wilderness releases the revealed victim and any local defence cues.
     */
    fun onWildernessExit(player: Player) {
        if (!player.isRealBot()) return
        player.lureHunt?.close()
        player.lureHunt = null
        player.foiledLureUntil = 0L
        player.lureDefence = null
    }

    /**
     * Cancels either participant's journey and releases hunt and defence state on logout.
     */
    @JvmStatic
    fun onLogout(bot: Bot) {
        bot.lureJourney?.close()
        onWildernessExit(bot)
    }

    /**
     * Records a lure only when a participating hunter is credited by the native item-loss death hook.
     */
    fun onDeath(victim: Player, source: Any?, lostItems: Boolean) {
        if (!victim.isRealBot()) return
        val hunt = victim.lureHunt
        victim.lureJourney?.close()
        onWildernessExit(victim)
        val killer = source as? Bot ?: return
        if (hunt == null || !lostItems || killer.reference !in hunt.attackers || levelAt(victim.position) <= 0) return
        if (killer.username != hunt.lurer) victim.memory.people.remember(killer.username, Event.LURED_ME)
        victim.memory.people.remember(hunt.lurer, Event.LURED_ME)
        victim.memory.outlook.felt(BotOutlookMemory.Event.LURED)
        victim.memory.knowHow.learn(Lesson.WILDERNESS_LURE)
        BotReactions.reactToScammed(victim)
    }

    private fun inWilderness(player: Player): Boolean = player.state == EntityState.ACTIVE && player.isAlive &&
        levelAt(player.position) > 0 && player.controllers.primary is WildernessController

    /**
     * Local eyewitnesses can remember more than one committed attacker without owning the players' sessions.
     *
     * @author lare96
     */
    private class DefenceCues {
        val victims = LinkedHashMap<MobReference, MobReference>()
    }

    /**
     * The reveal persists until exit or death. Its separate idle claim holds the victim at the meeting spot
     * for up to two minutes, or until normal combat, escape or another script takes over.
     *
     * @author lare96
     */
    private class Hunt(val victim: Bot, val lurer: String) : BotSocialInteractions.Session {
        private val original = victim.scriptStack.current()
        private val waitUntil = System.currentTimeMillis() + 120_000
        val attackers = HashSet<MobReference>()

        override fun valid(): Boolean = victim.lureHunt === this && inWilderness(victim) &&
            victim.scriptStack.current() === original && System.currentTimeMillis() < waitUntil &&
            BotScript.ActionSafety.NON_COMBAT.allows(victim) && victim.combat.target == null

        override suspend fun participate(bot: Bot) {}

        override fun close() {
            BotSocialInteractions.release(listOf(victim), this)
        }
    }

    /**
     * Owns the invitation and the paired walk from the marketplace to the selected trap.
     *
     * @author lare96
     */
    private class Journey(val actor: Bot, val victim: Bot, private val checkpoints: List<Position>) :
        BotSocialInteractions.Session {
        val bots = listOf(actor, victim)
        val destination = checkpoints.last()
        private val scripts = bots.map { it.scriptStack.current() }
        private val deadline = System.currentTimeMillis() + 10 * 60_000
        private val pendingWalks = mutableMapOf<Bot, CompletableFuture<NavigationResult>>()
        private var speech: BotConversations.Conversation? = null
        private var refusing = false
        private var walking = false
        private var ended = false
        private var checkpoint: Position? = null
        private var nextSpeech = 0L
        private val originalRun = actor.walking.isRunning

        fun pitch(lines: List<String>): Boolean {
            speech = BotConversations.start(actor, victim, lines, interaction = this)
            return speech != null
        }

        fun travellingToTrap(): Boolean = walking && valid()

        fun atTrap(): Boolean = checkpoint == destination && actor.isWithinDistance(destination, 2) &&
            victim.isWithinDistance(destination, 2) && actor.isWithinDistance(victim, 2)

        private fun canContinuePitch(): Boolean =
            (scripts[0] as? SocialBotScript)?.canContinueConversation() == true &&
                when (val script = scripts[1]) {
                    is TradeBotScript -> script.canHearLureAt(BotMarketplace.EDGEVILLE)
                    is SocialBotScript -> script.canContinueConversation()
                    else -> false
                }

        override fun valid(): Boolean = !ended && System.currentTimeMillis() < deadline &&
                actor.isWithinDistance(victim, Position.VIEWING_DISTANCE) && !actor.ignores.contains(victim.usernameHash) &&
                !victim.ignores.contains(actor.usernameHash) && bots.indices.all { index ->
            val bot = bots[index]
            bot.state == EntityState.ACTIVE && bot.scriptStack.current() === scripts[index] &&
                    scripts[index]?.isRunning() == true && BotScript.ActionSafety.NON_COMBAT.allows(bot) &&
                    bot.reflex.activeReflex == null && bot.combat.target == null
        } && (walking || canContinuePitch())

        override suspend fun participate(bot: Bot) {
            val conversation = speech ?: return
            conversation.tick()
            if (refusing) return
            if (!walking) {
                if (!conversation.ended) return
                if (!conversation.completed) {
                    close()
                    return
                }
                val answer = if (risk(victim) != Risk.ACCEPTABLE) BotTradeScams.Answer.REFUSES
                else BotTradeScams.answer(BotTradeScams.consentChance(
                    victim.personality.intelligence, victim.preferences.getFeelingsToward(actor.username)),
                    victim.memory.knowHow.wiseTo(Lesson.WILDERNESS_LURE), rand().nextDouble())
                if (answer != BotTradeScams.Answer.AGREES) {
                    val refusal = if (answer == BotTradeScams.Answer.KNOWS_BETTER) ScamSpeech.LURE_WISE_REFUSAL
                    else ScamSpeech.REFUSAL
                    refusing = true
                    speech = BotScamSpeechPool.exchange(refusal)?.let {
                        BotConversations.start(actor, victim, it, interaction = this, finished = { close() })
                    }
                    if (speech == null) close()
                    return
                }
                walking = true
                actor.walking.isRunning = false
            }
            if (!valid()) {
                close(); return
            }
            if (bot === actor) {
                if (leadToTrap()) reveal() else close()
                return
            }
            if (risk(victim) != Risk.ACCEPTABLE) {
                close()
                return
            }

            if (speech?.ended == true && System.currentTimeMillis() >= nextSpeech && actor.isWithinDistance(victim, 8)) {
                nextSpeech = System.currentTimeMillis() + 20_000
                BotScamSpeechPool.exchange(ScamSpeech.LURE_TRAVEL)?.let {
                    BotConversations.start(actor, victim, it, allowMovement = true, interaction = this)
                        ?.let { next -> speech = next }
                }
            }
            checkpoint?.let { walkTo(victim, it) }
        }

        /**
         * Splits each linked corridor into short ground walks using the native collision route.
         * The lurer keeps one fixed meeting point until the victim catches up.
         */
        private suspend fun leadToTrap(): Boolean {
            if (!advanceTo(actor.position)) return false
            for (anchor in checkpoints) {
                val origin = actor.position
                if (anchor == origin) continue
                val path = withTimeoutOrNull(6.seconds) {
                    actor.navigator.findPath(origin, anchor, Pathfinders.localForPlayer(actor), true).await()
                } ?: return false
                if (!valid() || actor.position != origin || path.lastOrNull() != anchor) return false
                val steps = actor.walking.planPath(path, false, MAX_LINK_STEPS) { _, _ -> true }
                    .orElse(null)?.steps ?: return false
                for (leg in steps.chunked(STEPS_PER_LEG)) {
                    if (!advanceTo(leg.last())) return false
                }
            }
            return atTrap()
        }

        private suspend fun advanceTo(stand: Position): Boolean {
            checkpoint = stand
            if (!walkTo(actor, stand)) return false
            return (victim.position == stand || waitFor(CATCH_UP_LIMIT) { !valid() || victim.position == stand }) &&
                valid()
        }

        private suspend fun walkTo(bot: Bot, stand: Position): Boolean {
            if (!valid()) return false
            if (bot.position == stand) return true
            if (bot.navigator.isActive || !bot.walking.isEmpty) return false
            val walk = bot.navigator.navigate(stand, true)
            pendingWalks[bot] = walk
            return try {
                waitFor(WALK_LIMIT) { walk.isDone || !valid() } && valid() &&
                    !walk.isCancelled && !walk.isCompletedExceptionally &&
                    walk.getNow(NavigationResult.DIDNT_REACH) == NavigationResult.REACHED && bot.position == stand
            } finally {
                pendingWalks.remove(bot)
                cancelWalk(bot, walk)
            }
        }

        private fun cancelWalk(bot: Bot, walk: CompletableFuture<NavigationResult>) {
            if (bot.navigator.currentPending !== walk) return
            bot.navigator.cancel()
            bot.walking.clear()
        }

        /**
         * Ends the journey on an early player attack. Victim and lurer can respond through their native reflexes.
         */
        fun foil() {
            close()
            val script = scripts.first()
            if (script is PkScamBotScript && actor.scriptStack.current() === script) script.stop()
        }

        fun reveal() {
            if (!valid() || !atTrap()) {
                close()
                return
            }
            close()
            if (!inWilderness(actor) || !inWilderness(victim) || risk(victim) != Risk.ACCEPTABLE) return
            val hunt = Hunt(victim, actor.username)
            if (BotSocialInteractions.claim(listOf(victim), hunt)) victim.lureHunt = hunt
        }

        override fun close() {
            if (ended) return
            ended = true
            speech?.close()
            pendingWalks.forEach { (bot, walk) -> cancelWalk(bot, walk) }
            pendingWalks.clear()
            if (walking && actor.scriptStack.current() === scripts[0]) {
                actor.walking.isRunning = originalRun
            }
            for (bot in bots) {
                if (bot.lureJourney === this) bot.lureJourney = null
            }
            BotSocialInteractions.release(bots, this)
        }
    }
}
