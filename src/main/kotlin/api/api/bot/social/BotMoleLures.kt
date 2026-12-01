package api.bot.social

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.trading.BotMarketplace
import api.bot.boss.BossReadiness
import api.bot.boss.BossTarget
import api.bot.boss.MoleTravelSupplies
import api.bot.isRealBot
import api.bot.webwalk.plan.BankAccess
import api.combat.death.DeathHookHandler.deathItems
import api.predef.rand
import engine.bot.speech.BotScamSpeechPool
import engine.bot.speech.BotScamSpeechPool.ScamSpeech
import game.bot.scripts.IdleBotScript
import game.bot.scripts.trading.TradeBotScript
import game.combat.npcHooks.giantMole.GiantMole
import game.combat.npcHooks.giantMole.GiantMole.burrowing
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Event
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A fake duo outing to the Giant Mole. The victim starts the fight through ordinary combat and the guide
 * retreats on the Mole's first response. Any pickups use the outing's public death drops.
 *
 * @author lare96
 */
internal object BotMoleLures {
    private val market = BotMarketplace.FALADOR_PARK
    private val lair = BossTarget.MOLE.zone
    private var Bot.moleLure by Attr.nullableObj(Trip::class)
    private var Bot.nextMoleLure by Attr.long()

    fun canGuide(bot: Bot): Boolean = bot.isRealBot() && !bot.isEventBot &&
        bot.preferences.isScammer && MoleTravelSupplies.canPrepare(bot)

    private fun canListen(bot: Bot, script: SocialBotScript, continuing: Boolean = false): Boolean =
        market.contains(bot.position) && when (script) {
            is TradeBotScript -> script.canHearLureAt(market)
            is IdleBotScript -> if (continuing) script.canContinueConversation() else script.canSocialize()
            else -> false
        }

    private fun canRecruit(bot: Bot): Boolean =
        bot.isRealBot() && !bot.isEventBot && bot.moleLure == null &&
            BotConversations.availableFor(bot) { canListen(bot, it) }

    fun approach(guide: Bot, victim: Bot): Boolean {
        val now = System.currentTimeMillis()
        if (guide === victim || guide.moleLure != null || now < guide.nextMoleLure ||
            now < victim.nextMoleLure || !market.contains(guide.position) ||
            !canGuide(guide) || !BotConversations.available(guide) || !canRecruit(victim) ||
            victim.preferences.getFeelingsToward(guide.username) < 0.4 ||
            !BossReadiness.readyForMoleCombat(victim, group = true) ||
            BossReadiness.readyForMoleCombat(victim, group = false) ||
            !MoleTravelSupplies.canPrepare(victim)) return false
        val lines = BotScamSpeechPool.exchange(ScamSpeech.MOLE_LURE_PITCH) ?: return false
        val trip = Trip(guide, victim)
        if (!BotSocialInteractions.claim(trip.bots, trip)) return false
        if (!trip.invite(lines)) {
            trip.close()
            return false
        }
        guide.moleLure = trip
        victim.moleLure = trip
        guide.nextMoleLure = now + 5.minutes.inWholeMilliseconds
        victim.nextMoleLure = now + 15.minutes.inWholeMilliseconds
        return true
    }

    /**
     * Observes the Mole's attack after native combat records it, including misses and lethal hits.
     */
    @JvmStatic
    fun onMoleHit(mole: Npc, victim: Bot) {
        victim.moleLure?.takeIf { it.victim === victim }?.moleHit(mole)
    }

    /**
     * Observes the native death hook after it has published the lost item references.
     */
    fun onDeathDrops(victim: Bot, source: Mob?) {
        victim.moleLure?.takeIf { it.victim === victim }?.deathDrops(source)
    }

    fun handlesLoot(bot: Bot): Boolean = bot.moleLure?.let { it.guide === bot && it.collecting() } == true

    private fun inLair(mob: Mob): Boolean = lair.area.contains(mob.position)

    private fun availableMole(npc: Npc): Boolean = npc.id == GiantMole.ID && npc.state == EntityState.ACTIVE &&
        npc.isAlive && inLair(npc) && !npc.burrowing && npc.combat.target == null && !npc.combat.inCombat()

    private fun acceptableRisk(victim: Bot): Boolean =
        BotWildernessLures.risk(victim) == BotWildernessLures.Risk.ACCEPTABLE

    /**
     * Hands the victim's attack click over to native combat. The guide waits for fightback and observes the exact
     * native death and loot outcome even if the victim's ordinary script has been interrupted or replaced.
     *
     * @author lare96
     */
    private class Trip(val guide: Bot, val victim: Bot) : BotSocialInteractions.Session {
        val bots = listOf(guide, victim)
        private val guideScript = guide.scriptStack.current()
        private val victimScript = victim.scriptStack.current()
        private var stage = Stage.PITCH
        private var dialogue: BotConversations.Conversation? = null
        private var outing: Job? = null
        private var mole: Npc? = null
        private var moleSpawn = -1
        private var deathTile: Position? = null
        private var earlierDrops = emptySet<GroundItem>()
        private var pile = emptyList<DeathGroundItem>()

        fun invite(lines: List<String>): Boolean {
            dialogue = BotConversations.start(guide, victim, lines, interaction = this)
            return dialogue != null
        }

        fun collecting(): Boolean = stage == Stage.LOOT

        override fun valid(): Boolean {
            if (stage == Stage.CLOSED || guide.state != EntityState.ACTIVE || !guide.isAlive ||
                guideScript?.isRunning() != true || guide.scriptStack.current() !== guideScript ||
                guide.reflex.activeReflex != null || guide.combat.inCombat()) return false
            return when (stage) {
                Stage.LOOT -> inLair(guide)
                Stage.WATCH -> inLair(guide) && (deathTile != null ||
                    victim.state == EntityState.ACTIVE && victim.isAlive && inLair(victim) && sameMole())
                Stage.FIGHT -> inLair(guide) && victim.state == EntityState.ACTIVE && victim.isAlive &&
                    inLair(victim) && sameMole()
                else -> victim.state == EntityState.ACTIVE && victim.isAlive &&
                    victimScript?.isRunning() == true && victim.scriptStack.current() === victimScript &&
                    victim.reflex.activeReflex == null && when (stage) {
                        Stage.PITCH -> !victim.combat.inCombat() && !victim.ignores.contains(guide.usernameHash) &&
                            !guide.ignores.contains(victim.usernameHash) &&
                            (guideScript as? SocialBotScript)?.canContinueConversation() == true &&
                            (victimScript as? SocialBotScript)?.let { canListen(victim, it, continuing = true) } == true
                        else -> !victim.combat.inCombat()
                    }
            }
        }

        override suspend fun participate(bot: Bot) {
            if (bot !== guide || stage != Stage.PITCH) return
            val pitch = dialogue ?: return
            pitch.tick()
            if (!pitch.ended) return
            if (!pitch.completed || !acceptableRisk(victim) ||
                !rand(BotTradeScams.consentChance(victim.personality.intelligence,
                    victim.preferences.getFeelingsToward(guide.username)))) {
                close()
                return
            }
            stage = Stage.TRAVEL
            try {
                withTimeoutOrNull(7.minutes) {
                    outing = currentCoroutineContext().job
                    visitMole()
                }
            } catch (cancel: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (stage != Stage.CLOSED) throw cancel
            } finally {
                outing = null
                close()
            }
        }

        private suspend fun visitMole() {
            if (!together { MoleTravelSupplies.prepare(it, ::valid) } || !together { walkToLair(it, 0) }) return
            val target = guide.world.locator.findNpcs(guide, 120, true, ::availableMole).firstOrNull() ?: return
            if (!together { it.actionHandler.interactions.approach(target, timeout = 35.seconds,
                    allowOutOfView = true, canContinue = { valid() && availableMole(target) }) }) return
            if (!spurOn(target) || !acceptableRisk(victim)) return

            mole = target
            moleSpawn = target.spawnCount
            val attacked = victim.actionHandler.interactions.interactBeforeSubmit(3, target,
                allowed = { valid() && stage == Stage.TRAVEL && availableMole(target) },
                beforeSubmit = {
                    stage = Stage.FIGHT
                    BotSocialInteractions.release(listOf(victim), this)
                    true
                })
            if (!attacked && stage != Stage.WATCH && !collecting()) return
            if (!waitFor(20.seconds) { stage == Stage.WATCH || collecting() || !valid() } || !valid() ||
                stage == Stage.FIGHT || !walkToLair(guide, 2)) return
            if (!waitFor(120.seconds) { collecting() || !valid() } || !collecting()) return
            collectPublicDrops()
        }

        private fun sameMole(): Boolean = mole?.let {
            it.spawnCount == moleSpawn && it.isAlive && it.state == EntityState.ACTIVE
        } == true

        private suspend fun together(action: suspend (Bot) -> Boolean): Boolean = coroutineScope {
            val companion = async { action(victim) }
            if (!action(guide)) {
                companion.cancelAndJoin()
                return@coroutineScope false
            }
            companion.await() && valid()
        }

        private suspend fun walkToLair(bot: Bot, radius: Int): Boolean =
            bot.actionHandler.webWalkTo(lair.inside, radius = radius, bank = BankAccess.NONE, fallback = false) &&
                inLair(bot)

        private suspend fun spurOn(mole: Npc): Boolean {
            val lines = BotScamSpeechPool.exchange(ScamSpeech.MOLE_LURE_URGE) ?: return false
            val exchange = BotConversations.start(guide, victim, lines, interaction = this) ?: return false
            dialogue = exchange
            return waitFor(30.seconds) {
                exchange.tick()
                exchange.ended || !availableMole(mole)
            } && exchange.completed && availableMole(mole) && valid()
        }

        fun moleHit(attacker: Npc) {
            if (attacker !== mole || attacker.spawnCount != moleSpawn || !inLair(victim)) return
            if (stage == Stage.FIGHT && victim.combat.lastAttackSent?.victim === attacker) {
                stage = Stage.WATCH
                guide.log("The Mole fought back. Leaving the fight.")
            }
            if (stage == Stage.WATCH && !victim.isAlive && deathTile == null) {
                deathTile = victim.position
                earlierDrops = victim.deathItems.toSet()
            }
        }

        fun deathDrops(source: Mob?) {
            val tile = deathTile ?: return
            if (stage != Stage.WATCH) return
            if (source != null && source !== mole) {
                close()
                return
            }
            pile = victim.deathItems.filterIsInstance<DeathGroundItem>().filter {
                it.origin === victim && it.position == tile && it !in earlierDrops
            }
            stage = Stage.LOOT
        }

        private fun publicDrop(item: GroundItem): Boolean =
            stage == Stage.LOOT && item.state == EntityState.ACTIVE && item.view.isGlobal

        private suspend fun collectPublicDrops() {
            val tile = deathTile ?: return
            if (pile.isEmpty() || !waitFor(110.seconds) {
                    !valid() || pile.any(::publicDrop) || pile.all { it.state == EntityState.INACTIVE }
                } || !valid()) return
            if (pile.none(::publicDrop) ||
                !guide.actionHandler.webWalkTo(tile, radius = 5, bank = BankAccess.NONE, fallback = false) ||
                !valid()) return
            var collected = false
            for (item in guide.actionHandler.loot.ordered(pile.filter(::publicDrop))) {
                if (guide.actionHandler.loot.pickup(item) { valid() && publicDrop(item) }) collected = true
            }
            if (collected) victim.memory.people.remember(guide.username, Event.LURED_ME)
        }

        override fun close() {
            if (stage == Stage.CLOSED) return
            stage = Stage.CLOSED
            dialogue?.close()
            BotSocialInteractions.release(bots, this)
            bots.filter { it.moleLure === this }.forEach { it.moleLure = null }
            outing?.cancel()
        }
    }

    /**
     * Progress of a live Mole outing, from invitation to public property.
     *
     * @author lare96
     */
    private enum class Stage { PITCH, TRAVEL, FIGHT, WATCH, LOOT, CLOSED }
}
