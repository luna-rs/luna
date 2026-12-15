package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.script.BotScript
import api.bot.webwalk.plan.BankAccess
import engine.obj.Trapdoor
import game.content.christmasCrisis.BatteredJournal
import game.content.christmasCrisis.ChristmasConfrontation
import game.content.christmasCrisis.ChristmasCrisis
import game.content.christmasCrisis.ChristmasCrisis.Stage
import game.content.christmasCrisis.ChristmasEnding
import game.content.christmasCrisis.ChristmasFactory
import game.content.christmasCrisis.ChristmasFactorySearch
import game.content.christmasCrisis.ChristmasSanta
import game.obj.doors.AntiSantaGates
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Completes either Christmas Crisis ending through the same interactions available to players.
 *
 * @author lare96
 */
class ChristmasCrisisBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private val santa = Position(3214, 3424)
        private val diango = Position(3081, 3247)
        private val donie = Position(3235, 3225)
        private val trapdoor = Position(3209, 3216)
        private val kitchenDoor = Position(3208, 3211)
        private val cellarLadder = Position(3209, 9616)
        private val gate = Position(3736, 4442)
        private val gearbox = Position(3760, 4449)
        private val aggie = Position(3086, 3259)
        private const val TABLE = 14978
        private const val LADDER = 1755
        private const val GEARBOX = 14990
        private const val SILK = 950
        private const val SILK_REQUIRED = 6
        private var Bot.christmasRetryAt by Attr.long().persist("christmas_crisis_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = ChristmasCrisis.stage(bot)
            if (!canRun(bot, stage)) return false
            if (stage != Stage.NOT_STARTED) return true
            return if (ChristmasCrisis.isChristmasSeason()) {
                bot.position.isWithinDistance(santa, 24) && santaPresent(bot)
            } else {
                bot.position.isWithinDistance(diango, 24)
            }
        }

        internal fun seasonalPriority(bot: Bot): Boolean = ChristmasCrisis.isChristmasSeason() &&
            canRun(bot, ChristmasCrisis.stage(bot)) && santaPresent(bot)

        private fun santaPresent(bot: Bot): Boolean =
            bot.world.locator.findNpcs(santa, 10) { it is ChristmasSanta && it.state == EntityState.ACTIVE && it.isAlive }
                .any()

        private fun canRun(bot: Bot, stage: Stage): Boolean {
            if (!ChristmasCrisis.isAvailable()) return false
            if (stage.value >= Stage.SIDED_WITH_SANTA.value || bot.state != EntityState.ACTIVE ||
                bot.client.isPendingLogout || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.christmasRetryAt) return false
            return ChristmasFactory.isQuestFactory(bot) || bot.controllers.primary.javaClass == PlayerController::class.java
        }
    }

    /**
     * Persists the attempt deadline. Player interactions own all quest progress.
     *
     * @author lare96
     */
    class Data : QuestAttemptData(25 * 60_000L)

    private val actions = QuestBotActions(bot)
    private var objective = "start the quest"
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val previousDialogueReflex = bot.reflex.isDisableDialogueReflex
        bot.reflex.isDisableDialogueReflex = true
        val completed = try {
            withTimeoutOrNull((data.deadline - System.currentTimeMillis()).coerceAtLeast(1)) {
                var failures = 0
                while (actions.live() && !complete()) {
                    if (step()) failures = 0 else if (++failures >= 3) break
                    delay(300)
                }
                complete()
            } == true
        } finally {
            bot.reflex.isDisableDialogueReflex = previousDialogueReflex
        }
        if (!completed) {
            failure = "Could not $objective at ${bot.position} (stage ${stage()})."
            bot.log("Christmas Crisis: $failure")
            bot.christmasRetryAt = System.currentTimeMillis() + 15 * 60_000L
        }
        return true
    }

    private fun stage() = ChristmasCrisis.stage(bot)
    private fun complete() = stage().value >= Stage.SIDED_WITH_SANTA.value
    private fun inFactory() = ChristmasFactory.isQuestFactory(bot)
    private fun instance(tile: Position): Position = bot.dynamicMap?.getInstancePosition(tile) ?: tile

    private suspend fun step(): Boolean = when (stage()) {
        Stage.NOT_STARTED -> {
            objective = "speak to the quest sponsor"
            sponsorTalk()
        }
        Stage.INVESTIGATE_LUMBRIDGE -> {
            objective = "learn Donie's clue"
            talk(2238, donie, "Talk about Anti-Santa's factory.") { stage() != Stage.INVESTIGATE_LUMBRIDGE }
        }
        Stage.INVESTIGATE_CELLAR -> {
            objective = "enter with an empty inventory"
            (ChristmasFactory.isRetrying(bot) || emptyInventory()) && enterFactory()
        }
        Stage.EXPLORE_FACTORY, Stage.DEFEATED_ANTI_SANTA -> explore()
        Stage.CONFRONT_ANTI_SANTA -> {
            objective = "finish Anti-Santa's confrontation"
            if (!inFactory()) enterFactory()
            else dialogue { stage() != Stage.CONFRONT_ANTI_SANTA }
        }
        Stage.FIGHT_ANTI_SANTA -> {
            objective = "defeat the private Anti-Santa"
            if (!inFactory()) enterFactory()
            else actions.fight(ChristmasConfrontation.FIGHTER, instance(ChristmasConfrontation.actorTile)) {
                stage() != Stage.FIGHT_ANTI_SANTA
            }
        }
        Stage.ALLIED_WITH_ANTI_SANTA -> when {
            ChristmasEnding.hasGivenOriginalToAggie(bot) && !actions.has(ChristmasEnding.FORGERY) -> {
                objective = "recover the forgery from Aggie"
                if (inFactory()) leaveFactory()
                else retrieveScroll(ChristmasEnding.FORGERY) ||
                    (leaveCellar() && talk(922, aggie, "Ask about making a forgery.") {
                        actions.has(ChristmasEnding.FORGERY)
                    })
            }
            !actions.has(ChristmasEnding.SECRET) && !bot.bank.contains(ChristmasEnding.SECRET) &&
                !ChristmasEnding.hasGivenOriginalToAggie(bot) -> {
                objective = "accept the secret from Anti-Santa"
                if (!inFactory()) enterFactory()
                else talk(ChristmasConfrontation.SPEAKER, instance(ChristmasConfrontation.actorTile)) {
                    actions.has(ChristmasEnding.SECRET)
                }
            }
            !ChristmasEnding.hasGivenOriginalToAggie(bot) && bot.personality.confidence > bot.personality.kindness ->
                forgeSecret()
            else -> finishWithSponsor()
        }
        Stage.RETURN_SECRET_AFTER_ESCAPE -> finishWithSponsor()
        Stage.FORGERY_DELIVERED -> {
            objective = "report back to Anti-Santa"
            if (!inFactory()) enterFactory()
            else talk(ChristmasConfrontation.SPEAKER, instance(ChristmasConfrontation.actorTile)) { complete() }
        }
        Stage.SIDED_WITH_SANTA, Stage.SIDED_WITH_ANTI_SANTA -> true
    }

    private suspend fun explore(): Boolean {
        if (!inFactory()) return enterFactory()
        val before = stage()
        if (before == Stage.DEFEATED_ANTI_SANTA && actions.has(ChristmasEnding.SECRET)) return finishWithSponsor()
        if (bot.overlays.has(DialogueInterface::class.java) && !drainDialogue()) return false
        if (stage() != before) return true
        if (before == Stage.EXPLORE_FACTORY && !BatteredJournal.hasRead(bot) && actions.has(BatteredJournal.ITEM)) {
            objective = "read Anti-Santa's journal"
            return handler.inventory.clickItem(1, BatteredJournal.ITEM) &&
                actions.await { BatteredJournal.hasRead(bot) } && handler.widgets.clickCloseInterface()
        }
        if (before == Stage.EXPLORE_FACTORY && actions.has(ChristmasEnding.SECRET)) {
            objective = "walk back through the factory gate"
            return click(AntiSantaGates.CLOSED_GATE, instance(gate)) &&
                actions.await { stage() != before }
        }
        val eastSide = ChristmasFactory.realTile(bot, bot.position).x > gate.x
        if (eastSide) {
            objective = "turn off the gearbox and recover the original secret"
            return click(GEARBOX, instance(gearbox)) && actions.await { actions.has(ChristmasEnding.SECRET) }
        }
        for ((index, spot) in ChristmasFactorySearch.hidingSpots.withIndex()) {
            if (stage() != before) return true
            val needJournal = before == Stage.EXPLORE_FACTORY && !BatteredJournal.hasRead(bot)
            if (actions.has(AntiSantaGates.FACTORY_KEY) && (!needJournal || index >= ChristmasFactorySearch.JOURNAL_SPOT_COUNT)) break
            objective = "search factory prop ${index + 1}"
            if (!click(spot.first, instance(spot.second)) ||
                !actions.await { stage() != before || bot.overlays.has(DialogueInterface::class.java) }) continue
            if (stage() != before) return true
            if (!drainDialogue()) return false
            if (needJournal && actions.has(BatteredJournal.ITEM)) return true
        }
        if (!actions.has(AntiSantaGates.FACTORY_KEY)) return false
        objective = "unlock and cross the factory gate"
        return click(AntiSantaGates.CLOSED_GATE, instance(gate)) &&
            actions.await { stage() != before || ChristmasFactory.realTile(bot, bot.position).x > gate.x }
    }

    private suspend fun finishWithSponsor(): Boolean {
        objective = "return the Christmas scroll to its sponsor"
        if (inFactory()) return leaveFactory()
        val id = if (ChristmasEnding.hasGivenOriginalToAggie(bot)) ChristmasEnding.FORGERY else ChristmasEnding.SECRET
        if (!actions.has(id) && !retrieveScroll(id)) {
            if (stage() == Stage.RETURN_SECRET_AFTER_ESCAPE && id == ChristmasEnding.SECRET) {
                return reachCellar() && click(TABLE, ChristmasFactory.cellarTable) && actions.await { actions.has(id) }
            }
            return false
        }
        return leaveCellar() && sponsorTalk()
    }

    private suspend fun sponsorTalk(): Boolean {
        val current = stage()
        val seasonal = ChristmasCrisis.isChristmasSeason()
        return talk(if (seasonal) ChristmasSanta.ID else ChristmasCrisis.DIANGO, if (seasonal) santa else diango,
            "Talk about Christmas Crisis.", "Give him the Christmas secret.", "Give him the forgery.") { stage() != current }
    }

    private suspend fun forgeSecret(): Boolean {
        objective = "take the original scroll and six silk to Aggie"
        if (inFactory()) return leaveFactory()
        if (!actions.has(ChristmasEnding.SECRET) && !withdraw(ChristmasEnding.SECRET, 1)) return false
        if (!stockSilk()) return false
        return talk(922, aggie, "Ask about making a forgery.") {
            ChristmasEnding.hasGivenOriginalToAggie(bot) && actions.has(ChristmasEnding.FORGERY)
        }
    }

    private suspend fun stockSilk(): Boolean {
        val missing = SILK_REQUIRED - bot.inventory.computeAmountForId(SILK)
        if (missing <= 0) return true
        if (bot.bank.computeAmountForId(SILK) >= missing) return withdraw(SILK, missing)
        if (!leaveCellar()) return false
        val shop = bot.world.shops.lookup("Thessalia's Fine Clothes.").orElse(null) ?: return false
        val coins = Currency.COINS.id
        val price = shop.computeBuyValue(SILK, missing).orElse(-1)
        if (price < 0) return false
        val shortfall = price - bot.inventory.computeAmountForId(coins)
        if (shortfall > 0 && !withdraw(coins, shortfall)) return false
        val overlay = handler.shop.travelToShop(shop, actions::live) ?: return false
        return try {
            repeat(missing) {
                val before = bot.inventory.computeAmountForId(SILK)
                val slot = overlay.shop.items.computeIndexForId(SILK)
                if (!handler.widgets.clickContainerAction(overlay.id, 3900, 2, slot, SILK) ||
                    !actions.await { actions.has(SILK, before + 1) }) return false
            }
            actions.has(SILK, SILK_REQUIRED)
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun emptyInventory(): Boolean {
        if (bot.inventory.size() == 0) return true
        if (!leaveCellar() || !openBank()) return false
        return try {
            for (id in bot.inventory.filterNotNull().map { it.id }.distinct()) {
                if (!handler.banking.depositAll(id)) return false
            }
            bot.inventory.size() == 0
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun retrieveScroll(id: Int): Boolean = withdraw(id, 1)

    private suspend fun withdraw(id: Int, quantity: Int): Boolean {
        if (bot.bank.computeAmountForId(id) < quantity || !leaveCellar() || !openBank()) return false
        val target = bot.inventory.computeAmountForId(id) + quantity
        return try {
            handler.banking.withdrawUnnoted(Item(id, quantity), actions::live) && actions.await { actions.has(id, target) }
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun openBank(): Boolean {
        if (bot.bank.isOpen) return true
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        return handler.banking.open(bank)
    }

    private suspend fun enterFactory(): Boolean =
        reachCellar() && click(TABLE, ChristmasFactory.cellarTable) && actions.await {
            inFactory() && !bot.isActionLocked
        }

    private suspend fun reachCellar(): Boolean {
        if (bot.position.isWithinDistance(cellarLadder, 20)) return true
        val hatch = Trapdoor.LUMBRIDGE_CASTLE_CELLAR
        if (!inKitchen()) {
            if (!descendCastle()) return false
            if (!bot.position.isWithinDistance(kitchenDoor, 8) && !actions.walk(kitchenDoor, 1)) return false
            if (!openKitchenDoor()) return false
        }
        if (actions.objectAt(hatch.open, trapdoor) == null &&
            (!click(hatch.closed ?: return false, trapdoor) ||
                !actions.await { actions.objectAt(hatch.open, trapdoor) != null })) return false
        return click(hatch.open, trapdoor) && actions.await { bot.position.isWithinDistance(cellarLadder, 20) }
    }

    private suspend fun leaveCellar(): Boolean {
        if (bot.position.isWithinDistance(cellarLadder, 20) &&
            (!click(LADDER, cellarLadder) || !actions.await { inKitchen() })) return false
        return !inKitchen() || openKitchenDoor() && actions.walk(kitchenDoor)
    }

    private fun inKitchen(): Boolean =
        bot.z == 0 && bot.x in 3205..3214 && bot.y in 3212..3217

    private suspend fun descendCastle(): Boolean {
        if (bot.x !in 3204..3217 || bot.y !in 3207..3226) return true
        if (bot.z == 2 &&
            (!click(1740, Position(3205, 3208, 2)) || !actions.await { bot.z == 1 })) return false
        return bot.z != 1 || click(1739, Position(3204, 3207, 1), 3) && actions.await { bot.z == 0 }
    }

    private suspend fun openKitchenDoor(): Boolean {
        val door = actions.objectAt(1530, kitchenDoor) ?: return true
        return handler.interactions.approachLocally(door, InteractionPolicy.STANDARD_SIZE) &&
            bot.output.sendObjectInteraction(1, door) &&
            actions.await { actions.objectAt(1530, kitchenDoor) == null }
    }

    private suspend fun leaveFactory(): Boolean {
        if (!inFactory()) return true
        if (!drainDialogue()) return false
        if (ChristmasFactory.realTile(bot, bot.position).x > gate.x) {
            return click(AntiSantaGates.CLOSED_GATE, instance(gate)) &&
                actions.await { ChristmasFactory.realTile(bot, bot.position).x <= gate.x }
        }
        return click(LADDER, instance(ChristmasFactory.ladder)) && actions.await { !inFactory() }
    }

    private suspend fun click(id: Int, tile: Position, option: Int = 1): Boolean {
        val objectAt = actions.objectAt(id, tile) ?: return false
        return if (inFactory() || bot.position.isWithinDistance(tile, 20)) {
            handler.interactions.approachLocally(objectAt, InteractionPolicy.STANDARD_SIZE) &&
                bot.output.sendObjectInteraction(option, objectAt)
        } else actions.click(id, tile, option)
    }

    private suspend fun talk(id: Int, tile: Position, vararg choices: String, done: () -> Boolean): Boolean {
        if (!inFactory()) {
            val route = handler.webWalk(tile, 5, attempts = 2, bank = BankAccess.NONE,
                fallback = false)
            if (!route.success) {
                bot.log("Christmas Crisis: ${route.message}")
                return false
            }
        }
        val npc = actions.npc(id, tile) ?: return false
        val reached = if (inFactory()) handler.interactions.approachLocally(npc, InteractionPolicy.STANDARD_SIZE)
        else handler.interactions.approach(npc, InteractionPolicy.STANDARD_SIZE,
            allowOutOfView = true, canContinue = actions::live)
        return reached &&
            bot.output.sendNpcInteraction(1, npc) && dialogue(*choices, done = done)
    }

    private suspend fun drainDialogue(): Boolean =
        dialogue { !bot.overlays.has(DialogueInterface::class.java) }

    private suspend fun dialogue(vararg choices: String, done: () -> Boolean): Boolean =
        withTimeoutOrNull(30_000) {
            while (actions.live()) {
                if (done()) return@withTimeoutOrNull true
                when (val page = bot.overlays.getOverlay(DialogueInterface::class.java)) {
                    is OptionDialogue -> {
                        val choice = choices.firstOrNull { it in page.options } ?: return@withTimeoutOrNull false
                        handler.widgets.clickDialogueOption(choice)
                    }
                    null -> Unit
                    else -> bot.output.sendContinueDialogue()
                }
                delay(610)
            }
            false
        } == true
}
