package game.bot.scripts.skills

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.naturalDelay
import api.bot.Suspendable.waitFor
import api.bot.action.BotCombatActionHandler
import api.bot.action.CombatLoadout
import api.bot.action.PkRiskBudget
import api.bot.bank.BankFood
import api.bot.bank.Supplies
import api.bot.bank.TripKit
import api.bot.script.ZonedBotScript
import api.bot.script.ZonedBotScript.Companion.ZonedBotScriptData
import api.bot.script.findsDangerous
import api.bot.script.recentEscape
import api.bot.webwalk.plan.BankAccess
import api.bot.zone.SubZone
import api.combat.death.PlayerDeathItems
import api.predef.*
import api.predef.ext.*
import com.google.gson.JsonObject
import engine.bot.coordinator.CombatCoordinator
import engine.bot.coordinator.PkCoverage
import engine.bot.gear.BotGearLocator
import engine.bot.gear.BotGearPurpose
import engine.controllers.Controllers.inWilderness
import game.skill.prayer.Bone
import game.skill.prayer.offerbone.OfferBoneAction
import io.luna.Luna
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Trains Prayer by using owned bones on the level 38 Wilderness chaos altar.
 *
 * The trip carries one load of bones, food and a melee outfit against the temple's monks. Everything carried has to
 * fit the bot's own risk budget, which is checked when the trip is planned and again before every walk there. The
 * normal combat reflexes answer monks and player killers. A bot that is hurt without food leaves the Wilderness, as
 * does one that has used up its bones or its time, or reached the Prayer level it wants. An attack on the way out
 * doesn't change its mind.
 *
 * @param bot The bot training Prayer.
 * @property bone The bone to offer throughout the session.
 * @param duration How long the session may last.
 * @property load The most bones to carry at once.
 * @property food The food to take along.
 * @author cbartram
 */
class OfferBoneBotScript(bot: Bot, val bone: Bone, duration: Duration, val load: Int, val food: Int) :
    ZonedBotScript(bot, duration, mutableListOf(ZONE)) {

    companion object {

        /**
         * The temple around the altar.
         */
        val ZONE = SubZone.LVL_40_WILDERNESS_CHAOS_TEMPLE

        /**
         * The largest load, and the smallest that is worth the walk.
         */
        const val MAX_LOAD = 20
        const val MIN_LOAD = 8

        /**
         * Pieces of food taken along.
         */
        const val FOOD = 6

        /**
         * The burying experience a bone needs to be worth carrying this deep into the Wilderness.
         */
        const val MIN_EXP = 15.0

        /**
         * The combat readiness needed to handle the level 45 monks, as for the temple's other visitors.
         */
        const val MIN_READINESS = 55

        /**
         * Bots that may be on such a trip at once when the full population is online.
         */
        const val FULL_TARGET = 12

        private const val MAX_FAILURES = 3
        private const val MAX_ESCAPES = 5
        private val LONGEST = 45.minutes
        private val RETRY_AFTER = 20.minutes

        /**
         * The time a bot gets to walk out when its session ends in the middle of a fight.
         */
        private val WALK_OUT = 3.minutes

        /**
         * A tile beside the altar.
         */
        private val ALTAR_SIDE = Position(2948, 3820)

        /**
         * When a bot whose last trip offered nothing may plan another.
         */
        private var Bot.chaosAltarRetryAt by Attr.long { 0L }

        /**
         * Plans a trip with the best of [bones] whose load the bot can afford to lose, or returns `null` if the bot
         * shouldn't go.
         */
        fun select(bot: Bot, duration: Duration, bones: Collection<Bone>): OfferBoneBotScript? {
            val worthwhile = bones.filter { it.exp >= MIN_EXP && spare(bot, it) >= MIN_LOAD }
                .sortedByDescending { it.exp }
            if (worthwhile.isEmpty() || !willing(bot) || !hasVacancy(bot)) return null
            val gear = CombatLoadout.find(bot, BotGearPurpose.MELEE)?.gear ?: return null
            val food = BankFood.strongest(bot, FOOD) ?: return null
            val worn = gear.filterNotNull().map { Item(it) }
            val losesItems = PlayerDeathItems.losesItems(bot, Luna.settings().game().betaMode())
            val risk = PkRiskBudget.assessor(bot, losesItems)
            for (bone in worthwhile) {
                val most = minOf(MAX_LOAD, spare(bot, bone))
                val load = (most downTo MIN_LOAD).firstOrNull { amount ->
                    risk(List(amount) { bone.boneItem } + List(food.amount) { food.withAmount(1) }, worn, true).withinBudget
                } ?: continue
                return OfferBoneBotScript(bot, bone, minOf(duration, LONGEST), load, food.id)
            }
            return null
        }

        /**
         * Whether the bot dares to go and could cope there.
         */
        private fun willing(bot: Bot): Boolean = System.currentTimeMillis() >= bot.chaosAltarRetryAt &&
            PkRiskBudget.hasBudget(bot) && bot.personality.confidence >= 0.5 &&
            BotCombatActionHandler.wantsToTrain(bot, SKILL_PRAYER) &&
            CombatCoordinator.combatReadiness(bot, BotGearPurpose.MELEE) >= MIN_READINESS &&
            ZONE.entryBlocker(bot) == null && bot.recentEscape?.avoids(ZONE) != true && !bot.findsDangerous(ZONE)

        /**
         * Whether fewer bots are on such a trip than the online population allows. One may always go.
         */
        private fun hasVacancy(bot: Bot): Boolean {
            val online = bot.world.players.filterIsInstance<Bot>()
            val visitors = online.count { other ->
                other !== bot && other.scriptStack.scripts.any {
                    it is OfferBoneBotScript && !it.isTerminated() && !it.isFinished()
                }
            }
            return visitors < maxOf(1, PkCoverage.scaled(online.size, FULL_TARGET))
        }

        /**
         * How many of [bone] the bot owns past the ones it saves.
         */
        private fun spare(bot: Bot, bone: Bone): Int =
            PrayerBoneStock.owned(bot, bone.id) - PrayerBoneStock.reserve(bot, bone.id)
    }

    /**
     * The saved bone, load and food of a session.
     *
     * @author cbartram
     */
    class OfferBoneData : ZonedBotScriptData() {
        var bone = Bone.BIG_BONES.name
        var load = MAX_LOAD
        var food = -1

        override fun load(data: JsonObject) {
            super.load(data)
            bone = data.get("bone").asString
            load = data.get("load")?.asInt?.coerceIn(1, MAX_LOAD) ?: MAX_LOAD
            food = data.get("food")?.asInt ?: -1
        }

        override fun save(data: JsonObject) {
            super.save(data)
            data.addProperty("bone", bone)
            data.addProperty("load", load)
            data.addProperty("food", food)
        }
    }

    constructor(bot: Bot, data: OfferBoneData) : this(bot, Bone.valueOf(data.bone), data.duration, data.load, data.food)

    private var offered = false
    private var failures = 0
    private var escapes = 0

    /**
     * Why the bot is on its way out of the Wilderness, or `null` while it isn't.
     */
    private var leaving: String? = null

    override fun allowsLoot(item: GroundItem): Boolean = false

    override fun tripKit(): TripKit = TripKit(
        Supplies.item(bone.id, fill = minOf(load, spare(bot, bone)).coerceAtLeast(1)),
        Supplies.item(food, fill = FOOD, required = false))

    override suspend fun onInit(resumed: Boolean): Boolean {
        if (leaving == null && bot.recentEscape?.avoids(ZONE) == true) leaving = "recently attacked there"
        if (leaving != null) {
            // The base ends the script by itself when its only zone was escaped from, so the bot walks out first.
            while (!walkOut()) if (!awaitActionSafety()) return false
            return false
        }
        return bone.id in bot.inventory || spare(bot, bone) > 0
    }

    override fun onPaused() {
        if (!bot.inWilderness() || duration > Duration.ZERO) return
        leaving = leaving ?: "out of time"
        duration = WALK_OUT
    }

    override suspend fun beforeZoneWork(): Boolean {
        if (leaving == null) return false
        if (walkOut()) stop()
        return true
    }

    override suspend fun beforeLeavingZone(): Boolean {
        leaving = leaving ?: "done there"
        return walkOut()
    }

    override suspend fun equipment(): BotGearLocator? =
        CombatLoadout.find(bot, BotGearPurpose.MELEE)?.let { BotGearLocator(bot, it.gear, clearUnselected = true) }

    override suspend fun onEquipmentFailed(equipmentLocator: BotGearLocator) {
        stop()
    }

    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean {
        if (!handler.combat.pkRiskBudget().withinBudget) {
            bot.log("Not walking to the chaos altar: the bot carries more than it is willing to lose.")
            return false
        }
        return super.travelToWorkZone(zone, bank)
    }

    override suspend fun executeInZone(): Boolean {
        if (!BotCombatActionHandler.wantsToTrain(bot, SKILL_PRAYER)) {
            leave("reached the wanted Prayer level")
            return true
        }
        if (bot.emotions.isNervousAboutHp && !handler.inventory.eatAnyFood()) {
            leave("hurt and out of food")
            return true
        }
        if (bot.actions.first(OfferBoneAction::class.java) != null) return true
        if (bone.id !in bot.inventory) {
            if (spare(bot, bone) >= MIN_LOAD) bankFor() else leave("out of bones")
            return true
        }
        if (offer()) {
            offered = true
            failures = 0
        } else if (isActionSafe() && ++failures >= MAX_FAILURES) {
            leave("could not use the altar")
        }
        return true
    }

    /**
     * Uses a bone on the altar, which goes on offering until the bones run out.
     *
     * @return Whether the first offering paid out.
     */
    private suspend fun offer(): Boolean {
        val altar = world.locator.findObjects(OfferBoneAction.ALTAR_POSITION, 0) { it.id == OfferBoneAction.ALTAR }
            .firstOrNull() ?: return false
        if (!bot.position.isWithinDistance(ALTAR_SIDE, 1) &&
            !handler.webWalkTo(ALTAR_SIDE, radius = 1, bank = BankAccess.NONE, fallback = false)) return false
        val before = bot.prayer.experience
        return handler.inventory.useItem(bone.id).onObject(altar) { isActionSafe() } &&
            waitFor(8.seconds) { bot.prayer.experience > before || !isActionSafe() } &&
            bot.prayer.experience > before
    }

    /**
     * Has the bot walk out of the Wilderness and end the script, from its next pass on.
     */
    private fun leave(reason: String) {
        bot.log("Leaving the chaos altar: $reason.")
        leaving = reason
    }

    /**
     * Walks out of the Wilderness.
     *
     * @return Whether the bot is out, or has failed too often to go on trying.
     */
    private suspend fun walkOut(): Boolean {
        if (handler.combat.fleeWilderness()) return true
        bot.naturalDelay()
        return ++escapes >= MAX_ESCAPES
    }

    override suspend fun finish() {
        bot.actions.first(OfferBoneAction::class.java)?.interrupt()
        if (!isPaused() && !offered) {
            bot.chaosAltarRetryAt = System.currentTimeMillis() + RETRY_AFTER.inWholeMilliseconds
        }
    }

    override fun snapshot() = OfferBoneData().also {
        it.bone = bone.name
        it.load = load
        it.food = food
        it.duration = duration
        it.zones = originalZones.toMutableList()
    }
}
