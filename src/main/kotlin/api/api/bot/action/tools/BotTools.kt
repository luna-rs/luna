package api.bot.action.tools

import api.attr.Attr
import api.bot.action.BotSupplyPurchase
import api.bot.action.BotSupplySources
import api.bot.action.food.BotFood
import api.bot.action.trading.BotGearDemand
import api.bot.action.trading.BotMarketplace
import api.bot.action.trading.BotTradeManager
import api.bot.script.BotAim
import api.bot.script.BotScript.ActionSafety
import api.bot.script.standing
import api.predef.ext.totalItemAmount
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.controllers.Controllers.inWilderness
import engine.controllers.WildernessLocatableController
import game.bot.scripts.tools.BuyToolAtMarketScript
import game.bot.scripts.tools.BuyToolAtShopScript
import game.bot.scripts.tools.MakeToolScript
import game.bot.scripts.trading.TradeBotScript
import game.skill.mining.Pickaxe
import game.skill.smithing.Smithing
import game.skill.smithing.smithBar.SmithingItem
import game.skill.smithing.smithBar.SmithingTable
import game.skill.woodcutting.cutTree.Axe
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.model.mob.bot.brain.BotBrain.BotCoordinator
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import io.luna.game.model.mob.bot.memory.BotToolsMemory
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.random.Random

/**
 * How a bot goes after a better pickaxe or axe, the way players did.
 *
 * Every so often, at a free choice, a bot that works Mining or Woodcutting looks at the best tool it could use at its
 * level. Of the tools better than the best it owns it takes the best one it can get and pay for: bought at a shop,
 * bought from players at a market, or smithed from a bar. A tool that nobody sells and nobody can make is not wanted,
 * so a bot at level 41 with no rune pickaxe in the world asks for a mithril or adamant one. A bot that wants a tool it
 * cannot pay yet keeps it as a want it is saving for, which shows in its memory.
 *
 * A shop comes first: a tool that a shop within reach sells and the bot can pay comes before any tool whose only way is
 * the market, even a better one. The market is tried only where a seller stands with the tool now.
 *
 * What the bot tries is a [Way], one diary session meant to get one tool, scored by whether it came. The brain asks at
 * three moments, as it does for food: when a session closes ([closing]), when it has to decide what comes after a
 * session ([afterSession], where a way that got nothing hands on to the next way) and at a free choice ([select],
 * where the bot decides whether to look). How often a bot looks is set by its [BotFood.Kind]: a planner every four
 * hours of play, an impulsive bot every eight and one that doesn't know never. A bot that likes skilling looks twice
 * as often. A way that got nothing is put off for hours ([BotToolsMemory.putOff]).
 *
 * Fishing is not covered: its tools are methods, not grades of one tool.
 *
 * @author TheLining
 */
object BotTools {

    /**
     * A way of getting a tool, named as its diary sessions are.
     */
    enum class Way {

        /**
         * Buys at a shop.
         */
        TOOL_SHOP,

        /**
         * Buys from players at a market.
         */
        TOOL_MARKET,

        /**
         * Smiths an axe from a bar.
         */
        TOOL_MAKE
    }

    /**
     * What a look came to: the tool to get now, how it can be got, and the tool the bot is working toward.
     *
     * @property tool The tool to get now, or `0` if the bot cannot pay for any.
     * @property price What the cheapest way costs, in coins.
     * @property ways The ways open for the tool, in the order tried.
     * @property goal The best tool the bot could use that something supplies.
     * @property goalPrice What the goal costs.
     * @property market The market where a seller stands with [tool] now, or `null`.
     */
    class Plan(val tool: Int, val price: Long, val ways: List<Way>, val goal: Int, val goalPrice: Long,
               val market: BotMarketplace? = null)

    /**
     * How often a planner looks, in time online.
     */
    private const val PLANNER_LOOK = 4 * 60 * 60_000L

    /**
     * How often an impulsive bot looks.
     */
    private const val IMPULSIVE_LOOK = 8 * 60 * 60_000L

    /**
     * The fewest minutes of a gathering skill in the diary for a bot to count as working it.
     */
    private const val WORKS_MINUTES = 30

    /**
     * A way the diary puts the bot off more than this is skipped.
     */
    private const val PUT_OFF_SKIP = 0.5

    /**
     * The longest walk to a shop for a planner, as the walker's trip cost: about seven minutes on foot.
     */
    const val PLANNER_WALK = 450.0

    /**
     * The longest walk to a shop for an impulsive bot: about two and a half minutes.
     */
    const val IMPULSIVE_WALK = 150.0

    /**
     * How many times the guide price an upgrade may cost at a market.
     */
    const val PRICE_FACTOR = 3L

    /**
     * How far up the map a place underground is from the surface above it.
     */
    private const val UNDERGROUND = 6_400

    private val WAY_NAMES = Way.entries.map { it.name }.toSet()

    /**
     * The tools of each skill, best first. Dragon axes are left out: the Dragon axe is not an upgrade a bot goes out for.
     */
    private val families: Map<Int, List<Int>> by lazy {
        mapOf(Skill.MINING to BotGearDemand.toolOrder(Pickaxe.entries.map { it.id }),
            Skill.WOODCUTTING to BotGearDemand.toolOrder(Axe.entries.filter { it != Axe.DRAGON }.map { it.id }))
    }

    /**
     * What the errand remembers between asks. Kept in memory only.
     */
    private class State {

        /**
         * Whether an errand is on: its ways run one after another until the bot has a better tool.
         */
        var errand = false

        /**
         * The skill the errand is for.
         */
        var skill = -1

        /**
         * The place in the skill's family of the best tool the bot owned when the errand began, `0` for the best.
         */
        var startRank = 0

        /**
         * The price of the tool the way in hand is after.
         */
        var price = 0L

        /**
         * The coins the bot owned when the errand began.
         */
        var coins = 0L

        /**
         * The ways the errand has tried.
         */
        val tried = mutableSetOf<Way>()

        /**
         * Whether a session of the errand just closed, until the brain next chooses.
         */
        var wayEnded = false

        /**
         * Whether the way that just closed got the bot a better tool.
         */
        var got = false

        /**
         * Whether the way in hand came to its own end, as against being cut short by a death, a logout or another
         * script taking the bot. Only a way that came to its end puts the bot off it.
         */
        var concluded = false
    }

    private val errand = Attr.obj { State() }

    private val Bot.tools: State get() = attributes()[errand.attr]

    /**
     * The bots that hold spare of a tool, counted over ten minutes of world time.
     */
    private val holders = WeakHashMap<World, HashMap<Int, Pair<Long, Int>>>()

    /**
     * @return The bots online that hold a tool they would sell, other than [bot], which is what a player knows from
     * seeing sellers about.
     */
    internal fun sellers(bot: Bot, id: Int): Int {
        val world = bot.world
        val tick = world.currentTick
        val counted = holders.getOrPut(world) { HashMap() }
        counted[id]?.takeIf { tick - it.first < 1_000L }?.let { return it.second }
        var sellers = 0
        for (other in world.players) {
            if (other is Bot && other !== bot && sells(other, id)) sellers++
        }
        counted[id] = tick to sellers
        return sellers
    }

    /**
     * @return Whether [other] owns a [id] it would sell: the trade code counts it as surplus, and it is not the one tool
     * the bot works with. That is a second copy, a tool the bot has outgrown, or one it cannot use yet.
     */
    fun sells(other: Bot, id: Int): Boolean {
        val owned = other.itemTracker.count(id)
        if (owned < 1 || BotTradeManager.saleableAmount(other, id) < 1) return false
        if (owned > 1) return true
        val skill = families.entries.firstOrNull { id in it.value }?.key ?: return true
        return !BotGearDemand.usableNow(other, id) || rank(other, skill) < family(skill).indexOf(id)
    }

    /**
     * @return The distance in a straight line from [from] to [to] for ruling out shops that are too far to walk to.
     * Underground, a place is 6,400 tiles up the map from the surface above it, so that is taken off.
     */
    fun distance(from: Position, to: Position): Int {
        fun surface(position: Position) = if (position.y >= UNDERGROUND) position.y - UNDERGROUND else position.y
        return maxOf(abs(from.x - to.x), abs(surface(from) - surface(to)))
    }

    /**
     * @return The skill's tools, best first, or empty if the drive does not cover the skill.
     */
    fun family(skill: Int): List<Int> = families[skill].orEmpty()

    /**
     * @return The place of the best tool of the skill that the bot owns and can use now, `0` for the best of the
     * family; the family's size if it has none.
     */
    fun rank(bot: Bot, skill: Int): Int {
        val order = family(skill)
        val place = order.indexOfFirst { BotGearDemand.usableNow(bot, it) && bot.totalItemAmount(it) > 0 }
        return if (place < 0) order.size else place
    }

    /**
     * Called by a tool script when it comes to its own end, whether or not it got the tool.
     */
    fun concluded(bot: Bot) {
        bot.tools.concluded = true
    }

    /**
     * Tells the open session, if it is a tool session, whether it got the bot a better tool, and remembers how it
     * went. A way that was cut short, by a death or another script taking the bot, leaves no mark. Called by the brain
     * just before the session closes.
     */
    @JvmStatic
    fun closing(bot: Bot) {
        val diary = bot.memory.diary
        val activity = diary.openActivity() ?: return
        if (activity !in WAY_NAMES) return
        val state = bot.tools
        if (!state.errand) return
        val got = rank(bot, state.skill) < state.startRank
        state.got = got
        state.wayEnded = true
        diary.reached(if (got) 1 else 0)
        val tools = bot.memory.tools
        val spent = (state.coins - coins(bot)).coerceAtLeast(0L)
        if (got) {
            tools.got(state.skill)
            bot.log("Tools: got a better ${Skill.getName(state.skill).lowercase()} tool by $activity, spent $spent coins.")
        } else if (state.concluded) {
            tools.missed(state.skill, activity, state.price)
            bot.log("Tools: $activity got nothing, spent $spent coins.")
        } else {
            bot.log("Tools: $activity was cut short, spent $spent coins.")
        }
    }

    /**
     * Asked when a session has just closed. A tool session that got no better tool hands on to the next way the bot
     * has open.
     *
     * @return What starts the next tool session, or `null` if the bot has none to start.
     */
    @JvmStatic
    fun afterSession(bot: Bot): BotCoordinator? {
        val state = bot.tools
        if (!state.wayEnded) return null
        state.wayEnded = false
        if (!state.errand) return null
        val next = if (state.got || !state.concluded) null else start(bot, BotFood.traitKind(bot), state)
        if (next == null) {
            state.errand = false
            state.tried.clear()
        }
        return next
    }

    /**
     * Asked at a free choice, before the bot's aim and the roll. When the bot is due, it looks at the tools of the skill
     * it works, the aim's skill first, and goes after one if it can get one.
     *
     * @return What starts the first tool session, or `null` to carry on.
     */
    @JvmStatic
    fun select(bot: Bot): BotCoordinator? {
        if (!bot.isBot || bot.isTemporary || bot.isEventBot) return null
        val kind = BotFood.traitKind(bot)
        if (kind == BotFood.Kind.DOESNT_KNOW) return null
        val tools = bot.memory.tools
        val now = bot.memory.now()
        if (now < tools.next() || BotAim.inStint(bot) || bot.inWilderness() || !ActionSafety.NON_COMBAT.allows(bot)) {
            return null
        }
        val skills = skills(bot)
        if (skills.isEmpty()) return null
        tools.next(now + interval(bot, kind))
        for (skill in skills) {
            val state = bot.tools
            state.errand = false
            state.skill = skill
            state.startRank = rank(bot, skill)
            state.coins = coins(bot)
            state.tried.clear()
            state.wayEnded = false
            val first = start(bot, kind, state)
            if (first != null) {
                state.errand = true
                return first
            }
        }
        bot.log("Tools: looked at ${skills.joinToString { Skill.getName(it).lowercase() }} tools, none to get now.")
        return null
    }

    /**
     * @return The time between looks, in time online, with a quarter either way: shorter for a bot that likes skilling.
     */
    private fun interval(bot: Bot, kind: BotFood.Kind): Long {
        val base = if (kind == BotFood.Kind.PLANNER) PLANNER_LOOK else IMPULSIVE_LOOK
        val skiller = likesSkilling(bot)
        return ((if (skiller) base / 2 else base) * (0.75 + 0.5 * Random.nextDouble())).toLong()
    }

    private fun likesSkilling(bot: Bot): Boolean {
        val type = bot.personality.type
        return type == PersonalityTemplateType.SKILLER || type == PersonalityTemplateType.NO_LIFE ||
            bot.preferences.likesActivity(BotActivity.TRAINING_SKILLS) ||
            bot.preferences.lovesActivity(BotActivity.TRAINING_SKILLS)
    }

    /**
     * @return The gathering skills the bot works, the aim's skill first, then by the minutes the diary holds.
     */
    private fun skills(bot: Bot): List<Int> {
        val goals = bot.memory.goals
        val diary = bot.memory.diary
        val aim = if (goals.hasAim() && BotToolsMemory.keeps(goals.aimSkill())) goals.aimSkill() else -1
        val worked = families.keys.filter { it != aim && diary.minutesOn(it) >= WORKS_MINUTES }
            .sortedByDescending { diary.minutesOn(it) }
        return if (aim >= 0) listOf(aim) + worked else worked
    }

    /**
     * Opens a tool session of the errand by the first way open that the errand hasn't tried and the bot isn't put off.
     * Writes what the look found into the bot's memory.
     */
    private fun start(bot: Bot, kind: BotFood.Kind, state: State): BotCoordinator? {
        val skill = state.skill
        val tools = bot.memory.tools
        val diary = bot.memory.diary
        val plan = plan(bot, kind, skill) { way ->
            way !in state.tried && diary.putOffFrom(way.name) <= PUT_OFF_SKIP && !tools.putOff(skill, way.name)
        } ?: run {
            tools.settled(skill)
            return null
        }
        val allowance = BotGearDemand.allowance(bot)
        val saving = plan.goalPrice > allowance
        tools.want(skill, plan.goal, plan.goalPrice, saving)
        if (saving && state.tried.isEmpty()) {
            bot.log("Tools: wants ${name(plan.goal)} for ${plan.goalPrice} coins, has $allowance to spend; saving.")
        }
        val way = plan.ways.firstOrNull() ?: return null
        state.tried += way
        state.price = plan.price
        bot.log("Tools: wants ${name(plan.tool)} for about ${plan.price} coins, trying ${way.name}" +
            (if (state.tried.size > 1) " next" else "") + " (${kind.name.lowercase()}).")
        val tool = plan.tool
        val price = plan.price
        val market = plan.market
        return BotCoordinator { owner ->
            owner.tools.concluded = false
            owner.memory.diary.begin(way.name, owner.standing())
            owner.memory.diary.aimFor(1, 0)
            owner.scriptStack.push(when (way) {
                Way.TOOL_SHOP -> BuyToolAtShopScript(owner, tool, walk(kind))
                Way.TOOL_MARKET -> BuyToolAtMarketScript(owner, tool, skill, market!!)
                Way.TOOL_MAKE -> MakeToolScript(owner, tool, makeItem(tool)!!)
            })
        }
    }

    /**
     * @return The longest walk to a shop for a bot of [kind], as the walker's trip cost.
     */
    fun walk(kind: BotFood.Kind): Double = if (kind == BotFood.Kind.PLANNER) PLANNER_WALK else IMPULSIVE_WALK

    /**
     * Works out what a look comes to: of the tools better than the best the bot owns that it can use, the goal is the
     * best one that has a source, and the tool to get now is the best one that has a source it can pay by a way that
     * is still [open]. A tool whose only ways are used up gives way to the next best.
     *
     * @param open Whether the errand may still try a way.
     * @return The plan, or `null` if the skill has no tool better than the bot's, or none that anything supplies.
     */
    fun plan(bot: Bot, kind: BotFood.Kind, skill: Int, open: (Way) -> Boolean = { true }): Plan? {
        val order = family(skill)
        if (order.isEmpty()) return null
        val allowance = BotGearDemand.allowance(bot).toLong()
        var goal = 0
        var goalPrice = 0L
        var atMarket: Plan? = null
        for (id in order.take(rank(bot, skill))) {
            if (!BotGearDemand.usableNow(bot, id) || !ItemDefinition.ALL.get(id).map { it.isTradeable }.orElse(false)) {
                continue
            }
            val sources = sources(bot, kind, id)
            if (sources.isEmpty()) continue
            if (goal == 0) {
                goal = id
                goalPrice = sources.values.min()
            }
            // The market opens only where a seller stands with the tool now.
            val market = if (Way.TOOL_MARKET in sources) marketWith(bot, id) else null
            val affordable = sources.filter { (way, cost) ->
                cost <= allowance && open(way) && (way != Way.TOOL_MARKET || market != null)
            }
            if (affordable.isEmpty()) continue
            val plan = Plan(id, affordable.values.min(), ordered(bot, kind, id, affordable.keys), goal, goalPrice, market)
            // A shop in reach comes before any tool that only the market has, even a better one.
            if (affordable.keys.any { it != Way.TOOL_MARKET }) return plan
            if (atMarket == null) atMarket = plan
        }
        return atMarket ?: if (goal == 0) null else Plan(0, 0L, emptyList(), goal, goalPrice)
    }

    /**
     * @return The ways that have [id] for a bot of [kind], each with what it costs the bot in coins. The market is here
     * when some bot online would sell one; whether a seller stands at a market now is [marketWith].
     */
    private fun sources(bot: Bot, kind: BotFood.Kind, id: Int): Map<Way, Long> {
        val open = LinkedHashMap<Way, Long>()
        val reach = walk(kind).toInt()
        BotSupplySources.visits(bot, id, 1).asSequence()
            .filter { it.shop != null && it.unitPrice in 1L..Int.MAX_VALUE.toLong() }
            .filter { quote ->
                val seller = BuyToolAtShopScript.seller(bot, quote.shop!!) ?: return@filter false
                distance(bot.position, seller) <= reach && !WildernessLocatableController.inside(seller)
            }
            .minOfOrNull { it.unitPrice }?.let { open[Way.TOOL_SHOP] = it }
        val guide = bot.world.economy.getPrice(id)
        if (guide > 0L && (sellers(bot, id) > 0 || marketWith(bot, id) != null)) open[Way.TOOL_MARKET] = guide
        if (kind == BotFood.Kind.PLANNER) makeItem(id)?.let { item ->
            if (bot.skill(Skill.SMITHING).staticLevel >= item.level && bot.totalItemAmount(Smithing.HAMMER) > 0) {
                val bar = item.barType.id
                val barPrice = bot.world.economy.getPrice(bar)
                if (bot.totalItemAmount(bar) > 0) open[Way.TOOL_MAKE] = 0L
                else if (barPrice > 0L && sellers(bot, bar) > 0) open[Way.TOOL_MAKE] = barPrice
            }
        }
        return open
    }

    /**
     * @return The nearest market with room where a seller stands with [id] now, at a price the bot pays, or `null`.
     */
    fun marketWith(bot: Bot, id: Int): BotMarketplace? {
        val guide = bot.world.economy.getPrice(id)
        val ceiling = minOf(BotGearDemand.allowance(bot).toLong(), if (guide < 1L) Long.MAX_VALUE else guide * PRICE_FACTOR)
        return BotMarketplace.entries.filter { it.hasAvailableTradingSpot(bot) }
            .sortedBy { it.arrival.computeLongestDistance(bot.position) }
            .firstOrNull { market ->
                TradeBotScript.carriedSupply(bot, setOf(id), listOf(market)).any { it.id == id && it.unitPrice <= ceiling }
            }
    }

    /**
     * @return The smithing of the axe [id], or `null` if it is not an axe a bot can smith.
     */
    fun makeItem(id: Int): SmithingItem? = SmithingTable.AXE.items.firstOrNull { it.item.id == id }

    /**
     * @return The ways in [open] for the tool [id], in the order tried: smithing first for a bot that owns the bar of
     * that axe, then the way that last got a tool, then shop, market and smithing.
     */
    private fun ordered(bot: Bot, kind: BotFood.Kind, id: Int, open: Set<Way>): List<Way> {
        val bar = makeItem(id)?.barType?.id
        val base = when {
            kind != BotFood.Kind.PLANNER -> listOf(Way.TOOL_SHOP, Way.TOOL_MARKET)
            Way.TOOL_MAKE in open && bar != null && bot.totalItemAmount(bar) > 0 ->
                listOf(Way.TOOL_MAKE, Way.TOOL_SHOP, Way.TOOL_MARKET)
            else -> listOf(Way.TOOL_SHOP, Way.TOOL_MARKET, Way.TOOL_MAKE)
        }
        val last = bot.memory.diary.lastGot(WAY_NAMES)
        return base.filter { it in open }.sortedByDescending { it.name == last }
    }

    /**
     * @return The name of an item, in lower case.
     */
    fun name(id: Int): String = ItemDefinition.ALL.get(id).map { it.name }.orElse("item $id").lowercase()

    /**
     * @return The coins the bot can spend on a tool, for tests and "View memory".
     */
    fun coins(bot: Bot): Long = BotSupplyPurchase(bot, bot.actionHandler).coins()
}
