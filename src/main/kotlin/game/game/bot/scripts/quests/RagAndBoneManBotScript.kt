package game.bot.scripts.quests

import api.combat.death.DeathHookHandler.deathItems
import io.luna.game.model.item.GroundItem
import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.bank.BankFetch
import api.bot.bank.BankFood
import api.bot.script.QuestBotScript
import game.content.ragAndBoneMan.Boiler
import game.content.ragAndBoneMan.RagAndBoneMan as Quest
import game.content.ragAndBoneMan.RagAndBoneMan.Bone
import game.obj.entrances.SwampCaveEntrance
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

/**
 * Collects the eight museum specimens using the same drops, shop and boiler as players.
 * Each decision starts with the saved deliveries, current pot, inventory and bank.
 *
 * @author lare96
 */
class RagAndBoneManBotScript(bot: Bot, private val data: QuestAttemptData = QuestAttemptData(60 * 60_000L)) :
    QuestBotScript(bot) {
    companion object {
        private var Bot.retryAt by Attr.long().persist("rag_and_bone_man_bot_retry_at")
        private const val COINS = 995
        private const val LANTERN = 4550
        private val oldMan = Position(3361, 3505)
        private val food = BankFood.Budget(minimumBiteHealing = 8, requiredHealing = 48)
        private val hunts = linkedMapOf(
            Bone.RAM to Position(3209, 3259),
            Bone.GOBLIN to Position(3197, 3250),
            Bone.RAT to Position(3195, 3207),
            Bone.FROG to Position(3159, 9554),
            Bone.MONKEY to Position(2879, 3161),
            Bone.BAT to Position(2752, 3396),
            Bone.UNICORN to Position(3286, 3349),
            Bone.BEAR to Position(3296, 3347)
        )

        private val questItems = hunts.keys.flatMap { it.items }.toSet()

        private fun owned(bot: Bot, id: Int) = bot.inventory.computeAmountForId(id) + bot.bank.computeAmountForId(id)

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.preferences.isSkiller ||
                bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.retryAt) return false
            if (stage > 0) return true
            return bot.position.computeLongestDistance(oldMan) < 100 && bot.combatLevel >= 60 &&
                bot.equipment[Equipment.WEAPON] != null && owned(bot, Boiler.LOGS) >= hunts.size &&
                owned(bot, COINS) >= 100 && owned(bot, LANTERN) > 0 &&
                (SwampCaveEntrance.canEnter(bot) || owned(bot, SwampCaveEntrance.ROPE) > 0) &&
                BankFood.plan(BankFood.stock(bot.inventory, bot.bank), food) != null
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    // QuestBotActions.fight handles eating and combat. Keep control through the death and pickup.
    override val allowsCombatResponse = false
    override fun allowsLoot(item: GroundItem) =
        item.id in questItems || item in bot.deathItems

    override fun snapshot() = data
    private val actions = QuestBotActions(bot)
    override val questName = "Rag and Bone Man"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 30.minutes
    override fun questStage() = Quest.stage(bot)
    override fun questComplete() = questStage() == Quest.COMPLETE
    override fun setRetryAt(timestamp: Long) {
        bot.retryAt = timestamp
    }

    override fun recordsFailure() = actions.live() && !questComplete()

    override suspend fun executeQuest(): Boolean {
        var failures = 0
        while (actions.live() && !questComplete() && failures < 3) {
            failures = if (step()) 0 else failures + 1
            delay(if (failures == 0) 600L else 2_000L)
        }
        return questComplete()
    }

    private fun count(id: Int) = bot.inventory.computeAmountForId(id)

    private suspend fun step(): Boolean {
        if (questStage() == 0) {
            objective = "accept the museum commission"
            return actions.talk(Quest.OLD_MAN, oldMan, Quest.ACCEPT) {
                questStage() > 0 && bot.overlays.getOverlay(DialogueInterface::class.java) == null
            }
        }
        val missing = hunts.keys.filterNot { it.delivered(bot) }
        if (missing.any { actions.has(it.clean) } && Boiler.state(bot) == Boiler.EMPTY &&
            missing.none { actions.has(it.raw) || actions.has(it.pot) }) {
            objective = "give the polished bones to the Odd Old Man"
            return actions.talk(Quest.OLD_MAN, oldMan, Quest.DELIVER) {
                missing.any { it.delivered(bot) } && bot.overlays.getOverlay(DialogueInterface::class.java) == null
            }
        }
        if (Boiler.state(bot) >= Boiler.LOADED) return boil()
        val next = missing.firstOrNull { !it.held(bot) }
        if (next != null) return hunt(next)
        val carry = missing.filterNot { actions.has(it.clean) }
        val need = mutableMapOf<Int, Int>()
        for (bone in carry) {
            if (bone.items.none { actions.has(it) }) {
                val banked = bone.items.lastOrNull { bot.bank.contains(it) } ?: return false
                need[banked] = 1
            }
        }
        val raw = carry.count { actions.has(it.raw) || need.containsKey(it.raw) }
        val pots = carry.count { !bot.bank.contains(it.clean) }
        if (pots > 0) {
            need[Boiler.TINDERBOX] = 1
            val wood = pots - if (Boiler.state(bot) == Boiler.WOOD) 1 else 0
            if (wood > 0) need[Boiler.LOGS] = wood
        }
        if (raw > 0) {
            if (!actions.has(Boiler.FILLED)) need[Boiler.POT] = 1
            val vinegar = raw - count(Boiler.FILLED).coerceAtMost(raw)
            if (vinegar > 0) need[Boiler.VINEGAR] = vinegar
        }
        if (need.any { !actions.has(it.key, it.value) } || bot.inventory.computeRemainingSize() < 2) {
            return prepare(need, missing)
        }
        val soaked = carry.firstOrNull { actions.has(it.pot) }
        if (soaked != null) return boil()
        val specimen = carry.firstOrNull { actions.has(it.raw) } ?: return false
        objective = "prepare ${specimen.label}"
        return if (actions.has(Boiler.FILLED)) {
            handler.inventory.useItem(specimen.raw).onItem(Boiler.FILLED) && actions.await { actions.has(specimen.pot) }
        } else {
            handler.inventory.useItem(Boiler.VINEGAR).onItem(Boiler.POT) && actions.await { actions.has(Boiler.FILLED) }
        }
    }

    private suspend fun prepare(wanted: Map<Int, Int>, missing: List<Bone>): Boolean {
        objective = "bank the collection and fetch cleaning supplies"
        val supplies = mutableMapOf<Int, Int>()
        for ((id, amount) in wanted) {
            val available = minOf(owned(bot, id), amount)
            if (available > 0) supplies[id] = available
            if (available < amount && id !in setOf(Boiler.TINDERBOX, Boiler.POT, Boiler.VINEGAR)) return false
        }
        val purchases = wanted.filter { (id, amount) -> owned(bot, id) < amount }
        if (purchases.isNotEmpty()) supplies[COINS] = minOf(owned(bot, COINS), 100)
        if (!BankFetch.fetch(bot, allowed = actions::live) {
                keep(supplies.keys + missing.map { it.clean } + Boiler.FILLED)
                bankRest()
                for ((id, amount) in supplies) take(id, amount)
            }.fetched) return false
        if (purchases.isEmpty()) return true
        val tools = purchases - Boiler.VINEGAR
        if (tools.isNotEmpty() && !buy("Lumbridge General Store", tools)) return false
        return Boiler.VINEGAR !in purchases || buy("Wine Shop", purchases.filterKeys { it == Boiler.VINEGAR })
    }

    private suspend fun buy(name: String, wanted: Map<Int, Int>): Boolean {
        val shop = bot.world.shops.get(name)
        if (handler.shop.travelToShop(shop, actions::live) == null) return false
        return try {
            wanted.all { (id, amount) ->
                val missing = amount - count(id)
                missing <= 0 || handler.shop.buyUpTo(shop, id, missing, count(COINS)) && actions.has(id, amount)
            }
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun hunt(bone: Bone): Boolean {
        objective = "hunt for ${bone.label}"
        val at = hunts.getValue(bone)
        val cave = bone == Bone.FROG
        val rope = cave && !SwampCaveEntrance.canEnter(bot)
        if (bot.inventory.computeRemainingSize() < 2 || BankFood.plan(BankFood.stock(bot.inventory), food) == null ||
            (cave && !actions.has(LANTERN)) || rope || (bone == Bone.MONKEY && !actions.has(COINS, 60))) {
            if (!BankFetch.fetch(bot, allowed = actions::live) {
                    keep(questItems + setOf(COINS, LANTERN, SwampCaveEntrance.ROPE))
                    bankRest()
                    healing(food)
                    if (cave) take(LANTERN)
                    if (rope) take(SwampCaveEntrance.ROPE)
                    if (bone == Bone.MONKEY) take(COINS, 60)
                }.fetched) return false
        }
        if (bot.inventory.computeRemainingSize() < 1 || !actions.walk(at, 6)) return false
        repeat(24) { attempt ->
            if (!actions.live()) return false
            if (actions.has(bone.raw) || actions.loot(bone.raw, at)) return true
            val targets = bot.world.locator.findNpcs(at, 10) {
                it.id in bone.sources && it.z == at.z && it.state == EntityState.ACTIVE && it.isAlive
            }.sortedBy { bot.position.computeLongestDistance(it.position) }
            if (targets.isEmpty()) {
                delay(1_200)
                return@repeat
            }

            // Try another nearby spawn if a wandering or contested target never engages.
            val target = targets[attempt % targets.size]
            withTimeoutOrNull(35_000L) {
                actions.fight(target) { actions.has(bone.raw) }
            }
            if (actions.has(bone.raw) || actions.loot(bone.raw, target.position, wait = 2_400L)) return true
        }
        return false
    }

    private suspend fun boil(): Boolean {
        objective = "clean a bone at the pot-boiler"
        val before = Boiler.state(bot)
        if (before == Boiler.BURNING) return actions.await(16_000L) { Boiler.state(bot) == Boiler.READY }
        if (before == Boiler.READY && bot.inventory.computeRemainingSize() < 2) {
            return BankFetch.makeRoom(bot, 2, questItems + Boiler.TINDERBOX, allowed = actions::live).fetched
        }
        if (before == Boiler.LOADED && !actions.has(Boiler.TINDERBOX)) {
            return prepare(mapOf(Boiler.TINDERBOX to 1), emptyList())
        }
        if (!actions.walk(oldMan, 1)) return false
        val boiler = actions.objectAt(Boiler.BASE, Boiler.site) ?: return false
        val item = when (before) {
            Boiler.EMPTY -> Boiler.LOGS
            Boiler.WOOD -> hunts.keys.firstOrNull { actions.has(it.pot) }?.pot ?: return false
            Boiler.LOADED -> Boiler.TINDERBOX
            Boiler.READY -> return actions.click(Boiler.BASE, Boiler.site) &&
                actions.await { Boiler.state(bot) == Boiler.EMPTY }
            else -> return false
        }
        return handler.inventory.useItem(item).onObject(boiler, actions::live) &&
            actions.await { Boiler.state(bot) != before }
    }
}
