package api.bot.action

import api.bot.Suspendable.delay
import api.bot.script.BotScript.ActionSafety
import api.bot.webwalk.walk.crossing.NativeDialogueControl
import api.predef.ext.get
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.DialogueQueue
import io.luna.game.model.mob.dialogue.NpcDialogue
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.PlayerDialogue
import kotlinx.coroutines.withTimeoutOrNull
import java.util.WeakHashMap
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Opens shops through their native NPC interactions and remembers the resulting visit.
 *
 * @author lare96
 */
internal class BotShopVisits(private val bot: Bot, private val handler: BotActionHandler) {

    companion object {
        /**
         * How far a shopkeeper can be from its spawn. The dwarves who sell in the Dwarven Mine wander the furthest.
         */
        private const val SHOPKEEPER_WANDER_RADIUS = 13

        private const val MAX_OPEN_ATTEMPTS = 3

        /**
         * How long the bot leaves a seller alone that it had no route to. What it carries or can do may change by then.
         */
        private val NO_ROUTE_PAUSE = 10.minutes
    }

    /**
     * Ties a purchase to the exact window opened at a live seller.
     *
     * @author lare96
     */
    private class Visit(val overlay: ShopInterface, val npc: Npc, val stand: Position, val seller: Shop.NpcSeller)

    private var visit: Visit? = null

    /**
     * When each seller without a route may be tried again, by [System.nanoTime].
     */
    private val unreachable = WeakHashMap<Npc, Long>()

    fun canTradeWith(shop: Shop): Boolean {
        val current = visit ?: return false
        return current.overlay.shop === shop && bot.overlays[ShopInterface::class] === current.overlay &&
            bot.position == current.stand && bot.walking.isEmpty && near(current.npc) &&
            current.seller.matches(current.npc) &&
            ActionSafety.NON_COMBAT.allows(bot)
    }

    /**
     * Returns the distance to the nearest seller, or `null` if there is none, or none the bot had a route to lately.
     */
    fun distance(shop: Shop): Long? = reachableSellers(shop).firstOrNull()?.let { (npc, _) ->
        bot.position.computeLongestDistance(npc.position).toLong()
    }

    /**
     * Finds the live sellers available for an individual route estimate.
     */
    fun sellers(shop: Shop): List<Npc> = reachableSellers(shop).map { it.first }.distinct()

    suspend fun open(shop: Shop, canContinue: () -> Boolean, onlySeller: Npc? = null,
                     travelSafety: ActionSafety = ActionSafety.NON_COMBAT): ShopInterface? {
        fun eligible() = bot.state == EntityState.ACTIVE && ActionSafety.NON_COMBAT.allows(bot) && canContinue()
        fun canTravel() = bot.state == EntityState.ACTIVE && travelSafety.allows(bot) && canContinue()
        if (!canTravel()) return null
        if (canTradeWith(shop) && (onlySeller == null || visit?.npc === onlySeller)) return visit?.overlay

        visit = null
        val candidates = if (onlySeller == null) reachableSellers(shop)
            else findSellers(shop).filter { it.first === onlySeller }
        if (candidates.isEmpty()) return null

        bot.overlays.closeWindows()
        return withTimeoutOrNull(SUPPLY_TRIP_TIMEOUT) {
            for ((npc, seller) in candidates) {
                for (attempt in 0 until MAX_OPEN_ATTEMPTS) {
                    if (!canTravel()) return@withTimeoutOrNull null
                    if (!seller.matches(npc) || !npc.isAlive || npc.state != EntityState.ACTIVE) break
                    val travelTime = (bot.position.computeLongestDistance(npc.position).toLong() + 45)
                        .coerceIn(60L, 240L).seconds
                    if (!handler.interactions.approachReportingRoute(npc, travelTime,
                            onNoRoute = { avoid(shop, npc) }, canContinue = ::canTravel)) break
                    if (travelSafety == ActionSafety.COMBAT && !ActionSafety.NON_COMBAT.await(bot)) return@withTimeoutOrNull null
                    if (!eligible()) return@withTimeoutOrNull null
                    val overlay = openAtNpc(shop, npc, seller, ::eligible) ?: continue
                    if (!eligible() || !near(npc)) {
                        if (bot.overlays[ShopInterface::class] === overlay) bot.overlays.closeWindows()
                        continue
                    }
                    visit = Visit(overlay, npc, bot.position, seller)
                    return@withTimeoutOrNull overlay
                }
            }
            null
        }
    }

    private fun avoid(shop: Shop, npc: Npc) {
        unreachable[npc] = System.nanoTime() + NO_ROUTE_PAUSE.inWholeNanoseconds
        bot.log("No route to the shop ${shop.name}. seller=${npc.id}, position=${npc.position}, retryIn=$NO_ROUTE_PAUSE")
    }

    private fun reachableSellers(shop: Shop): List<Pair<Npc, Shop.NpcSeller>> {
        val sellers = findSellers(shop)
        if (unreachable.isEmpty()) return sellers
        val now = System.nanoTime()
        unreachable.values.removeIf { it - now <= 0 }
        return sellers.filter { (npc) -> npc !in unreachable || near(npc) }
    }

    private fun findSellers(shop: Shop): List<Pair<Npc, Shop.NpcSeller>> {
        val (local, automatic) = shop.npcSellers.partition { it.area() != null }
        val world = bot.world
        val candidates = buildList {
            val byId = automatic.groupBy { it.id() }
            if (byId.isNotEmpty()) {
                for (npc in world.npcs.byCurrentNpcIds(byId.keys)) {
                    byId[npc.id].orEmpty().forEach { add(npc to it) }
                }
            }
            for ((area, sellers) in local.groupBy { it.area() }) {
                val localById = sellers.groupBy { it.id() }
                val center = area.centerPosition
                // The declared bounds describe spawn tiles. Shopkeepers can wander beyond their edges.
                val radius = area.tileRadius + SHOPKEEPER_WANDER_RADIUS
                val planes = if (area.plane < 0) Position.HEIGHT_LEVELS.lowerEndpoint() until
                    Position.HEIGHT_LEVELS.upperEndpoint() else area.plane..area.plane
                for (plane in planes) {
                    val nearby = world.locator.findNpcs(center.setZ(plane), radius) {
                        it.id in localById && area.contains(it.basePosition)
                    }
                    for (npc in nearby) localById[npc.id].orEmpty().forEach { add(npc to it) }
                }
            }
        }
        return candidates.filter { (npc) -> npc.state == EntityState.ACTIVE && npc.isAlive }
            .sortedWith(compareBy<Pair<Npc, Shop.NpcSeller>> { it.first.position.z != bot.position.z }
                .thenBy { bot.position.computeLongestDistance(it.first.position) })
    }

    private fun near(npc: Npc): Boolean =
        bot.state == EntityState.ACTIVE && npc.state == EntityState.ACTIVE && npc.isAlive &&
            bot.position.isWithinDistance(npc.position, 3)

    private suspend fun openAtNpc(shop: Shop, npc: Npc, seller: Shop.NpcSeller,
                                  eligible: () -> Boolean): ShopInterface? = NativeDialogueControl.own(bot) {
        val previousDialogue = bot.dialogues
        var handledPage: DialogueInterface? = null
        var chosen: OptionDialogue? = null
        fun ownsReply(page: DialogueInterface, queue: DialogueQueue?): Boolean = chosen?.let { choice ->
            queue === choice.replyQueue && (page === choice.reply || queue?.owns(page) == true)
        } == true
        try {
            if (!handler.interactions.interact(seller.option(), npc) {
                    eligible() && seller.matches(npc)
                }) return@own null
            val timeout = if (seller.dialogueOption() != null) 10.seconds else 4.seconds
            withTimeoutOrNull(timeout) {
                while (eligible() && near(npc) && seller.matches(npc)) {
                    val shopWindow = bot.overlays[ShopInterface::class]
                    if (shopWindow != null) {
                        if (shopWindow.shop === shop) return@withTimeoutOrNull shopWindow
                        bot.overlays.closeWindows()
                        return@withTimeoutOrNull null
                    }
                    val page = bot.overlays[DialogueInterface::class]
                    val queue = bot.dialogues
                    val choice = chosen
                    // After the choice, only the page or queue that the choice opened belongs to this attempt.
                    if (choice != null && page != null && page !== handledPage && !ownsReply(page, queue)) {
                        return@withTimeoutOrNull null
                    }
                    if (page != null && (choice != null || queue !== previousDialogue) && page !== handledPage) {
                        val reply = seller.dialogueOption()
                        val accepted = when (page) {
                            is NpcDialogue -> page.npcId == npc.id && reply != null && bot.output.sendContinueDialogue()
                            is OptionDialogue -> choice == null && reply != null && handler.widgets.clickDialogueOption(reply)
                            is PlayerDialogue -> choice != null && page.lines.joinToString(" ") == reply && bot.output.sendContinueDialogue()
                            else -> false
                        }
                        if (!accepted) return@withTimeoutOrNull null
                        handledPage = page
                        if (page is OptionDialogue) chosen = page
                    }
                    delay(300.milliseconds)
                }
                null
            }
        } finally {
            if (handledPage != null) {
                val current = bot.overlays[DialogueInterface::class]
                if (current != null && (current === handledPage || ownsReply(current, bot.dialogues))) {
                    bot.overlays.closeWindows()
                }
            }
        }
    }
}
