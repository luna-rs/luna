package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.eating.PvmEating
import api.bot.bank.BankFood
import api.bot.boss.BossFood
import api.bot.script.BotScript
import com.google.gson.JsonObject
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import game.bot.scripts.TreasureTrailPuzzleSolver
import game.content.grandTree.GrandTree
import game.content.monkeyMadness.ApeAtoll
import game.content.monkeyMadness.HangarPuzzle
import game.content.monkeyMadness.MmBattle
import game.content.monkeyMadness.MmPalace
import game.content.monkeyMadness.MmScenes
import game.content.monkeyMadness.MmVillage
import game.content.monkeyMadness.MonkeyMadness as Quest
import game.item.greegree.Greegree
import game.item.greegree.GreegreeController
import game.obj.doors.BambooGate
import io.luna.game.model.Entity
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.DialogueQueue
import io.luna.game.model.mob.dialogue.GiveItemDialogue
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.mob.overlay.StandardInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

/**
 * Completes Monkey Madness through native dialogue, travel, puzzle, disguise and combat actions.
 *
 * @author lare96
 */
class MonkeyMadnessBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT = 55 * 60_000L
        private const val RETRY = 30 * 60_000L
        private const val MONKEY_BONES = 3183
        private val food = BankFood.Budget(minimumBiteHealing = 8, requiredHealing = 180)
        private var Bot.monkeyMadnessRetry by Attr.long().persist("monkey_madness_bot_retry_at")

        private val daero = Position(2484, 3486, 1)
        private val caranock = Position(2956, 3025)
        private val crashWaydar = Position(2897, 2727)
        private val crashLumdo = Position(2891, 2724)
        private val atollLumdo = Position(2803, 2707)
        private val garkor = Position(2805, 2762)
        private val zooknock = Position(2804, 9145)
        private val tunnel = listOf(
            Position(2764, 9103), Position(2778, 9108), Position(2777, 9119), Position(2799, 9107),
            Position(2809, 9116), Position(2786, 9129), Position(2754, 9132), Position(2722, 9140),
            Position(2738, 9129), Position(2711, 9119), Position(2735, 9107), Position(2720, 9097),
            Position(2695, 9104), Position(2696, 9136), Position(2724, 9147), Position(2755, 9144),
            Position(2787, 9142), Position(2803, 9145))
        private val child = Position(2743, 2795)
        private val palaceGuard = Position(2801, 2757)
        private val throne = Position(2802, 2765)
        private val denturesCrate = Position(2767, 2769)
        private val mouldEntrance = Position(2769, 2765)
        private val minder = Position(2602, 3274)
        private val jailExit = Position(2771, 2796)
        private val jailGuards = setOf(Quest.ABERAB, Quest.TREFAJI)
        private val bars = InteractionPolicy(InteractionType.LINE_OF_SIGHT, 5)
        private val bananas = listOf(Position(2741, 2795), Position(2742, 2797),
            Position(2744, 2792), Position(2744, 2796))

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            val controller = bot.controllers.primary
            return stage < Quest.TRAINED && Quest.mayStart(bot) && !bot.preferences.isSkiller &&
                bot.state == EntityState.ACTIVE && !bot.overlays.hasWindow() && ActionSafety.NON_COMBAT.allows(bot) &&
                (controller.javaClass == PlayerController::class.java || controller is GreegreeController) &&
                System.currentTimeMillis() >= bot.monkeyMadnessRetry &&
                (stage > 0 || (bot.position.computeLongestDistance(GrandTree.surfaceKing) < 80 &&
                    bot.combatLevel >= 75 && bot.equipment[Equipment.WEAPON] != null &&
                    listOf(Quest.GOLD_BAR, Quest.BALL_OF_WOOL).all { bot.inventory.contains(it) || bot.bank.contains(it) } &&
                    BankFood.plan(BankFood.stock(bot.inventory, bot.bank), food) != null))
        }
    }

    /**
     * Retains the attempt budget and the weapon carried before putting on the greegree.
     *
     * @author lare96
     */
    class Data : QuestAttemptData(ATTEMPT) {
        var weapon = -1

        override fun load(data: JsonObject) {
            super.load(data)
            weapon = data.get("weapon")?.asInt ?: -1
        }

        override fun save(data: JsonObject) {
            super.save(data)
            data.addProperty("weapon", weapon)
        }
    }

    private val actions = QuestBotActions(bot)
    private val eating = PvmEating(bot)
    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override fun snapshot() = data

    var failure: String? = null
        private set

    override suspend fun run(): Boolean = coroutineScope {
        val running = bot.walking.isRunning
        val watch = launch {
            try {
                while (actions.live()) {
                    if (onAtoll() || inCaves() || MmBattle.inArena(bot.position)) {
                        eating.attend()
                        if (bot.healthPercent < 65 && !bot.isLocked && !bot.overlays.hasWindow()) {
                            BossFood.eat(bot, food)
                        }
                    }
                    delay(150)
                }
            } finally {
                eating.stopAttending()
            }
        }
        try {
            completeQuest()
        } finally {
            watch.cancel()
            bot.walking.isRunning = running
        }
    }

    private suspend fun completeQuest(): Boolean {
        val completed = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            if (!Quest.mayStart(bot)) return@withTimeoutOrNull false
            val held = bot.equipment[Equipment.WEAPON]?.id
            if (data.weapon < 0 && held != null && held !in Quest.GREEGREES) data.weapon = held
            var failures = 0
            while (actions.live() && stage() < Quest.TRAINED) {
                if (!settle()) return@withTimeoutOrNull false
                if (onAtoll()) {
                    if (villageSide() && ApeAtoll.hunted(bot)) bot.walking.isRunning = bot.runEnergy >= 1.0
                    if (bot.healthPercent < 35 && BankFood.carriedHealing(bot, food) <= 0) return@withTimeoutOrNull false
                }
                val stage = stage()
                val captures = Quest.jailCount[bot]
                bot.log("Monkey Madness: working on stage $stage at " + bot.position + ".")
                val progressed = try {
                    step(stage)
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    false
                }
                if (!progressed) delay(900)
                if (progressed || stage() > stage || Quest.jailCount[bot] != captures || Quest.unconscious.on(bot)) {
                    failures = 0
                } else if (++failures == 6) {
                    return@withTimeoutOrNull false
                }
            }
            stage() == Quest.TRAINED
        } == true
        if (!completed && actions.live()) {
            failure = "Could not proceed at " + bot.position + ", quest stage " + stage() + "."
            bot.log("Monkey Madness: $failure")
            bot.monkeyMadnessRetry = System.currentTimeMillis() + RETRY
        }
        return true
    }

    private suspend fun step(stage: Int): Boolean = when (stage) {
        0 -> prepareSupplies() && king("Yes") { stage() >= Quest.STARTED && has(Quest.ROYAL_SEAL) }
        Quest.STARTED -> showSeal()
        Quest.SHOWN_SEAL -> chapterOne()
        Quest.ARRIVED_ATOLL -> chapterTwo()
        Quest.CHAPTER_2_DONE -> chapterThree()
        Quest.CHAPTER_3_DONE -> battle()
        Quest.DEMON_DEFEATED, Quest.REPORTED, Quest.REWARDED -> report()
        Quest.COMPLETE -> train()
        Quest.TRAINED -> true
        else -> false
    }

    private fun stage() = Quest.stage(bot)
    private fun has(id: Int) = actions.has(id)
    private fun onAtoll() = ApeAtoll.onSurface(bot.position)
    private fun inCaves() = ApeAtoll.underground(bot.position)
    private fun onCrashIsland() = bot.x in 2880..2943 && bot.y in 2688..2751
    private fun inPoweredHangar() = bot.x in 2624..2687 && bot.y in 4480..4543

    private suspend fun prepareSupplies(): Boolean {
        val needed = listOf(Quest.GOLD_BAR, Quest.BALL_OF_WOOL).filterNot(::has)
        if (needed.any { !bot.bank.contains(it) }) return false
        if (needed.isEmpty() && BankFood.carriedHealing(bot, food) >= food.requiredHealing) return true
        if (BankFood.plan(BankFood.stock(bot.inventory, bot.bank), food) == null ||
            !handler.banking.travelToBankOpen()) return false
        return try {
            needed.all { handler.banking.withdrawUnnoted(Item(it), actions::live) } && BankFood.takeHealing(bot, food)
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun showSeal(): Boolean {
        if (!has(Quest.ROYAL_SEAL) &&
            !king("I've lost my copy of the Royal Seal...") { has(Quest.ROYAL_SEAL) }) return false
        if (!actions.walk(GrandTree.shipyardGate.translate(-1, 0))) return false
        return scenery(2438, GrandTree.shipyardGate, done = {
            stage() >= Quest.SHOWN_SEAL && bot.x >= GrandTree.shipyardGate.x
        })
    }

    private suspend fun chapterOne(): Boolean {
        if (Quest.narnode[bot] < Quest.NARNODE_ORDERS) {
            if (!Quest.foreman.on(bot) && !talk(Quest.FOREMAN, GrandTree.foreman) { Quest.foreman.on(bot) }) return false
            if (Quest.caranock[bot] < Quest.CARANOCK_DISMISSED &&
                !talk(Quest.CARANOCK, caranock) { Quest.caranock[bot] >= Quest.CARANOCK_DISMISSED }) return false
        }
        if (!has(MONKEY_BONES) && !onCrashIsland() && !inPoweredHangar() &&
            !HangarPuzzle.inUnpoweredHangar(bot.position)) {
            if (!leaveShipyard() || !collectMonkeyBones()) return false
        }
        if (Quest.daero[bot] < Quest.DAERO_ORDERS && !has(Quest.ORDERS) &&
            !king { has(Quest.ORDERS) }) return false
        return reachAtoll()
    }

    private suspend fun leaveShipyard(): Boolean {
        val gate = GrandTree.shipyardGate
        if (bot.z != 0 || bot.x !in gate.x..3004 || bot.y !in 3018..3053) return true
        return click(2438, gate) && actions.await { bot.x < gate.x && !bot.isLocked }
    }

    private suspend fun collectMonkeyBones(): Boolean {
        val jungle = Position(2953, 2971)
        val monkey = actions.npc(132, jungle) ?: return false
        val spot = monkey.position
        return actions.loot(MONKEY_BONES, spot) ||
            (actions.fight(132, spot) { has(MONKEY_BONES) } &&
                (has(MONKEY_BONES) || actions.loot(MONKEY_BONES, spot, wait = 8_000)))
    }

    private suspend fun reachAtoll(): Boolean {
        if (onAtoll() || inCaves()) return true
        if (!inPoweredHangar() && !onCrashIsland()) {
            if (!HangarPuzzle.inUnpoweredHangar(bot.position) &&
                !talk(Quest.DAERO, daero, "Talk about the journey...", "Talk about the 10th squad...",
                    "Talk about Caranock...", "@blu@Return to previous menu.", "Leave...", "Who is it?", "Yes") {
                    inPoweredHangar() || HangarPuzzle.inUnpoweredHangar(bot.position)
                }) return false
            if (HangarPuzzle.inUnpoweredHangar(bot.position)) {
                if (Quest.daero[bot] < Quest.DAERO_REINIT &&
                    !talk(Quest.DAERO, Position(2392, 9890)) { Quest.daero[bot] >= Quest.DAERO_REINIT }) return false
                if (!solveHangar()) return false
            }
            if (!settle()) return false
            if (Quest.daero[bot] < Quest.DAERO_DONE &&
                !talk(Quest.DAERO, Position(2648, 4514)) { Quest.daero[bot] >= Quest.DAERO_DONE }) return false
        }
        if (!onCrashIsland() && !talk(Quest.WAYDAR, Position(2648, 4519), "Yes") { onCrashIsland() }) return false
        if (Quest.lumdo[bot] == Quest.LUMDO_SAILED) return talk(Quest.LUMDO, crashLumdo) { onAtoll() }
        if (Quest.waydar[bot] == 0 &&
            !talk(Quest.WAYDAR, crashWaydar) { Quest.waydar[bot] >= Quest.WAYDAR_LANDED }) return false
        if (Quest.lumdo[bot] < Quest.LUMDO_REFUSED &&
            !talk(Quest.LUMDO, crashLumdo) { Quest.lumdo[bot] >= Quest.LUMDO_REFUSED }) return false
        return talk(Quest.WAYDAR, crashWaydar, "I cannot convince Lumdo to take us to the island...") {
            stage() >= Quest.ARRIVED_ATOLL && onAtoll()
        }
    }

    private suspend fun solveHangar(): Boolean {
        if (!bot.overlays.has(HangarPuzzle.PanelInterface::class.java)) {
            if (!click(HangarPuzzle.PANEL, Position(2394, 9883)) ||
                !actions.await { bot.overlays.has(HangarPuzzle.PanelInterface::class.java) }) return false
        }
        var board = HangarPuzzle.tiles(bot) ?: return false
        val moves = withContext(Dispatchers.Default) { TreasureTrailPuzzleSolver.plan(board) } ?: return false
        for (index in moves) {
            val previous = board
            if (!bot.overlays.has(HangarPuzzle.PanelInterface::class.java) ||
                !bot.output.sendItemAction(5, index, HangarPuzzle.GRID, HangarPuzzle.button(previous[index])) ||
                !actions.await(5_000) { HangarPuzzle.tiles(bot) != previous }) return false
            board = HangarPuzzle.tiles(bot) ?: return false
        }
        return actions.await(30_000) { inPoweredHangar() && !bot.isLocked }
    }

    private suspend fun chapterTwo(): Boolean {
        if (!reachAtoll() || !escapeCell()) return false
        if (Quest.garkor[bot] < Quest.GARKOR_SENT_TO_ZOOKNOCK) {
            return enterVillage() && talk(Quest.GARKOR, garkor) { Quest.garkor[bot] >= Quest.GARKOR_SENT_TO_ZOOKNOCK }
        }
        if (Quest.zooknock[bot] < Quest.ZOOKNOCK_ITEMS) {
            return reachZooknock() && talk(Quest.ZOOKNOCK, zooknock) { Quest.zooknock[bot] >= Quest.ZOOKNOCK_ITEMS }
        }
        if (!Quest.carries(bot, Quest.AMULET)) return makeAmulet()
        if (!equipAmulet()) return false
        if (!Quest.carries(bot, Quest.KARAMJAN_GREEGREE)) {
            if (!Quest.gaveTalisman.on(bot) && !has(Quest.TALISMAN)) return getTalisman()
            if (!reachZooknock()) return false
            if (!Quest.gaveTalisman.on(bot) && !give(Quest.TALISMAN, timeout = 90_000) {
                    if (Quest.gaveRemains.on(bot)) stage() >= Quest.CHAPTER_2_DONE else Quest.gaveTalisman.on(bot)
                }) return false
            if (!Quest.gaveRemains.on(bot) &&
                !give(MONKEY_BONES, timeout = 90_000) { stage() >= Quest.CHAPTER_2_DONE }) return false
            if (!has(Quest.KARAMJAN_GREEGREE) &&
                !talk(Quest.ZOOKNOCK, zooknock, timeout = 90_000) { stage() >= Quest.CHAPTER_2_DONE }) return false
        } else if (stage() == Quest.ARRIVED_ATOLL && bot.position.isWithinDistance(zooknock, 5) &&
            bot.overlays.has(GiveItemDialogue::class.java)) {
            bot.output.sendContinueDialogue()
        }
        return actions.await(60_000) { stage() >= Quest.CHAPTER_2_DONE }
    }

    private suspend fun makeAmulet(): Boolean {
        if (has(Quest.UNSTRUNG_AMULET)) {
            return handler.inventory.useItem(Quest.BALL_OF_WOOL).onItem(Quest.UNSTRUNG_AMULET) &&
                actions.await { has(Quest.AMULET) }
        }
        if (has(Quest.ENCHANTED_BAR)) {
            if (!inCaves() || bot.y < 9190) {
                if (!enterVillage()) return false
                val trap = Position(2807, 2785)
                if (actions.objectAt(4880, trap) == null &&
                    (!click(4879, trap) || !actions.await { actions.objectAt(4880, trap) != null })) return false
                if (!click(4880, trap) || !actions.await { inCaves() && bot.y >= 9190 && !bot.isLocked }) return false
            }
            // The client draws the upper-plane flame wall on the bridged floor below it.
            val wall = actions.objectAt(4765, Position(2811, 9208, 1)) ?: return false
            return walkLocally(Position(2810, 9208)) &&
                handler.inventory.useItem(Quest.ENCHANTED_BAR).onObject(wall, actions::live) &&
                actions.await { has(Quest.UNSTRUNG_AMULET) }
        }
        if (!Quest.gaveDentures.on(bot) && !has(Quest.DENTURES)) {
            return enterVillage() && scenery(4715, denturesCrate, "Yes", done = { has(Quest.DENTURES) })
        }
        if (!Quest.gaveMould.on(bot) && !has(Quest.AMULET_MOULD)) {
            if (!inCaves() || bot.y !in 9155..9185) {
                if (!enterVillage() || !walkLocally(mouldEntrance.translate(0, 1)) ||
                    !scenery(MmVillage.HOLE_CRATE, mouldEntrance, "Yes, I'm sure.",
                        done = { inCaves() && bot.y in 9155..9185 })) return false
            }
            return scenery(4724, Position(2782, 9172), "Yes", done = { has(Quest.AMULET_MOULD) })
        }
        if (!reachZooknock()) return false
        if (!Quest.collectingAmulet.on(bot)) {
            return talk(Quest.ZOOKNOCK, zooknock, "I've lost the monkey amulet...", "Yes") {
                Quest.collectingAmulet.on(bot)
            }
        }
        if (!Quest.gaveDentures.on(bot) && !give(Quest.DENTURES) { Quest.gaveDentures.on(bot) }) return false
        if (!Quest.gaveMould.on(bot) && !give(Quest.AMULET_MOULD) { Quest.gaveMould.on(bot) }) return false
        if (!Quest.gaveGoldBar.on(bot)) return give(Quest.GOLD_BAR) { has(Quest.ENCHANTED_BAR) }
        return talk(Quest.ZOOKNOCK, zooknock) { has(Quest.ENCHANTED_BAR) }
    }

    private suspend fun getTalisman(): Boolean {
        if (!enterVillage()) return false
        return when (Quest.child[bot]) {
            0 -> talk(Quest.MONKEY_CHILD, child) { Quest.child[bot] >= Quest.CHILD_MET }
            in Quest.CHILD_MET..Quest.CHILD_ASKED_WHO ->
                talk(Quest.MONKEY_CHILD, child, "Well I'll be a monkey's uncle!") { Quest.child[bot] >= Quest.CHILD_UNCLE }
            in Quest.CHILD_UNCLE..Quest.CHILD_TOY ->
                talk(Quest.MONKEY_CHILD, child, "How many bananas did Aunty want?") { Quest.child[bot] >= Quest.CHILD_BANANAS }
            Quest.CHILD_BANANAS -> {
                while (!actions.has(Quest.BANANA, 5)) {
                    val before = bot.inventory.computeAmountForId(Quest.BANANA)
                    val tree = bananas.firstNotNullOfOrNull { at ->
                        (MmVillage.BANANA_TREES.first until MmVillage.BANANA_TREES.last)
                            .firstNotNullOfOrNull { actions.objectAt(it, at) }
                    } ?: return false
                    if (!click(tree.id, tree.position) ||
                        !actions.await { actions.has(Quest.BANANA, before + 1) }) return false
                }
                talk(Quest.MONKEY_CHILD, child) { Quest.child[bot] >= Quest.CHILD_GIVEN }
            }
            Quest.CHILD_GIVEN -> {
                repeat(6) {
                    if (talk(Quest.MONKEY_CHILD, child, timeout = 16_000) { has(Quest.TALISMAN) }) return true
                }
                false
            }
            Quest.CHILD_TALISMAN -> talk(Quest.MONKEY_CHILD, child, "I've lost that toy you gave me...") {
                Quest.child[bot] == Quest.CHILD_LOST_TOY
            }
            else -> talk(Quest.MONKEY_CHILD, child, "Wow - can I borrow it?", "Ok, I promise!") { has(Quest.TALISMAN) }
        }
    }

    private suspend fun chapterThree(): Boolean {
        if (!has(Quest.BACKPACK_MONKEY) && Quest.awowogei[bot] == Quest.AWOWOGEI_TASK) {
            if (!insideCage()) {
                if (!exitPalace() || !leaveAtoll() || !equipAmulet() || !actions.walk(minder, 4) || !disguise()) {
                    return false
                }
                if (!talk(Quest.MONKEY_MINDER, minder, policy = bars, done = ::insideCage)) return false
            }
            val monkeys = bot.world.locator.findNpcs(bot, 8, true) {
                it.id == Quest.ZOO_MONKEY && it.isAlive && MmPalace.inCage(it.position)
            }
            if (monkeys.none { talk(it) { has(Quest.BACKPACK_MONKEY) } }) return false
            return exitCage()
        }
        if (insideCage() && !exitCage()) return false
        if (!reachAtoll() || !equipAmulet() || !disguise() || !enterVillage()) return false
        if (Quest.garkor[bot] < Quest.GARKOR_ALLIANCE) {
            return talk(Quest.GARKOR, garkor) { Quest.garkor[bot] >= Quest.GARKOR_ALLIANCE }
        }
        if (Quest.awowogei[bot] == Quest.AWOWOGEI_PLEASED) {
            if (!exitPalace()) return false
            return talk(Quest.GARKOR, garkor) { stage() >= Quest.CHAPTER_3_DONE }
        }
        if (Quest.elderGuard[bot] == 0) {
            return talk(Quest.ELDER_GUARD_EAST, palaceGuard) { Quest.elderGuard[bot] > 0 }
        }
        if (Quest.kruk[bot] == 0) {
            return reachKruk() && talk(Quest.KRUK, Position(2726, 2765)) { Quest.kruk[bot] > 0 && inPalace() }
        }
        if (!inPalace() && !talk(Quest.ELDER_GUARD_EAST, palaceGuard, done = ::inPalace)) return false
        val next = if (Quest.awowogei[bot] == 0) Quest.AWOWOGEI_TASK else Quest.AWOWOGEI_PLEASED
        return scenery(MmPalace.THRONE, throne, done = { Quest.awowogei[bot] >= next })
    }

    private suspend fun battle(): Boolean {
        if (!MmBattle.inArena(bot.position)) {
            if (!Quest.carries(bot, Quest.SIGIL)) {
                if (!reachAtoll() || !enterVillage()) return false
                if (Quest.garkor[bot] == Quest.GARKOR_SIGIL) {
                    if (!reachZooknock() || !talk(Quest.WAYMOTTIN, zooknock) { has(Quest.SIGIL) }) return false
                } else if (!talk(Quest.GARKOR, garkor) { has(Quest.SIGIL) }) return false
            }
            if (!restoreWeapon()) return false
            if (Quest.wearsSigil(bot) && !handler.equipment.unequip(Equipment.AMULET)) return false
            if (!handler.equipment.equip(Quest.SIGIL) ||
                !actions.await(48_000) { MmBattle.inArena(bot.position) && !bot.isLocked }) return false
        }
        if (!restoreWeapon() || !actions.await(20_000) { MmBattle.demonFor(bot) != null }) return false
        val demon = MmBattle.demonFor(bot) ?: return false
        if (!approach(demon, InteractionPolicy.STANDARD_SIZE) || !bot.output.sendNpcInteraction(3, demon)) return false
        return withTimeoutOrNull(200_000) {
            while (actions.live() && stage() < Quest.DEMON_DEFEATED && demon.isAlive) {
                delay(250)
            }
            stage() >= Quest.DEMON_DEFEATED
        } == true
    }

    private suspend fun report(): Boolean {
        if (MmBattle.inArena(bot.position)) {
            val at = bot.position
            if (Quest.garkor[bot] < Quest.GARKOR_FINISHED &&
                !talk(Quest.GARKOR_BATTLE, at) { Quest.garkor[bot] >= Quest.GARKOR_FINISHED }) return false
            if (!talk(Quest.ZOOKNOCK_BATTLE, at) { !MmBattle.inArena(bot.position) }) return false
        }
        if (!leaveAtoll()) return false
        return king { stage() >= Quest.COMPLETE }
    }

    private suspend fun train(): Boolean {
        val strength = bot.skill(Skill.STRENGTH).staticLevel <= bot.skill(Skill.ATTACK).staticLevel
        val option = if (strength) "Focus on increasing strength and stamina..."
            else "Focus on improving attack and defence techniques..."
        return talk(Quest.DAERO, daero, option) { stage() >= Quest.TRAINED }
    }

    private suspend fun enterVillage(): Boolean {
        if (inCaves() && !emerge()) return false
        if (ApeAtoll.inOwnCell(bot.position)) return escapeCell()
        if (villageSide()) return true
        if (Quest.carries(bot, Quest.KARAMJAN_GREEGREE)) return disguise() && crossBamboo(true)
        val arrowLine = Position(2721, 2764)
        if (!actions.walk(arrowLine) && !ApeAtoll.inOwnCell(bot.position) &&
            !Quest.unconscious.on(bot)) return false
        return withTimeoutOrNull(120_000) {
            while (actions.live() && !ApeAtoll.inOwnCell(bot.position)) {
                delay(250)
            }
            escapeCell()
        } == true
    }

    private suspend fun escapeCell(): Boolean {
        if (!ApeAtoll.inOwnCell(bot.position)) return true
        repeat(10) {
            if (!settle()) return false
            if (!ApeAtoll.inOwnCell(bot.position)) return true
            val door = actions.objectAt(ApeAtoll.JAIL_DOOR, Position(2771, 2795)) ?: return false
            if (!approach(door, InteractionPolicy.STANDARD_SIZE)) return@repeat
            if (actions.await(14_000) {
                    bot.world.locator.findNpcs(jailExit, 4) { it.id in jailGuards && it.isAlive }.isEmpty()
                } && bot.output.sendObjectInteraction(1, door) &&
                actions.await(5_000) { !ApeAtoll.inOwnCell(bot.position) && !bot.isLocked }) return true
        }
        return false
    }

    private suspend fun reachZooknock(): Boolean {
        if (inCaves() && bot.y <= 9151) return walkTunnel(toMage = true)
        if (inCaves() && !emerge()) return false
        if (!southShore()) return false
        return click(4780, Position(2763, 2703)) &&
            actions.await { inCaves() && bot.y <= 9151 && !bot.isLocked } && walkTunnel(toMage = true)
    }

    /**
     * Follows short collision-checked legs through the winding passage in either direction.
     */
    private suspend fun walkTunnel(toMage: Boolean): Boolean {
        val route = if (toMage) tunnel else tunnel.asReversed()
        val nearby = route.indices.sortedBy { route[it].computeLongestDistance(bot.position) }.take(4)
        for (index in nearby) {
            if (inCaves() && walkLocally(route[index])) return route.drop(index + 1).all { inCaves() && walkLocally(it) }
        }
        return false
    }

    private suspend fun walkLocally(at: Position): Boolean {
        if (!actions.live()) return false
        if (bot.position == at) return true
        return withTimeoutOrNull(25_000) { bot.navigator.navigate(at, false).await() } == NavigationResult.REACHED
    }

    private suspend fun emerge(): Boolean {
        val (id, at) = when (bot.y) {
            in 9088..9151 -> {
                if (!walkTunnel(toMage = false)) return false
                4781 to Position(2763, 9103)
            }
            in 9152..9189 -> 4728 to Position(2798, 9169)
            else -> {
                val rope = actions.objectAt(4881, Position(2808, 9201, 1)) ?: return false
                return walkLocally(Position(2807, 9201)) && bot.output.sendObjectInteraction(1, rope) &&
                    actions.await { onAtoll() && !bot.isLocked }
            }
        }
        return click(id, at) && actions.await { onAtoll() && !bot.isLocked }
    }

    private suspend fun southShore(): Boolean {
        if (inCaves() && !emerge()) return false
        if (!onAtoll() || !villageSide() && bot.z == 0) return onAtoll()
        if (Quest.carries(bot, Quest.KARAMJAN_GREEGREE)) return disguise() && crossBamboo(false)
        if (bot.z != 2 && (!click(4743, Position(2803, 2734)) || !actions.await { bot.z == 2 })) return false
        return click(MmVillage.BRIDGE_END, Position(2803, 2727, 2)) &&
            actions.await { bot.z == 0 && bot.y < 2766 && !bot.isLocked }
    }

    private suspend fun crossBamboo(north: Boolean): Boolean {
        val leg = BambooGate.PASSAGES.first { it.id == 4788 && (it.from.y < it.to.y) == north }
        val gate = actions.objectAt(leg.id, leg.position) ?: return false
        return actions.walk(leg.from) && bot.output.sendObjectInteraction(1, gate) &&
            actions.await { (bot.y > leg.position.y) == north && !bot.isLocked }
    }

    private fun atKrukTower() = bot.x in 2726..2730 && bot.y in 2764..2769

    private suspend fun reachKruk(): Boolean {
        if (bot.z == 0 && atKrukTower()) return true
        if (bot.z < 2 && (!click(4775, Position(2713, 2766, bot.z)) || !actions.await { bot.z == 2 })) {
            return false
        }
        return click(4776, Position(2729, 2766, 2)) && actions.await { bot.z == 0 }
    }

    private fun villageSide(): Boolean = atKrukTower() || bot.y > 2766 || bot.x >= 2770 && bot.y >= 2730 ||
        (bot.x in 2762..2769 && bot.y in 2764..2766)

    private suspend fun leaveAtoll(): Boolean {
        if (onAtoll() || inCaves()) {
            if (!southShore() || !talk(Quest.LUMDO, atollLumdo) { onCrashIsland() }) return false
        }
        if (onCrashIsland() && !talk(Quest.WAYDAR, crashWaydar, "I need to return to your kingdom.") {
                !onCrashIsland()
            }) return false
        return restoreWeapon()
    }

    private fun inPalace() = bot.x in 2799..2805 && bot.y in 2759..2766
    private suspend fun exitPalace() = !inPalace() ||
        talk(Quest.ELDER_GUARD_EAST, palaceGuard, policy = bars) { !inPalace() }

    private fun insideCage() = MmPalace.inCage(bot.position)
    private suspend fun exitCage() = !insideCage() ||
        (restoreWeapon() && talk(Quest.MONKEY_MINDER, minder, policy = bars) { !insideCage() })

    private suspend fun restoreWeapon(): Boolean {
        if (bot.equipment[Equipment.WEAPON] != null && Greegree.held(bot) == null) return true
        val weapon = data.weapon.takeIf { it > 0 && has(it) } ?: BotGearSelector.find(bot, setOf(BotGearPurpose.MELEE)) {
            it.id in Quest.GREEGREES || !has(it.id)
        }.equipment[Equipment.WEAPON]
        if (weapon != null) return handler.equipment.equip(weapon)
        return handler.equipment.unequip(Equipment.WEAPON)
    }

    private suspend fun disguise() = Greegree.disguises(bot) ||
        (Quest.carries(bot, Quest.KARAMJAN_GREEGREE) &&
            (bot.equipment.contains(Quest.KARAMJAN_GREEGREE) || handler.equipment.equip(Quest.KARAMJAN_GREEGREE)) &&
            actions.await { Greegree.disguises(bot) })

    private suspend fun equipAmulet() = Quest.wearsAmulet(bot) || handler.equipment.equip(Quest.AMULET)

    private suspend fun king(vararg options: String, done: () -> Boolean) =
        talk(Quest.NARNODE, GrandTree.surfaceKing, *options, done = done)

    private suspend fun talk(id: Int, at: Position, vararg options: String,
                             policy: InteractionPolicy = InteractionPolicy.STANDARD_SIZE,
                             timeout: Long = 75_000, done: () -> Boolean): Boolean {
        val npc = actions.npc(id, at) ?: return false
        return talk(npc, *options, policy = policy, timeout = timeout, done = done)
    }

    private suspend fun talk(npc: Npc, vararg options: String,
                             policy: InteractionPolicy = InteractionPolicy.STANDARD_SIZE,
                             timeout: Long = 75_000, done: () -> Boolean): Boolean {
        if (!approach(npc, policy)) return false
        return dialogue(options, timeout, done) {
            handler.interactions.interact(1, npc, policy, actions::live)
        }
    }

    private suspend fun give(item: Int, timeout: Long = 35_000, done: () -> Boolean): Boolean {
        val mage = actions.npc(Quest.ZOOKNOCK, zooknock) ?: return false
        if (!approach(mage, InteractionPolicy.STANDARD_SIZE)) return false
        return dialogue(emptyArray(), timeout, done) { handler.inventory.useItem(item).onNpc(mage, actions::live) }
    }

    private suspend fun scenery(id: Int, at: Position, vararg options: String, done: () -> Boolean): Boolean {
        val target = actions.objectAt(id, at) ?: return false
        if (!approach(target, InteractionPolicy.STANDARD_SIZE)) return false
        return dialogue(options, 45_000, done) { bot.output.sendObjectInteraction(1, target) }
    }

    private suspend fun click(id: Int, at: Position): Boolean {
        val target = actions.objectAt(id, at) ?: return false
        return approach(target, InteractionPolicy.STANDARD_SIZE) && bot.output.sendObjectInteraction(1, target)
    }

    private suspend fun approach(target: Entity, policy: InteractionPolicy): Boolean {
        if (!settle()) return false
        if (bot.walking.isEmpty && bot.world.collisionManager.reached(bot, target, policy)) return true
        val nearby = bot.z == target.position.z && bot.position.isWithinDistance(target.position, 64)
        val local = nearby && (onAtoll() || inCaves() || insideCage())
        if (local) {
            val captures = Quest.jailCount[bot]
            if (withTimeoutOrNull(25_000) { handler.interactions.approachLocally(target, policy) } == true) return true
            if (!settle() || Quest.jailCount[bot] != captures) return false
        }
        return handler.interactions.approach(target, policy, timeout = 160.seconds, allowOutOfView = true,
            canContinue = actions::live) ||
            (nearby && !local &&
                withTimeoutOrNull(25_000) { handler.interactions.approachLocally(target, policy) } == true)
    }

    private suspend fun settle(): Boolean {
        if (!actions.await(35_000) { !bot.isLocked && !MmScenes.isWatching(bot) }) return false
        val overlay = bot.overlays.getOverlay(StandardInterface::class.java)
        if (overlay?.id == 12140 || MmScenes.isChapterCard(bot)) handler.widgets.clickCloseInterface()
        return true
    }

    private suspend fun dialogue(options: Array<out String>, timeout: Long, done: () -> Boolean,
                                 start: suspend () -> Boolean): Boolean {
        val previous = bot.dialogues
        val previousPage = bot.overlays.getOverlay(DialogueInterface::class.java)
        val reflex = bot.reflex.isDisableDialogueReflex
        val captures = Quest.jailCount[bot]
        var queue: DialogueQueue? = null
        var last: DialogueInterface? = null
        var clickTick = 0L
        var attempts = 1
        val chosen = mutableSetOf<String>()
        try {
            bot.reflex.isDisableDialogueReflex = true
            if (!start()) return false
            var tryAgain = bot.world.currentTick + 8
            return withTimeoutOrNull(timeout) {
                while (actions.live()) {
                    if (Quest.jailCount[bot] != captures || Quest.unconscious.on(bot)) return@withTimeoutOrNull false
                    if (done() && !bot.isLocked && !MmScenes.isWatching(bot)) return@withTimeoutOrNull true
                    val current = bot.overlays.getOverlay(DialogueInterface::class.java)
                    val active = bot.dialogues
                    if (last == null && attempts < 3 && !bot.overlays.hasWindow() && !bot.isLocked &&
                        !MmScenes.isWatching(bot) && bot.world.currentTick >= tryAgain) {
                        attempts++
                        if (!start()) return@withTimeoutOrNull false
                        tryAgain = bot.world.currentTick + 8
                    }
                    if (!bot.isLocked && current != null && current !== previousPage &&
                        (active == null || active !== previous && (active.owns(current) || last != null)) &&
                        (last !== current || bot.world.currentTick >= clickTick)) {
                        if (active?.owns(current) == true) queue = active
                        val sent = if (current is OptionDialogue) {
                            if (current === last) {
                                delay(100)
                                continue
                            }
                            val choice = options.firstOrNull { it in current.options && it !in chosen }
                                ?: return@withTimeoutOrNull false
                            if (choice != "@blu@Return to previous menu.") chosen += choice
                            handler.widgets.clickDialogueOption(choice)
                        } else bot.output.sendContinueDialogue()
                        if (!sent) return@withTimeoutOrNull false
                        last = current
                        clickTick = bot.world.currentTick + 2
                    }
                    delay(100)
                }
                false
            } == true
        } finally {
            bot.reflex.isDisableDialogueReflex = reflex
            val ownedQueue = queue
            if (ownedQueue != null && ownedQueue === bot.dialogues &&
                ownedQueue.owns(bot.overlays.getOverlay(DialogueInterface::class.java))) {
                bot.overlays.closeWindows()
                if (bot.dialogues === ownedQueue) bot.resetDialogues()
            }
        }
    }
}
