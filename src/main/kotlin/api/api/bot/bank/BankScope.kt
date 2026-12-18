package api.bot.bank

import api.bot.action.BotBankingActionHandler
import api.bot.webwalk.model.BankDefinition
import api.bot.zone.Zone

/**
 * Which banks a bank trip may use. [BankChoice] chooses among them.
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @author TheLining
 */
sealed interface BankScope {

    /**
     * Determines if a bank of the web is one this scope allows.
     */
    fun includes(bank: BankDefinition): Boolean

    /**
     * Any bank the bot can reach.
     */
    object Anywhere : BankScope {
        override fun includes(bank: BankDefinition) = true
        override fun toString() = "Anywhere"
    }

    /**
     * The banks of one zone, such as those a work camp banks at (see [api.bot.zone.SubZone.bankZone]).
     *
     * @property zone The zone.
     */
    data class InZone(val zone: Zone) : BankScope {
        override fun includes(bank: BankDefinition) = bank.booth in zone.bankAnchors
    }

    /**
     * The booths of the home bank.
     */
    object Home : BankScope {
        override fun includes(bank: BankDefinition) = bank.booth in BotBankingActionHandler.HOME_BANK_POSITIONS
        override fun toString() = "Home"
    }
}
