package api.bot.action.food

import engine.bot.coordinator.skill.OwnedRestock
import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotActionHandler
import api.bot.action.BotSupplyPurchase
import api.bot.action.FoodSupplyAcquisition
import api.bot.action.PkLoadoutPreparation
import api.bot.action.trading.BotFoodDemand
import api.bot.action.trading.BotMarketExperience
import api.bot.action.trading.BotTradePrice
import api.bot.script.BotScript
import api.bot.script.standing
import api.predef.ext.totalItemAmount
import api.predef.hitpoints
import game.bot.scripts.food.BuyFoodAtMarketScript
import game.bot.scripts.food.BuyFoodNearbyScript
import game.bot.scripts.food.CookOwnedFoodScript
import game.bot.scripts.food.MakeFoodScript
import game.bot.scripts.food.SellCatchScript
import game.player.item.consume.food.Food
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.model.mob.bot.brain.BotBrain.BotCoordinator
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import io.luna.game.model.mob.bot.memory.BotDiaryMemory
import io.luna.game.model.mob.bot.memory.BotGoalsMemory
import io.luna.game.model.mob.bot.memory.BotKnowHowMemory.Lesson
import kotlin.random.Random

/**
 * How a bot keeps itself in food, the way players did.
 *
 * Everyone keeps some food. What differs is when a bot thinks it needs more, and how much it gets, by its [Kind]. The
 * brain asks at two moments: when a fight has just ended, where a planner that ran low restocks, and when it has just
 * picked a fight, where the bot's kind decides whether to get food first. Food the bot owns comes first: banked food
 * needs nothing, since the fight's own script withdraws it, and owned raw food is cooked. After that a bot may buy at
 * a shop a short walk away or from players at a market, and a planner may also make a trip to a shop that stocks
 * plenty, or fish and cook its own; a [maker] does that first. Each [Way] is a diary session meant to get the bot's
 * shortfall, scored by how much of it came; one that got none puts the bot off that way for a while, and the way
 * that last got food is tried first. A way that leaves the bot under one trip hands on to the next way its kind
 * uses. A planned fight starts once the bot has a trip or no way is left. A bot that gets no food fights anyway.
 *
 * Food counts when it heals at least a tenth of the bot's Hitpoints level, and never less than 2, so a new account's
 * shrimps count and a strong one's do not. Food that comes in bites counts by its bites. The same rule sets what a
 * bot holds back from trading ([keep]).
 *
 * A bot that finds out the hard way, hurt badly by a monster or killed with no food on it, learns [Lesson.HUNGER] and
 * moves up a kind for a while ([kind]).
 *
 * Fish sellers by habit ([seller]) supply the rest: after a fishing session that leaves catch beyond what they keep,
 * they sell it at a market, raw or cooked, whichever pays. Bots that fished for food sell what is left over the same
 * way ([sellsLeftovers]).
 *
 * @author TheLining
 */
object BotFood {

    /**
     * The food decision for a single PK preparation.
     *
     * @author lare96
     */
    enum class PkFood { STOCKED, FOODLESS, SKIP }

    /**
     * How a bot thinks about food, read from its traits each time.
     */
    enum class Kind {

        /**
         * Takes what its bank holds and cooks what raw food it owns, but never goes out for more. Dumb bots and kids.
         */
        DOESNT_KNOW,

        /**
         * Grabs about one trip right before a fight if it can get it quickly, and otherwise goes anyway. Bots whose
         * confidence outruns their intelligence.
         */
        IMPULSIVE,

        /**
         * Stocks several trips ahead and restocks right after the fight that ran it low. Everyone else.
         */
        PLANNER
    }

    /**
     * A way of getting food, named as its diary sessions are.
     */
    enum class Way {

        /**
         * Cooks raw food the bot owns.
         */
        FOOD_COOK,

        /**
         * Buys at a shop a short walk away.
         */
        FOOD_SHOP,

        /**
         * Buys from players at a market.
         */
        FOOD_MARKET,

        /**
         * Makes a trip to a shop that stocks plenty of one food.
         */
        FOOD_BULK,

        /**
         * Fishes and cooks the catch. It counts as Fishing in the diary.
         */
        FOOD_CATCH
    }

    /**
     * The bites of food a monster fight wants: the eight the combat script carries and a couple held back for getting
     * away.
     */
    const val MONSTER_TRIP = 10

    /**
     * The bites of food a skilling session that ran out wants, as a thief keeps a handful for getting hurt.
     */
    const val SKILLING_TRIP = 5

    /**
     * How long, in milliseconds, running out of food waits for the brain's next choice. A choice made later, after other
     * work came first, no longer follows from it.
     */
    private const val RAN_OUT_MILLIS = 120_000L

    /**
     * The bites of food a PK outing wants, as its kit packs them.
     */
    const val PK_TRIP = PkLoadoutPreparation.FOOD_TARGET

    /**
     * How many trips a planner stocks and keeps.
     */
    private const val PLANNER_TRIPS = 3

    /**
     * Confidence times the lack of intelligence at which a bot acts on impulse. The same mix decides whether a bot
     * skips topping up between fights.
     */
    private const val IMPULSE = 0.15

    /**
     * How often a bot with no food to bank or buy goes PKing anyway.
     */
    private const val PK_WITHOUT_FOOD = 0.1

    /**
     * How often a planner with no food to bank or buy goes PKing anyway.
     */
    private const val PLANNER_PK_WITHOUT_FOOD = 0.01

    /**
     * A way the bot is put off more than this is skipped: for about a quarter of an hour after one empty session.
     */
    private const val PUT_OFF_SKIP = 0.5

    /**
     * How often an impulsive bot with no quick way to food fishes and cooks instead of going hungry.
     */
    private const val CATCH_INSTEAD = 0.2

    /**
     * A hunger lesson stronger than this moves a bot one kind up. One lesson does until it has faded by half, about a
     * month of play.
     */
    private const val HUNGER_ONE_UP = 0.25

    /**
     * A hunger lesson stronger than this makes a bot a planner: more than one lesson's worth is left.
     */
    private const val HUNGER_PLANNER = 0.5

    /**
     * The ways an impulsive bot goes out for food by: quick ones.
     */
    private val QUICK = listOf(Way.FOOD_SHOP, Way.FOOD_MARKET)

    /**
     * The ways a planner goes out for food by, in the order tried when none has got food yet.
     */
    private val PLANNED = listOf(Way.FOOD_SHOP, Way.FOOD_MARKET, Way.FOOD_BULK, Way.FOOD_CATCH)

    /**
     * A maker's order: fishing and cooking first.
     */
    private val MADE = listOf(Way.FOOD_CATCH, Way.FOOD_SHOP, Way.FOOD_MARKET, Way.FOOD_BULK)

    private val OUTWARD_NAMES = PLANNED.map { it.name }.toSet()

    private val WAY_NAMES = Way.entries.map { it.name }.toSet()

    /**
     * The fights that a planner restocks after.
     */
    private val FIGHTS = listOf(BotActivity.TRAINING_COMBAT, BotActivity.PROFIT_COMBAT, BotActivity.PKING)
        .associateBy { it.name }

    /**
     * The skilling sessions after which a fish seller sells its catch, when they were about Fishing.
     */
    private val SKILLING = setOf(BotActivity.TRAINING_SKILLS.name, BotActivity.PROFIT_SKILLS.name)

    /**
     * The food ids that count, by the least heal: every portion of every food that heals at least that much.
     */
    private val counted: Array<Set<Int>> by lazy {
        Array(11) { least -> Food.ID_TO_FOOD.filterValues { it.heal >= maxOf(2, least) }.keys.toSet() }
    }

    /**
     * What the choice point remembers between asks. Kept in memory only.
     */
    private class State {

        /**
         * The fight to start once the food session before it ends.
         */
        var planned: BotActivity? = null

        /**
         * The bites in one trip while a food errand is on, or `0`. An errand is one decision to get food: its ways run
         * one after another until the bot has a trip.
         */
        var trip = 0

        /**
         * The ways the errand has tried.
         */
        val tried = mutableSetOf<Way>()

        /**
         * Whether a session of the errand just closed, until the brain next chooses.
         */
        var wayEnded = false

        /**
         * The fight whose session just closed, until the brain next chooses.
         */
        var fightEnded: BotActivity? = null

        /**
         * Whether the session that last closed was a Fishing session, until the brain next chooses.
         */
        var fishingEnded = false

        /**
         * Whether a fishing-for-food session closed whose spare catch the bot hasn't weighed selling yet. It waits
         * out a fight planned after it.
         */
        var catchEnded = false

        /**
         * When the open session ended because the bot ran out of food it needed and its bank had none, in
         * milliseconds, or `0`. It counts for [RAN_OUT_MILLIS].
         */
        var ranOutAt = 0L

        /**
         * How many bites the interrupted script needs for a new trip.
         */
        var restockTrip = SKILLING_TRIP

        /**
         * Recreates the interrupted script after its food errand.
         */
        var resumeScript: BotCoordinator? = null

        /**
         * Whether a hit has taught the hunger lesson in the open session.
         */
        var hungerTaught = false
    }

    private val choice = Attr.obj { State() }

    private val Bot.food: State get() = attributes()[choice.attr]
    private var Bot.caughtFoodTarget by Attr.int().persist("bot_caught_food_target")

    /**
     * @return The bot's kind: one that doesn't know, an impulsive one or a planner. Its traits set the kind, and the
     * hunger lesson moves it up: learned once, one kind up; learned again, a planner. As the lesson fades the bot slips
     * back.
     */
    fun kind(bot: Bot): Kind {
        val traits = traitKind(bot)
        val hunger = bot.memory.knowHow.wiseTo(Lesson.HUNGER)
        return when {
            hunger > HUNGER_PLANNER -> Kind.PLANNER
            hunger > HUNGER_ONE_UP -> Kind.entries[minOf(traits.ordinal + 1, Kind.PLANNER.ordinal)]
            else -> traits
        }
    }

    /**
     * @return The kind the bot's traits give it, before any hunger lesson. Other errands that get a bot what it needs
     * read their bots' kinds the same way.
     */
    fun traitKind(bot: Bot): Kind {
        val personality = bot.personality
        return when {
            personality.isDumb || personality.type == PersonalityTemplateType.KID -> Kind.DOESNT_KNOW
            personality.confidence * (1.0 - personality.intelligence) >= IMPULSE -> Kind.IMPULSIVE
            else -> Kind.PLANNER
        }
    }

    /**
     * @return How many trips a bot of [kind] stocks and keeps.
     */
    fun trips(kind: Kind): Int = if (kind == Kind.PLANNER) PLANNER_TRIPS else 1

    /**
     * @return The bites of food the bot holds back from trading: its [trips] of a PK trip if it PKs, of a monster trip
     * otherwise.
     */
    fun keep(bot: Bot): Int = trips(kind(bot)) * if (bot.preferences.pk != null) PK_TRIP else MONSTER_TRIP

    /** Keeps a catch-and-cook reserve available to later trips and away from surplus sales. */
    internal fun retainedFood(bot: Bot): Int = maxOf(keep(bot), bot.caughtFoodTarget.coerceIn(0, PLANNER_TRIPS * PK_TRIP))

    internal fun catchTarget(trip: Int): Int = PLANNER_TRIPS * trip.coerceIn(MONSTER_TRIP, PK_TRIP)

    /**
     * @return The least a food must heal to count for the bot.
     */
    fun leastHeal(bot: Bot): Int = maxOf(2, (bot.hitpoints.staticLevel + 9) / 10)

    /**
     * @return Every food id that counts for the bot, unnoted, with every portion.
     */
    fun countedIds(bot: Bot): Set<Int> = counted[leastHeal(bot).coerceIn(2, counted.size - 1)]

    /**
     * @return The bites left in one piece of food: 3 in a whole cake, 2 in a whole pie, 1 in most food.
     */
    fun bites(id: Int): Int {
        val food = Food.ID_TO_FOOD[id] ?: return 1
        var bites = 1
        var next = food.getNextId(id)
        while (next != null && bites < 4) {
            bites++
            next = food.getNextId(next)
        }
        return bites
    }

    /**
     * @return The bites of food that counts the bot owns, carried or banked, noted or not.
     */
    fun count(bot: Bot): Int {
        val ids = countedIds(bot)
        var total = 0L
        for (container in listOf(bot.inventory, bot.bank)) {
            for (item in container) {
                if (item == null) continue
                val id = item.unnotedItemDef.id()
                if (id in ids) total += item.amount.toLong() * bites(id)
            }
        }
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Edible bites ready to use after banking. Notes and stock left in the bank cannot heal the bot in combat.
     */
    internal fun carriedBites(bot: Bot): Int {
        val ids = countedIds(bot)
        return bot.inventory.sumOf { if (it != null && it.id in ids) bites(it.id) else 0 }
    }

    /**
     * Tells the open session, if it is a food session, how much food it ended with, and remembers a fight or a Fishing
     * session that is ending. Called by the brain just before the session closes.
     */
    @JvmStatic
    fun closing(bot: Bot) {
        val food = bot.food
        food.hungerTaught = false
        val diary = bot.memory.diary
        val activity = diary.openActivity() ?: return
        if (diary.openNeed() > 0 && activity in WAY_NAMES) diary.reached(count(bot))
        if (food.trip > 0 && activity in WAY_NAMES) food.wayEnded = true
        if (activity == Way.FOOD_CATCH.name) food.catchEnded = true
        FIGHTS[activity]?.let { food.fightEnded = it }
        food.fishingEnded = activity in SKILLING && diary.openSkill() == Skill.FISHING
    }

    /**
     * Called when the open session ends because the bot ran out of food it needs and its bank has none. The brain gets
     * food next, the way the bot's kind does, and then starts the same kind of activity again ([afterSession]).
     */
    internal fun ranOut(script: BotScript, trip: Int = SKILLING_TRIP) {
        val snapshot = script.snapshot() ?: return
        val bot = script.bot
        val diary = bot.memory.diary
        val activity = diary.openActivity()
        val skill = diary.openSkill()
        val scriptName = script.javaClass.name
        val trainingGoal = script.trainingGoal
        val gathering = script.profitGathering
        bot.food.restockTrip = trip
        bot.food.ranOutAt = System.currentTimeMillis()
        bot.food.resumeScript = BotCoordinator { owner ->
            val continued = owner.world.botManager.scriptManager.loadScript(scriptName, owner, snapshot)
                ?: return@BotCoordinator
            continued.trainingGoal = trainingGoal
            continued.profitGathering = gathering
            if (activity != null) {
                val resumedDiary = owner.memory.diary
                resumedDiary.begin(activity, owner.standing())
                resumedDiary.training(skill)
                if (activity == BotActivity.GENERAL_PROFIT.name) resumedDiary.markJobSelected()
            }
            owner.scriptStack.push(continued)
        }
    }

    /**
     * @return The fight to start now that the food errand before it has ended, or `null`.
     */
    @JvmStatic
    fun plannedFight(bot: Bot): BotActivity? {
        val food = bot.food
        return food.planned.also { food.planned = null }
    }

    /**
     * Asked when a session has just closed, before a planned fight starts. A food session that left the bot under one
     * trip hands on to the next way its kind uses. A fish seller that a Fishing session left with catch beyond its
     * keep sells it, raw or cooked, and so does a bot that [sellsLeftovers] after fishing for food, once any fight
     * planned after that is over. A planner that a fight left under one trip restocks to [PLANNER_TRIPS] trips before
     * anything else. A session that [ranOut] of food gets food first, with its activity planned after it.
     *
     * @return What starts the sale or the food session, or `null` if the bot needs neither or has no way open.
     */
    @JvmStatic
    fun afterSession(bot: Bot): BotCoordinator? {
        val food = bot.food
        if (food.ranOutAt > 0L) {
            val recent = System.currentTimeMillis() - food.ranOutAt <= RAN_OUT_MILLIS
            food.ranOutAt = 0L
            if (!recent) {
                food.resumeScript = null
                food.restockTrip = SKILLING_TRIP
            }
            if (recent && count(bot) < food.restockTrip) {
                errand(bot, kind(bot), food.restockTrip, null)?.let { return it }
            }
        }
        if (food.wayEnded) {
            food.wayEnded = false
            val next = if (count(bot) < food.trip) start(bot, kind(bot), food.trip, food.planned) else null
            if (next != null) return next
            food.trip = 0
            food.tried.clear()
        }
        food.resumeScript?.let { resume ->
            food.resumeScript = null
            val ready = if (food.restockTrip == MONSTER_TRIP) count(bot) >= MONSTER_TRIP
                else listOf(bot.inventory, bot.bank).any { container ->
                    container.any { it != null && it.id in Food.ID_TO_FOOD }
                }
            food.restockTrip = SKILLING_TRIP
            if (ready) return resume
        }
        val leftovers = food.catchEnded && food.planned == null
        if (leftovers) food.catchEnded = false
        if (food.fishingEnded || leftovers) {
            val habit = food.fishingEnded && seller(bot)
            food.fishingEnded = false
            if ((habit || leftovers && sellsLeftovers(bot)) && SellCatchScript.mayTry(bot)) {
                bot.log(if (habit) "Food: done fishing, selling the catch."
                    else "Food: fished for food, selling the spare.")
                return BotCoordinator { owner ->
                    owner.memory.diary.begin(BotActivity.MERCHANTING.name, owner.standing())
                    owner.scriptStack.push(SellCatchScript(owner))
                }
            }
        }
        val fight = food.fightEnded ?: return null
        food.fightEnded = null
        if (kind(bot) != Kind.PLANNER) return null
        val trip = if (fight == BotActivity.PKING) PK_TRIP else MONSTER_TRIP
        return if (count(bot) >= trip) null else errand(bot, Kind.PLANNER, trip, food.planned)
    }

    /**
     * A bot about to fight monsters with under one trip gets food first, as its kind does. PK outings get theirs in
     * their own preparation ([forPk]).
     *
     * @param activity The activity the brain just picked.
     * @return What starts the food session, with the fight planned after it, or `null` to start [activity] now.
     */
    @JvmStatic
    fun beforeFight(bot: Bot, activity: BotActivity): BotCoordinator? {
        if (activity != BotActivity.TRAINING_COMBAT && activity != BotActivity.PROFIT_COMBAT) return null
        if (count(bot) >= MONSTER_TRIP) return null
        return errand(bot, kind(bot), MONSTER_TRIP, activity)
    }

    /**
     * Gets ordinary fight food before a named combat aim can choose its own next step.
     */
    internal fun beforeAimFight(bot: Bot): BotCoordinator? =
        if (count(bot) >= MONSTER_TRIP) null else errand(bot, kind(bot), MONSTER_TRIP, null)

    /**
     * Gets one PK trip of food for a PK outing: what the bot owns, then a quick buy nearby. A bot left with none goes
     * anyway one time in ten, or one in a hundred for a planner, and otherwise skips the outing.
     *
     * @return Whether the PK preparation proceeds with food, proceeds without it, or skips the outing.
     */
    suspend fun forPk(bot: Bot, handler: BotActionHandler, allowed: () -> Boolean): PkFood {
        if (!allowed()) return PkFood.SKIP
        val had = count(bot)
        if (had >= PK_TRIP) return PkFood.STOCKED
        if (OwnedRestock.food(bot, PK_TRIP - had)) return PkFood.SKIP
        if (!putOff(bot, Way.FOOD_SHOP)) BuyFoodNearbyScript.buy(bot, handler, PK_TRIP - had, allowed)
        if (!allowed()) return PkFood.SKIP
        if (count(bot) > 0) return PkFood.STOCKED
        val chance = if (kind(bot) == Kind.PLANNER) PLANNER_PK_WITHOUT_FOOD else PK_WITHOUT_FOOD
        if (Random.nextDouble() >= chance) return PkFood.SKIP
        bot.log("Food: none in the bank or nearby, going PKing without.")
        return PkFood.FOODLESS
    }

    /**
     * Teaches [Lesson.HUNGER] when a monster's hit leaves the bot at half its Hitpoints or less with no food that
     * counts on it. One hit a session teaches it at most.
     *
     * @param npc The monster that hit the bot.
     * @param amount The damage dealt.
     */
    fun learnFromHit(bot: Bot, npc: Npc, amount: Int) {
        val food = bot.food
        val hitpoints = bot.hitpoints
        if (amount <= 0 || food.hungerTaught || hitpoints.level * 2 > hitpoints.staticLevel || carries(bot)) return
        food.hungerTaught = true
        learnHunger(bot, "${npc.def().name} hit it to half Hitpoints")
    }

    /**
     * Teaches [Lesson.HUNGER] when the bot dies with no food that counts on it.
     */
    fun learnFromDeath(bot: Bot) {
        if (!carries(bot)) learnHunger(bot, "it died")
    }

    /**
     * @return Whether the bot carries food that counts.
     */
    private fun carries(bot: Bot): Boolean {
        val ids = countedIds(bot)
        return bot.inventory.any { it != null && it.id in ids }
    }

    private fun learnHunger(bot: Bot, how: String) {
        val knowHow = bot.memory.knowHow
        val first = knowHow.wiseTo(Lesson.HUNGER) <= HUNGER_ONE_UP
        val before = kind(bot)
        knowHow.learn(Lesson.HUNGER)
        val after = kind(bot)
        if (first || after != before) {
            val moved = "${before.name.lowercase()} -> ${after.name.lowercase()}"
            bot.log("Food: learned the hard way, $how with no food on it. $moved.")
        }
    }

    /**
     * @return The bot's opening bid for one [id] at a market: what it last paid for one, or else the guide price with
     * its usual premium. As for any buyer, visits that bought nothing raise it, and what it will pay for food caps it.
     * `0` if the food has no price.
     */
    fun bid(bot: Bot, id: Int): Long {
        val paid = bot.memory.knowHow.paid(id)
        val start = if (paid > 0L) paid
        else BotTradePrice.computePriceStrategy(bot).applyBuy(bot.world.economy.getPrice(id))
        return if (start < 1L) 0L else BotMarketExperience.buy(bot, id, start, BotFoodDemand.priceCeiling(bot, id))
    }

    /**
     * Begins a food errand: the first of its food sessions, by [start].
     */
    private fun errand(bot: Bot, kind: Kind, trip: Int, fight: BotActivity?): BotCoordinator? {
        val food = bot.food
        food.wayEnded = false
        food.tried.clear()
        food.trip = trip
        val first = start(bot, kind, trip, fight)
        if (first == null) food.trip = 0
        return first
    }

    /**
     * Opens a food session of the errand by the first way open to a bot of [kind] that the errand hasn't tried:
     * cooking what it owns first, then the way that last got it food, then the rest of the kind's ways in order. For
     * a monster trip every kind can fish and cook as a last resort. The session is meant to get the bot to the
     * kind's [trips] of [trip].
     *
     * @param fight The fight to start after the errand, or `null`.
     */
    private fun start(bot: Bot, kind: Kind, trip: Int, fight: BotActivity?): BotCoordinator? {
        val food = bot.food
        fun usable(way: Way) = way !in food.tried && !putOff(bot, way) && open(bot, way, kind)
        val way = ways(bot, kind).firstOrNull(::usable)
            ?: Way.FOOD_CATCH.takeIf {
                (trip == MONSTER_TRIP || kind == Kind.IMPULSIVE && Random.nextDouble() < CATCH_INSTEAD) && usable(it)
            }
            ?: return null
        val had = count(bot)
        val target = if (way == Way.FOOD_CATCH) catchTarget(trip) else trips(kind) * trip
        val needed = target - had
        val onward = if (food.tried.isEmpty()) "" else " next"
        bot.log("Food: has $had bites, getting $needed more by ${way.name}$onward (${kind.name.lowercase()}).")
        food.tried += way
        return BotCoordinator { owner ->
            val diary: BotDiaryMemory = owner.memory.diary
            diary.begin(way.name, owner.standing())
            diary.aimFor(needed, had)
            if (way == Way.FOOD_CATCH) {
                diary.training(Skill.FISHING)
                owner.caughtFoodTarget = maxOf(owner.caughtFoodTarget, target)
            }
            owner.food.planned = fight
            owner.scriptStack.push(when (way) {
                Way.FOOD_COOK -> CookOwnedFoodScript(owner, needed)
                Way.FOOD_SHOP -> BuyFoodNearbyScript(owner, needed)
                Way.FOOD_MARKET -> BuyFoodAtMarketScript(owner, needed, kind != Kind.PLANNER)
                Way.FOOD_BULK -> BuyFoodNearbyScript(owner, needed, bulk = true)
                Way.FOOD_CATCH -> MakeFoodScript(owner, needed)
            })
        }
    }

    /**
     * @return The ways a bot of [kind] tries, in order: cooking first, then the way that last got it food.
     */
    private fun ways(bot: Bot, kind: Kind): List<Way> {
        val outward = when {
            kind == Kind.DOESNT_KNOW -> return listOf(Way.FOOD_COOK)
            kind == Kind.IMPULSIVE -> QUICK
            maker(bot) -> MADE
            else -> PLANNED
        }
        val last = bot.memory.diary.lastGot(OUTWARD_NAMES)
        return listOf(Way.FOOD_COOK) + outward.sortedByDescending { it.name == last }
    }

    /**
     * @return Whether a planner makes its own food before buying any: one that likes skilling, one aiming at Fishing
     * or Cooking, or one too broke to buy a trip of food that counts at the guide price.
     */
    fun maker(bot: Bot): Boolean {
        val type = bot.personality.type
        if (type == PersonalityTemplateType.SKILLER || type == PersonalityTemplateType.NO_LIFE ||
            bot.preferences.likesActivity(BotActivity.TRAINING_SKILLS) ||
            bot.preferences.lovesActivity(BotActivity.TRAINING_SKILLS)) return true
        val goals = bot.memory.goals
        if (goals.hasAim() && (goals.aimSkill() == Skill.FISHING || goals.aimSkill() == Skill.COOKING)) return true
        val trip = countedIds(bot).mapNotNull { id ->
            val guide = bot.world.economy.getPrice(id)
            if (guide < 1L) null else guide * ((MONSTER_TRIP + bites(id) - 1) / bites(id))
        }.minOrNull() ?: return false
        return BotSupplyPurchase(bot, bot.actionHandler).coins() < trip
    }

    /**
     * @return Whether the bot sells fish by habit: it likes merchanting, and Fishing is its ambition or the skill
     * outside combat it has the most experience in.
     */
    fun seller(bot: Bot): Boolean {
        if (!bot.preferences.likesActivity(BotActivity.MERCHANTING)) return false
        val goals = bot.memory.goals
        if (goals.ambitionKind() == BotGoalsMemory.Kind.SKILL && goals.ambitionSkill() == Skill.FISHING) return true
        return Skill.IDS.filterNot(Skill::isCombatSkill).maxByOrNull { bot.skill(it).experience } == Skill.FISHING
    }

    /**
     * @return Whether the bot sells the catch it has left over after fishing for food: a planner unless it hates
     * merchanting, an impulsive bot only if it likes it.
     */
    fun sellsLeftovers(bot: Bot): Boolean = when (kind(bot)) {
        Kind.PLANNER -> !bot.preferences.hatesActivity(BotActivity.MERCHANTING)
        Kind.IMPULSIVE -> bot.preferences.likesActivity(BotActivity.MERCHANTING)
        Kind.DOESNT_KNOW -> false
    }

    private fun putOff(bot: Bot, way: Way): Boolean = bot.memory.diary.putOffFrom(way.name) > PUT_OFF_SKIP

    /**
     * @return Whether [way] can be tried now. At a market an impulsive bot takes only what sellers already have.
     */
    private fun open(bot: Bot, way: Way, kind: Kind): Boolean = when (way) {
        Way.FOOD_COOK -> {
            val ids = countedIds(bot)
            FoodSupplyAcquisition.recipes(bot).any { it.cooked in ids && bot.totalItemAmount(it.raw) > 0 }
        }
        Way.FOOD_SHOP -> BuyFoodNearbyScript.mayTry(bot)
        Way.FOOD_MARKET -> BuyFoodAtMarketScript.mayTry(bot, kind != Kind.PLANNER)
        Way.FOOD_BULK -> BuyFoodNearbyScript.mayTry(bot, bulk = true)
        Way.FOOD_CATCH -> MakeFoodScript.mayTry(bot)
    }
}
