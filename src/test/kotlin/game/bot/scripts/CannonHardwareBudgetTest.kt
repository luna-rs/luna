package game.bot.scripts

import api.bot.action.trading.BotCashBudget
import game.content.dwarfMulticannon.CannonStage
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CannonHardwareBudgetTest {
    private val parts = CannonStage.PARTS.toList()

    @Test fun theSetRequiresSpendableCash() {
        assertFalse(BuyCannonBotScript.canBuySet(parts.size, BotCashBudget.afterReserve(750_000, 0)))
        assertFalse(BuyCannonBotScript.canBuySet(parts.size, BotCashBudget.afterReserve(833_333, 0)))
        assertTrue(BuyCannonBotScript.canBuySet(parts.size, BotCashBudget.afterReserve(833_334, 0)))
    }

    @Test fun partialProgressUsesTheCurrentMissingPiecesAndBudget() {
        val cashless = BuyCannonBotScript.affordableParts(parts, 199_999) { 200_000 }
        assertTrue(cashless.isEmpty())

        val firstPurchase = BuyCannonBotScript.affordableParts(parts, 200_000) { 200_000 }
        assertEquals(mapOf(parts.first() to 200_000), firstPurchase)
        val missingAfterRelog = parts - firstPurchase.keys
        assertFalse(BuyCannonBotScript.canBuySet(missingAfterRelog.size, 900_000))

        val resumed = BuyCannonBotScript.affordableParts(missingAfterRelog, 400_000) { 200_000 }
        assertEquals(missingAfterRelog.take(2).associateWith { 200_000 }, resumed)
    }
}
