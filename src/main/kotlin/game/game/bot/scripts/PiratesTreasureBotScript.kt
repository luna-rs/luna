package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotNpcDialogues
import api.bot.action.stockIdFor
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.zone.Zone
import com.google.gson.JsonObject
import game.content.piratesTreasure.PiratesTreasure as Quest
import game.content.sailing.ShipRoute
import game.npc.spawn.karamja.bananaCrateBananas
import game.npc.spawn.karamja.bananaCrateJob
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.TextDialogue
import io.luna.game.model.mob.overlay.StandardInterface
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Completes Pirate's Treasure through native shops, sailing, dialogue, and item interactions.
 *
 * @author lare96
 */
class PiratesTreasureBotScript(bot: Bot) : BotScript(bot) {
    companion object {
        private const val SPADE = 952
        private const val RUM_SHOP = "Karamja Wines, Spirits, and Beers."
        private val frank = Position(3053, 3250)
        private val luthas = Position(2939, 3154)
        private val wydin = Position(3014, 3204)
        private val storeroomDoor = Position(3012, 3204)
        private val innStairs = Position(3227, 3393)
        private val outbound = ShipRoute.PORT_SARIM_TO_KARAMJA
        private val inbound = ShipRoute.KARAMJA_TO_PORT_SARIM
        private var Bot.piratesTreasureRetryAt by Attr.long().persist("pirates_treasure_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && bot.state == EntityState.ACTIVE &&
                ActionSafety.NON_COMBAT.allows(bot) && bot.controllers.primary.javaClass == PlayerController::class.java &&
                !bot.overlays.hasWindow() && !bot.overlays.has(DialogueInterface::class.java) &&
                System.currentTimeMillis() >= bot.piratesTreasureRetryAt &&
                (stage != Quest.NOT_STARTED || bot.position.isWithinDistance(frank, 32)) &&
                (stage >= Quest.RECEIVED_KEY || Quest.APRON in bot.equipment || owns(bot, Quest.APRON)) &&
                owns(bot, SPADE)
        }

        private fun owns(bot: Bot, item: Int) = item in bot.inventory || item in bot.bank
    }

    /**
     * Resumes from the saved quest stage, shipment, and inventory.
     *
     * @author lare96
     */
    class PiratesTreasureData : BotScriptData() {
        override fun load(data: JsonObject) {}
        override fun save(data: JsonObject) {}
    }

    var failure: String? = null
        private set
    private var objective = "speak to Redbeard Frank"

    override fun snapshot() = PiratesTreasureData()

    override suspend fun run(): Boolean {
        val finished = withTimeoutOrNull(18.minutes) {
            var attempts = 0
            while (stage() != Quest.COMPLETE && awaitActionSafety()) {
                if (step()) attempts = 0 else if (++attempts >= 3) break
                delay(600)
            }
            stage() == Quest.COMPLETE
        } == true
        if (!finished) {
            failure = "Could not $objective at ${bot.position}, quest stage ${stage()}."
            bot.log("Pirate's Treasure: $failure")
            bot.piratesTreasureRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private fun live() = bot.state == EntityState.ACTIVE && isActionSafe(ActionSafety.NON_COMBAT)
    private fun stage() = Quest.stage(bot)
    private fun has(item: Int) = item in bot.inventory
    private fun inStoreroom() = bot.z == 0 && bot.x in 3008..3011 && bot.y in 3203..3210


    private suspend fun step(): Boolean {
        when {
            bot.position.isWithinDistance(outbound.destination, 5) ->
                return disembark(2082, Position(2956, 3144, 1))
            bot.position.isWithinDistance(inbound.destination, 5) ->
                return disembark(2084, Position(3031, 3217, 1))
        }
        return when (stage()) {
            Quest.NOT_STARTED -> {
                objective = "start the quest with Redbeard Frank"
                talk(Quest.FRANK, frank, listOf(Quest.START_OPTION), setOf(Quest.PRICE_QUESTION)) {
                    stage() == Quest.FETCH_RUM
                }
            }
            Quest.FETCH_RUM -> rum()
            Quest.RECEIVED_KEY -> clue()
            Quest.READ_NOTE -> dig()
            else -> false
        }
    }

    private suspend fun rum(): Boolean {
        val onKaramja = bot.position.isWithinDistance(Quest.exportCrateTile, 40) ||
            Zone.of(bot) in setOf(Zone.KARAMJA, Zone.BRIMHAVEN, Zone.SHILO_VILLAGE)
        val shipment = Quest.shipment(bot)
        return when {
            !onKaramja && has(Quest.RUM) -> giveRum()
            !onKaramja && shipment == Quest.SHIPPED -> collectShipment()
            !onKaramja -> {
                objective = "take the ship from Port Sarim to Musa Point"
                walk(ShipRoute.KARAMJA_TO_PORT_SARIM.departure, radius = 2)
            }
            shipment == Quest.SHIPPED -> {
                objective = "return to Port Sarim by ship"
                walk(ShipRoute.PORT_SARIM_TO_KARAMJA.departure, radius = 2)
            }
            shipment == Quest.NO_RUM && !has(Quest.RUM) -> buyRum()
            else -> packShipment(shipment)
        }
    }

    private suspend fun buyRum(): Boolean {
        objective = "buy Karamjan rum from Zambo"
        val shop = bot.world.shops.lookup(RUM_SHOP).orElse(null) ?: return false
        val window = handler.shop.travelToShop(shop, ::live) ?: return false
        try {
            return handler.shop.buy1(shop.stockIdFor(Quest.RUM)).await() && has(Quest.RUM)
        } finally {
            if (bot.overlays.getOverlay(ShopInterface::class.java) === window) handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun packShipment(shipment: Int): Boolean {
        val crate = obj(Quest.EXPORT_CRATE, Quest.exportCrateTile) ?: return false
        val packed = bot.bananaCrateBananas
        return when {
            !bot.bananaCrateJob -> {
                objective = "ask Luthas for a plantation job"
                talk(Quest.LUTHAS, luthas, listOf("Could you offer me employment on your plantation?")) {
                    bot.bananaCrateJob
                }
            }
            shipment == Quest.NO_RUM -> {
                objective = "hide the rum in Luthas's crate"
                if (!handler.inventory.useItem(Quest.RUM).onObject(crate, ::live) ||
                    !waitFor(8.seconds) { Quest.shipment(bot) == Quest.PACKED }) return false
                continuePackedItem("You hide the rum in the crate.")
            }
            packed >= Quest.CRATE_SIZE -> {
                objective = "tell Luthas the export crate is full"
                talk(Quest.LUTHAS, luthas, speech = setOf("I've filled a crate with bananas.")) {
                    Quest.shipment(bot) == Quest.SHIPPED
                }
            }
            bot.inventory.computeAmountForId(Quest.BANANA) < Quest.CRATE_SIZE - packed &&
                bot.inventory.computeRemainingSize() > 0 -> {
                objective = "harvest bananas at Musa Point"
                val tree = bot.world.locator.findObjects(luthas, 23) {
                    it.id in Quest.FILLED_TREE until Quest.EMPTY_TREE
                }.minByOrNull { it.position.computeLongestDistance(bot.position) } ?: return false
                val carried = bot.inventory.computeAmountForId(Quest.BANANA)
                handler.interactions.interact(1, tree, ::live) &&
                    waitFor(8.seconds) { bot.inventory.computeAmountForId(Quest.BANANA) > carried }
            }
            else -> {
                objective = "pack a banana into the export crate"
                if (!handler.inventory.useItem(Quest.BANANA).onObject(crate, ::live) ||
                    !waitFor(8.seconds) { bot.bananaCrateBananas > packed }) return false
                continuePackedItem("You pack a banana into the crate.")
            }

        }
    }

    private suspend fun continuePackedItem(text: String): Boolean {
        val page = bot.overlays.getOverlay(TextDialogue::class.java)
        if (page?.text?.joinToString(" ") != text) return true
        bot.output.sendContinueDialogue()
        return waitFor(4.seconds) { bot.overlays.getOverlay(TextDialogue::class.java) !== page }
    }

    private suspend fun collectShipment(): Boolean {
        if (Quest.APRON !in bot.equipment) {
            objective = "wear a white apron for Wydin"
            if (!has(Quest.APRON) && !withdraw(Quest.APRON)) return false
            return handler.inventory.clickItem(2, Quest.APRON) && waitFor(8.seconds) { Quest.APRON in bot.equipment }
        }
        if (!Quest.employed(bot)) {
            objective = "ask Wydin for a job"
            if (inStoreroom() && !crossStoreroomDoor(false)) return false
            return talk(Quest.WYDIN, wydin, listOf("Can I get a job here?"), setOf("Yes, I have one right here.")) {
                Quest.employed(bot)
            }
        }
        objective = "collect the rum from Wydin's storeroom"
        if (!inStoreroom() && !crossStoreroomDoor(true)) return false
        val crate = obj(Quest.GROCERY_CRATE, Quest.groceryCrateTile) ?: return false
        if (!handler.interactions.interact(1, crate, ::live) || !waitFor(8.seconds) { has(Quest.RUM) }) return false
        val options = bot.overlays.getOverlay(OptionDialogue::class.java)
        if (options?.options == listOf("Yes.", "No.")) handler.widgets.clickDialogueOption("No.")
        return true
    }

    private suspend fun crossStoreroomDoor(enter: Boolean): Boolean {
        val door = obj(2069, storeroomDoor) ?: return false
        return handler.interactions.interact(1, door, ::live) &&
            waitFor(10.seconds) { inStoreroom() == enter && !bot.isLocked }
    }

    private suspend fun giveRum(): Boolean {
        if (inStoreroom()) {
            objective = "leave Wydin's storeroom"
            return crossStoreroomDoor(false)
        }
        objective = "give the rum to Redbeard Frank"
        return talk(Quest.FRANK, frank, speech = setOf(Quest.RUM_REPLY)) { stage() == Quest.RECEIVED_KEY }
    }

    private suspend fun clue(): Boolean {
        if (has(Quest.MESSAGE)) {
            objective = "read the Pirate message"
            if (!handler.inventory.clickItem(1, Quest.MESSAGE) || !waitFor(8.seconds) { stage() == Quest.READ_NOTE }) {
                return false
            }
            if (bot.overlays.getOverlay(StandardInterface::class.java)?.id == Quest.MESSAGE_WINDOW) handler.widgets.clickCloseInterface()
            return true
        }
        if (Quest.MESSAGE in bot.bank) return withdraw(Quest.MESSAGE)
        if (!has(Quest.KEY)) {
            objective = "recover the chest key"
            return if (Quest.KEY in bot.bank) withdraw(Quest.KEY) else talk(Quest.FRANK, frank) { has(Quest.KEY) }
        }
        if (!bot.position.isWithinDistance(Quest.chestTile, 16)) {
            objective = "climb the Blue Moon Inn stairs"
            if (!walk(innStairs.translate(-1, 0), radius = 0)) return false
            val stairs = obj(1725, innStairs) ?: return false
            return handler.interactions.interactLocally(1, stairs, allowed = ::live) &&
                waitFor(10.seconds) { bot.z == 1 && !bot.isLocked }
        }
        objective = "open Hector's chest at the Blue Moon Inn"
        val chest = obj(Quest.CHEST, Quest.chestTile) ?: return false
        return handler.inventory.useItem(Quest.KEY).onObject(chest, ::live) && waitFor(10.seconds) { has(Quest.MESSAGE) }
    }

    private suspend fun dig(): Boolean {
        objective = "dig for the treasure in Falador Park"
        if (!has(SPADE) && !withdraw(SPADE)) return false
        if (!walk(Quest.treasureTile, radius = 1)) return false
        val wyson = bot.world.locator.findNpcs(bot.position, 10) { it.id == Quest.WYSON && it.isAlive }.firstOrNull()
        val enableRetaliation = wyson != null && !bot.combat.isAutoRetaliate
        try {
            if (enableRetaliation) handler.widgets.clickAutoRetaliate(true)
            if (!handler.inventory.clickItem(1, SPADE)) return false
            return if (wyson == null) waitFor(12.seconds) { stage() == Quest.COMPLETE }
                   else waitFor(70.seconds) { stage() == Quest.COMPLETE || !wyson.isAlive }
        } finally {
            if (enableRetaliation && bot.state == EntityState.ACTIVE) handler.widgets.clickAutoRetaliate(false)
        }
    }

    private suspend fun disembark(id: Int, position: Position): Boolean {
        objective = "cross the ship's gangplank"
        val plank = obj(id, position) ?: return false
        return handler.interactions.interactLocally(1, plank, allowed = ::live) &&
            waitFor(12.seconds) { bot.z == 0 }
    }

    private suspend fun talk(id: Int, position: Position, options: List<String> = emptyList(),
                             speech: Set<String> = emptySet(), done: () -> Boolean): Boolean {
        val npc = bot.world.locator.findNpcs(position, 12) { it.id == id && it.isAlive }.firstOrNull() ?: return false
        if (!handler.interactions.approach(npc, timeout = 3.minutes, allowOutOfView = true, canContinue = ::live)) return false
        return BotNpcDialogues.respond(bot, npc, options, timeout = 35.seconds, allowed = ::live, completed = done,
            playerSpeech = speech, advanceSpeech = true) {
            handler.interactions.interactLocally(1, npc, allowed = ::live)
        }
    }

    private suspend fun withdraw(id: Int): Boolean {
        if (id !in bot.bank) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank, allowed = ::live)) return false
        try {
            handler.banking.withdraw(Item(id))
            return waitFor(8.seconds) { has(id) }
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun walk(position: Position, radius: Int) =
        handler.webWalkTo(position, radius, attempts = 2, fallback = false)

    private fun obj(id: Int, position: Position) =
        bot.world.locator.findNearestObject(position, 0) { it.id == id }
}
