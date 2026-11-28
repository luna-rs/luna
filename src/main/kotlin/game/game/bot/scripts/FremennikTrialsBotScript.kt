package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotNpcDialogues
import api.bot.action.eating.PvmEating
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.webwalk.plan.BankAccess
import com.google.gson.JsonObject
import engine.obj.LadderDestination
import game.bot.scripts.quests.QuestBotActions
import game.content.fremennikTrials.BardTrial
import game.content.fremennikTrials.DraugenHunt
import game.content.fremennikTrials.FremennikTrials as Quest
import game.content.fremennikTrials.FremennikTrials.Trial
import game.content.fremennikTrials.ManniTrial
import game.content.fremennikTrials.MerchantTrial
import game.content.fremennikTrials.PeerPuzzle
import game.content.fremennikTrials.SwensenMaze
import game.content.fremennikTrials.WarriorTrial
import game.item.teleport.EnchantedLyre
import game.player.item.consume.food.Food
import game.skill.crafting.textileCrafting.TextileType
import game.skill.woodcutting.cutTree.Axe
import io.luna.game.model.Direction
import io.luna.game.model.Entity
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.TextDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.GameChatboxMessageWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

/**
 * Earns each of the seven council votes through the normal client interactions.
 *
 * @author lare96
 */
class FremennikTrialsBotScript(bot: Bot, private val data: TrialsData = TrialsData()) : BotScript(bot) {
    companion object {
        private const val BUDGET_MS = 60 * 60_000L
        private const val RECOIL_RING = 2550
        private val workshop = Position(2617, 3662)
        private val altar = Position(2626, 3598)
        private val performance = Position(2660, 3684)
        private val peerLadder = Position(2631, 3663)
        private val peerEastLadder = Position(2636, 3663)
        private val peerEastTrapdoor = peerEastLadder.translate(0, 0, 2)
        private val fish = EnchantedLyre.OFFERINGS.keys
        private val beer = ManniTrial.beer
        private var Bot.fremennikRetryAt by Attr.long().persist("fremennik_trials_bot_retry_at")
        private val council = mapOf(
            820 to Position(2695, 3495), 1269 to Position(2673, 3683), 1270 to Position(2770, 3622),
            1281 to Position(2660, 3653), 1282 to Position(2641, 3680),
            1283 to Position(2646, 3660), 1286 to Position(2660, 3673), 1288 to Position(2634, 3668),
            1287 to Position(2655, 3592),
            1289 to Position(2666, 3693), 1294 to Position(2659, 3669), 1295 to Position(2658, 3660),
            1300 to Position(2662, 3673), 1301 to Position(2625, 3675), 1302 to Position(2641, 3699),
            1303 to Position(2663, 3694), 1304 to Position(2629, 3693)
        )

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || stage == 0 && !bot.position.isWithinDistance(council.getValue(Quest.BRUNDT), 48) ||
                !ActionSafety.NON_COMBAT.allows(bot) || bot.overlays.hasWindow() || !bot.isAlive ||
                bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.fremennikRetryAt) return false
            if (stage > 0) return true
            fun owns(id: Int) = bot.inventory.contains(id) || bot.bank.contains(id)
            return bot.skill(Skill.ATTACK).staticLevel >= 60 && bot.skill(Skill.STRENGTH).staticLevel >= 60 &&
                bot.skill(Skill.HITPOINTS).staticLevel >= 55 && bot.skill(Skill.WOODCUTTING).staticLevel >= 40 &&
                bot.skill(Skill.CRAFTING).staticLevel >= 40 && bot.skill(Skill.FLETCHING).staticLevel >= 25 &&
                bot.inventory.computeAmountForId(995) + bot.bank.computeAmountForId(995) >= 5_250 &&
                owns(ManniTrial.TINDERBOX) && beer.any(::owns) && fish.any(::owns) &&
                Food.entries.any { it.heal >= 8 && owns(it.id) } &&
                (owns(EnchantedLyre.LYRE) || owns(BardTrial.KNIFE) &&
                    Axe.entries.any { it.level <= bot.skill(Skill.WOODCUTTING).staticLevel && owns(it.id) } &&
                    BardTrial.ingredients.keys.filter { it != BardTrial.ROCK }.all(::owns))
        }
    }

    /**
     * Saved attempt budget. Trial stages and items are held by the player's ordinary save.
     *
     * @author lare96
     */
    class TrialsData : BotScriptData() {
        var deadline = System.currentTimeMillis() + BUDGET_MS
        var aimForBlade = false

        override fun load(data: JsonObject) {
            deadline = data.get("deadline").asLong
            aimForBlade = data.get("aim_for_blade")?.asBoolean ?: false
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
            data.addProperty("aim_for_blade", aimForBlade)
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    private val actions = QuestBotActions(bot)
    private val eating = PvmEating(bot)
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        if (Quest.stage(bot) == Quest.COMPLETE) return true
        var objective = "speak to Brundt"
        val success = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            if (Quest.stage(bot) == 0 && !talk(Quest.BRUNDT, listOf(Quest.ASK, Quest.INTERESTED, Quest.ACCEPT)) {
                    Quest.stage(bot) == Quest.STARTED
                }) return@withTimeoutOrNull false
            objective = "earn Swensen's vote"
            if (!Quest.hasVote(bot, Trial.SWENSEN) && !maze()) return@withTimeoutOrNull false
            objective = "earn Sigmund's vote"
            if (!Quest.hasVote(bot, Trial.SIGMUND) && !merchant()) return@withTimeoutOrNull false
            objective = "earn Sigli's vote"
            if (!Quest.hasVote(bot, Trial.SIGLI) && !hunt()) return@withTimeoutOrNull false
            objective = "earn Manni's vote"
            if (!Quest.hasVote(bot, Trial.MANNI) && !drinkingContest()) return@withTimeoutOrNull false
            objective = "earn Olaf's vote"
            if (!Quest.hasVote(bot, Trial.OLAF) && !bard()) return@withTimeoutOrNull false
            objective = "leave the longhall stage"
            if ((BardTrial.onStage(bot) || backstage()) &&
                !objectChange(BardTrial.BACKSTAGE_DOOR, BardTrial.backstageDoor) { bot.x >= BardTrial.backstageDoor.x }) {
                return@withTimeoutOrNull false
            }
            objective = "earn Thorvald's vote"
            if (!Quest.hasVote(bot, Trial.THORVALD) && !warrior() || !leaveBattleground()) return@withTimeoutOrNull false
            objective = "earn Peer's vote"
            if (!Quest.hasVote(bot, Trial.PEER) && !seer()) return@withTimeoutOrNull false
            objective = "bring seven votes to Brundt"
            Quest.stage(bot) == Quest.COUNCIL_READY && talk(Quest.BRUNDT, listOf(Quest.REPORT)) {
                Quest.stage(bot) == Quest.COMPLETE
            }
        } == true
        if (!success) {
            failure = "Could not $objective at ${bot.position} with Fremennik Trials stage ${Quest.stage(bot)}."
            bot.log("The Fremennik Trials: $failure")
            bot.fremennikRetryAt = System.currentTimeMillis() + 30 * 60_000L
        }
        return true
    }

    private suspend fun maze(): Boolean {
        if (Quest.trialStage(bot, Trial.SWENSEN) == 0) {
            val options = if (MerchantTrial.option(bot, SwensenMaze.SWENSEN) == null) listOf(SwensenMaze.ACCEPT)
                else listOf(SwensenMaze.CHALLENGE, SwensenMaze.ACCEPT)
            if (!talk(SwensenMaze.SWENSEN, options) { Quest.trialStage(bot, Trial.SWENSEN) == 1 }) return false
        }
        if (bot.y < 9984 && !objectChange(SwensenMaze.DOWN, SwensenMaze.entranceLadder) { bot.y in 9984..10047 }) {
            return false
        }
        if (!waitFor(8.seconds) { live() && !bot.isLocked && !bot.walking.isLocked }) return false
        fun inMaze() = live() && bot.position.region == SwensenMaze.exitLadder.region
        for ((index, position) in SwensenMaze.route.withIndex()) {
            if (!inMaze()) return false
            if (!bot.position.isWithinDistance(position, 8)) continue
            val portal = objectAt(4150 + index, position) ?: return false
            val collision = bot.world.collisionManager
            if (!collision.reached(bot, portal, InteractionPolicy.STANDARD_SIZE)) {
                val stands = Direction.NESW.map { position.translate(1, it) }
                    .filter { collision.reached(it, portal, InteractionPolicy.STANDARD_SIZE) }
                    .sortedBy { it.computeLongestDistance(bot.position) }
                val reached = stands.any { stand ->
                    val walk = bot.navigator.navigate(stand, true)
                    try {
                        withTimeoutOrNull(8.seconds) { walk.await() } == NavigationResult.REACHED
                    } finally {
                        if (!walk.isDone && bot.navigator.currentPending === walk) {
                            bot.navigator.cancel()
                            bot.walking.clear()
                        }
                    }
                }
                if (!reached) continue
            }
            // A portal moves the bot before an ordinary interaction wait can observe the reached target.
            if (!bot.output.sendObjectInteraction(1, portal) ||
                !waitFor(6.seconds) { bot.position == SwensenMaze.arrivals[index] }) return false
        }
        val exited = objectChange(SwensenMaze.EXIT, SwensenMaze.exitLadder) { Quest.hasVote(bot, Trial.SWENSEN) }
        return exited && waitFor(12.seconds) { !bot.overlays.hasWindow() }
    }

    private suspend fun merchant(): Boolean {
        if (MerchantTrial.stage(bot) == 0 && !talk(MerchantTrial.SIGMUND, listOf(MerchantTrial.OPTION, MerchantTrial.ACCEPT)) {
                MerchantTrial.stage(bot) == 1
            }) return false
        for (trade in MerchantTrial.Exchange.entries) {
            if (MerchantTrial.stage(bot) != trade.discoveryStage) continue
            if (!talk(trade.npc, listOf(MerchantTrial.OPTION)) { MerchantTrial.stage(bot) > trade.discoveryStage }) return false
        }
        val banked = MerchantTrial.tradeGoods.firstOrNull { bot.bank.contains(it) }
        if (banked != null && MerchantTrial.tradeGoods.none { bot.inventory.contains(it) } && !withdraw(banked)) return false
        if (MerchantTrial.tradeGoods.none { bot.inventory.contains(it) }) {
            if (bot.inventory.computeAmountForId(995) < MerchantTrial.COST && !withdraw(995, MerchantTrial.COST)) return false
            if (!talk(MerchantTrial.ASKELADDEN, listOf(MerchantTrial.OPTION, MerchantTrial.PAY)) {
                    bot.inventory.contains(MerchantTrial.PROMISE)
                }) return false
        }
        for (trade in MerchantTrial.Exchange.entries.asReversed()) {
            if (!bot.inventory.contains(trade.wants)) continue
            if (!talk(trade.npc, listOf(MerchantTrial.OPTION)) { bot.inventory.contains(trade.gives) }) return false
        }
        return talk(MerchantTrial.SIGMUND, listOf(MerchantTrial.OPTION)) { Quest.hasVote(bot, Trial.SIGMUND) }
    }

    private suspend fun hunt(): Boolean {
        val sigli = DraugenHunt.SIGLI
        var stage = Quest.trialStage(bot, Trial.SIGLI)
        if (stage == 0 && !talk(sigli, listOf(DraugenHunt.OFFER, DraugenHunt.ACCEPT)) { bot.inventory.contains(DraugenHunt.EMPTY) }) {
            return false
        }
        stage = Quest.trialStage(bot, Trial.SIGLI)
        val talisman = if (stage == 2) DraugenHunt.CHARGED else DraugenHunt.EMPTY
        if (!bot.inventory.contains(talisman)) {
            if (bot.bank.contains(talisman)) {
                if (!withdraw(talisman)) return false
            } else if (!talk(sigli, listOf(DraugenHunt.OFFER)) { bot.inventory.contains(DraugenHunt.EMPTY) }) {
                return false
            }
        }
        if (bot.inventory.contains(DraugenHunt.EMPTY) && !trackDraugen()) return false
        return talk(sigli, listOf(DraugenHunt.OFFER)) { Quest.hasVote(bot, Trial.SIGLI) }
    }

    private suspend fun drinkingContest(): Boolean {
        if (!ManniTrial.active(bot) && !talk(ManniTrial.MANNI, listOf(ManniTrial.ACCEPT)) { ManniTrial.active(bot) }) return false
        if (!take(ManniTrial.KEG) && !actions.loot(ManniTrial.KEG, ManniTrial.kegTable, wait = 15_000)) return false
        if (!ManniTrial.swapped(bot)) {
            if (!take(ManniTrial.LOW_ALCOHOL_KEG)) {
                if (!take(995, 250) || !talk(ManniTrial.SALESMAN, listOf(ManniTrial.BUY)) {
                        has(ManniTrial.LOW_ALCOHOL_KEG)
                    }) return false
            }
            if (!ManniTrial.distracted(bot)) {
                if (!has(ManniTrial.LIT_OBJECT)) {
                    if (!take(ManniTrial.STRANGE_OBJECT)) {
                        val drink = beer.firstOrNull(::owns) ?: return false
                        val workman = actions.npc(ManniTrial.WORKMAN, council.getValue(ManniTrial.WORKMAN)) ?: return false
                        if (!take(drink) || !approach(workman) || !handler.inventory.useItem(drink).onNpc(workman, ::live) ||
                            !waitFor(8.seconds) { has(ManniTrial.STRANGE_OBJECT) }) return false
                        if (!waitFor(10.seconds) { !bot.overlays.hasWindow() }) return false
                    }
                    if (!take(ManniTrial.TINDERBOX) || !combine(ManniTrial.STRANGE_OBJECT, ManniTrial.TINDERBOX) {
                            has(ManniTrial.LIT_OBJECT)
                        }) return false
                }
                if (!useOn(ManniTrial.LIT_OBJECT, ManniTrial.PIPE, ManniTrial.pipe) { ManniTrial.distracted(bot) }) return false
            }
            val manni = actions.npc(ManniTrial.MANNI, council.getValue(ManniTrial.MANNI)) ?: return false
            if (!approach(manni) ||
                !combine(ManniTrial.KEG, ManniTrial.LOW_ALCOHOL_KEG) { ManniTrial.swapped(bot) }) return false
        }
        return talk(ManniTrial.MANNI, listOf(ManniTrial.DRINK)) { Quest.hasVote(bot, Trial.MANNI) }
    }

    private suspend fun bard(): Boolean {
        if (BardTrial.stage(bot) == 0 && !talk(BardTrial.OLAF, listOf(BardTrial.ACCEPT)) { BardTrial.stage(bot) == 1 }) return false
        if (!take(BardTrial.PERFORMANCE_LYRE)) {
            if (!take(EnchantedLyre.LYRE) && !makeLyre()) return false
            val offering = fish.firstOrNull(::owns) ?: return false
            val target = objectAt(4141, altar) ?: return false
            if (!take(offering) || !approach(target) ||
                !handler.inventory.useItem(offering).onObject(target, ::live)) return false
            if (!waitFor(10.seconds) {
                    bot.overlays.getOverlay(OptionDialogue::class.java)?.options?.contains(BardTrial.BLESS) == true
                } || !handler.widgets.clickDialogueOption(BardTrial.BLESS) ||
                !waitFor(8.seconds) { has(BardTrial.PERFORMANCE_LYRE) }) return false
        }
        if (!BardTrial.onStage(bot)) {
            if (!backstage() && !objectChange(BardTrial.BACKSTAGE_DOOR, BardTrial.backstageDoor, done = ::backstage)) {
                return false
            }
            val walk = bot.navigator.navigate(performance, true)
            try {
                if (withTimeoutOrNull(20.seconds) { walk.await() } != NavigationResult.REACHED) return false
            } finally {
                if (!walk.isDone && bot.navigator.currentPending === walk) {
                    bot.navigator.cancel()
                    bot.walking.clear()
                }
            }
        }
        if (!handler.inventory.clickItem(1, BardTrial.PERFORMANCE_LYRE)) return false
        return waitFor(18.seconds) { Quest.hasVote(bot, Trial.OLAF) && !bot.isLocked }
    }

    private fun backstage(): Boolean = bot.z == 0 && bot.x in 2663..2666 && bot.y in 3682..3685

    private suspend fun makeLyre(): Boolean {
        if (!take(BardTrial.UNSTRUNG)) {
            if (!take(BardTrial.BRANCH) && (!actions.click(BardTrial.TREE, BardTrial.tree) ||
                    !waitFor(8.seconds) { has(BardTrial.BRANCH) })) return false
            if (!take(BardTrial.KNIFE) || !combine(BardTrial.BRANCH, BardTrial.KNIFE) { has(BardTrial.UNSTRUNG) }) return false
        }
        if (!take(BardTrial.STRING)) {
            if (!take(BardTrial.FLEECE) && !makeStew()) return false
            val wheel = bot.world.locator.findObjects(workshop, 10) { it.id in TextileType.SPINNING_WHEEL.objectIds }
                .firstOrNull() ?: return false
            if (!approach(wheel) || !handler.inventory.useItem(BardTrial.FLEECE).onObject(wheel, ::live) ||
                !waitFor(8.seconds) { has(BardTrial.STRING) }) return false
        }
        return combine(BardTrial.UNSTRUNG, BardTrial.STRING) { has(EnchantedLyre.LYRE) }
    }

    private suspend fun makeStew(): Boolean {
        val lalli = BardTrial.LALLI
        val wool = BardTrial.ASK_FOR_WOOL
        if (BardTrial.stage(bot) == 1 && !talk(lalli, listOf(wool, BardTrial.OTHER_HUMAN)) { BardTrial.stage(bot) >= 2 }) return false
        if (BardTrial.stage(bot) in 2..4 && BardTrial.needsIngredient(bot, BardTrial.ROCK) && !take(BardTrial.ROCK) &&
            !talk(BardTrial.ASKELADDEN, listOf(BardTrial.ASK_FOR_ROCK)) { has(BardTrial.ROCK) }) return false
        if (BardTrial.stage(bot) == 3 && !talk(lalli, listOf(wool)) { BardTrial.stage(bot) >= 4 }) return false
        for (id in BardTrial.ingredients.keys) {
            if (!BardTrial.needsIngredient(bot, id)) continue
            if (!take(id) || !useOn(id, BardTrial.CAULDRON, BardTrial.cauldron) { !BardTrial.needsIngredient(bot, id) }) return false
        }
        if (!waitFor(15.seconds) { !bot.overlays.hasWindow() }) return false
        return talk(lalli, listOf(wool)) { has(BardTrial.FLEECE) }
    }

    private suspend fun warrior(): Boolean {
        if (!WarriorTrial.hasAttempt(bot)) {
            if (WarriorTrial.inArena(bot) &&
                !objectChange(WarriorTrial.UP, WarriorTrial.lowerLadder) { !WarriorTrial.inArena(bot) }) return false
            val forbidden = (bot.inventory.filterNotNull() + bot.equipment.filterNotNull()).filter(WarriorTrial::restricted)
            if (forbidden.isNotEmpty() && !bankWeapons(forbidden.map { it.id }.toSet())) return false
            if (WarriorTrial.stage(bot) == 0 && !talk(WarriorTrial.THORVALD, listOf(WarriorTrial.ACCEPT)) {
                    WarriorTrial.stage(bot) == 1
                }) return false
            if (!objectChange(WarriorTrial.DOWN, WarriorTrial.upperLadder, option = 2) { WarriorTrial.inArena(bot) }) return false
        }
        val fought = try {
            withTimeoutOrNull(12 * 60_000L) {
                while (live() && WarriorTrial.hasAttempt(bot) && !Quest.hasVote(bot, Trial.THORVALD)) {
                    eating.attend()
                    val knight = bot.world.locator.findNpcs(bot.position, 20) {
                        it is WarriorTrial.Koschei && it.trial.player === bot && it.isAlive
                    }.firstOrNull()
                    if (knight != null) {
                        val tryToWin = knight.id != WarriorTrial.LAST_FORM || data.aimForBlade
                        if (knight.id == WarriorTrial.LAST_FORM && data.aimForBlade &&
                            bot.equipment[Equipment.RING]?.id != RECOIL_RING && has(RECOIL_RING)) {
                            handler.equipment.equip(RECOIL_RING)
                        }
                        if (tryToWin && bot.healthPercent < 55) handler.inventory.eatAnyFood()
                        if (bot.combat.target !== knight && bot.combat.autoRetaliateTarget !== knight) {
                            handler.interactions.interactLocally(2, knight, timeout = 4.seconds, allowed = ::live)
                        }
                    }
                    delay(400)
                }
                Quest.hasVote(bot, Trial.THORVALD)
            } == true
        } finally {
            eating.stopAttending()
        }
        return fought && waitFor(12.seconds) { !bot.overlays.hasWindow() }
    }

    private suspend fun leaveBattleground(): Boolean {
        if (WarriorTrial.inArena(bot)) return objectChange(WarriorTrial.UP, WarriorTrial.lowerLadder) { !WarriorTrial.inArena(bot) }
        val upstairs = WarriorTrial.upperLadder.translate(0, 0, 1)
        return !bot.position.isWithinDistance(upstairs, 5) || objectChange(4189, upstairs) { bot.z == 0 }
    }

    private suspend fun bankWeapons(ids: Set<Int>): Boolean {
        if (!handler.banking.travelToBankOpen()) return false
        try {
            if (bot.inventory.computeRemainingSize() < bot.equipment.size() ||
                !handler.equipment.unequipAll()) return false
            for (id in ids) if (has(id) && !handler.banking.depositAll(id)) return false
            return true
        } finally {
            if (bot.bank.isOpen) bot.overlays.closeWindows()
        }
    }

    private suspend fun seer(): Boolean {
        if (PeerPuzzle.stage(bot) == 0 && !talk(PeerPuzzle.PEER, listOf(PeerPuzzle.OFFER, PeerPuzzle.ACCEPT)) {
                PeerPuzzle.stage(bot) == 1
            }) return false
        if (!PeerPuzzle.inHouse(bot)) {
            if (!talk(PeerPuzzle.PEER, listOf(PeerPuzzle.BANK, PeerPuzzle.DEPOSIT)) {
                    bot.inventory.size() == 0 && bot.equipment.size() == 0
                }) return false
            if (PeerPuzzle.stage(bot) == 1 && !solveLock()) return false
            if (!objectChange(PeerPuzzle.FRONT_DOOR, PeerPuzzle.front) { PeerPuzzle.inHouse(bot) }) return false
        }
        if (bot.inventory.filterNotNull().none { it.id in PeerPuzzle.VASE..PeerPuzzle.LID ||
                it.id in 3738..PeerPuzzle.FROZEN_KEY || it.id == PeerPuzzle.KEY } &&
            (!seerFloor(true) || !prepareVase())) return false
        if (!has(PeerPuzzle.LID) && !has(PeerPuzzle.SEALED_WATER) && !has(PeerPuzzle.FROZEN_KEY) && !has(PeerPuzzle.KEY)) {
            if (!collectDisks()) return false
        }
        if (!has(PeerPuzzle.FROZEN_KEY) && !has(PeerPuzzle.KEY)) {
            if (!seerFloor(true)) return false
            if (has(PeerPuzzle.VASE) && !useOn(PeerPuzzle.VASE, PeerPuzzle.TAP, Position(2629, 3661, 2)) {
                    has(PeerPuzzle.VASE_WATER)
                }) return false
            if (!has(PeerPuzzle.SEALED_WATER) && !combine(PeerPuzzle.VASE_WATER, PeerPuzzle.LID) {
                    has(PeerPuzzle.SEALED_WATER)
                }) return false
            if (!useOn(PeerPuzzle.SEALED_WATER, PeerPuzzle.FROZEN_TABLE, Position(2638, 3665, 2)) {
                    has(PeerPuzzle.FROZEN_KEY)
                }) return false
        }
        if (!has(PeerPuzzle.KEY) && (!seerFloor(true) ||
                !useOn(PeerPuzzle.FROZEN_KEY, PeerPuzzle.RANGE, Position(2629, 3663, 2)) { has(PeerPuzzle.KEY) })) return false
        return seerFloor(false) && objectChange(PeerPuzzle.BACK_DOOR, PeerPuzzle.back) { Quest.hasVote(bot, Trial.PEER) }
    }

    private suspend fun solveLock(): Boolean {
        val previous = bot.reflex.isDisableDialogueReflex
        bot.reflex.isDisableDialogueReflex = true
        try {
            if (!actions.click(PeerPuzzle.FRONT_DOOR, PeerPuzzle.front)) return false
            var shown: DialogueInterface? = null
            var riddle: PeerPuzzle.Riddle? = null
            val selected = withTimeoutOrNull(12.seconds) {
                while (live() && bot.overlays.getOverlay(StandardInterface::class.java)?.id != PeerPuzzle.LOCK) {
                    val page = bot.overlays.getOverlay(DialogueInterface::class.java)
                    if (page != null && page !== shown) {
                        shown = page
                        when (page) {
                            is TextDialogue -> {
                                val first = page.text.firstOrNull()
                                if (riddle == null) riddle = PeerPuzzle.Riddle.entries.firstOrNull { it.clue.first() == first }
                                if (!bot.output.sendContinueDialogue()) return@withTimeoutOrNull false
                            }
                            is OptionDialogue -> if (!handler.widgets.clickDialogueOption(PeerPuzzle.READ)) {
                                return@withTimeoutOrNull false
                            }
                            else -> return@withTimeoutOrNull false
                        }
                    }
                    delay(150)
                }
                live()
            } == true
            val answer = riddle ?: return false
            if (!selected) return false
            for ((index, letter) in answer.name.withIndex()) {
                val forward = letter - 'A'
                val useForward = forward <= 13
                val button = PeerPuzzle.FIRST_ARROW + index * 2 + if (useForward) 1 else 0
                repeat(if (useForward) forward else 26 - forward) {
                    if (!bot.output.clickButton(button)) return false
                    delay(160)
                }
            }
            return bot.output.clickButton(PeerPuzzle.SUBMIT) && waitFor(6.seconds) { PeerPuzzle.stage(bot) == 2 }
        } finally {
            bot.reflex.isDisableDialogueReflex = previous
        }
    }

    private suspend fun prepareVase(): Boolean {
        val tap = Position(2629, 3661, 2)
        val drain = Position(2629, 3662, 2)
        val cupboard = Position(2629, 3660, 2)
        val chest = Position(2635, 3660, 2)
        if (!has(3723)) {
            if (!holdAny(3722..3727) && !searchContainer(PeerPuzzle.CLOSED_CUPBOARD, PeerPuzzle.OPEN_CUPBOARD,
                    cupboard, PeerPuzzle.EMPTY_BUCKET)) return false
            if (!holdAny(3729..3732) && !searchContainer(PeerPuzzle.LOCKED_CHEST, PeerPuzzle.OPEN_CHEST,
                    chest, PeerPuzzle.EMPTY_JUG)) return false
            val bucket = (3722..3727).first(::hasOne)
            val jug = (3729..3732).first(::hasOne)
            if (bucket != 3722 && !useOn(bucket, PeerPuzzle.TAP, tap) { has(3722) }) return false
            if (jug != PeerPuzzle.EMPTY_JUG && !useOn(jug, PeerPuzzle.DRAIN, drain) { has(PeerPuzzle.EMPTY_JUG) }) return false
            if (!combine(3722, PeerPuzzle.EMPTY_JUG) { has(3725) && has(3729) } ||
                !useOn(3729, PeerPuzzle.DRAIN, drain) { has(PeerPuzzle.EMPTY_JUG) } ||
                !combine(3725, PeerPuzzle.EMPTY_JUG) { has(PeerPuzzle.EMPTY_BUCKET) && has(3730) } ||
                !useOn(PeerPuzzle.EMPTY_BUCKET, PeerPuzzle.TAP, tap) { has(3722) } ||
                !combine(3722, 3730) { has(3723) }) return false
        }
        return useOn(3723, PeerPuzzle.CHEST, Position(2632, 3665, 2)) { has(PeerPuzzle.VASE) }
    }

    private suspend fun collectDisks(): Boolean {
        if (!seerFloor(true)) return false
        if (PeerPuzzle.needsFirstDisk(bot) &&
            !findProp(PeerPuzzle.RED_DISK, 4181, Position(2632, 3660, 2))) return false
        val needsDyed = PeerPuzzle.needsSecondDisk(bot) &&
            bot.inventory.computeAmountForId(PeerPuzzle.RED_DISK) < if (PeerPuzzle.needsFirstDisk(bot)) 2 else 1
        if (needsDyed) {
            val range = Position(2629, 3663, 2)
            if (!findProp(PeerPuzzle.WOODEN_DISK, 4182, Position(2634, 3660, 2))) return false
            if (!has(PeerPuzzle.RED_GOOP) &&
                (!findProp(PeerPuzzle.RED_HERRING, 4171, Position(2634, 3665, 2)) ||
                    !useOn(PeerPuzzle.RED_HERRING, PeerPuzzle.RANGE, range) { has(PeerPuzzle.RED_GOOP) })) return false
            if (!combine(PeerPuzzle.WOODEN_DISK, PeerPuzzle.RED_GOOP) { !has(PeerPuzzle.RED_GOOP) }) return false
        }
        if (!seerFloor(false)) return false
        val mural = Position(2634, 3663)
        if (PeerPuzzle.needsFirstDisk(bot) &&
            !useOn(PeerPuzzle.RED_DISK, PeerPuzzle.MURAL, mural) { !PeerPuzzle.needsFirstDisk(bot) }) return false
        if (PeerPuzzle.needsSecondDisk(bot) &&
            !useOn(PeerPuzzle.RED_DISK, PeerPuzzle.MURAL, mural) { !PeerPuzzle.needsSecondDisk(bot) }) return false
        return findProp(PeerPuzzle.LID, PeerPuzzle.MURAL, mural)
    }

    private suspend fun seerFloor(up: Boolean): Boolean {
        val destination = if (up) 2 else 0
        if (bot.z == destination) return true
        if (up) {
            val eastRoom = bot.x >= 2634
            return objectChange(if (eastRoom) 4164 else 4163, if (eastRoom) peerEastLadder else peerLadder) { bot.z == 2 }
        }
        if (objectAt(4173, peerEastTrapdoor) == null && !objectChange(4174, peerEastTrapdoor) {
                objectAt(4173, peerEastTrapdoor) != null
            }) return false
        return objectChange(4173, peerEastTrapdoor) { bot.z == 0 }
    }

    private suspend fun searchContainer(closed: Int, open: Int, position: Position, item: Int): Boolean {
        if (objectAt(open, position) == null && !objectChange(closed, position) { objectAt(open, position) != null }) return false
        return actions.click(open, position, 2) && waitFor(6.seconds) { has(item) }
    }

    private suspend fun findProp(item: Int, obj: Int, position: Position): Boolean =
        has(item) || actions.click(obj, position) && waitFor(6.seconds) { has(item) }

    private fun holdAny(ids: IntRange): Boolean = ids.any(::hasOne)

    private fun hasOne(id: Int): Boolean = has(id)

    private fun has(id: Int, count: Int = 1): Boolean = bot.inventory.computeAmountForId(id) >= count

    private fun owns(id: Int): Boolean = has(id) || bot.bank.contains(id)

    private suspend fun take(id: Int, amount: Int = 1): Boolean =
        has(id, amount) || bot.bank.computeAmountForId(id) + bot.inventory.computeAmountForId(id) >= amount &&
            withdraw(id, amount - bot.inventory.computeAmountForId(id))

    private suspend fun combine(used: Int, target: Int, done: () -> Boolean): Boolean =
        handler.inventory.useItem(used).onItem(target) && waitFor(6.seconds) { done() }

    private suspend fun useOn(item: Int, obj: Int, position: Position, done: () -> Boolean): Boolean {
        val target = objectAt(obj, position) ?: return false
        return approach(target) && handler.inventory.useItem(item).onObject(target, ::live) && waitFor(8.seconds) { done() }
    }

    private suspend fun approach(target: Entity): Boolean =
        handler.interactions.approach(target, timeout = 300.seconds, allowOutOfView = true, canContinue = ::live)

    private suspend fun trackDraugen(): Boolean = withTimeoutOrNull(8 * 60_000L) {
        val inbox = bot.input.received[GameChatboxMessageWriter::class.java]
        val recent = ArrayDeque<Position>()
        var possibleAreas = DraugenHunt.trackingAreas
        val approached = mutableSetOf<Position>()
        var localSteps = 0
        var stalled = 0
        repeat(100) {
            if (!live()) return@withTimeoutOrNull false
            if (bot.inventory.contains(DraugenHunt.CHARGED)) return@withTimeoutOrNull true
            val existing = bot.world.locator.findNpcs(bot.position, 15) {
                it is DraugenHunt.Draugen && it.owner === bot && it.state == EntityState.ACTIVE && it.isAlive
            }.firstOrNull() as? DraugenHunt.Draugen
            if (existing != null) {
                if (fightDraugen(existing)) return@withTimeoutOrNull true
                if (existing.state == EntityState.ACTIVE) return@withTimeoutOrNull false
                recent.clear()
                stalled = 0
                return@repeat
            }

            var guidance: String? = null
            inbox.clear()
            if (!handler.inventory.clickItem(1, DraugenHunt.EMPTY) || !waitFor(4.seconds) {
                    guidance = inbox.asSequence().map { (it.message as GameChatboxMessageWriter).message.toString() }
                        .firstOrNull { it == DraugenHunt.FOUND || it.startsWith(DraugenHunt.TRACK_PREFIX) }
                    guidance != null
                }) return@withTimeoutOrNull false
            if (guidance == DraugenHunt.FOUND) return@repeat
            val direction = checkNotNull(guidance).removePrefix(DraugenHunt.TRACK_PREFIX).removeSuffix(".")
            val dx = when { "east" in direction -> 1; "west" in direction -> -1; else -> 0 }
            val dy = when { "north" in direction -> 1; "south" in direction -> -1; else -> 0 }
            val origin = bot.position
            // Bearings can rule out areas even when the Butterfly moves between talisman uses.
            val matches = possibleAreas.filter { bearingCanReach(it.x - origin.x, dx) && bearingCanReach(it.y - origin.y, dy) }
            if (matches.isNotEmpty()) possibleAreas = matches
            val area = possibleAreas.filterNot { it in approached }.minByOrNull { origin.computeLongestDistance(it) }
            if (area != null && (possibleAreas.none { origin.isWithinDistance(it, DraugenHunt.WANDER_RADIUS + 4) } ||
                    localSteps >= 10 || stalled >= 2)) {
                approached.add(area)
                if (withTimeoutOrNull(120.seconds) {
                        handler.webWalkTo(area, radius = 4, bank = BankAccess.NONE, fallback = false)
                    } == true) {
                    recent.clear()
                    localSteps = 0
                    stalled = 0
                }
                return@repeat
            }
            localSteps++
            if (followDraugenHint(dx, dy, recent)) {
                stalled = 0
            } else if (++stalled >= 6) {
                return@withTimeoutOrNull false
            }
        }
        false
    } == true

    private fun bearingCanReach(delta: Int, step: Int): Boolean = when (step) {
        -1 -> delta < DraugenHunt.WANDER_RADIUS
        1 -> delta > -DraugenHunt.WANDER_RADIUS
        else -> abs(delta) <= DraugenHunt.WANDER_RADIUS
    }

    private suspend fun followDraugenHint(dx: Int, dy: Int, recent: ArrayDeque<Position>): Boolean {
        val origin = bot.position
        for ((forward, side) in listOf(8 to 0, 5 to 0, 5 to -3, 5 to 3, 3 to 0, 1 to 0, 2 to -3, 2 to 3)) {
            if (!live()) return false
            val next = origin.translate(forward * dx + side * dy, forward * dy - side * dx)
            if (next in recent || !LadderDestination.canLand(next)) continue
            val walk = bot.navigator.navigate(next, true)
            try {
                waitFor(10.seconds) { walk.isDone }
            } finally {
                if (bot.navigator.currentPending === walk) {
                    bot.navigator.cancel()
                    bot.walking.clear()
                }
            }
            if (bot.position != origin) {
                if (recent.size == 8) recent.removeFirst()
                recent.addLast(origin)
                return true
            }
        }
        return false
    }

    private suspend fun fightDraugen(prey: DraugenHunt.Draugen): Boolean = try {
        withTimeoutOrNull(150.seconds) {
            var nextAttackCheck = 0L
            while (live() && prey.state == EntityState.ACTIVE && prey.isAlive) {
                eating.attend()
                if (bot.healthPercent <= 45 && !handler.inventory.eatAnyFood()) return@withTimeoutOrNull false
                val now = System.currentTimeMillis()
                if (now >= nextAttackCheck && (bot.combat.target !== prey ||
                        !bot.world.collisionManager.reached(bot, prey, InteractionPolicy.STANDARD_SIZE))) {
                    nextAttackCheck = now + 5_000L
                    handler.interactions.interactLocally(2, prey, timeout = 5.seconds, allowed = ::live)
                }
                delay(400)
            }
            bot.inventory.contains(DraugenHunt.CHARGED)
        } == true
    } finally {
        eating.stopAttending()
    }

    private suspend fun talk(id: Int, options: List<String>, done: () -> Boolean): Boolean {
        if (done()) return true
        val anchor = council.getValue(id)
        val npc = bot.world.locator.findNpcs(anchor, 8) { it.id == id && it.isAlive }.firstOrNull() ?: return false
        if (!approach(npc)) return false
        val answered = BotNpcDialogues.respond(bot, npc, options, timeout = 35.seconds, allowed = ::live, completed = done,
            playerSpeech = setOf("Hello there!", "Seven members of the council have agreed to vote for me.",
                "I have the flower you wanted."), advanceSpeech = true) {
            handler.interactions.interactLocally(1, npc, allowed = ::live)
        }
        // An option can replace the dialogue before the responder observes the new page. The ordinary
        // dialogue reflex can still finish that reply and deliver its native result.
        val advanced = answered || waitFor(8.seconds) { live() && done() }
        if (!advanced || Quest.stage(bot) == Quest.COMPLETE) return advanced
        return waitFor(12.seconds) { !bot.overlays.hasWindow() }
    }

    private fun objectAt(id: Int, position: Position) = bot.world.locator.findObjectsOnTile(position) { it.id == id }
        .firstOrNull()

    private suspend fun objectChange(id: Int, position: Position, option: Int = 1, done: () -> Boolean): Boolean {
        val target = objectAt(id, position) ?: return false
        repeat(2) {
            if (done()) return true
            val reached = if (bot.position.isWithinDistance(position, 12)) {
                handler.interactions.interactLocally(option, target, timeout = 10.seconds, allowed = ::live)
            } else {
                approach(target) && handler.interactions.interactLocally(option, target, allowed = ::live)
            }
            if (reached && waitFor(12.seconds) { done() && !bot.isLocked }) return true
        }
        return false
    }

    private suspend fun withdraw(id: Int, amount: Int = 1): Boolean {
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank)) return false
        try {
            return handler.banking.withdrawUnnoted(Item(id, amount), ::live)
        } finally {
            if (bot.bank.isOpen) bot.overlays.closeWindows()
        }
    }

    private fun live(): Boolean = bot.state == EntityState.ACTIVE && bot.isAlive
}
