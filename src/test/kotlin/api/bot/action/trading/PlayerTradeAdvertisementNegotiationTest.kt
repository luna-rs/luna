package api.bot.action.trading

import api.bot.action.BotInteractionActionHandler
import api.bot.action.BotTradingActionHandler
import api.bot.action.trading.PlayerTradeAdvertisementMarket.Opportunity
import api.bot.script.InventoryProductionFixtures
import api.event.Matcher
import api.predef.ext.get
import api.predef.itemDef
import api.predef.scriptListeners
import api.predef.scriptMatchers
import api.predef.world
import com.google.common.collect.Multimap
import com.google.common.base.Stopwatch
import com.google.common.base.Ticker
import engine.trade.ConfirmTradeInterface
import engine.trade.OfferTradeInterface
import game.bot.scripts.trading.TradeBotScript
import io.luna.game.event.Event
import io.luna.game.event.EventListener
import io.luna.game.event.EventMatcherListener
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.event.impl.NumberInputEvent
import io.luna.game.event.impl.PlayerClickEvent.PlayerFourthClickEvent
import io.luna.game.event.impl.WidgetItemClickEvent.*
import io.luna.game.model.EntityType
import io.luna.game.model.Position
import io.luna.game.model.def.WidgetDefinition
import io.luna.game.model.item.Inventory
import io.luna.game.model.item.Item
import io.luna.game.model.item.economy.ItemPriceData
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerContextMenuOption.TRADE
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.overlay.AbstractOverlaySet
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.task.Task
import io.luna.game.task.TaskState
import io.luna.net.msg.out.PrivateChatMessageWriter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import io.luna.net.msg.out.GameChatboxMessageWriter
import org.mockito.Mockito.*
import org.mockito.MockedStatic
import java.time.Instant
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.time.Duration.Companion.minutes

/**
 * Exercises advertised negotiations through native trade handlers, real overlays and actual inventory transfers.
 * Client-output callbacks dispatch the compiled gameplay listeners without starting a server or network; coroutine
 * test time advances the bot's natural acceptance delays. No test callback fabricates a completed trade or payment.
 *
 * @author lare96
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerTradeAdvertisementNegotiationTest {

    /**
     * Loads the ordinary item and widget metadata needed by native trade screens.
     *
     * @author lare96
     */
    companion object {
        @JvmStatic @BeforeAll fun fixtures() {
            InventoryProductionFixtures.initializeCombat()
            for (id in listOf(3323, 3443)) {
                if (WidgetDefinition.ALL.get(id).isEmpty) {
                    val definition = mock(WidgetDefinition::class.java)
                    `when`(definition.id()).thenReturn(id)
                    WidgetDefinition.ALL.storeDefinition(definition)
                }
            }
        }

        private val runTask = Task::class.java.getDeclaredMethod("runTask").apply { isAccessible = true }
        private val attemptTrade = TradeBotScript::class.java.getDeclaredMethod("attemptTrade", Player::class.java,
            Opportunity::class.java, Continuation::class.java).apply { isAccessible = true }
        private val tryPlayerTrade = TradeBotScript::class.java.getDeclaredMethod("tryPlayerTrade",
            Continuation::class.java).apply { isAccessible = true }
    }

    private lateinit var fixture: AdvertisementRuntimeFixture
    private lateinit var seller: Player
    private lateinit var buyer: TradeBotScript
    private lateinit var handlers: List<EventListener<*>>
    private lateinit var buttons: Map<Int, EventMatcherListener<ButtonClickEvent>>
    private var humanOffer = Item(314, 25)
    private var beforeNativeRequest: (() -> Unit)? = null
    private val acceptedScreens = ArrayList<Int>()

    private lateinit var scope: TestScope
    private lateinit var stopwatches: MockedStatic<Stopwatch>

    private fun runTradeTest(block: suspend TestScope.() -> Unit) = runTest {
        scope = this
        // Bound the negotiation on the game clock. The runTest watchdog also covers cold fixture initialization.
        withTimeout(3.minutes) { block(this@runTest) }
    }

    @BeforeEach fun initialize() {
        val ticker = object : Ticker() {
            override fun read(): Long = if (::scope.isInitialized) scope.testScheduler.currentTime * 1_000_000L else 0L
        }
        stopwatches = mockStatic(Stopwatch::class.java, CALLS_REAL_METHODS)
        stopwatches.`when`<Stopwatch> { Stopwatch.createStarted() }.thenAnswer { Stopwatch.createStarted(ticker) }
        fixture = AdvertisementRuntimeFixture()
        handlers = listOf("engine.trade.RequestTrade", "engine.trade.OfferItem", "engine.widget.EnterInput")
            .flatMap(::loadListeners)
        buttons = loadButtons()
        doAnswer {
            val task = it.getArgument<Task>(0)
            runTask.invoke(task)
            scope.backgroundScope.launch {
                while (task.state != TaskState.CANCELLED) {
                    delay(task.delay * 600L)
                    if (task.state != TaskState.CANCELLED) runTask.invoke(task)
                }
            }
            null
        }.`when`(world).schedule(any(Task::class.java))
    }

    @AfterEach fun restoreWorld() {
        if (::buyer.isInitialized) buyer.bot.overlays.closeWindows()
        if (::seller.isInitialized) seller.overlays.closeWindows()
        doNothing().`when`(world).schedule(any(Task::class.java))
        fixture.close()
        stopwatches.close()
    }

    @Test fun aPartialCoinPurchaseCompletesBothNativeScreensAndLeavesTheUnsoldStockAdvertised(): Unit =
        runTradeTest {
            val context = prepare()
            val entry = context.entry

            attempt(context)

            assertTrue(context.completed)
            assertEquals(25, buyer.bot.inventory.computeAmountForId(314))
            assertEquals(75, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(75, seller.inventory.computeAmountForId(314))
            assertEquals(25, seller.inventory.computeAmountForId(995))
            assertSame(entry, fixture.market.registry.find(seller))
            assertEquals(75, entry.remainingQuantity(context.offer))
            assertEquals(100, context.offer.quantity)
            assertEquals(fixture.now.plusSeconds(60), entry.expiresAt)
            assertFalse(buyer.bot.overlays.hasWindow())
            assertFalse(seller.overlays.hasWindow())
            assertFalse(fixture.market.registry.release(context.response!!))
            verify(buyer.bot.output).sendPlayerInteraction(TRADE.index, seller)
            assertEquals(listOf(3420, 3546), acceptedScreens)
            verify(seller, never()).queue(any(PrivateChatMessageWriter::class.java))
        }

    @Test fun backupItemsCannotStartAHumanPurchaseWhenTheBuyerHasNoCoins(): Unit =
        runTradeTest {
            prepareNativeTrader(coins = 0)
            InventoryProductionFixtures.inventory(buyer.bot, Item(556, 3))
            fixture.set(buyer, "carriedOffer", mapOf(556 to 3))
            fixture.publish(seller, "selling 100 feathers 1 gp ea")
            assertNull(fixture.market.claim(buyer))
            attempt(null)
            assertEquals(3, buyer.bot.inventory.computeAmountForId(556))
            assertEquals(100, seller.inventory.computeAmountForId(314))
            verify(buyer.bot.output, never()).sendPlayerInteraction(TRADE.index, seller)
        }

    @Test fun theReserveLimitedQuoteCompletesWithoutRenegotiating(): Unit = runTradeTest {
        prepareNativeTrader(target = 100, coins = 56)
        humanOffer = Item(314, 50)
        fixture.publish(seller, "selling 100 feathers 1 gp ea")
        val context = fixture.market.claim(buyer)!!
        assertEquals(50, context.plan!!.quantity)
        assertEquals(50L, context.plan!!.cost)

        attempt(context)

        assertTrue(context.completed)
        assertEquals(6, buyer.bot.inventory.computeAmountForId(995))
        assertEquals(50, buyer.bot.inventory.computeAmountForId(314))
        assertEquals(listOf(3420, 3546), acceptedScreens)
    }

    @Test fun limitedCashCompletesANativePurchaseWithoutAddingBarterStock(): Unit = runTradeTest {
        prepareNativeTrader(coins = 10)
        // Keep the required reserve in the bank so the trade still has only ten carried coins.
        check(buyer.bot.bank.add(Item(995, 2)))
        InventoryProductionFixtures.inventory(buyer.bot, Item(556, 3))
        fixture.set(buyer, "carriedOffer", mapOf(995 to 10, 556 to 3))
        fixture.set(buyer, "offering", listOf(
            BotTradeItem(Item(995, 10), 1, BotTradePurpose.BUY, buyer.bot),
            BotTradeItem(Item(556, 3), 10, BotTradePurpose.BUY, buyer.bot)))
        humanOffer = Item(314, 10)
        fixture.publish(seller, "selling 100 feathers 1 gp ea")
        val context = fixture.market.claim(buyer)!!
        assertEquals(mapOf(995 to 10), context.plan!!.payment)

        attempt(context)

        assertTrue(context.completed)
        assertEquals(10, buyer.bot.inventory.computeAmountForId(314))
        assertEquals(3, buyer.bot.inventory.computeAmountForId(556))
        assertEquals(0, seller.inventory.computeAmountForId(556))
        assertEquals(10, seller.inventory.computeAmountForId(995))
        assertEquals(listOf(3420, 3546), acceptedScreens)
    }

    @Test fun anExplicitBuyingMessageLetsACashlessBotSellForGoldThroughBothNativeScreens(): Unit = runTradeTest {
        val context = prepareNativeSale(Item(995, 25))

        attempt(context)

        assertTrue(context.completed)
        assertEquals(75, buyer.bot.inventory.computeAmountForId(314))
        assertEquals(25, buyer.bot.inventory.computeAmountForId(995))
        assertEquals(125, seller.inventory.computeAmountForId(314))
        assertEquals(0, seller.inventory.computeAmountForId(995))
        assertNull(fixture.market.registry.find(seller))
        assertEquals(listOf(3420, 3546), acceptedScreens)
    }

    @Test fun anExplicitBuyingMessageLetsACashlessBotAcceptItemPaymentThroughBothNativeScreens(): Unit = runTradeTest {
        val previous = world.economy.getPrice(1779)
        `when`(world.economy.getPrice(1779)).thenReturn(27L)
        try {
            val context = prepareNativeSale(Item(1779, 1))

            attempt(context)

            assertTrue(context.completed)
            assertEquals(75, buyer.bot.inventory.computeAmountForId(314))
            assertEquals(1, buyer.bot.inventory.computeAmountForId(1779))
            assertEquals(125, seller.inventory.computeAmountForId(314))
            assertEquals(0, seller.inventory.computeAmountForId(1779))
            assertEquals(0, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(listOf(3420, 3546), acceptedScreens)
        } finally {
            `when`(world.economy.getPrice(1779)).thenReturn(previous)
        }
    }

    @Test fun aPlayersDirectRequestUsesTheirCurrentBuyingMessageWithoutRequiringBotGold(): Unit = runTradeTest {
        fixture.close()
        fixture = AdvertisementRuntimeFixture(PlayerTradeAdvertisementMarket.live)
        prepareNativeTrader(coins = 0)
        InventoryProductionFixtures.inventory(buyer.bot, Item(314, 100))
        fixture.set(buyer, "carriedOffer", mapOf(314 to 100))
        fixture.set(buyer, "offering", listOf(BotTradeItem(Item(314, 100), 1, BotTradePurpose.SELL, buyer.bot)))
        humanOffer = Item(995, 25)
        check(seller.inventory.add(humanOffer))
        fixture.publish(seller, "buying 25 feathers 1 gp ea")

        directAttempt()

        assertEquals(75, buyer.bot.inventory.computeAmountForId(314))
        assertEquals(25, buyer.bot.inventory.computeAmountForId(995))
        assertEquals(125, seller.inventory.computeAmountForId(314))
        assertNull(fixture.market.registry.find(seller))
        assertEquals(listOf(3420, 3546), acceptedScreens)
    }

    @Test fun anOrdinaryDirectRequestBuysAdvertisedStockThroughBothNativeScreens(): Unit = runTradeTest {
        prepareNativeTrader(coins = 0, purpose = BotTradePurpose.SELL)
        InventoryProductionFixtures.inventory(buyer.bot, Item(314, 100))
        fixture.set(buyer, "carriedOffer", mapOf(314 to 100))
        fixture.set(buyer, "offering", listOf(BotTradeItem(Item(314, 100), 1, BotTradePurpose.SELL, buyer.bot)))
        humanOffer = Item(995, 25)
        check(seller.inventory.add(humanOffer))

        dispatch(PlayerFourthClickEvent(seller, buyer.bot))
        assertTrue(serviceIncomingRequest())

        assertNull(fixture.market.registry.find(seller))
        assertEquals(75, buyer.bot.inventory.computeAmountForId(314))
        assertEquals(25, buyer.bot.inventory.computeAmountForId(995))
        assertEquals(125, seller.inventory.computeAmountForId(314))
        assertEquals(0, seller.inventory.computeAmountForId(995))
        assertFalse(buyer.bot.overlays.hasWindow())
        assertFalse(seller.overlays.hasWindow())
        assertEquals(listOf(3420, 3546), acceptedScreens)
    }

    @Test fun aMerchantPaysForOneWantedStrengthAmuletAndAsksThePlayerToRemoveTheSurplusCopy(): Unit = runTradeTest {
        val amulet = 1725
        val previous = world.economy.getPrice(amulet)
        val previousPrices = world.economy.prices
        val amuletPrice = ItemPriceData(amulet, 1_180.0, 1_180.0, 0, 0)
        `when`(world.economy.getPrice(amulet)).thenReturn(1_180L)
        `when`(world.economy.prices).thenReturn(mapOf(amulet to amuletPrice))
        try {
            prepareNativeTrader(id = amulet, target = 1, coins = 2_360, purpose = BotTradePurpose.MERCHANT_BUY,
                maxUnit = 1_180L)
            `when`(buyer.bot.preferences.isMerchant).thenReturn(true)
            fixture.set(buyer, "carriedOffer", mapOf(995 to 50))
            humanOffer = Item(amulet, 2)
            check(seller.inventory.add(humanOffer))
            assertTrue(BotMerchantCapital.active(buyer.bot))
            assertFalse(BotTradeBuyingPolicy.allowsEquipmentPurchase(buyer.bot, amulet, 2))

            val notice = "I can buy up to 1 ${itemDef(amulet).name}. Remove 1 from your offer."
            val negotiation = async { directAttempt() }
            runCurrent()
            val offerDeadline = testScheduler.currentTime + 10_000
            while (negotiation.isActive && testScheduler.currentTime < offerDeadline && !noticed(seller, notice)) {
                advanceTimeBy(600)
                runCurrent()
            }
            assertTrue(noticed(seller, notice))
            assertEquals(1_180, buyer.bot.overlays[OfferTradeInterface::class]!!.items.computeAmountForId(995))
            assertTrue(acceptedScreens.isEmpty())

            val offer = seller.overlays[OfferTradeInterface::class]!!
            offer.remove(seller, offer.items.computeIndexForId(amulet), 1)
            negotiation.await()

            assertEquals(1, buyer.bot.inventory.computeAmountForId(amulet))
            assertEquals(1, seller.inventory.computeAmountForId(amulet))
            assertEquals(2_360 - 1_180, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(1_180, seller.inventory.computeAmountForId(995))
            assertEquals(listOf(3420, 3546), acceptedScreens)
        } finally {
            `when`(world.economy.getPrice(amulet)).thenReturn(previous)
            `when`(world.economy.prices).thenReturn(previousPrices)
        }
    }

    @Test fun anUnwantedPlayerSaleReceivesASingleFortyPercentDiscountAndCanSettle(): Unit = runTradeTest {
        val flax = 1779
        val previous = world.economy.getPrice(flax)
        `when`(world.economy.getPrice(flax)).thenReturn(100L)
        try {
            prepareNativeTrader(coins = 60)
            check(buyer.bot.bank.add(Item(995, 7)))
            `when`(buyer.bot.personality.confidence).thenReturn(1.0)
            `when`(buyer.bot.personality.kindness).thenReturn(0.0)
            `when`(buyer.bot.preferences.activities).thenReturn(mapOf(BotActivity.MERCHANTING to 1.0))
            humanOffer = Item(flax)
            fixture.publish(seller, "selling 1 flax 100 gp ea")
            val context = fixture.market.claim(buyer)!!
            assertEquals(60L, context.plan?.cost)
            assertTrue(context.pricing!!.quote.counteroffer)

            attempt(context)

            assertTrue(context.completed)
            assertEquals(1, buyer.bot.inventory.computeAmountForId(flax))
            assertEquals(60, seller.inventory.computeAmountForId(995))
            assertEquals(0, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(listOf(3420, 3546), acceptedScreens)
        } finally {
            `when`(world.economy.getPrice(flax)).thenReturn(previous)
        }
    }

    @Test fun anOrdinaryBuyerCanPurchaseFoodFromAPlayerWithoutAnActiveFoodAllowance(): Unit = runTradeTest {
        val lobster = 379
        val previous = world.economy.getPrice(lobster)
        `when`(world.economy.getPrice(lobster)).thenReturn(100L)
        try {
            prepareNativeTrader(coins = 100)
            humanOffer = Item(lobster)
            check(seller.inventory.add(humanOffer))

            directAttempt()

            assertEquals(1, buyer.bot.inventory.computeAmountForId(lobster))
            assertEquals(90, seller.inventory.computeAmountForId(995))
            assertEquals(10, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(listOf(3420, 3546), acceptedScreens)
        } finally {
            `when`(world.economy.getPrice(lobster)).thenReturn(previous)
        }
    }

    @Test fun aDifferentCommodityDuringTheAcceptanceDelayRejectsTheTradeAndReturnsEscrow(): Unit =
        runTradeTest {
            val context = prepare()
            val negotiation = async { attempt(context) }
            runCurrent()
            advanceTimeBy(2_400)
            runCurrent()
            val offer = seller.overlays[OfferTradeInterface::class]!!
            assertEquals(25, buyer.bot.overlays[OfferTradeInterface::class]!!.items.computeAmountForId(995))
            assertFalse(negotiation.isCompleted)

            offer.remove(seller, offer.items.computeIndexForId(314), -1)
            offer.add(seller, seller.inventory.computeIndexForId(1779), 1)
            negotiation.await()

            assertFalse(context.completed)
            assertEquals(100, context.entry.remainingQuantity(context.offer))
            assertEquals(100, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(0, buyer.bot.inventory.computeAmountForId(314))
            assertEquals(0, buyer.bot.inventory.computeAmountForId(1779))
            assertEquals(100, seller.inventory.computeAmountForId(314))
            assertEquals(1, seller.inventory.computeAmountForId(1779))
            assertFalse(buyer.bot.overlays.hasWindow())
            assertFalse(seller.overlays.hasWindow())
            assertFalse(fixture.market.registry.release(context.response!!))
            assertTrue(acceptedScreens.isEmpty())
        }

    @Test fun theFirstSentItemQuoteSurvivesALaterQuoteForAnotherItemOnADirectNativeTrade(): Unit =
        runTradeTest {
            val entry = prepareRememberedOffers()
            val feathers = entry.offers.first()
            val flax = entry.offers.last()
            communicate(entry, feathers)
            communicate(entry, flax)
            assertEquals(listOf(feathers, flax), fixture.market.rememberedOffers(buyer, seller).map { it.offer })

            directAttempt()

            assertEquals(25, buyer.bot.inventory.computeAmountForId(314))
            assertEquals(82, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(18, seller.inventory.computeAmountForId(995))
            assertEquals(75, entry.remainingQuantity(feathers))
            assertEquals(100, entry.remainingQuantity(flax))
            assertEquals(listOf(3420, 3546), acceptedScreens)
        }

    @Test fun actualFlaxSelectsItsOwnSavedPriceInsteadOfTheEarlierFeatherQuote(): Unit =
        runTradeTest {
            val entry = prepareRememberedOffers()
            entry.offers.forEach { communicate(entry, it) }
            humanOffer = Item(1779, 1)

            directAttempt()

            assertEquals(1, buyer.bot.inventory.computeAmountForId(1779))
            assertEquals(99, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(1, seller.inventory.computeAmountForId(995))
            assertEquals(100, entry.remainingQuantity(entry.offers.first()))
            assertEquals(99, entry.remainingQuantity(entry.offers.last()))
            assertEquals(listOf(3420, 3546), acceptedScreens)
        }

    @Test fun theMostRecentlyCommunicatedPriceForTheActualCommodityWinsWithoutDiscardingOtherItems(): Unit =
        runTradeTest {
            val entry = prepareRememberedOffers(addLatestFeatherQuote = true)
            entry.offers.forEach { communicate(entry, it) }
            assertEquals(listOf(314, 1779, 314), fixture.market.rememberedOffers(buyer, seller)
                .map { it.pricing!!.itemId })

            directAttempt()

            assertEquals(25, buyer.bot.inventory.computeAmountForId(314))
            assertEquals(87, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(13, seller.inventory.computeAmountForId(995))
            assertEquals(100, entry.remainingQuantity(entry.offers.first()))
            assertEquals(100, entry.remainingQuantity(entry.offers[1]))
            assertEquals(75, entry.remainingQuantity(entry.offers.last()))
        }

    @Test fun aQuoteThatExpiredBeforeTheNativeWindowOpensDoesNotReplaceOrdinaryTradePricing(): Unit =
        runTradeTest {
            val entry = prepareRememberedOffers()
            communicate(entry, entry.offers.first())
            entry.expiresAt = Instant.EPOCH
            assertTrue(fixture.market.rememberedOffers(buyer, seller).isEmpty())

            directAttempt()

            assertEquals(25, buyer.bot.inventory.computeAmountForId(314))
            assertEquals(75, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(25, seller.inventory.computeAmountForId(995))
            assertEquals(100, entry.remainingQuantity(entry.offers.first()))
            assertNull(fixture.market.registry.find(seller))
        }

    @Test fun aQuoteExpiringAfterRequestSubmissionButBeforeTheNativeWindowOpensIsNotReused(): Unit =
        runTradeTest {
            val entry = prepareRememberedOffers()
            communicate(entry, entry.offers.first())
            beforeNativeRequest = { entry.expiresAt = Instant.EPOCH }

            directAttempt()

            assertEquals(25, buyer.bot.inventory.computeAmountForId(314))
            assertEquals(75, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(25, seller.inventory.computeAmountForId(995))
            assertEquals(100, entry.remainingQuantity(entry.offers.first()))
            assertNull(fixture.market.registry.find(seller))
        }

    @Test fun aSavedPriceBoundToAnAlreadyOpenTradeSurvivesExpiryDuringItsAcceptanceDelay(): Unit =
        runTradeTest {
            val entry = prepareRememberedOffers()
            communicate(entry, entry.offers.first())
            val negotiation = async { directAttempt() }
            runCurrent()
            val offerDeadline = testScheduler.currentTime + 10_000
            while (negotiation.isActive && testScheduler.currentTime < offerDeadline &&
                buyer.bot.overlays[OfferTradeInterface::class]?.items?.computeAmountForId(995) != 18) {
                advanceTimeBy(600)
                runCurrent()
            }
            assertEquals(18, buyer.bot.overlays[OfferTradeInterface::class]!!.items.computeAmountForId(995))

            entry.expiresAt = Instant.EPOCH
            assertNull(fixture.market.registry.find(seller))
            negotiation.await()

            assertEquals(25, buyer.bot.inventory.computeAmountForId(314))
            assertEquals(82, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(18, seller.inventory.computeAmountForId(995))
            assertEquals(100, entry.remainingQuantity(entry.offers.first()))
            assertEquals(listOf(3420, 3546), acceptedScreens)
        }

    @Test fun anUnfundableMatchingSavedQuoteDeclinesWithoutUsingAnOrdinaryReplacementOffer(): Unit =
        runTradeTest {
            val entry = prepareRememberedOffers()
            communicate(entry, entry.offers.first())
            assertTrue(buyer.bot.inventory.remove(Item(995, 100)))

            directAttempt()

            assertEquals(0, buyer.bot.inventory.computeAmountForId(314))
            assertEquals(0, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(100, seller.inventory.computeAmountForId(314))
            assertEquals(100, entry.remainingQuantity(entry.offers.first()))
            assertFalse(buyer.bot.overlays.hasWindow())
            assertFalse(seller.overlays.hasWindow())
            assertTrue(acceptedScreens.isEmpty())
        }

    @Test fun replacingNotesWithRawGoodsUpdatesTheSmallerQuantityNoticeOnceAndPaysOnlyForWhatFits(): Unit =
        runTradeTest {
            prepareNativeTrader(id = 1779, target = 500, coins = 700)
            assertTrue(seller.inventory.remove(Item(314, 100)))
            assertTrue(seller.inventory.add(Item(1779, 26)))
            val note = itemDef(1779).notedId.orElseThrow()
            assertTrue(seller.inventory.add(Item(note, 500)))
            humanOffer = Item(note, 500)
            fixture.publish(seller, "selling 1000 flax 1 gp ea")
            val context = fixture.market.claim(buyer)!!
            val negotiation = async { attempt(context) }
            runCurrent()
            advanceTimeBy(2_400)
            runCurrent()
            val offer = seller.overlays[OfferTradeInterface::class]!!
            assertEquals(500, buyer.bot.overlays[OfferTradeInterface::class]!!.items.computeAmountForId(995))

            offer.remove(seller, offer.items.computeIndexForId(note), -1)
            offer.add(seller, seller.inventory.computeIndexForId(1779), 27)
            negotiation.await()

            assertTrue(context.completed)
            assertEquals(27, buyer.bot.inventory.computeAmountForId(1779))
            assertEquals(673, buyer.bot.inventory.computeAmountForId(995))
            assertEquals(27, seller.inventory.computeAmountForId(995))
            assertEquals(973, context.entry.remainingQuantity(context.offer))
            val name = itemDef(1779).name
            val messages = ArgumentCaptor.forClass(GameChatboxMessageWriter::class.java)
            verify(seller, atLeastOnce()).queue(messages.capture())
            val quantities = messages.allValues.map { it.message.toString() }.filter { "wants up to" in it }
            assertEquals(listOf(630, 27).map {
                "${buyer.bot.username}:@blu@${buyer.bot.username} wants up to $it $name.@bla@:tradeinfo:"
            }, quantities)
            assertEquals(listOf(3420, 3546), acceptedScreens)
        }

    private fun prepare(): Opportunity {
        prepareNativeTrader()
        fixture.publish(seller, "selling 100 feathers 1 gp ea")
        return fixture.market.claim(buyer)!!
    }

    private fun prepareNativeSale(payment: Item): Opportunity {
        prepareNativeTrader(coins = 0)
        InventoryProductionFixtures.inventory(buyer.bot, Item(314, 100))
        fixture.set(buyer, "carriedOffer", mapOf(314 to 100))
        fixture.set(buyer, "offering", listOf(BotTradeItem(Item(314, 100), 1, BotTradePurpose.SELL, buyer.bot)))
        humanOffer = payment
        if (seller.inventory.computeAmountForId(payment.id) < payment.amount) {
            check(seller.inventory.add(payment))
        }
        fixture.publish(seller, "buying 25 feathers 1 gp ea")
        return fixture.market.claim(buyer)!!
    }

    private fun prepareNativeTrader(id: Int = 314, target: Int = 25, coins: Int = 100,
                                    purpose: BotTradePurpose = BotTradePurpose.BUY, maxUnit: Long = 1L) {
        seller = fixture.human()
        `when`(seller.inventory).thenReturn(Inventory(seller))
        `when`(seller.overlays).thenReturn(AbstractOverlaySet(seller))
        `when`(seller.type).thenReturn(EntityType.PLAYER)
        `when`(seller.index).thenReturn(816)
        `when`(seller.position).thenReturn(Position(3181, 3450))
        `when`(seller.contextMenu.contains(TRADE)).thenReturn(true)
        check(seller.inventory.add(Item(314, 100)))
        check(seller.inventory.add(Item(1779)))
        buyer = fixture.trader(seller, id = id, target = target, coins = coins, maxUnit = maxUnit, purpose = purpose)
        val bot = buyer.bot
        `when`(bot.overlays).thenReturn(AbstractOverlaySet(bot))
        `when`(bot.type).thenReturn(EntityType.PLAYER)
        `when`(bot.walking.isLocked).thenReturn(false)
        `when`(bot.walking.isEmpty).thenReturn(true)
        `when`(world.collisionManager.reached(bot, seller, InteractionPolicy.STANDARD_SIZE)).thenReturn(true)
        `when`(world.collisionManager.reached(seller, bot, InteractionPolicy.STANDARD_SIZE)).thenReturn(true)
        val actionHandler = bot.actionHandler
        `when`(actionHandler.interactions).thenReturn(BotInteractionActionHandler(bot, actionHandler))
        `when`(actionHandler.trading).thenReturn(BotTradingActionHandler(bot, actionHandler))
        bridgeOutput(bot)
    }

    private fun prepareRememberedOffers(addLatestFeatherQuote: Boolean = false): PlayerTradeAdvertisementRegistry.Entry {
        fixture.close()
        fixture = AdvertisementRuntimeFixture(PlayerTradeAdvertisementMarket.live)
        prepareNativeTrader()
        BotTradeIntentions.recordSupplies(buyer.bot, listOf(Item(1779, 10)), stockTarget = 10)
        fixture.set(buyer, "expected", listOf(
            BotTradeItem(Item(314, 25), 1, BotTradePurpose.BUY, buyer.bot),
            BotTradeItem(Item(1779, 10), 1, BotTradePurpose.BUY, buyer.bot)
        ))
        val text = "selling 100 feathers 70 gp total, 100 flax 1 gp ea" +
                if (addLatestFeatherQuote) ", 100 feathers 50 gp total" else ""
        return fixture.publish(seller, text)
    }

    private fun communicate(entry: PlayerTradeAdvertisementRegistry.Entry, offer: PlayerTradeAdvertisement) {
        val context = buyer.advertisementCandidate(fixture.market, entry, offer)!!
        context.response = fixture.market.registry.claim(entry, buyer.bot, offer)!!
        val announce = TradeBotScript::class.java.getDeclaredMethod("announceAdvertisement", Opportunity::class.java)
            .apply { isAccessible = true }
        assertEquals(true, announce.invoke(buyer, context))
        assertTrue(context.communicated)
        fixture.market.release(context)
    }

    private fun noticed(player: Player, text: String): Boolean = mockingDetails(player).invocations.any { call ->
        call.method.name == "queue" &&
            (call.arguments.singleOrNull() as? GameChatboxMessageWriter)?.message?.toString()?.contains(text) == true
    }

    private suspend fun directAttempt() {
        dispatch(PlayerFourthClickEvent(seller, buyer.bot))
        attempt(null)
    }

    private suspend fun serviceIncomingRequest(): Boolean = suspendCoroutineUninterceptedOrReturn { continuation ->
        tryPlayerTrade.invoke(buyer, continuation)
    }

    private fun bridgeOutput(bot: Bot) {
        `when`(bot.output.sendPlayerInteraction(TRADE.index, seller)).thenAnswer {
            beforeNativeRequest?.invoke()
            dispatch(PlayerFourthClickEvent(bot, seller))
            dispatch(PlayerFourthClickEvent(seller, bot))
            seller.overlays[OfferTradeInterface::class]!!.apply {
                add(seller, seller.inventory.computeIndexForId(humanOffer.id), humanOffer.amount)
            }
            scope.backgroundScope.launch {
                delay(3_000)
                while (seller.overlays.hasWindow()) {
                    val offer = seller.overlays[OfferTradeInterface::class]
                    val confirm = seller.overlays[ConfirmTradeInterface::class]
                    val button = when {
                        offer != null && !offer.accepted && offer.otherOffer.accepted -> 3420
                        confirm != null && !confirm.accepted &&
                            bot.overlays[ConfirmTradeInterface::class]?.accepted == true -> 3546
                        else -> null
                    }
                    if (button != null) {
                        acceptedScreens.add(button)
                        buttons.getValue(button).apply(ButtonClickEvent(seller, button))
                    }
                    delay(600)
                }
            }
            true
        }
        `when`(bot.output.sendItemWidgetClick(anyInt(), anyInt(), anyInt(), anyInt())).thenAnswer {
            val option = it.getArgument<Int>(0)
            val index = it.getArgument<Int>(1)
            val widget = it.getArgument<Int>(2)
            val id = it.getArgument<Int>(3)
            val event = when (option) {
                1 -> WidgetItemFirstClickEvent(bot, index, widget, id)
                2 -> WidgetItemSecondClickEvent(bot, index, widget, id)
                3 -> WidgetItemThirdClickEvent(bot, index, widget, id)
                4 -> WidgetItemFourthClickEvent(bot, index, widget, id)
                5 -> WidgetItemFifthClickEvent(bot, index, widget, id)
                else -> error("Unexpected trade option $option")
            }
            dispatch(event)
            true
        }
        `when`(bot.output.enterAmount(anyInt())).thenAnswer {
            dispatch(NumberInputEvent(bot, it.getArgument(0)))
            true
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun dispatch(event: Event) {
        val matching = handlers.filter { it.eventType == event.javaClass }
        check(matching.isNotEmpty()) { "No native handler for ${event.javaClass.simpleName}" }
        matching.forEach { (it as EventListener<Event>).apply(event) }
    }

    private fun loadListeners(name: String): List<EventListener<*>> {
        val first = scriptListeners.size
        try {
            Class.forName(name).getConstructor(Array<String>::class.java).newInstance(emptyArray<String>() as Any)
            return scriptListeners.drop(first)
        } finally {
            scriptListeners.subList(first, scriptListeners.size).clear()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun loadButtons(): Map<Int, EventMatcherListener<ButtonClickEvent>> {
        val matcher = Matcher.get<ButtonClickEvent, Int>()
        val actions = Matcher::class.java.getDeclaredField("actions").apply { isAccessible = true }
            .get(matcher) as Multimap<Int, EventMatcherListener<ButtonClickEvent>>
        val first = scriptMatchers.size
        try {
            Class.forName("engine.trade.AcceptTrade").getConstructor(Array<String>::class.java)
                .newInstance(emptyArray<String>() as Any)
            val added = scriptMatchers.drop(first).toSet()
            return listOf(3420, 3546).associateWith { id -> actions[id].single { it in added } }
        } finally {
            val added = scriptMatchers.drop(first).toSet()
            actions.values().removeAll(added)
            scriptMatchers.subList(first, scriptMatchers.size).clear()
        }
    }

    private suspend fun attempt(context: Opportunity?): Unit = suspendCoroutineUninterceptedOrReturn { continuation ->
        attemptTrade.invoke(buyer, seller, context, continuation)
    }
}
