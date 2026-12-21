package api.bot.boss

import api.attr.Attr
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotSupplyPurchase
import api.bot.action.BotSupplySources
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTradePurpose
import api.bot.bank.BankFetch
import api.bot.bank.BankFood
import api.bot.isRealBot
import api.predef.firemaking
import api.predef.ext.totalItemAmount
import engine.bot.gear.BotEquipmentPreferences
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import game.bot.scripts.GiantMoleTrip
import game.player.item.consume.food.Food
import game.skill.firemaking.Firemaking
import game.skill.firemaking.lightSource.LightSource
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.Weapon
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

/**
 * Sources the missing physical provisions for one Mole or KBD outing through ordinary purchases.
 * The combat script rechecks admission after shopping and keeps the same preparation across a trade pause.
 *
 * @author lare96
 */
internal class BossTripSupplies(private val bot: Bot) {
    companion object {
        const val CANDLE_LANTERN = 4531
        const val DRAGON_SHIELD = 1540
        private val RETRY = 20.minutes
        private val SHOPPING_TIME = 8.minutes
        private val meals = listOf(Food.PLAIN_PIZZA, Food.APPLE_PIE, Food.MEAT_PIZZA, Food.PINEAPPLE_PIZZA,
            Food.BASS, Food.TUNA, Food.LOBSTER, Food.SWORDFISH, Food.CHOCOLATE_BOMB, Food.SHARK,
            Food.SEA_TURTLE, Food.MANTA_RAY, Food.TUNA_POTATO).map { it.id }

        /**
         * The least defence of each piece to buy. Together they reach [BossReadiness.armourFloor].
         */
        private val MELEE_ARMOUR = mapOf(Equipment.CHEST to 55, Equipment.LEGS to 29, Equipment.HEAD to 16)
        private val RANGED_ARMOUR = mapOf(Equipment.CHEST to 30, Equipment.LEGS to 15)
        private val retryAt = Attr.map<BossTarget, Long>()

        fun supports(target: BossTarget): Boolean = target == BossTarget.MOLE || target == BossTarget.KBD

        fun mayStart(bot: Bot, target: BossTarget): Boolean = supports(target) && bot.isRealBot() && !bot.isTemporary &&
            System.currentTimeMillis() >= (bot.attributes()[retryAt.attr][target] ?: 0L) &&
            BotSupplyPurchase(bot, bot.actionHandler).safe()

        /**
         * Quotes the missing Mole travel tools within the normal boss shopping allowance.
         */
        fun canBuyMoleTools(bot: Bot): Boolean {
            if (!mayStart(bot, BossTarget.MOLE)) return false
            val coins = BotSupplyPurchase(bot, bot.actionHandler).coins()
            return MoleTravelSupplies.canPrepare(bot, shoppingAllowance(bot, coins))
        }

        private fun shoppingAllowance(bot: Bot, coins: Long): Long =
            (coins * BotTradeIntentions.budgetFraction(bot, BotTradePurpose.BUY)).toLong()
    }

    private val purchase = BotSupplyPurchase(bot, bot.actionHandler)
    private var deadline = 0L
    private var purseFloor = 0L
    private val attempts = mutableMapOf<Pair<Int, Boolean>, Int>()

    suspend fun prepare(target: BossTarget, group: Boolean, purpose: BotGearPurpose, allowed: () -> Boolean) {
        if (deadline == 0L) {
            if (!mayStart(bot, target)) return
            val now = System.currentTimeMillis()
            deadline = now + SHOPPING_TIME.inWholeMilliseconds
            val coins = purchase.coins()
            purseFloor = coins - shoppingAllowance(bot, coins)
            bot.attributes()[retryAt.attr][target] = now + RETRY.inWholeMilliseconds
        }
        fun shopping() = allowed() && purchase.safe() && System.currentTimeMillis() < deadline

        if (!shopping()) return
        val supplyIds = if (target == BossTarget.MOLE) listOf(GiantMoleTrip.SPADE, Firemaking.TINDERBOX) +
            LightSource.entries.flatMap { listOf(it.lit, it.unlit) } else listOf(DRAGON_SHIELD) + BossReadiness.poisonCures
        val notes = (meals + supplyIds).mapNotNull {
            ItemDefinition.ALL.get(it).orElse(null)?.notedId?.orElse(-1)?.takeIf { note -> note >= 0 }
        }.toSet()
        bankNotes(notes)
        if (target == BossTarget.MOLE) {
            prepareMoleTools(::shopping)
        } else {
            buyOne(listOf(DRAGON_SHIELD), ::shopping)
            if (!bot.status.isAntiPoison() && BossReadiness.poisonCures.none { bot.totalItemAmount(it) > 0 }) {
                buyOne(BossReadiness.poisonCures, ::shopping)
            }
        }
        if (!shopping()) return
        buyFood(BossFood.policy(target, group), ::shopping)
        if (shopping() && BossReadiness.loadout(bot, target, group, purpose) == null) {
            buyGear(target, group, purpose, ::shopping)
        }
        if (BossReadiness.ready(bot, target, group, purpose)) bot.attributes()[retryAt.attr].remove(target)
    }

    private suspend fun prepareMoleTools(allowed: () -> Boolean) {
        if (GiantMoleTrip.suppliesOwned(bot) || !allowed()) return
        val remaining = deadline - System.currentTimeMillis()
        if (withTimeoutOrNull(remaining) {
                MoleTravelSupplies.buyMissing(bot, purchase.coins() - purseFloor, allowed)
            } == true) return

        buyOne(listOf(GiantMoleTrip.SPADE), allowed)
        if (GiantMoleTrip.lightOwned(bot)) return
        val canLightOwned = LightSource.entries.any {
            !it.naked && it.brightness > 0 && bot.firemaking.level >= it.level && bot.totalItemAmount(it.unlit) > 0
        }
        if (canLightOwned) buyOne(listOf(Firemaking.TINDERBOX), allowed)
        if (!GiantMoleTrip.lightOwned(bot)) {
            buyOne(listOf(CANDLE_LANTERN) + LightSource.entries.filter { !it.naked && it.brightness > 0 }
                .map { it.lit }.filter { it != CANDLE_LANTERN }, allowed)
        }
    }

    private suspend fun buyOne(ids: List<Int>, allowed: () -> Boolean) {
        repeat(3) {
            if (!allowed() || ids.any { bot.totalItemAmount(it) > 0 }) return
            val quote = ids.asSequence().flatMap { quotes(it, 1).asSequence() }.minByOrNull { it.coins } ?: return
            buy(quote, allowed)
        }
    }

    private suspend fun buyFood(policy: BankFood.Budget, allowed: () -> Boolean) {
        repeat(4) {
            if (!allowed()) return
            val owned = BankFood.stock(bot.inventory, bot.bank)
            val currentHealing = BankFood.availableHealing(owned, policy)
            if (currentHealing >= policy.requiredHealing) return
            val options = meals.asSequence().flatMap { id ->
                val portion = BankFood.portion(id)?.takeIf { it.biteHealing >= policy.minimumBiteHealing }
                    ?: return@flatMap emptySequence()
                val amount = owned[id]?.coerceAtMost(20) ?: 0
                fun healing(units: Int) = BankFood.availableHealing(owned + (id to (amount + units)), policy)
                val minUseful = ((policy.requiredHealing - currentHealing + portion.healing - 1) / portion.healing)
                val target = (minUseful..20).firstOrNull { healing(it) >= policy.requiredHealing } ?: 20
                largestQuotes(id, target).asSequence().mapNotNull { quote ->
                    val after = healing(quote.item.amount)
                    Triple(quote, after >= policy.requiredHealing, after - currentHealing).takeIf { it.third > 0 }
                }
            }.minWithOrNull(
                compareByDescending<Triple<BotSupplyPurchase.Quote, Boolean, Int>> { it.second }
                    .thenBy { if (it.second) it.first.coins.toDouble() else it.first.coins.toDouble() / it.third }
                    .thenByDescending { it.third }.thenBy { it.first.item.id }) ?: return
            buy(options.first, allowed)
        }
    }

    /**
     * Buys the cheapest pieces that together meet [BossReadiness.gearReady], leaving out slots the bot owns one for.
     */
    private suspend fun buyGear(target: BossTarget, group: Boolean, purpose: BotGearPurpose, allowed: () -> Boolean) {
        val armour = when (purpose) {
            BotGearPurpose.MELEE -> MELEE_ARMOUR
            BotGearPurpose.RANGED -> RANGED_ARMOUR
            else -> mapOf(Equipment.CHEST to 0, Equipment.LEGS to 0)
        }
        for (slot in listOf(Equipment.WEAPON) + armour.keys) {
            if (!allowed()) return
            val options = BotGearSelector.ALL_GEAR.value[slot].filter { item ->
                item.def.value.meetsAllRequirements(bot) && BotEquipmentPreferences.supports(item, setOf(purpose)) &&
                    if (slot == Equipment.WEAPON) usableWeapon(item.id, target, purpose) &&
                        BossReadiness.weaponPower(bot, item.id, purpose) >= BossReadiness.weaponFloor(target, group)
                    else BossReadiness.armourDefence(listOf(item.id)) >= armour.getValue(slot)
            }.map { it.id }.distinct()
            buyOne(options, allowed)
        }
        if (purpose != BotGearPurpose.RANGED || !allowed()) return
        val weapons = BotGearSelector.ALL_GEAR.value[Equipment.WEAPON].filter {
            bot.totalItemAmount(it.id) > 0 && it.def.value.meetsAllRequirements(bot) && usableWeapon(it.id, target, purpose)
        }.mapTo(hashSetOf()) { it.id }
        val ammo = AmmoDefinition.ALL.values.asSequence().filter { definition -> definition.weapons.any { it in weapons } }
            .flatMap { it.ammo.asSequence() }.filter {
                EquipmentDefinition.ALL.get(it).map { def -> def.meetsAllRequirements(bot) }.orElse(false) &&
                    weapons.any { weapon -> BossReadiness.weaponPower(bot, weapon, purpose, it) >=
                        BossReadiness.weaponFloor(target, group) }
            }.distinct().toList()
        if (ammo.any { bot.totalItemAmount(it) >= 100 }) return
        val quote = ammo.flatMap { id -> quotes(id, 100 - bot.totalItemAmount(id)) }
            .minByOrNull { it.coins } ?: return
        buy(quote, allowed)
    }

    private fun usableWeapon(id: Int, target: BossTarget, purpose: BotGearPurpose): Boolean {
        val weapon = WeaponDefinition.ALL.get(id).orElse(null) ?: return false
        if (purpose == BotGearPurpose.MAGIC) return false // Native magic preparation handles staff and runes.
        if (target == BossTarget.KBD && BotGearSelector.ALL_GEAR_IDS.value[id]?.def?.value?.isTwoHanded == true) return false
        if (purpose == BotGearPurpose.RANGED && weapon.type !in setOf(Weapon.SHORTBOW, Weapon.LONGBOW, Weapon.CROSSBOW))
            return false
        if (purpose == BotGearPurpose.MELEE && weapon.type in setOf(Weapon.SHORTBOW, Weapon.LONGBOW, Weapon.CROSSBOW,
                Weapon.KNIFE, Weapon.DART, Weapon.JAVELIN, Weapon.THROWN_AXE)) return false
        return BotCombatActionHandler.allowedStyles(bot, weapon.typeDef.styles).isNotEmpty()
    }

    private suspend fun bankNotes(notes: Set<Int>) {
        if (bot.inventory.any { it != null && it.id in notes }) BankFetch.depositAll(bot)
    }

    private fun quote(id: Int, quantity: Int, alternate: Boolean): BotSupplyPurchase.Quote? {
        if (quantity < 1 || exhausted(id, alternate)) return null
        val offer = if (alternate) purchase.alternateQuote(id, quantity) else {
            BotSupplySources.reachableQuote(bot, id, quantity)?.takeIf { it.quantity == quantity }?.let {
                BotSupplyPurchase.Quote(Item(id, quantity), it.maximumUnitPrice, it.totalCoins + quantity, false)
            }
        }
        return offer?.takeIf { it.coins in 1..(purchase.coins() - purseFloor) }
    }

    private fun quotes(id: Int, quantity: Int): List<BotSupplyPurchase.Quote> =
        listOfNotNull(quote(id, quantity, false), quote(id, quantity, true))

    private fun largestQuotes(id: Int, maximum: Int): List<BotSupplyPurchase.Quote> =
        listOf(false, true).mapNotNull { alternate ->
            if (exhausted(id, alternate)) return@mapNotNull null
            var low = 1
            var high = maximum
            var best: BotSupplyPurchase.Quote? = null
            while (low <= high) {
                val quantity = (low + high) / 2
                val offer = quote(id, quantity, alternate)
                if (offer == null) high = quantity - 1
                else {
                    best = offer
                    low = quantity + 1
                }
            }
            best
        }

    private fun exhausted(id: Int, alternate: Boolean): Boolean = (attempts[id to alternate] ?: 0) >= 2

    private suspend fun buy(quote: BotSupplyPurchase.Quote, allowed: () -> Boolean) {
        val remaining = deadline - System.currentTimeMillis()
        if (remaining <= 0L || !allowed() || exhausted(quote.item.id, quote.alternate)) return
        attempts.merge(quote.item.id to quote.alternate, 1, Int::plus)
        withTimeoutOrNull(remaining) {
            purchase.buy(quote, allowed)
            val note = ItemDefinition.ALL.get(quote.item.id).map { it.notedId.orElse(-1) }.orElse(-1)
            if (allowed() && note >= 0) bankNotes(setOf(note))
        }
    }
}
