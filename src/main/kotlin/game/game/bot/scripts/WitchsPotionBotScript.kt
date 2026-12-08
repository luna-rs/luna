package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotNpcDialogues
import api.bot.action.stockForms
import api.bot.action.stockIdFor
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import com.google.gson.JsonObject
import game.content.witchsPotion.HettyDialogue
import game.content.witchsPotion.WitchsPotion as Quest
import game.skill.cooking.cookFood.Cooking
import game.skill.cooking.cookFood.CookingInterface
import game.skill.cooking.cookFood.Food
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.TextDialogue
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Collects the four ingredients through ordinary gameplay and finishes Hetty's potion.
 *
 * @author lare96
 */
class WitchsPotionBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 10 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private const val COINS = 995
        private const val ONION_PLANT = 3366
        private const val RANGE = 9682
        private const val MAGIC_SHOP = "Betty's Magic Emporium."
        private const val FOOD_SHOP = "Food Store"

        private val ratCamp = Position(2957, 3204)
        private val onionField = Position(2950, 3251)
        private val range = Position(2970, 3209)
        private val rangeApproach = Position(2965, 3205)
        private var Bot.retryAt by Attr.long().persist("witchs_potion_bot_retry_at")

        private fun canFight(bot: Bot) = !bot.combat.weapon.isRanged && !bot.combat.magic.isCasting &&
            bot.combat.styleDef.exp.all { BotCombatActionHandler.mayGainExperience(bot, it) }

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE || bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.retryAt ||
                BotCombatActionHandler.limitExperience(bot, bot.skill(Skill.MAGIC), Quest.MAGIC_XP) < Quest.MAGIC_XP) return false
            if (stage == Quest.POTION_READY) return true
            if (stage == 0 && !bot.position.isWithinDistance(Quest.cauldron, 35)) return false
            return owned(bot, Quest.RATS_TAIL) || canFight(bot)
        }

        private fun owned(bot: Bot, id: Int) = bot.bank.contains(id) || stockForms(id).any { bot.inventory.contains(it) }
    }

    /**
     * Retains the attempt deadline when the script is restored after logout.
     *
     * @author lare96
     */
    class Data : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS

        override fun load(data: JsonObject) {
            deadline = data.get("deadline").asLong
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override fun allowsLoot(item: GroundItem) = item.id == Quest.RATS_TAIL && !has(item.id)
    override fun snapshot() = data

    var failure: String? = null
        private set
    private var objective = "speak to Hetty"

    override suspend fun run(): Boolean {
        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            while (live() && Quest.stage(bot) != Quest.COMPLETE) {
                val stage = Quest.stage(bot)
                if (step(stage)) continue
                delay(1_200)
                if (Quest.stage(bot) == stage && !step(stage)) return@withTimeoutOrNull false
            }
            Quest.stage(bot) == Quest.COMPLETE
        } == true
        if (!finished && live()) {
            failure = "Could not $objective at ${bot.position}, quest stage ${Quest.stage(bot)}."
            bot.log("Witch's Potion: $failure")
            bot.retryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun step(stage: Int): Boolean = when (stage) {
        0 -> talkToHetty(stage)
        Quest.STARTED -> prepareIngredients() && talkToHetty(stage)
        Quest.POTION_READY -> drink()
        else -> false
    }

    private suspend fun talkToHetty(stage: Int): Boolean {
        objective = if (stage == 0) "start the quest with Hetty" else "hand the ingredients to Hetty"
        if (!peaceful() || !handler.webWalkTo(Quest.cauldron, radius = 5, attempts = 2, fallback = false)) return false
        val hetty = bot.world.locator.findNpcs(Quest.cauldron, 10) { it.id == Quest.HETTY }.firstOrNull() ?: return false
        val responses = if (stage == 0) listOf(HettyDialogue.ASK, HettyDialogue.ACCEPT) else emptyList()
        return BotNpcDialogues.respond(bot, hetty, responses, timeout = 35.seconds,
            allowed = ::peaceful, advanceSpeech = true, completed = { Quest.stage(bot) > stage },
            playerSpeech = setOf(HettyDialogue.WHAT_DO_I_NEED, HettyDialogue.HAVE_INGREDIENTS, HettyDialogue.IS_IT_READY),
            textPages = setOf(HettyDialogue.BREWING)) {
            handler.interactions.interact(1, hetty, ::peaceful)
        }
    }

    private suspend fun prepareIngredients(): Boolean {
        if (Quest.hasIngredients(bot)) return true
        objective = "prepare inventory space and supplies"
        if (!prepareInventory()) return false
        objective = "collect a rat's tail"
        if (!has(Quest.RATS_TAIL) && !collectTail()) return false
        objective = "pick an onion"
        if (!has(Quest.ONION) && !pickOnion()) return false
        objective = "buy an eye of newt"
        if (!has(Quest.EYE_OF_NEWT) && !buy(MAGIC_SHOP, Quest.EYE_OF_NEWT)) return false
        objective = "prepare burnt meat"
        return has(Quest.BURNT_MEAT) || prepareMeat()
    }

    private suspend fun prepareInventory(): Boolean {
        val missing = Quest.ingredients.filterNot(::has)
        val take = missing.filter { owned(bot, it) }.map { Item(it) }.toMutableList()
        val meat = listOf(Cooking.COOKED_MEAT, Food.BEEF.raw, Food.RAT_MEAT.raw, Food.BEAR_MEAT.raw)
        val needsMeat = Quest.BURNT_MEAT in missing && !owned(bot, Quest.BURNT_MEAT)
        val availableMeat = if (needsMeat) meat.firstOrNull { owned(bot, it) } else null
        if (availableMeat != null && !has(availableMeat)) take += Item(availableMeat)

        val coinBudget = (if (Quest.EYE_OF_NEWT in missing && !owned(bot, Quest.EYE_OF_NEWT))
            price(MAGIC_SHOP, Quest.EYE_OF_NEWT) else 0) +
            (if (needsMeat && availableMeat == null) price(FOOD_SHOP, Food.BEEF.raw) else 0)
        val coinsNeeded = coinBudget - bot.inventory.computeAmountForId(COINS)
        if (coinsNeeded > 0) {
            if (bot.bank.computeAmountForId(COINS) < coinsNeeded) return false
            take += Item(COINS, coinsNeeded)
        }
        val slots = missing.size - (if (availableMeat != null && has(availableMeat)) 1 else 0) +
            (if (!has(COINS) && coinsNeeded > 0) 1 else 0)
        if (take.isEmpty() && bot.inventory.computeRemainingSize() >= slots) return true

        return withBank {
            val keep = (Quest.ingredients + COINS + listOfNotNull(availableMeat)).flatMap { stockForms(it).toList() }.toSet()
            for (item in bot.inventory.filterNotNull()) {
                if (bot.inventory.computeRemainingSize() >= slots) break
                if (item.id !in keep && !handler.banking.deposit(item)) return@withBank false
            }
            bot.inventory.computeRemainingSize() >= slots && take.all { withdraw(it) }
        }
    }

    private suspend fun withBank(action: suspend () -> Boolean): Boolean {
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank)) return false
        return try {
            action()
        } finally {
            if (bot.bank.isOpen) bot.overlays.closeWindows()
        }
    }

    private suspend fun withdraw(item: Item): Boolean {
        val note = carriedNote(item.id)
        return (note == null || handler.banking.deposit(Item(note))) &&
            handler.banking.withdrawUnnoted(item, ::peaceful)
    }

    private fun carriedNote(id: Int): Int? = stockForms(id).firstOrNull { it != id && has(it) }

    private suspend fun collectTail(): Boolean {
        if (!canFight(bot) || !handler.webWalkTo(ratCamp, radius = 5, attempts = 2, fallback = false)) return false
        return withTimeoutOrNull(55.seconds) {
            while (live() && !has(Quest.RATS_TAIL)) {
                val tail = bot.world.locator.findItems(bot, 15, true) {
                    it.id == Quest.RATS_TAIL && handler.loot.canPickup(it)
                }.firstOrNull()
                if (tail != null && handler.loot.pickup(tail, ::live)) break
                if (bot.healthPercent <= 40 && !handler.inventory.eatAnyFood()) return@withTimeoutOrNull false
                val rat = bot.world.locator.findNpcs(ratCamp, 10) {
                    it.id in Quest.rats && it.isAlive && (!it.combat.inCombat() || it.combat.target === bot)
                }.minByOrNull { it.position.computeLongestDistance(bot.position) }
                if (rat != null && bot.combat.target !== rat) {
                    handler.interactions.interactLocally(3, rat, timeout = 9.seconds) { live() && canFight(bot) }
                }
                delay(600)
            }
            has(Quest.RATS_TAIL)
        } == true
    }

    private suspend fun pickOnion(): Boolean {
        if (!handler.webWalkTo(onionField, radius = 4, attempts = 2, fallback = false)) return false
        return withTimeoutOrNull(20.seconds) {
            while (peaceful() && !has(Quest.ONION)) {
                val onion = bot.world.locator.findNearestObject(bot.position, 12) { it.id == ONION_PLANT }
                if (onion != null) handler.interactions.interact(2, onion, ::peaceful)
                delay(1_800)
            }
            has(Quest.ONION)
        } == true
    }

    private suspend fun prepareMeat(): Boolean {
        if (!has(Cooking.COOKED_MEAT)) {
            val raw = listOf(Food.BEEF, Food.RAT_MEAT, Food.BEAR_MEAT).firstOrNull { has(it.raw) }
                ?: if (buy(FOOD_SHOP, Food.BEEF.raw)) Food.BEEF else return false
            if (!cook(raw) { has(Quest.BURNT_MEAT) || has(Cooking.COOKED_MEAT) }) return false
        }
        if (has(Quest.BURNT_MEAT)) return true
        val source = approachRange() ?: return false
        return handler.inventory.useItem(Cooking.COOKED_MEAT).onObject(source, ::peaceful) &&
            await { has(Quest.BURNT_MEAT) }
    }

    private suspend fun approachRange() =
        if (handler.webWalkTo(rangeApproach, radius = 2, attempts = 2, fallback = false))
            bot.world.locator.findNearestObject(range, 1) { it.id == RANGE && it.position == range }
        else null

    private suspend fun cook(food: Food, done: () -> Boolean): Boolean {
        val source = approachRange() ?: return false
        if (!handler.inventory.useItem(food.raw).onObject(source, ::peaceful) ||
            !await { bot.overlays.getOverlay(CookingInterface::class.java)?.food == food }) return false
        return bot.output.clickButton(13720) && await(done)
    }

    private fun shop(name: String): Shop? = bot.world.shops.lookup(name).orElse(null)

    private fun price(name: String, item: Int): Int =
        shop(name)?.let { it.computeBuyValue(it.stockIdFor(item), 1).orElse(0) } ?: 0

    private suspend fun buy(name: String, item: Int): Boolean {
        if (!has(item) && !owned(bot, item)) {
            val shop = shop(name) ?: return false
            val window = handler.shop.travelToShop(shop, ::peaceful) ?: return false
            try {
                if (!handler.shop.buy1(shop.stockIdFor(item)).await()) return false
            } finally {
                if (bot.overlays.getOverlay(ShopInterface::class.java) === window) bot.overlays.closeWindows()
            }
        }
        return has(item) || owned(bot, item) && withBank { withdraw(Item(item)) }
    }

    private suspend fun drink(): Boolean {
        objective = "drink from Hetty's cauldron"
        if (!handler.webWalkTo(Quest.cauldron, radius = 5, attempts = 2, fallback = false)) return false
        val cauldron = bot.world.locator.findNearestObject(Quest.cauldron, 1) {
            it.id == Quest.CAULDRON && it.position == Quest.cauldron
        } ?: return false
        val previousReflex = bot.reflex.isDisableDialogueReflex
        bot.reflex.isDisableDialogueReflex = true
        return try {
            val previous = bot.overlays.getOverlay(DialogueInterface::class.java)
            val clicked = handler.interactions.interact(1, cauldron, ::peaceful)
            if (!clicked || !await {
                    Quest.stage(bot) == Quest.COMPLETE ||
                        (bot.overlays.getOverlay(DialogueInterface::class.java) as? TextDialogue)?.let {
                            it !== previous && it.text.firstOrNull()?.startsWith(Quest.DRINK_TEXT) == true
                        } == true
                }) return false
            if (Quest.stage(bot) != Quest.COMPLETE && !bot.output.sendContinueDialogue()) return false
            await { Quest.stage(bot) == Quest.COMPLETE }
        } finally {
            bot.reflex.isDisableDialogueReflex = previousReflex
        }
    }

    private suspend fun await(done: () -> Boolean): Boolean = withTimeoutOrNull(8.seconds) {
        while (live() && !done()) delay(100)
        done()
    } == true

    private fun has(id: Int) = bot.inventory.contains(id)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
    private fun peaceful() = live() && ActionSafety.NON_COMBAT.allows(bot)
}
