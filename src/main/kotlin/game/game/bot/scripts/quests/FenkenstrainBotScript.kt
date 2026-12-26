package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.bot.bank.BankFood
import api.bot.script.QuestBotScript
import api.predef.*
import api.predef.ext.*
import game.content.fenkenstrain.CastleDialogue as Story
import game.content.fenkenstrain.CastleObjects as Castle
import game.content.fenkenstrain.Fenkenstrain as Q
import game.content.natureSpirit.NatureSpirit
import game.content.priestInPeril.PriestInPeril
import game.skill.crafting.jewelleryMaking.SilverJewelleryInterface
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * Completes the castle job by interacting with the same actors, scenery and crafting interface as a player.
 *
 * @author lare96
 */
class FenkenstrainBotScript(bot: Bot, private val data: Attempt = Attempt()) : QuestBotScript(bot) {
    companion object {
        private val notice = Position(3493, 3485)
        private val doctor = Position(3551, 3550)
        private val gardener = Position(3551, 3561)
        private val memorial = Position(3578, 3527)
        private val gate = Position(3510, 9957)
        private val chest = Position(3500, 9967)
        private val shed = Position(3548, 3565)
        private val tower = Position(3548, 3551, 1)
        private val food = BankFood.Budget(minimumBiteHealing = 5, requiredHealing = 48)
        private var Bot.fenkenstrainRetryAt by Attr.long().persist("fenkenstrain_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Q.stage(bot)
            if (stage >= Q.COMPLETE || !Q.canStart(bot) || bot.state != EntityState.ACTIVE ||
                !ActionSafety.NON_COMBAT.allows(bot) || bot.controllers.primary.javaClass != PlayerController::class.java ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.fenkenstrainRetryAt) return false
            if (stage > 0) return true
            return bot.hitpoints.staticLevel >= 32 && bot.attack.staticLevel >= 30 && bot.strength.staticLevel >= 30 &&
                listOf(Q.SPADE, Q.NEEDLE, NatureSpirit.AMULET, 2347, 2355).all { PriestInPeril.owns(bot, it) } &&
                stock(bot, Q.WIRE) >= 3 && stock(bot, Q.THREAD) >= 5 && stock(bot, 995) >= 50 &&
                BankFood.availableHealing(BankFood.stock(bot.bank), food) + BankFood.carriedHealing(bot, food) >= 48
        }

        private fun stock(bot: Bot, item: Int) = bot.inventory.computeAmountForId(item).toLong() +
            bot.bank.computeAmountForId(item)
    }

    /**
     * Only the attempt deadline is script-specific. Quest progress survives a cancelled or expired attempt.
     *
     * @author lare96
     */
    class Attempt : QuestAttemptData(55.minutes.inWholeMilliseconds)

    private val actions = QuestBotActions(bot)
    override val questName = "Creature of Fenkenstrain"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 30.minutes
    override val startObjective = "read the notice in Canifis"
    override val keepsObjective = true
    override val minimumAttemptTime = 1.milliseconds
    override fun questStage() = Q.stage(bot)
    override fun questComplete() = questStage() >= Q.COMPLETE
    override fun snapshot() = data
    override fun setRetryAt(timestamp: Long) {
        bot.fenkenstrainRetryAt = timestamp
    }

    override suspend fun executeQuest(): Boolean {
        val disabled = bot.reflex.isDisableCombatReflex
        bot.reflex.isDisableCombatReflex = true
        try {
            var failures = 0
            while (actions.live() && !questComplete() && Q.canStart(bot)) {
                if (step()) failures = 0 else if (++failures == 3) break
                delay(650)
            }
            return questComplete()
        } finally {
            bot.reflex.isDisableCombatReflex = disabled
        }
    }

    private suspend fun step(): Boolean {
        if (bot.overlays.has(DialogueInterface::class.java)) {
            return output.sendCloseInterface() && actions.await { !bot.overlays.has(DialogueInterface::class.java) }
        }
        return when (questStage()) {
            0 -> actions.click(5164, notice) && actions.await { questStage() == Q.NOTICE }
            Q.NOTICE -> {
                objective = "apply for the servant's job"
                actions.talk(Q.DOCTOR, doctor, Story.APPLY, Story.CHARACTER, Story.SKILL, portrait = 1670) {
                    questStage() == Q.PARTS
                }
            }
            Q.PARTS -> assemble()
            Q.STITCH -> {
                objective = "bring the remaining sewing supplies"
                val amount = 5 - Q.threads(bot)
                if (!Q.has(bot, Q.NEEDLE_GIVEN) && !actions.has(Q.NEEDLE)) return fetch(Q.NEEDLE)
                if (amount > 0 && !actions.has(Q.THREAD, amount)) return fetch(Q.THREAD, amount)
                deliver()
            }
            Q.REPAIR -> conductor()
            Q.ALIVE, Q.TOWER -> {
                objective = "obtain the key and hear the creature's story"
                when {
                    !Q.has(bot, Q.TOWER_OPEN) && !actions.has(Q.TOWER_KEY) ->
                        obtainKey(Q.TOWER_KEY, Q.DOCTOR, doctor, 1670)
                    bot.z != 2 && !insideTower() -> clickUntil(5172, tower) { insideTower() }
                    bot.z == 1 -> clickUntil(1747, Position(3548, 3554, 1)) { bot.z == 2 }
                    else -> actions.talk(Q.MONSTER, Position(3547, 3555, 2), Story.HELP, portrait = 1673) {
                        questStage() == Q.STEAL
                    }
                }
            }
            Q.STEAL -> {
                objective = "pickpocket the Ring of Charos"
                if (bot.inventory.computeRemainingSize() == 0) return bankTools()
                if (bot.z == 2) return clickUntil(1746, Position(3548, 3554, 2)) { bot.z == 1 }
                if (insideTower()) return clickUntil(5172, tower) { !insideTower() }
                val npc = actions.npc(Q.DOCTOR, doctor) ?: return false
                actions.clickNpc(npc, 2, InteractionPolicy.STANDARD_SIZE) && actions.await { questComplete() }
            }
            else -> false
        }
    }

    private fun insideTower() = bot.z == 1 && bot.x in 3546..3550 && bot.y in 3552..3557

    private fun insideShed() = bot.z == 0 && bot.x in 3545..3547 && bot.y in 3562..3566

    private suspend fun deliver(): Boolean {
        val flags = Q.flags(bot)
        val current = questStage()
        return actions.talk(Q.DOCTOR, doctor, portrait = 1670) { Q.flags(bot) != flags || questStage() != current }
    }

    private suspend fun assemble(): Boolean {
        objective = "recover the missing body parts"
        if (bot.y in 9920..9983 && bot.x in 3456..3583) return cave()
        val banked = (Q.parts + listOf(Q.BRAIN, Q.EMPTY_HEAD, Q.STAR, 4187, 4188, Q.CAVERN_KEY)).firstOrNull {
            it in bot.bank && !actions.has(it) && when (it) {
                Q.BRAIN, Q.EMPTY_HEAD -> Q.needs(bot, Q.HEAD) && !actions.has(Q.HEAD)
                Q.STAR, 4187, 4188 -> !Q.has(bot, Q.MEMORIAL)
                Q.CAVERN_KEY -> !Q.has(bot, Q.CAVE_OPEN)
                else -> Q.needs(bot, it)
            }
        }
        if (banked != null) return fetch(banked)
        if (Q.parts.all { !Q.needs(bot, it) || actions.has(it) }) return deliver()
        if (bot.inventory.computeRemainingSize() < 5) {
            if (Q.parts.any { Q.needs(bot, it) && actions.has(it) }) return deliver()
            return BankFetch.makeRoom(bot, 6, setOf(Q.SPADE, NatureSpirit.AMULET, Q.BRAIN, Q.EMPTY_HEAD, 995,
                Q.STAR, 4187, 4188, Q.CAVERN_KEY), allowed = actions::live).fetched
        }
        if (!Q.has(bot, Q.CAVE_OPEN) && BankFood.carriedHealing(bot, food) < 12 ||
            !actions.has(Q.SPADE) || !NatureSpirit.ghostSpeak(bot) && !actions.has(NatureSpirit.AMULET) ||
            Q.needs(bot, Q.HEAD) && !actions.has(Q.HEAD) && !actions.has(Q.BRAIN) && !actions.has(995, 50)) {
            return BankFetch.fetch(bot, allowed = actions::live) {
                keep(Q.STAR, 4187, 4188, Q.BRAIN, Q.EMPTY_HEAD, Q.HEAD, 4194, 4195, 4196, Q.CAVERN_KEY)
                take(Q.SPADE)
                if (!NatureSpirit.ghostSpeak(bot)) take(NatureSpirit.AMULET)
                if (Q.needs(bot, Q.HEAD) && !actions.has(Q.HEAD) && !actions.has(Q.BRAIN)) take(995, 50)
                if (!Q.has(bot, Q.CAVE_OPEN)) healing(food)
                makeRoom()
            }.fetched
        }
        if (Q.needs(bot, Q.HEAD) && !actions.has(Q.HEAD)) {
            when {
                !actions.has(Q.BRAIN) -> return actions.talk(1042, Position(3493, 3471),
                    "What is in that jar?", Story.BUY, portrait = 1042,
                    playerSpeech = setOf("Hello there!")) { actions.has(Q.BRAIN) }
                actions.has(Q.EMPTY_HEAD) -> return join(Q.BRAIN, Q.EMPTY_HEAD, Q.HEAD)
                !NatureSpirit.ghostSpeak(bot) -> return handler.equipment.equip(NatureSpirit.AMULET)
                !Q.has(bot, Q.GARDENER_MET) -> return actions.talk(Q.GARDENER, gardener, Story.FOLLOW, portrait = 1675) {
                    Q.has(bot, Q.DIRECTIONS)
                }
                else -> return dig(Castle.graves.entries.first { it.value == Q.EMPTY_HEAD }.key, Q.EMPTY_HEAD)
            }
        }
        val missing = Castle.graves.filterValues { Q.needs(bot, it) && !actions.has(it) }
        if (missing.isEmpty()) return deliver()
        if (bot.position.isWithinDistance(Position(3504, 3571), 12)) {
            val grave = missing.entries.first()
            return dig(grave.key, grave.value)
        }
        if (Q.has(bot, Q.MEMORIAL)) return clickUntil(5167, memorial) { bot.y > 9900 }
        if (actions.has(Q.STAR)) return use(Q.STAR, 5167, memorial) { Q.has(bot, Q.MEMORIAL) }
        if (actions.has(4187) && actions.has(4188)) return join(4187, 4188, Q.STAR)
        val east = !actions.has(4187)
        val tile = if (east) Castle.east else Castle.west
        val choice = if (east) Story.EAST else Story.WEST
        return BotNpcDialogues.respondToText(bot, Story.BOOKS, listOf(choice), emptySet(),
            { actions.has(if (east) 4187 else 4188) }, actions::live) { actions.click(5166, tile) }
    }

    private suspend fun dig(tile: Position, part: Int) =
        clickUntil(if (part == Q.EMPTY_HEAD) 5169 else 5168, tile, 2) { actions.has(part) }

    private suspend fun cave(): Boolean {
        objective = "recover the cavern key and reach the mausoleum"
        if (!Q.has(bot, Q.CAVE_OPEN)) {
            if (actions.has(Q.CAVERN_KEY)) return clickUntil(5170, gate) { Q.has(bot, Q.CAVE_OPEN) && bot.x <= 3510 }
            if (Q.CAVERN_KEY in bot.bank) return clickUntil(1757, Position(3578, 9927)) { bot.y < 4000 }
            val area = Position(3529, 9968)
            if (!bot.position.isWithinDistance(area, 10)) return actions.walk(area, 6)
            if (actions.loot(Q.CAVERN_KEY, area)) return true
            if (BankFood.carriedHealing(bot, food) < 12) {
                return clickUntil(1757, Position(3578, 9927)) { bot.y < 4000 }
            }
            return actions.fight(Q.EXPERIMENT, area) { actions.has(Q.CAVERN_KEY) } &&
                actions.loot(Q.CAVERN_KEY, bot.position, wait = 8_000L)
        }
        if (bot.x > 3510) return clickUntil(5170, gate) { bot.x <= 3510 }
        if (!actions.has(Q.CAVERN_KEY)) {
            if (actions.objectAt(5162, chest) != null) {
                return clickUntil(5162, chest) { actions.objectAt(5163, chest) != null }
            }
            return clickUntil(5163, chest) { actions.has(Q.CAVERN_KEY) }
        }
        return clickUntil(1757, Position(3504, 9970)) { bot.y < 4000 }
    }

    private suspend fun conductor(): Boolean {
        objective = "cast a silver tip and mend the conductor"
        val stored = (listOf(Q.ROD, Q.MOULD, Q.SHED_KEY) + (4193 downTo Q.BRUSH) + Q.CANE)
            .firstOrNull { it in bot.bank && !actions.has(it) }
        if (stored != null) return fetch(stored, if (stored == Q.CANE) minOf(3, bot.bank.computeAmountForId(stored)) else 1)
        val brush = (Q.BRUSH..4193).firstOrNull { actions.has(it) }
        val required = if (brush == null) 3 else 4193 - brush
        if (insideShed() && (actions.has(Q.MOULD) || actions.has(Q.ROD) ||
                brush != null && (required == 0 || actions.has(Q.CANE, required)))) {
            return clickUntil(5174, shed) { !insideShed() }
        }
        if (!actions.has(2347) || !actions.has(Q.ROD) && (!actions.has(2355) ||
                !actions.has(Q.MOULD) && (required > 0 && !actions.has(Q.WIRE, required) ||
                    !Q.has(bot, Q.SHED_OPEN) && !NatureSpirit.ghostSpeak(bot) && !actions.has(NatureSpirit.AMULET)))) {
            return BankFetch.fetch(bot, allowed = actions::live) {
                keep(Q.SHED_KEY, Q.BRUSH, 4191, 4192, 4193, Q.CANE, Q.MOULD, Q.ROD)
                take(2347)
                if (!actions.has(Q.ROD)) {
                    take(2355)
                    if (!actions.has(Q.MOULD) && required > 0) take(Q.WIRE, required)
                    if (!Q.has(bot, Q.SHED_OPEN) && !NatureSpirit.ghostSpeak(bot)) take(NatureSpirit.AMULET)
                }
                makeRoom()
            }.fetched
        }
        return when {
            actions.has(Q.ROD) -> clickUntil(5176, Position(3548, 3536, 2)) { questStage() == Q.ALIVE }
            actions.has(Q.MOULD) -> cast()
            brush == 4193 -> use(4193, 5165, Position(3544, 3555, 1)) { actions.has(Q.MOULD) }
            !Q.has(bot, Q.SHED_OPEN) && !actions.has(Q.SHED_KEY) -> {
                if (!NatureSpirit.ghostSpeak(bot)) handler.equipment.equip(NatureSpirit.AMULET)
                else obtainKey(Q.SHED_KEY, Q.GARDENER, gardener, 1675, Story.KEY)
            }
            !insideShed() && (brush == null || !actions.has(Q.CANE, required)) ->
                clickUntil(5174, shed) { insideShed() }
            brush == null -> {
                val cupboard = Position(3546, 3563)
                if (actions.objectAt(5157, cupboard) != null) clickUntil(5157, cupboard, 2) { actions.has(Q.BRUSH) }
                else clickUntil(5156, cupboard) { actions.objectAt(5157, cupboard) != null }
            }
            !actions.has(Q.CANE, required) -> {
                val before = bot.inventory.computeAmountForId(Q.CANE)
                clickUntil(5158, Position(3551, 3564)) { actions.has(Q.CANE, before + 1) }
            }
            else -> join(Q.CANE, brush, brush + 1)
        }
    }

    private suspend fun cast(): Boolean {
        val at = Position(3226, 3255)
        if (!actions.walk(at, 3)) return false
        val furnace = bot.world.locator.findObjects(at, 5) { it.def().name == "Furnace" && "Smelt" in it.def().actions }
            .firstOrNull() ?: return false
        return handler.inventory.useItem(2355).onObject(furnace, actions::live) &&
            actions.await { SilverJewelleryInterface::class in bot.overlays } &&
            output.sendItemWidgetClick(1, 0, 15466, Q.ROD) && actions.await { actions.has(Q.ROD) }
    }

    private suspend fun obtainKey(key: Int, npc: Int, tile: Position, portrait: Int, vararg choices: String): Boolean =
        if (key in bot.bank) fetch(key)
        else actions.talk(npc, tile, *choices, portrait = portrait) { actions.has(key) }

    private suspend fun clickUntil(id: Int, tile: Position, option: Int = 1, done: () -> Boolean) =
        actions.click(id, tile, option) && actions.await { done() }

    private suspend fun use(item: Int, id: Int, tile: Position, done: () -> Boolean): Boolean {
        val target = actions.objectAt(id, tile) ?: return false
        return handler.inventory.useItem(item).onObject(target, actions::live) && actions.await { done() }
    }

    private suspend fun join(a: Int, b: Int, result: Int) =
        handler.inventory.useItem(a).onItem(b) && actions.await { actions.has(result) }

    private suspend fun fetch(id: Int, amount: Int = 1) =
        BankFetch.fetch(bot, allowed = actions::live) { take(id, amount) }.fetched

    private suspend fun bankTools() = BankFetch.makeRoom(bot, 1, allowed = actions::live).fetched
}
