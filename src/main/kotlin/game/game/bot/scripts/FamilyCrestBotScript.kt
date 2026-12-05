package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.predef.*
import api.predef.ext.*
import com.google.gson.JsonObject
import engine.combat.prayer.CombatPrayer
import game.bot.scripts.skills.CraftJewelleryBotScript
import game.content.familyCrest.FamilyCrestQuest as Quest
import game.content.familyCrest.FitzharmonDialogue as Dialogue
import game.content.questRewards.FamilyCrest
import game.content.questRewards.FamilyCrest.Son
import game.skill.crafting.jewelleryMaking.GoldJewelleryInterface
import game.skill.mining.Ore
import game.skill.mining.Pickaxe
import game.skill.smithing.Smithing
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Restores the crest through native conversations, production, combat and item interactions.
 *
 * @author lare96
 */
class FamilyCrestBotScript(bot: Bot, private val data: CrestData = CrestData()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 35 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private const val GEM_TRADER = 540
        private const val RUBY = 1603
        private val dimintheis = Position(3279, 3404)
        private val caleb = Position(2819, 3451)
        private val avan = Position(3295, 3285)
        private val johnathon = Position(3279, 3503, 1)
        private val chronozon = Position(3087, 9935)
        private val mine = Position(2737, 9689)
        private val furnace = Position(2976, 3368)
        private val runeStock = mapOf(560 to 12, 556 to 48, 555 to 4, 557 to 4, 554 to 20)
        private val sons = mapOf(Son.CALEB to caleb, Son.AVAN to avan, Son.JOHNATHON to johnathon)
        private var Bot.familyCrestRetryAt by Attr.long().persist("family_crest_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            if (bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) || bot.overlays.hasWindow() ||
                bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.familyCrestRetryAt) return false
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE) return needsEnchanting(bot)
            return bot.mining.staticLevel >= 40 && bot.smithing.staticLevel >= 40 && bot.crafting.staticLevel >= 40 &&
                bot.magic.staticLevel >= 59 && (stage > 0 || bot.position.isWithinDistance(dimintheis, 48))
        }

        private fun needsEnchanting(bot: Bot) = !FamilyCrest.hasChosenEnchantment(bot) &&
            (bot.inventory.contains(FamilyCrest.STEEL_GAUNTLETS) || bot.bank.contains(FamilyCrest.STEEL_GAUNTLETS))

        fun preferredEnchantment(bot: Bot): Son {
            val preferences = bot.preferences
            val personality = bot.personality
            fun trained(skill: Int) = bot.skill(skill).staticLevel.toDouble()
            fun interest(skill: Int) = if (skill in preferences.skills) 12.0 + personality.intelligence * 12.0 else 0.0
            val cooking = trained(Skill.COOKING) + interest(Skill.COOKING) +
                (if (preferences.isSkiller) 15.0 else 0.0) + personality.kindness * 5.0
            val smithing = trained(Skill.SMITHING) + interest(Skill.SMITHING) +
                (if (preferences.isSkiller || preferences.isMerchant) 15.0 else 0.0) + personality.dexterity * 5.0
            val magic = trained(Skill.MAGIC) + interest(Skill.MAGIC) +
                (if (preferences.isPker || preferences.isCombatant) 30.0 else 0.0) + personality.confidence * 5.0
            return when {
                !preferences.isSkiller && magic >= maxOf(cooking, smithing) -> Son.JOHNATHON
                cooking >= smithing -> Son.CALEB
                else -> Son.AVAN
            }
        }
    }

    /**
     * Retains the attempt deadline across logout and normal scheduling interruptions.
     *
     * @author lare96
     */
    class CrestData : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS

        override fun load(data: JsonObject) {
            deadline = data.get("deadline")?.asLong ?: deadline
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse: Boolean
        get() = Quest.stage(bot) != Quest.JOHNATHON_CURED || !bot.position.isWithinDistance(chronozon, 12) ||
            bot.combat.lastCombatWith is Player
    override val ignoredLoot = Quest.parts.toSet()
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val done = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            while (live() && Quest.stage(bot) < Quest.COMPLETE) {
                val stage = Quest.stage(bot)
                bot.log("Family Crest: working on saved stage $stage.")
                if (!step(stage)) {
                    delay(1800)
                    if (live() && Quest.stage(bot) == stage && !step(stage)) return@withTimeoutOrNull false
                }
            }
            Quest.stage(bot) == Quest.COMPLETE && (!needsEnchanting(bot) || enchant())
        } == true
        if (!done && live()) {
            failure = "Could not proceed at ${bot.position}, quest stage ${Quest.stage(bot)}."
            bot.log("Family Crest: $failure")
            bot.familyCrestRetryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun step(stage: Int): Boolean {
        fun advanced() = Quest.stage(bot) > stage
        return when (stage) {
            0 -> talk(FamilyCrest.DIMINTHEIS, dimintheis, listOf(Dialogue.ASK_CREST, Dialogue.ACCEPT), done = ::advanced)
            Quest.STARTED -> talk(Son.CALEB.npc, caleb, listOf(Dialogue.ASK_CALEB, Dialogue.ACCEPT_FISH), done = ::advanced)
            Quest.CALEB_MET -> supplies(Quest.fish.associateWith { 1 }) &&
                talk(Son.CALEB.npc, caleb, listOf(Dialogue.GIVE_FISH), done = ::advanced)
            Quest.CALEB_PAID -> talk(Son.CALEB.npc, caleb, listOf(Dialogue.ASK_AVAN), done = ::advanced)
            Quest.AVAN_HINT -> talk(GEM_TRADER, Position(3288, 3212), listOf(Dialogue.TRADER_HINT), done = ::advanced)
            Quest.TRADER_MET -> talk(Son.AVAN.npc, avan, listOf(Dialogue.TRADER_HINT), done = ::advanced)
            Quest.AVAN_MET -> talk(Quest.BOOT, Position(2985, 9812), listOf(Dialogue.ASK_BOOT), done = ::advanced)
            Quest.BOOT_MET -> makeJewellery() && talk(Son.AVAN.npc, avan, listOf(Dialogue.GIVE_JEWELLERY), done = ::advanced)
            Quest.AVAN_PAID -> talk(Son.JOHNATHON.npc, johnathon, listOf(Dialogue.ASK_JOHNATHON), done = ::advanced)
            Quest.JOHNATHON_MET -> {
                val potion = antipoison() ?: return false
                talk(Son.JOHNATHON.npc, johnathon, item = potion, done = ::advanced)
            }
            Quest.JOHNATHON_CURED -> assemble() && handler.combat.fleeWilderness() &&
                talk(FamilyCrest.DIMINTHEIS, dimintheis, listOf(Dialogue.RETURN_CREST), done = ::advanced)
            else -> false
        }
    }

    private suspend fun makeJewellery(): Boolean {
        for (id in Quest.jewellery) if (!has(id) && bot.bank.contains(id) && !withdraw(id, 1)) return false
        val missing = Quest.jewellery.filterNot(::has)
        if (missing.isEmpty()) return true
        val recipes = missing.associateWith { CraftJewelleryBotScript.RECIPES.getValue(if (it == Quest.PERFECT_RING) 1641 else 1660) }
        if (!supplies(recipes.values.associate { it.mould to 1 } + (RUBY to missing.size))) return false
        val bars = missing.size
        if (amount(Quest.PERFECT_BAR) < bars && bot.bank.contains(Quest.PERFECT_BAR)) {
            if (!withdraw(Quest.PERFECT_BAR, bars)) return false
        }
        val ore = bars - amount(Quest.PERFECT_BAR)
        if (ore > 0) {
            if (amount(Ore.PERFECT_GOLD_ORE) < ore && bot.bank.contains(Ore.PERFECT_GOLD_ORE) &&
                !withdraw(Ore.PERFECT_GOLD_ORE, ore)) return false
            if (amount(Ore.PERFECT_GOLD_ORE) < ore && !mineGold(ore)) return false
        }
        val oven = bot.world.locator.findObjects(furnace, 0) { it.id in Smithing.FURNACE_OBJECTS }.firstOrNull()
            ?: return false
        if (ore > 0 && (!handler.inventory.useItem(Ore.PERFECT_GOLD_ORE).onObject(oven, ::live) ||
                !await(15_000) { amount(Quest.PERFECT_BAR) >= bars })) return false
        for ((id, recipe) in recipes) {
            if (!handler.inventory.useItem(Quest.PERFECT_BAR).onObject(oven, ::live) ||
                !await { bot.overlays.getOverlay(GoldJewelleryInterface::class.java)?.perfectGold == true } ||
                !bot.output.sendItemWidgetClick(1, recipe.index, recipe.widget, recipe.jewellery.id) || !await { has(id) }) {
                return false
            }
        }
        return true
    }

    private suspend fun mineGold(required: Int): Boolean {
        if (Pickaxe.computePickType(bot) == null) {
            val tool = Pickaxe.entries.filter { it.level <= bot.mining.staticLevel }
                .minByOrNull { it.speed } ?: return false
            val banked = Pickaxe.entries.firstOrNull { it.level <= bot.mining.staticLevel && bot.bank.contains(it.id) }
            if (!supplies(mapOf((banked ?: tool).id to 1))) return false
        }
        while (live() && amount(Ore.PERFECT_GOLD_ORE) < required) {
            val rock = bot.world.locator.findObjects(mine, 7) {
                val id = it.id
                Ore.GOLD.rocks.any { rock -> rock.first == id } && Ore.isPerfectGoldRock(it.position) &&
                    it.state == EntityState.ACTIVE
            }.minByOrNull { it.position.computeLongestDistance(mine) } ?: return false
            val before = amount(Ore.PERFECT_GOLD_ORE)
            if (!handler.interactions.interact(1, rock, ::live) || !await(45_000) {
                    amount(Ore.PERFECT_GOLD_ORE) > before || rock.state != EntityState.ACTIVE
                }) return false
        }
        return amount(Ore.PERFECT_GOLD_ORE) >= required
    }

    private suspend fun assemble(): Boolean {
        if (has(Quest.CREST) || withdraw(Quest.CREST, 1)) return true
        if (!part(Quest.CALEB_PART, Son.CALEB, caleb) || !part(Quest.AVAN_PART, Son.AVAN, avan)) return false
        if (!has(Quest.JOHNATHON_PART) && !withdraw(Quest.JOHNATHON_PART, 1) && !fightChronozon()) return false
        return handler.inventory.useItem(Quest.CALEB_PART).onItem(Quest.AVAN_PART) && await { has(Quest.CREST) }
    }

    private suspend fun part(id: Int, son: Son, at: Position): Boolean = has(id) || withdraw(id, 1) ||
        talk(son.npc, at, listOf(Dialogue.RECOVER)) { has(id) }

    private suspend fun fightChronozon(): Boolean {
        if (collectFragment()) return true
        if (bot.spellbook != Spellbook.REGULAR && !handler.combat.switchSpellbook(Spellbook.REGULAR)) return false
        if (!supplies(runeStock)) return false
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        val autoRetaliate = bot.combat.isAutoRetaliate
        val disabledReflex = bot.reflex.isDisableCombatReflex
        val meleeProtection = CombatPrayer.PROTECT_FROM_MELEE
        val canAddProtection = listOf(meleeProtection, CombatPrayer.PROTECT_FROM_MAGIC,
            CombatPrayer.PROTECT_FROM_MISSILES).none(bot.combat.prayers::isActive)
        bot.reflex.isDisableCombatReflex = true
        if (autoRetaliate) handler.widgets.clickAutoRetaliate(false)
        return try {
            if (!handler.webWalkTo(chronozon, radius = 3, attempts = 2, fallback = false)) return false
            if (canAddProtection && bot.prayer.staticLevel >= meleeProtection.level && bot.prayer.level > 0) {
                bot.combat.prayers.activateIfOff(meleeProtection)
            }
            repeat(32) {
                if (!live() || !eatIfNeeded()) return false
                if (collectFragment()) return true
                val demon = npc(Quest.CHRONOZON, chronozon)
                if (demon != null && demon.isAlive) {
                    val spell = Quest.blasts.firstOrNull { !Quest.landed(bot, it) } ?: Quest.blasts.last()
                    if (!bot.output.useSpellOnNpc(spell.def.id(), demon)) return false
                }
                delay(3000)
            }
            collectFragment()
        } finally {
            if ((bot.combat.target as? Npc)?.id == Quest.CHRONOZON) {
                bot.combat.target = null
            }
            if (autoRetaliate && live()) handler.widgets.clickAutoRetaliate(true)
            if (canAddProtection && bot.combat.prayers.isActive(meleeProtection)) {
                bot.combat.prayers.deactivate(meleeProtection, true)
            }
            bot.reflex.isDisableCombatReflex = disabledReflex
        }
    }

    private suspend fun eatIfNeeded(): Boolean {
        if (bot.health > minOf(36, bot.hitpoints.staticLevel - 8)) return true
        return handler.inventory.eatAnyFood()
    }

    private suspend fun collectFragment(): Boolean {
        if (has(Quest.JOHNATHON_PART)) return true
        val fragment = bot.world.locator.findItems(chronozon, 12) {
            it.id == Quest.JOHNATHON_PART && it.state == EntityState.ACTIVE && it.view.isViewableFor(bot)
        }.firstOrNull() ?: return false
        return handler.interactions.interact(1, fragment, ::live) && await { has(Quest.JOHNATHON_PART) }
    }

    private suspend fun enchant(): Boolean {
        val son = preferredEnchantment(bot)
        if (!has(FamilyCrest.STEEL_GAUNTLETS) && !withdraw(FamilyCrest.STEEL_GAUNTLETS, 1)) return false
        val speech = (son.ask + son.accept).toSet() + son.ask.joinToString(" ")
        return talk(son.npc, sons.getValue(son), listOf(son.accept), playerSpeech = speech) { has(son.gauntlets) }
    }

    private suspend fun antipoison(): Int? {
        Quest.antipoisons.firstOrNull(::has)?.let { return it }
        val id = Quest.antipoisons.firstOrNull(bot.bank::contains) ?: Quest.antipoisons.last()
        return id.takeIf { supplies(mapOf(it to 1)) }
    }

    private suspend fun talk(id: Int, at: Position, options: List<String> = emptyList(), item: Int? = null,
                             playerSpeech: Set<String> = emptySet(), done: () -> Boolean): Boolean {
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        val target = npc(id, at) ?: return false
        if (!handler.interactions.approach(target, InteractionPolicy.STANDARD_SIZE, timeout = 270.seconds,
                allowOutOfView = true, canContinue = ::live)) return false
        return BotNpcDialogues.respond(bot, target, options, allowed = ::live, completed = done,
            playerSpeech = playerSpeech, advanceSpeech = true) {
            if (item == null) handler.interactions.interactLocally(1, target, allowed = ::live)
            else handler.inventory.useItem(item).onNpc(target, ::live)
        } || await(5000, done)
    }

    private fun npc(id: Int, at: Position) = bot.world.locator.findNpcs(at, 12) {
        it.id == id && it.state == EntityState.ACTIVE
    }.minByOrNull { it.position.computeLongestDistance(at) }

    private suspend fun supplies(required: Map<Int, Int>): Boolean {
        for ((id, count) in required) {
            if (amount(id) < count && bot.bank.contains(id) && !withdraw(id, count)) return false
        }
        val missing = required.filter { (id, count) -> amount(id) < count }
        return missing.isEmpty() || handler.shop.obtainWantedItems(missing).containsAll(missing.keys)
    }

    private suspend fun withdraw(id: Int, required: Int): Boolean {
        val count = minOf(required - amount(id), bot.bank.computeAmountForId(id))
        if (count <= 0) return false
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank, allowed = ::live)) return false
        return try {
            handler.banking.withdrawUnnoted(Item(id, count), ::live)
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun await(timeout: Long = 7000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live() && !done()) delay(120)
        live() && done()
    } == true

    private fun amount(id: Int) = bot.inventory.computeAmountForId(id)
    private fun has(id: Int) = bot.inventory.contains(id)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
}
