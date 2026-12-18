package game.bot.scripts.quests

import api.bot.bank.BankFood
import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.totalItemAmount
import game.bot.scripts.skills.MorttonTempleActions
import game.content.mortton.FlamtaerTemple as Temple
import game.content.mortton.MorttonDialogue as Dialogue
import game.content.mortton.MorttonSerum as Serum
import game.content.mortton.PyreLogs
import game.content.mortton.ShadePyres
import game.content.mortton.ShadeRewards
import game.content.mortton.ShadesOfMortton as Quest
import game.player.book.BookInterface
import game.skill.firemaking.Firemaking
import game.skill.herblore.makePotion.FinishedPotion
import game.skill.herblore.makeUnfPotion.UnfPotion
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.MakeItemDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Investigates Mort'ton through the diary, the village and the ordinary temple and funeral interactions.
 *
 * @author lare96
 */
class ShadesOfMorttonBotScript(bot: Bot, private val data: MorttonData = MorttonData()) : BotScript(bot) {
    companion object {
        private val shelf = Position(3481, 3279)
        private val razmireTile = Position(3489, 3296)
        private val ulsquireTile = Position(3496, 3289)
        private val huntingGround = Position(3492, 3285)
        private val pyreApproach = Position(3495, 3270)
        private val logs = PyreLogs.NORMAL
        private const val REMAINS = ShadeRewards.LOAR_REMAINS
        private const val COINS = 995
        private val temporaryAndPermanent = Serum.temporary + Serum.permanent
        private var Bot.morttonRetryAt by Attr.long().persist("shades_of_mortton_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE || bot.state != EntityState.ACTIVE ||
                !ActionSafety.NON_COMBAT.allows(bot) || bot.controllers.primary.javaClass != PlayerController::class.java ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.morttonRetryAt) return false
            return stage > Quest.UNSTARTED || SubZone.MORTTON_SURFACE.area.contains(bot.position) &&
                bot.crafting.staticLevel >= Temple.CRAFTING_LEVEL && bot.herblore.staticLevel >= Serum.LEVEL &&
                bot.firemaking.staticLevel >= logs.level && bot.combatLevel >= 45 &&
                bot.totalItemAmount(Serum.ASHES) > 0 && bot.totalItemAmount(COINS) >= 100
        }
    }

    /**
     * Persists the attempt's deadline. The next action comes from the quest varp and actual inventory.
     *
     * @author lare96
     */
    class MorttonData : QuestAttemptData(22.minutes.inWholeMilliseconds)

    private val actions = QuestBotActions(bot)
    private val temple = MorttonTempleActions(bot)
    private var objective = "read Herbi Flax's diary"
    var failure: String? = null
        private set

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val reflex = bot.reflex.isDisableCombatReflex
        bot.reflex.isDisableCombatReflex = true
        try {
            withTimeoutOrNull((data.deadline - System.currentTimeMillis()).coerceAtLeast(1)) {
                var misses = 0
                while (actions.live() && stage() < Quest.COMPLETE) {
                    if (bot.healthPercent < 45 && !handler.inventory.eatAnyFood() && !restockFood()) {
                        objective = "recover enough health"
                        break
                    }
                    if (step()) misses = 0 else if (++misses >= 3) break
                    delay(700)
                }
            }
        } finally {
            bot.reflex.isDisableCombatReflex = reflex
        }
        if (stage() != Quest.COMPLETE) {
            failure = "Could not " + objective + " at " + bot.position + " (stage " + stage() + ")."
            bot.log("Shades of Mort'ton: " + failure)
            bot.morttonRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private suspend fun step(): Boolean = when (stage()) {
        Quest.UNSTARTED -> readDiary()
        Quest.READ_DIARY -> {
            objective = "brew Serum 207"
            brew()
        }
        Quest.MADE_SERUM -> {
            objective = "ask Razmire about the Loar Shades"
            visit(true, Dialogue.SHADOWS, Dialogue.ACCEPT) { stage() == Quest.HUNTING }
        }
        in Quest.HUNTING until Quest.FIVE_SHADES -> {
            objective = "defeat the next Loar Shade and collect its remains"
            hunt()
        }
        Quest.FIVE_SHADES -> {
            objective = "bring Razmire five Loar remains"
            if (!actions.has(REMAINS, 5)) hunt() else visit(true, Dialogue.SHOW_REMAINS) { stage() == Quest.HELPED_RAZMIRE }
        }
        Quest.HELPED_RAZMIRE -> {
            objective = "give Ulsquire a sample of the shade remains"
            visit(false) { stage() == Quest.HELPED_ULSQUIRE }
        }
        Quest.HELPED_ULSQUIRE -> {
            objective = "ask Ulsquire about Flamtaer"
            visit(false, Dialogue.TEMPLE) { stage() == Quest.LEARNED_ABOUT_TEMPLE }
        }
        in Quest.LEARNED_ABOUT_TEMPLE..Quest.CAN_LIGHT_ALTAR -> {
            objective = "repair Flamtaer and sanctify olive oil"
            blessOil()
        }
        Quest.BLESSED_OIL -> {
            objective = "prepare pyre logs"
            makeLogs()
        }
        Quest.MADE_PYRE_LOGS, Quest.LOADED_PYRE -> {
            objective = "cremate a Loar Shade"
            if (!actions.has(REMAINS) && ShadePyres.activePyre(bot)?.id != logs.readyObject) hunt() else cremate()
        }
        Quest.CREMATED -> {
            objective = "report the cremation to Ulsquire"
            visit(false) { stage() == Quest.COMPLETE }
        }
        else -> false
    }

    private suspend fun readDiary(): Boolean {
        objective = "read to the end of Herbi Flax's diary"
        if (!actions.has(Quest.DIARY)) {
            if (Quest.DIARY in bot.bank) {
                if (!carry(Quest.DIARY)) return false
            } else if (!actions.click(Quest.SHELF, shelf) || !actions.await { actions.has(Quest.DIARY) }) return false
        }
        if (bot.overlays.getOverlay(BookInterface::class.java) == null &&
            (!handler.inventory.clickItem(1, Quest.DIARY) ||
                !actions.await { bot.overlays.getOverlay(BookInterface::class.java) != null })) return false
        repeat(14) {
            if (stage() >= Quest.READ_DIARY) {
                return output.clickButton(BookInterface.CLOSE) &&
                    actions.await { bot.overlays.getOverlay(BookInterface::class.java) == null }
            }
            if (!output.clickButton(BookInterface.NEXT)) return false
            delay(700)
        }
        return false
    }

    private suspend fun brew(): Boolean {
        val recipe = FinishedPotion.SERUM_207
        if (!carry(recipe.secondary)) return false
        if (!carry(recipe.unf)) {
            val tarromin = UnfPotion.TARROMIN
            if (!carry(tarromin.herb) || !carry(UnfPotion.VIAL_OF_WATER) ||
                !mix(tarromin.herb, UnfPotion.VIAL_OF_WATER, tarromin.id)) return false
        }
        return mix(recipe.secondary, recipe.unf, recipe.id)
    }

    private suspend fun mix(first: Int, second: Int, result: Int): Boolean {
        val before = bot.inventory.computeAmountForId(result)
        if (!handler.inventory.useItem(first).onItem(second) ||
            !actions.await { bot.overlays.has(MakeItemDialogue::class.java) }) return false
        handler.widgets.clickMakeItem(0, 1)
        return actions.await { bot.inventory.computeAmountForId(result) > before }
    }

    private suspend fun visit(razmire: Boolean, vararg options: String, done: () -> Boolean): Boolean {
        val tile = if (razmire) razmireTile else ulsquireTile
        val afflicted = if (razmire) Quest.RAZMIRE_AFFLICTED else Quest.ULSQUIRE_AFFLICTED
        val speaker = if (razmire) Quest.RAZMIRE else Quest.ULSQUIRE
        if (!tile.isWithinDistance(bot.position, 24) && !actions.walk(tile, 4)) return false
        if (bot.overlays.has(DialogueInterface::class.java)) {
            if (!output.sendCloseInterface() || !actions.await { !bot.overlays.has(DialogueInterface::class.java) }) return false
        }
        if (!serumReady(razmire) && temporaryAndPermanent.none { actions.has(it) }) {
            if (temporaryAndPermanent.none { it in bot.bank && carry(it) } && !brew()) return false
        }
        val npc = actions.npc(afflicted, tile) ?: actions.npc(speaker, tile) ?: return false
        if (!handler.interactions.approach(npc, timeout = 35.seconds, allowOutOfView = true, canContinue = actions::live)) return false
        val dose = if (serumReady(razmire)) null else temporaryAndPermanent.firstOrNull { actions.has(it) }
            ?: return false
        return BotNpcDialogues.respond(bot, npc, options.toList(), timeout = 24.seconds, allowed = actions::live,
            completed = done, advanceSpeech = true, speakerId = speaker) {
            if (dose == null) output.sendNpcInteraction(1, npc)
            else handler.inventory.useItem(dose).onNpc(npc, actions::live)
        } || done()
    }

    private fun serumReady(razmire: Boolean) = Serum.cured(bot, razmire)

    private suspend fun hunt(): Boolean {
        val before = stage()
        val count = bot.inventory.computeAmountForId(REMAINS)
        val needRemains = count < if (before <= Quest.FIVE_SHADES) 5 else 1
        if (!huntingGround.isWithinDistance(bot.position, 12) && !actions.walk(huntingGround, 3)) return false
        if (needRemains && actions.loot(REMAINS, bot.position)) return true
        val shade = bot.world.locator.findNearestNpc(bot, 16) {
            it.baseId == Quest.LOAR_SHADOW && it.isAlive && it.combat.isAttackable &&
                (it.combat.target == null || it.combat.target === bot)
        } ?: return false
        if (!actions.clickNpc(shade, 3, InteractionPolicy.STANDARD_SIZE)) return false
        if (!waitForKill(shade)) return false
        if (needRemains) actions.loot(REMAINS, shade.position, wait = 8_000)
        return stage() > before || bot.inventory.computeAmountForId(REMAINS) > count
    }

    private suspend fun waitForKill(shade: Npc): Boolean = withTimeoutOrNull(65_000) {
        while (actions.live() && shade.isAlive && shade.state == EntityState.ACTIVE) {
            if (bot.healthPercent < 45 && !handler.inventory.eatAnyFood()) return@withTimeoutOrNull false
            delay(300)
        }
        !shade.isAlive
    } == true

    private suspend fun blessOil(): Boolean {
        if (!carry(Temple.HAMMER) && !carry(Temple.FLAMTAER_HAMMER) &&
            !buy(Dialogue.GENERAL_STORE, mapOf(Temple.HAMMER to 1))) return false
        if (!carry(Firemaking.TINDERBOX) && !buy(Dialogue.GENERAL_STORE, mapOf(Firemaking.TINDERBOX to 1))) return false
        if (!carry(Serum.OLIVE_OIL) && !buy(Dialogue.GENERAL_STORE, mapOf(Serum.OLIVE_OIL to 1))) return false
        if (!Temple.canWork(bot) && (Temple.repairPercent(bot.world) < 100 || Temple.sanctity(bot) < 10)) {
            if (!buy(Dialogue.BUILDERS_STORE, mapOf(Temple.PLANK to 2, Temple.LIMESTONE_BRICK to 2,
                    ShadeRewards.SWAMP_PASTE to 10))) return false
        }
        val flame = temple.prepareFlame(10, actions::live) ?: return false
        val before = bot.inventory.computeAmountForId(Serum.OLIVE_OIL)
        return handler.inventory.useItem(Serum.OLIVE_OIL).onObject(flame, actions::live) &&
            actions.await { bot.inventory.computeAmountForId(Serum.OLIVE_OIL) < before }
    }

    private suspend fun buy(name: String, wanted: Map<Int, Int>): Boolean {
        val shop = bot.world.shops.get(name)
        if (handler.shop.travelToShop(shop, actions::live) == null) return false
        return try {
            wanted.all { (id, count) ->
                val missing = count - bot.inventory.computeAmountForId(id)
                missing <= 0 || handler.shop.buyUpTo(shop, id, missing, bot.inventory.computeAmountForId(COINS)) &&
                    actions.has(id, count)
            }
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun makeLogs(): Boolean {
        var oil = Temple.sacredOils.take(3).firstOrNull { actions.has(it) }
        if (oil == null) {
            if (!blessOil()) return false
            oil = Temple.sacredOils.take(3).firstOrNull { actions.has(it) } ?: return false
        }
        if (!carry(logs.wood)) {
            val generalStore = bot.world.shops.get(Dialogue.GENERAL_STORE)
            if (!generalStore.items.contains(logs.wood) || !buy(Dialogue.GENERAL_STORE, mapOf(logs.wood to 1))) return false
        }
        val before = bot.inventory.computeAmountForId(logs.item)
        return handler.inventory.useItem(oil).onItem(logs.wood) &&
            actions.await { bot.inventory.computeAmountForId(logs.item) > before }
    }

    private suspend fun cremate(): Boolean {
        var pyre = ShadePyres.activePyre(bot)
        if (pyre == null) {
            if (!carry(logs.item) && !makeLogs()) return false
            if (!pyreApproach.isWithinDistance(bot.position, 10) && !actions.walk(pyreApproach, 2)) return false
            val empty = bot.world.locator.findNearestObject(bot, 12) { it.id == ShadePyres.EMPTY } ?: return false
            if (!handler.inventory.useItem(logs.item).onObject(empty, actions::live) ||
                !actions.await { ShadePyres.activePyre(bot) != null }) return false
            pyre = ShadePyres.activePyre(bot) ?: return false
        }
        val stand = ShadePyres.rewardPosition(pyre)
        if (pyre.id == logs.loadedObject) {
            if (!handler.inventory.useItem(REMAINS).onObject(pyre, actions::live) ||
                !actions.await { ShadePyres.activePyre(bot)?.id == logs.readyObject }) return false
        }
        val ready = ShadePyres.activePyre(bot) ?: return false
        if (!carry(Firemaking.TINDERBOX) || !handler.interactions.interact(1, ready) ||
            !actions.await { stage() == Quest.CREMATED }) return false
        collectOffering(stand)
        return true
    }

    private suspend fun collectOffering(stand: Position) {
        actions.await(4_000) { offering(stand) != null }
        offering(stand)?.let { handler.loot.pickup(it, actions::live) }
    }

    private fun offering(at: Position) = bot.world.locator.findItems(at, 0) {
        (it.id == COINS || it.id in ShadeRewards.keys) && handler.loot.canPickup(it)
    }.firstOrNull()

    private suspend fun restockFood(): Boolean {
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank, allowed = actions::live)) return false
        return try {
            BankFood.take(bot, 5, orAny = false)
            handler.inventory.eatAnyFood()
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun carry(item: Int): Boolean {
        if (actions.has(item)) return true
        if (item !in bot.bank) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank, allowed = actions::live)) return false
        return try {
            handler.banking.withdrawUnnoted(Item(item), actions::live) && actions.has(item)
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private fun stage() = Quest.stage(bot)
}
