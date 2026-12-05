
package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotNpcDialogues
import api.bot.action.stockIdFor
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.webwalk.plan.BankAccess
import api.bot.zone.Zone
import com.google.gson.JsonObject
import game.content.biohazard.Biohazard as Quest
import game.content.biohazard.Biohazard.admittedAsDoctor
import game.content.biohazard.Biohazard.admittedAsPriest
import game.content.biohazard.Biohazard.openedCrateGate
import game.content.biohazard.Biohazard.searchedByGuard
import game.content.biohazard.BiohazardDialogue as Dialogue
import game.content.biohazard.BiohazardErrand
import game.content.plagueCity.PlagueCity
import game.obj.doors.MournerHeadquartersDoors
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Carries out Biohazard through the same dialogue, items, crossings and combat available to players.
 *
 * @author lare96
 */
class BiohazardBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 35 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private val elena = Position(2593, 3339)
        private val pigeonCages = Position(2618, 3324)
        private val tower = Position(2562, 3301)
        private val releaseTile = Position(2562, 3300)
        private val apple = Position(2549, 3332)
        private val headquarters = Position(2551, 3320)
        private val stairsUp = Position(2542, 3324)
        private val stairsDown = Position(2543, 3325, 1)
        private val sickRoomDoor = Position(2547, 3325, 1)
        private val mourner = Position(2551, 3324, 1)
        private val crateGate = Position(2551, 3326, 1)
        private val chemist = Position(2934, 3210)
        private val visitGuard = Position(3263, 3405)
        private val guardGate = Position(3264, 3405)
        private val guidor = Position(3285, 3381)
        private val lathas = Position(2578, 3293, 1)

        private var Bot.retryAt by Attr.long().persist("biohazard_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE || !Quest.rescuedElena(bot) || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.state != EntityState.ACTIVE || bot.overlays.hasWindow() ||
                bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.retryAt) return false
            if (stage == 0 && !bot.position.isWithinDistance(elena, 65)) return false
            return stage >= Quest.FOUND_DISTILLATOR || Quest.owns(bot, Quest.MOURNER_KEY) || canFight(bot)
        }

        private fun canFight(bot: Bot) = bot.skill(Skill.HITPOINTS).staticLevel >= 15 &&
            bot.skill(Skill.ATTACK).staticLevel >= 15 && !bot.combat.weapon.isRanged &&
            !bot.combat.magic.isCasting && bot.combat.styleDef.exp.all { BotCombatActionHandler.mayGainExperience(bot, it) }
    }

    /**
     * Retains the attempt's time budget across logout.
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
    override val ignoredLoot = setOf(Quest.DISTILLATOR, Quest.BIRD_FEED, Quest.DOCTORS_GOWN, Quest.MOURNER_KEY,
        Quest.PIGEONS, Quest.EMPTY_CAGE, Quest.SAMPLE, Quest.TOUCH_PAPER) + Quest.vials.keys

    var failure: String? = null
        private set

    private var objective = "speak to Elena"

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val done = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            while (live() && stage() < Quest.COMPLETE) {
                val before = stage()
                bot.log("Biohazard: working on saved stage $before.")
                if (step(before)) continue
                delay(1200)
                if (!live() || stage() == before && !step(before)) return@withTimeoutOrNull false
            }
            stage() == Quest.COMPLETE
        } == true
        if (!done && live()) {
            failure = "Could not $objective at ${bot.position}, quest stage ${stage()}."
            bot.log("Biohazard: $failure")
            bot.retryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun step(before: Int): Boolean {
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        return when (before) {
            0 -> {
                objective = "start the quest with Elena"
                Quest.rescuedElena(bot) && elena(listOf(Dialogue.ACCEPT)) { stage() > before }
            }
            Quest.STARTED -> {
                objective = "speak to Jerico"
                talk(Quest.JERICO, Quest.feedCupboard) { stage() > before }
            }
            Quest.SPOKE_TO_JERICO -> {
                objective = "put Jerico's bird feed on the watchtower"
                (has(Quest.BIRD_FEED) || withdraw(Quest.BIRD_FEED) || cupboard(Quest.FEED_CUPBOARD,
                    Quest.OPEN_FEED_CUPBOARD, Quest.feedCupboard, Quest.BIRD_FEED)) &&
                    collectPigeons() && use(Quest.BIRD_FEED, Quest.TOWER, tower) { stage() > before }
            }
            Quest.FED_TOWER -> {
                objective = "release the pigeons beside the watchtower"
                collectPigeons() && walk(releaseTile) && handler.inventory.clickItem(1, Quest.PIGEONS) &&
                    await { stage() > before }
            }
            Quest.RELEASED_PIGEONS -> {
                objective = "cross the wall with Omart"
                talk(Quest.OMART, Quest.eastWall, listOf(Dialogue.CROSS)) { stage() > before }
            }
            Quest.CROSSED_WALL -> {
                objective = "spoil the mourners' stew"
                (has(Quest.ROTTEN_APPLE) || withdraw(Quest.ROTTEN_APPLE) || collect(Quest.ROTTEN_APPLE, apple, 14)) &&
                    use(Quest.ROTTEN_APPLE, Quest.STEW, Quest.stew) { stage() > before }
            }
            Quest.SPOILED_STEW -> retrieveDistillator()
            Quest.FOUND_DISTILLATOR -> {
                objective = "return the distillator to Elena"
                (has(Quest.DISTILLATOR) || withdraw(Quest.DISTILLATOR) ||
                    reachSickRoom() && enterCrateRoom() && click(Quest.CRATE, Quest.crate) { has(Quest.DISTILLATOR) }) &&
                    returnOverWall() && elena { stage() > before }
            }
            Quest.DELIVERED_DISTILLATOR -> obtainTouchPaper()
            Quest.SPOKE_TO_CHEMIST -> deliverToGuidor()
            Quest.FOUND_SECRET -> {
                objective = "report Guidor's findings to Elena"
                leaveGuidor() && elena { stage() > before }
            }
            Quest.TOLD_ELENA -> {
                objective = "confront King Lathas"
                talk(Quest.LATHAS, lathas, listOf(Dialogue.EXPLAIN), speech = setOf(
                    "Guidor has proved that the plague is a hoax.", "How do you know so much about Tyras?")) {
                    stage() == Quest.COMPLETE
                }
            }
            else -> false
        }
    }

    private suspend fun retrieveDistillator(): Boolean {
        objective = "obtain a doctor's gown"
        if (!Quest.wearingDoctorGown(bot)) {
            if (!has(Quest.DOCTORS_GOWN) && !withdraw(Quest.DOCTORS_GOWN) &&
                !cupboard(Quest.GOWN_CUPBOARD, Quest.OPEN_GOWN_CUPBOARD, Quest.gownCupboard, Quest.DOCTORS_GOWN)) return false
            if (!handler.equipment.equip(Quest.DOCTORS_GOWN)) return false
        }
        objective = "enter the headquarters in disguise"
        if (!bot.admittedAsDoctor && (!walk(headquarters) ||
                !click(MournerHeadquartersDoors.ID, headquarters) { bot.admittedAsDoctor })) return false
        objective = "recover the key from the sick mourner"
        if (!has(Quest.MOURNER_KEY) && !withdraw(Quest.MOURNER_KEY) &&
            (!reachSickRoom() || !fightMourner())) return false
        objective = "open the key gate and search the crate"
        return reachSickRoom() && enterCrateRoom() && click(Quest.CRATE, Quest.crate) {
            stage() == Quest.FOUND_DISTILLATOR
        }
    }

    private suspend fun reachSickRoom(): Boolean {
        if (bot.position.z != stairsDown.z && !click(1738, stairsUp) { bot.position.z == stairsDown.z }) return false
        if (bot.x >= sickRoomDoor.x) return true
        return walk(sickRoomDoor.translate(-1, 0)) && click(2034, sickRoomDoor) { bot.x == sickRoomDoor.x }
    }

    private suspend fun enterCrateRoom(): Boolean {
        val inside = crateGate.translate(1, 0)
        if (bot.x >= inside.x && bot.openedCrateGate) return true
        if (bot.x >= inside.x && !leaveCrateRoom()) return false
        if (!walk(crateGate)) return false
        return if (bot.openedCrateGate) click(2058, crateGate) { bot.position == inside }
               else use(Quest.MOURNER_KEY, 2058, crateGate) { bot.openedCrateGate && bot.position == inside }
    }

    private suspend fun leaveCrateRoom(): Boolean =
        bot.x <= crateGate.x || walk(crateGate.translate(1, 0)) &&
            click(2058, crateGate) { bot.position == crateGate }

    private suspend fun leaveSickRoom(): Boolean {
        if (bot.position.z != stairsDown.z || bot.x !in 2542..2556 || bot.y !in 3323..3328) return true
        if (!leaveCrateRoom()) return false
        if (bot.x >= sickRoomDoor.x && (!walk(sickRoomDoor) ||
            !click(2034, sickRoomDoor) { bot.x == sickRoomDoor.x - 1 })) return false
        return click(1740, stairsDown) { bot.position.z == stairsUp.z }
    }

    private suspend fun fightMourner(): Boolean {
        if (!canFight(bot)) return false
        val target = npc(Quest.SICK_MOURNER, mourner) ?: return false
        if (!approach(target)) return false
        if (bot.combat.lastCombatWith !== target) {
            BotNpcDialogues.respond(bot, target, listOf(Dialogue.HOLD_BREATH), timeout = 16.seconds,
                allowed = ::live, completed = { target.combat.target === bot || has(Quest.MOURNER_KEY) },
                advanceSpeech = true) { handler.interactions.interactLocally(1, target, allowed = ::live) }
        }
        if (has(Quest.MOURNER_KEY)) return true
        if (!handler.interactions.interactLocally(3, target, allowed = ::live)) return false
        return withTimeoutOrNull(90_000) {
            while (live() && !has(Quest.MOURNER_KEY) && target.state == EntityState.ACTIVE) {
                if (bot.health <= maxOf(5, bot.skill(Skill.HITPOINTS).staticLevel / 2)) {
                    if (!handler.inventory.eatAnyFood() && bot.health <= 4) return@withTimeoutOrNull false
                }
                delay(600)
            }
            await { has(Quest.MOURNER_KEY) }
        } == true
    }

    private suspend fun returnOverWall(): Boolean =
        leaveSickRoom() && (bot.x !in 2498..2556 || bot.y !in 3264..3347 ||
            talk(Quest.KILRON, Quest.westWall, listOf(Dialogue.CROSS)) { bot.position == Quest.eastWall })

    private suspend fun obtainTouchPaper(): Boolean {
        objective = "bring the sample to the chemist and ask about Guidor"
        if (!ensureSamples(listOf(Quest.SAMPLE))) return false
        if (bot.x < 2740 && !walk(Zone.CATHERBY.anchor, 2)) return false
        return talk(Quest.CHEMIST, chemist, listOf(Dialogue.FRIEND, Dialogue.GUIDOR)) {
            stage() == Quest.SPOKE_TO_CHEMIST
        }
    }

    private suspend fun deliverToGuidor(): Boolean {
        objective = "recover the sample and touch paper"
        val errands = BiohazardErrand.entries
        if (inGuidorRoom() && bot.admittedAsPriest && has(Quest.SAMPLE) && has(Quest.TOUCH_PAPER) &&
            errands.all { has(it.vial) }) return interviewGuidor()
        if (!leaveGuidor()) return false
        val needDispatch = !bot.searchedByGuard || errands.any { !it.carrying(bot) && !has(it.vial) }
        if (needDispatch) {
            val needed = errands.filterNot { it.carrying(bot) }
            if (!ensureSamples(needed.map { it.vial } + Quest.SAMPLE) || !ensureTouchPaper()) return false
            if (bot.x < 2740 && !walk(Zone.CATHERBY.anchor, 2)) return false
            objective = "give each vial to its delivery partner"
            for (errand in needed) {
                if (!talk(errand.sender, errand.start, listOf(Dialogue.vialOption(errand.vial)),
                        speech = setOf("Could you take a vial to Varrock for me?")) { errand.carrying(bot) }) return false
            }
            objective = "pass the Varrock guard's search"
            if (bot.x < 3090 && !walk(Zone.DRAYNOR.anchor, 3)) return false
            if (!walk(visitGuard) || !click(2050, guardGate) { bot.position == guardGate && bot.searchedByGuard }) return false
        }
        objective = "collect the vials at the Dancing Donkey Inn"
        for (errand in errands.filter { it.carrying(bot) }) {
            if (!talk(errand.receiver, errand.end, speech = setOf("How was your journey?")) { !errand.carrying(bot) }) return false
        }
        if (errands.any { !has(it.vial) }) return true
        if (!ensureSamples(listOf(Quest.SAMPLE)) || !ensureTouchPaper()) return false
        objective = "get the priest disguise and visit Guidor"
        if (!equipPriestGown(Quest.PRIEST_TOP) || !equipPriestGown(Quest.PRIEST_BOTTOM)) return false
        if (!walk(Quest.guidorDoor) || !click(Quest.GUIDOR_DOOR, Quest.guidorDoor) {
                bot.admittedAsPriest && inGuidorRoom()
            }) return false
        return interviewGuidor()
    }

    private suspend fun interviewGuidor(): Boolean {
        objective = "have Guidor test the samples"
        return talk(Quest.GUIDOR, guidor, listOf(Dialogue.HELP), local = true) { stage() == Quest.FOUND_SECRET }
    }

    private suspend fun equipPriestGown(id: Int): Boolean {
        if (bot.equipment.contains(id)) return true
        if (!has(id) && !withdraw(id)) {
            val shop = bot.world.shops.lookup("Fancy Clothes Store").orElse(null) ?: return false
            val stock = shop.stockIdFor(id)
            if (!has(stock)) {
                val window = handler.shop.travelToShop(shop, ::live) ?: return false
                try {
                    if (!handler.shop.buy1(stock).await()) return false
                } finally {
                    if (bot.overlays.getOverlay(ShopInterface::class.java) === window) bot.overlays.closeWindows()
                }
            }
            if (stock != id && !withdraw(id, stock)) return false
        }
        return handler.equipment.equip(id)
    }

    private suspend fun leaveGuidor(): Boolean {
        if (!inGuidorRoom()) return true
        return walk(Quest.guidorDoor.translate(1, 0)) && click(Quest.GUIDOR_DOOR, Quest.guidorDoor) {
            !inGuidorRoom()
        }
    }

    private fun inGuidorRoom() = bot.position.z == 0 && bot.x in 3283..3286 && bot.y in 3380..3384

    private suspend fun ensureSamples(ids: List<Int>): Boolean {
        val missing = ids.filterNot(::has)
        for (id in missing.filter(bot.bank::contains)) {
            if (!withdraw(id)) return false
        }
        return ids.all(::has) || elena(listOf(Dialogue.REPLACE)) { ids.all(::has) }
    }

    private suspend fun ensureTouchPaper() = has(Quest.TOUCH_PAPER) || withdraw(Quest.TOUCH_PAPER) ||
        talk(Quest.CHEMIST, chemist, listOf("Yes, please.")) { has(Quest.TOUCH_PAPER) }

    private suspend fun elena(options: List<String> = emptyList(), done: () -> Boolean): Boolean =
        talk(PlagueCity.ELENA_HOME, elena, options, speaker = PlagueCity.ELENA_HOME_PORTRAIT,
            speech = setOf("There is no plague. Someone has been lying to us."), done = done)

    private suspend fun talk(id: Int, at: Position, options: List<String> = emptyList(), speaker: Int = id,
                             speech: Set<String> = emptySet(), local: Boolean = false, done: () -> Boolean): Boolean {
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        val target = npc(id, at) ?: return false
        if (!local && !approach(target)) return false
        return BotNpcDialogues.respond(bot, target, options, allowed = ::live, completed = done, playerSpeech = speech,
            advanceSpeech = true, speakerId = speaker, timeout = 35.seconds) {
            handler.interactions.interactLocally(1, target, allowed = ::live)
        } || await(4_000, done)
    }

    private fun npc(id: Int, at: Position): Npc? = bot.world.locator.findNpcs(at, 12) {
        it.id == id && it.position.z == at.z && it.isAlive && it.state == EntityState.ACTIVE
    }.minByOrNull { it.position.computeLongestDistance(at) }

    private suspend fun approach(npc: Npc) = handler.interactions.approach(npc, timeout = 420.seconds,
        allowOutOfView = true, canContinue = ::live)

    private suspend fun collectPigeons() = has(Quest.PIGEONS) || withdraw(Quest.PIGEONS) ||
        collect(Quest.PIGEONS, pigeonCages, 1)

    private suspend fun cupboard(closed: Int, open: Int, at: Position, item: Int): Boolean {
        if (objectAt(open, at) == null && !click(closed, at) { objectAt(open, at) != null }) return false
        return click(open, at) { has(item) }
    }

    private suspend fun click(id: Int, at: Position, done: () -> Boolean): Boolean {
        val obj = objectAt(id, at) ?: return false
        return handler.interactions.interact(1, obj, ::live) && await { done() && !bot.isLocked }
    }

    private suspend fun use(item: Int, id: Int, at: Position, done: () -> Boolean): Boolean {
        val obj = objectAt(id, at) ?: return false
        return handler.inventory.useItem(item).onObject(obj, ::live) && await(done = done)
    }

    private fun objectAt(id: Int, at: Position): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    private suspend fun withdraw(id: Int, note: Int? = null): Boolean {
        if (!bot.bank.contains(id) && (note == null || !has(note))) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank)) return false
        return try {
            (note == null || handler.banking.deposit(Item(note))) && handler.banking.withdrawUnnoted(Item(id), ::live)
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun collect(id: Int, at: Position, radius: Int): Boolean {
        val items = bot.world.locator.findItems(at, radius) {
            it.id == id && it.state == EntityState.ACTIVE && (it.isGlobal || it.view.isViewableFor(bot))
        }
        for (item in items.sortedBy { it.position.computeLongestDistance(bot.position) }) {
            if (handler.interactions.interact(1, item, ::live) && await { has(id) }) return true
        }
        return false
    }

    private suspend fun walk(at: Position, radius: Int = 0) =
        handler.webWalkTo(at, radius = radius, attempts = 2, bank = BankAccess.NONE, fallback = false)

    private suspend fun await(timeout: Long = 10_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live() && !done()) delay(120)
        live() && done()
    } == true

    private fun stage() = Quest.stage(bot)
    private fun has(id: Int) = bot.inventory.contains(id)
    private fun live() = bot.isAlive && bot.state == EntityState.ACTIVE
}
