package api.bot.action

import api.bot.Suspendable.waitFor
import api.bot.action.eating.CarriedFood
import api.bot.action.trading.BotMerchantValuation
import api.bot.action.trading.BotSeasonalItems
import api.bot.script.BotScript.ActionSafety
import game.bot.scripts.NpcCombatScript
import game.bot.scripts.combat.PkBotScript
import api.combat.death.DeathHookHandler.deathItems
import api.predef.ext.rebalanceWantedItems
import api.predef.rand
import com.google.common.math.LongMath
import game.content.seasonalEvents.SeasonalEventGroundItem
import game.player.item.consume.food.Food
import io.luna.Luna
import io.luna.game.model.EntityState
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType
import game.bot.scripts.LootItemReflexScript
import java.util.WeakHashMap
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/**
 * Shared ground-loot ordering and verified pickup for combat visits and the loot reflex.
 * Callers choose eligible items and whether to discard junk; this handler never creates space by dropping supplies.
 * Native interaction, visibility and container rules remain authoritative throughout the web approach.
 *
 * @property bot The bot collecting the loot.
 * @property handler The existing action handler used for native ground-item clicks.
 * @author lare96
 */
class BotLootActionHandler(private val bot: Bot, private val handler: BotActionHandler) {

    companion object {
        const val VALUABLE_LOOT_VALUE = 5000L
        private const val MINIMUM_COIN_PILE = 1000
        private const val PUBLIC_NPC_LOOT_RADIUS = 8
    }

    /**
     * Ground-loot priorities for ordinary pickups, player fights, and monster training.
     *
     * @author lare96
     */
    enum class Purpose {
        GENERAL, PLAYER_COMBAT, NPC_COMBAT, RANGED_AMMO
    }

    /**
     * An eligible drop and the scores calculated for this selection.
     *
     * @author lare96
     */
    private data class Candidate(val item: GroundItem, val priority: Int, val value: Long)

    /**
     * Items the bot set out for and couldn't reach, such as bones across a river. A player leaves them where they are,
     * so the bot doesn't walk at them again on every pass. The bot's own items after a death are always tried again.
     */
    private val unreachable = WeakHashMap<GroundItem, Long>()

    /**
     * Uses the world's total guide value, including stack quantity and native noted-item pricing.
     */
    fun value(item: GroundItem): Long = if (item is SeasonalEventGroundItem) {
        LongMath.saturatedMultiply(BotMerchantValuation.peekGuide(bot.world, item.id), item.amount.toLong())
            .coerceAtLeast(0)
    } else {
        bot.world.economy.getTotalPrice(item.toItem()).coerceAtLeast(0)
    }

    /**
     * Calculates the bot's minimum guide value for one opportunistic pickup.
     * Combat level, skill progression, play time, personality, and greed determine the threshold.
     */
    fun minimumLootValue(): Int {
        val hoursPlayed = bot.timePlayed.toMinutes().coerceAtLeast(0) / 60.0
        val experience = hoursPlayed / (hoursPlayed + 100.0)
        val skills = bot.skills.toList()
        val startingTotal = skills.size + 9
        val maximumTotal = skills.size * 99
        val progress = ((skills.sumOf { it.staticLevel } - startingTotal).toDouble() /
                (maximumTotal - startingTotal)).coerceIn(0.0, 1.0)
        val maturity = 0.75 * progress + 0.25 * experience
        val (minimumMultiplier, maximumMultiplier) = when {
            bot.combatLevel < 20 -> 0.10 to 0.25
            bot.combatLevel < 40 -> 0.25 to 0.50
            bot.combatLevel < 60 -> 0.50 to 0.75
            bot.combatLevel < 80 -> 0.75 to 1.00
            else -> 1.00 to 1.25
        }
        val combatMultiplier = minimumMultiplier + (maximumMultiplier - minimumMultiplier) * maturity
        val intelligence = bot.personality.intelligence.coerceIn(0.0, 1.0)
        val confidence = bot.personality.confidence.coerceIn(0.0, 1.0)
        val personalityMultiplier = (0.75 + 0.50 * intelligence) * (0.90 + 0.20 * confidence)
        val greedMultiplier = if (bot.emotions.isFeeling(EmotionType.GREEDY)) rand(0.50, 0.75) else 1.0
        val value = Luna.settings().bots().baseLootValue() * combatMultiplier * personalityMultiplier * greedMultiplier
        return value.roundToInt().coerceAtLeast(1)
    }

    /**
     * Applies the loot reflex's value threshold, including the separate coin-pile minimum.
     */
    fun meetsLootMinimum(item: GroundItem, minimum: Int): Boolean =
        if (item.id == Currency.COINS.id) item.amount >= minimum && item.amount > MINIMUM_COIN_PILE
        else value(item) >= minimum

    /**
     * Identifies drops with dedicated recovery and collection rules.
     */
    fun isRecoveryOrSeasonalLoot(item: GroundItem): Boolean =
        item in bot.deathItems || BotSeasonalItems.isCollectible(item.def().unnotedId.orElse(item.id))

    /**
     * Qualifies coins, wanted items, and valuable monster drops. Post-fight scans can include nearby public drops.
     */
    fun isPriorityNpcDrop(item: GroundItem, guideValue: Long? = null, includePublic: Boolean = false): Boolean =
        (item.npcLootRecipient === bot || includePublic && isNearbyPublicNpcDrop(item)) &&
            (item.id == Currency.COINS.id || bot.preferences.hasWantedItem(item.id) ||
                (guideValue ?: value(item)) > VALUABLE_LOOT_VALUE)

    /**
     * Limits public monster loot to expiring drops near the bot.
     */
    internal fun isNearbyPublicNpcDrop(item: GroundItem): Boolean =
        item is DeathGroundItem && item.origin is Npc && item.isGlobal && item.isExpiring &&
            item.isWithinDistance(bot, PUBLIC_NPC_LOOT_RADIUS)

    /**
     * Keeps personal recovery first. After player fights, a bot without healing food seeks food before other supplies
     * and prioritizes coins and valuable gear ahead of spare consumables. Monster training favors priority drops
     * from the bot's own kills, followed by other valuable and stackable loot.
     */
    @JvmOverloads
    fun ordered(items: Iterable<GroundItem>, purpose: Purpose = Purpose.GENERAL): List<GroundItem> {
        val needsFood = purpose == Purpose.PLAYER_COMBAT && CarriedFood.of(bot).none { it.food.heal > 0 }
        val recovery = bot.deathItems
        val position = bot.position
        return items.distinct().map { item ->
            val guideValue = value(item)
            val priority = when {
                item in recovery -> 0
                needsFood && (Food.ID_TO_FOOD[item.id]?.heal ?: 0) > 0 -> 1
                BotSeasonalItems.isCollectible(item.def().unnotedId.orElse(item.id)) -> 2
                bot.preferences.needsWantedItem(item.id) -> 3
                purpose == Purpose.PLAYER_COMBAT ->
                    if (item.id == Currency.COINS.id || guideValue > VALUABLE_LOOT_VALUE) 4 else 5
                purpose == Purpose.NPC_COMBAT && isPriorityNpcDrop(item, guideValue) -> 4
                purpose == Purpose.NPC_COMBAT ->
                    if (guideValue > VALUABLE_LOOT_VALUE || item.def().isStackable) 5 else 6
                else -> 4
            }
            Candidate(item, priority, guideValue)
        }.sortedWith(compareBy<Candidate> { it.priority }.thenByDescending { it.value }
            .thenBy { position.computeLongestDistance(it.item.position) }).map { it.item }
    }

    /**
     * Rechecks native capacity, visibility and the owning activity's loot restrictions without changing any items.
     * Existing stacks can fit in a full inventory, while overflowing stacks and dynamic items obey native slot rules.
     */
    fun canPickup(item: GroundItem, purpose: Purpose = Purpose.GENERAL): Boolean {
        if (bot.state != EntityState.ACTIVE || !ActionSafety.COMBAT.allows(bot) || (unreachable[item] ?: 0L) > bot.world.currentTick ||
            item.state != EntityState.ACTIVE || !item.isVisibleTo(bot) || !item.canBePickedUpBy(bot) ||
            !bot.inventory.hasSpaceFor(item.toItem())) return false
        val activity = bot.scriptStack.current()
        if (purpose == Purpose.RANGED_AMMO)
            return activity is NpcCombatScript && activity.mayRecoverFiredAmmo(item)
        if (item.rangedAmmoOwner != null && (item.rangedAmmoOwner === bot || purpose == Purpose.PLAYER_COMBAT ||
                bot.scriptStack.scripts.any { it is PkBotScript })) return false
        if (item !is SeasonalEventGroundItem && item !in bot.deathItems &&
            !(purpose == Purpose.NPC_COMBAT && isPriorityNpcDrop(item)) &&
            BotBankSpace.recentlyDisposed(bot, item.id)) return false
        return activity == null || (item.id !in activity.ignoredLoot && activity.allowsLoot(item))
    }

    /**
     * Approaches through the existing web-walker interaction and sends an ordinary pickup click only while allowed.
     * Reaching the tile or seeing an item disappear is not collection: the carried quantity must actually increase.
     * A lost race or rejected click returns false after a bounded wait, leaving callers free to try another drop.
     */
    suspend fun pickup(item: GroundItem, allowed: () -> Boolean = { true }): Boolean =
        pickup(item, Purpose.GENERAL, allowed)

    /**
     * Checks the originating activity's pickup policy throughout the native approach and click.
     */
    internal suspend fun pickup(item: GroundItem, purpose: Purpose, allowed: () -> Boolean): Boolean {
        fun permitted() = allowed() && canPickup(item, purpose)
        if (!permitted()) return false
        val before = bot.inventory.computeAmountForId(item.id)
        val interacted = if (purpose == Purpose.RANGED_AMMO)
            handler.interactions.interactLocally(1, item, allowed = ::permitted)
        else if (item is SeasonalEventGroundItem)
            handler.interactions.interactLocally(1, item, 12.seconds, ::permitted)
        else handler.interactions.interact(1, item, ::permitted)
        if (interacted) {
            waitFor(3.seconds) { bot.inventory.computeAmountForId(item.id) > before || !permitted() }
        } else if (item !in bot.deathItems && permitted()) {
            // Nothing stopped the bot, so the walk found no way to the item.
            unreachable[item] = bot.world.currentTick + LootItemReflexScript.FAILED_PICKUP_TICKS
        }
        val collected = bot.inventory.computeAmountForId(item.id) > before
        if (collected) bot.preferences.rebalanceWantedItems()
        return collected
    }
}
