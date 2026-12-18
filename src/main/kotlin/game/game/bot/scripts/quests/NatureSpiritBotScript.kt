package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFood
import api.bot.boss.BossFood
import api.bot.script.BotScript
import api.predef.*
import game.content.mortMyre.MortMyre
import game.content.mortMyre.MortMyre.Blossom
import game.content.mortMyre.MortMyreGhasts
import game.content.natureSpirit.NatureSpirit as Quest
import game.content.natureSpirit.NatureSpiritDialogue as Story
import game.content.natureSpirit.NatureSpiritScene
import game.content.priestInPeril.PriestInPeril
import game.obj.entrances.Entrance
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Finds Filliman, performs the three-stone ritual, and releases three ghasts through normal player actions.
 *
 * @author lare96
 */
class NatureSpiritBotScript(bot: Bot, private val data: NatureSpiritData = NatureSpiritData()) : BotScript(bot) {
    companion object {
        private val gate = Position(3443, 3458)
        private val exit = Position(3442, 9733, 1)
        private val logs = Position(3429, 3331)
        private val ghasts = listOf(Position(3420, 3333), Position(3417, 3337), Position(3430, 3344))
        private val pouchSpawn = Position(3440, 9740, 1)
        private val food = BankFood.Budget(minimumBiteHealing = 4, requiredHealing = 72)
        private var Bot.natureSpiritRetryAt by Attr.long().persist("nature_spirit_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE || !Quest.canStart(bot) || bot.state != EntityState.ACTIVE ||
                !ActionSafety.NON_COMBAT.allows(bot) || bot.controllers.primary.javaClass != PlayerController::class.java ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.natureSpiritRetryAt) return false
            return stage > Quest.UNSTARTED ||
                (bot.position.isWithinDistance(Quest.drezel, 18) || bot.position.isWithinDistance(Position(3441, 3460), 18)) &&
                    owns(bot, Quest.AMULET) && owns(bot, MortMyre.SILVER_SICKLE) &&
                    bot.attack.staticLevel >= 25 && bot.strength.staticLevel >= 25 && bot.hitpoints.staticLevel >= 25
        }

        private fun owns(bot: Bot, item: Int) = item in bot.inventory || item in bot.equipment || item in bot.bank
    }

    /**
     * Saves the deadline. The next interaction is selected from the actual quest and inventory state.
     *
     * @author lare96
     */
    class NatureSpiritData : QuestAttemptData(25.minutes.inWholeMilliseconds)

    private val actions = QuestBotActions(bot)
    private var objective = "speak to Drezel"
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val reflex = bot.reflex.isDisableCombatReflex
        bot.reflex.isDisableCombatReflex = true
        try {
            withTimeoutOrNull((data.deadline - System.currentTimeMillis()).coerceAtLeast(1)) {
                var misses = 0
                while (actions.live() && stage() < Quest.COMPLETE) {
                    if (step()) misses = 0 else if (++misses >= 3) break
                    delay(650)
                }
            }
        } finally {
            bot.reflex.isDisableCombatReflex = reflex
        }
        if (stage() < Quest.COMPLETE) {
            failure = "Could not $objective at ${bot.position}, quest stage ${stage()}."
            bot.log("Nature Spirit: $failure")
            bot.natureSpiritRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private fun stage() = Quest.stage(bot)
    private fun inGrotto() = Quest.interior.isWithinDistance(bot.position, 12)
    private fun onIsland() = bot.z == 0 && bot.x in 3436..3444 && bot.y in 3331..3342

    private suspend fun step(): Boolean {
        if (!Quest.canStart(bot)) {
            objective = "meet both story prerequisites"
            return false
        }
        if (bot.overlays.has(DialogueInterface::class.java)) {
            if (!output.sendCloseInterface() || !actions.await(4_000L) { !bot.overlays.has(DialogueInterface::class.java) }) return false
        }
        if (bot.healthPercent < 45 && !BossFood.eat(bot, food)) {
            objective = "recover enough health to continue"
            return BankFood.carriedHealing(bot, food) == 0 && restockFood()
        }
        if (stage() in Quest.ENTERED_SWAMP..Quest.THIRD_GHAST && !Quest.ghostSpeak(bot)) {
            objective = "equip a Ghostspeak amulet"
            return carry(Quest.AMULET) && handler.equipment.equip(Quest.AMULET)
        }
        return when (stage()) {
            Quest.UNSTARTED -> acceptQuest()
            Quest.STARTED -> enterSwamp()
            Quest.ENTERED_SWAMP, Quest.FAILED_TALK -> {
                objective = "speak to Filliman with the Ghostspeak amulet"
                reachCamp() && talk(Quest.FILLIMAN, Quest.filliman, Story.GHOSTSPEAK) { stage() >= Quest.SPOKEN }
            }
            Quest.SPOKEN -> useMirror()
            Quest.REFLECTION -> returnJournal()
            Quest.RETURNED_JOURNAL -> {
                objective = "learn about the ritual and get the Bloom scroll"
                reachCamp() && talk(Quest.FILLIMAN, Quest.filliman, Story.HELP_FILLIMAN) { stage() >= Quest.RECEIVED_SCROLL }
            }
            Quest.RECEIVED_SCROLL -> {
                objective = "receive Drezel's blessing"
                leaveCamp() && (bot.y >= gate.y || crossSwampGate(enter = false)) &&
                    actions.talk(Quest.DREZEL, Quest.drezel, playerSpeech = setOf(Story.BLESS_ME)) {
                        stage() >= Quest.BLESSED
                    }
            }
            Quest.BLESSED, Quest.CAST_SCROLL -> {
                objective = "use the Bloom scroll and harvest a fresh fungus"
                if (bot.y >= gate.y && !crossSwampGate(enter = true)) return false
                stage() == Quest.CAST_SCROLL && leaveCamp() && harvest(scroll = true) ||
                    ensureScroll() && leaveCamp() && harvest(scroll = true)
            }
            Quest.PICKED_FUNGUS -> {
                objective = "tell Filliman about the fungus"
                reachCamp() && talk(Quest.FILLIMAN, Quest.filliman, playerSpeech = setOf(Story.PICKED_FUNGUS)) {
                    stage() >= Quest.IDENTIFIED_FUNGUS
                }
            }
            Quest.IDENTIFIED_FUNGUS -> ritual()
            Quest.RITUAL -> {
                objective = "enter the grotto for the transformation"
                enterGrotto() && stage() >= Quest.ENTERED_GROTTO
            }
            Quest.ENTERED_GROTTO -> {
                objective = "watch Filliman's transformation"
                enterGrotto() && talk(Quest.FILLIMAN, Quest.interior) { stage() >= Quest.TRANSFORMED }
            }
            Quest.TRANSFORMED -> {
                objective = "bring a silver sickle to the Nature Spirit"
                carry(MortMyre.SILVER_SICKLE) && enterGrotto() &&
                    talk(Quest.SPIRIT, Quest.interior) { stage() >= Quest.BLESSED_SICKLE }
            }
            in Quest.BLESSED_SICKLE..Quest.SECOND_GHAST -> prepareOrFight()
            Quest.THIRD_GHAST -> {
                objective = "report the three ghasts to the Nature Spirit"
                enterGrotto() && talk(Quest.SPIRIT, Quest.interior) { stage() == Quest.COMPLETE }
            }
            else -> false
        }
    }

    private suspend fun acceptQuest(): Boolean {
        objective = "accept Drezel's request"
        if (!Quest.ghostSpeak(bot) && !carry(Quest.AMULET)) return false
        when {
            PriestInPeril.stage(bot) == PriestInPeril.COMPLETE ->
                return actions.talk(Quest.DREZEL, Quest.drezel) { PriestInPeril.stage(bot) == PriestInPeril.WARNED }
            !PriestInPeril.owns(bot, PriestInPeril.WOLFBANE) ->
                return actions.talk(Quest.DREZEL, Quest.drezel) { PriestInPeril.owns(bot, PriestInPeril.WOLFBANE) }
        }
        return actions.talk(Quest.DREZEL, Quest.drezel, Story.OTHER_QUEST, Story.OFFER_HELP, Story.LOOK_FOR_FILLIMAN,
            Story.ACCEPT) { stage() >= Quest.STARTED }
    }

    private suspend fun enterSwamp(): Boolean {
        objective = "enter Mort Myre"
        return crossSwampGate(enter = true) && stage() >= Quest.ENTERED_SWAMP
    }

    private suspend fun crossSwampGate(enter: Boolean): Boolean {
        val approach = gate.translate(0, if (enter) 1 else -1)
        return actions.walk(approach) && cross(3507, gate) { (bot.y < gate.y) == enter }
    }

    private suspend fun useMirror(): Boolean {
        objective = "show Filliman his missing reflection"
        if (!reachCamp()) return false
        if (!actions.has(Quest.MIRROR)) {
            if (Quest.MIRROR in bot.bank) return carry(Quest.MIRROR)
            if (!actions.loot(Quest.MIRROR, Quest.bowl) &&
                (!actions.loot(Quest.BOWL, Quest.bowl, wait = 40_000L) || !actions.loot(Quest.MIRROR, Quest.bowl))) return false
        }
        return talk(Quest.FILLIMAN, Quest.filliman, item = Quest.MIRROR, playerSpeech = setOf(Story.SHOW_MIRROR)) {
            stage() >= Quest.REFLECTION
        }
    }

    private suspend fun returnJournal(): Boolean {
        objective = "find and return Filliman's journal"
        if (!reachCamp()) return false
        if (!actions.has(Quest.JOURNAL)) {
            if (!actions.click(MortMyre.GROTTO_TREE, Quest.tree, 2) || !actions.await { actions.has(Quest.JOURNAL) }) return false
            if (bot.overlays.has(DialogueInterface::class.java) &&
                (!output.sendContinueDialogue() || !actions.await(4_000L) { !bot.overlays.has(DialogueInterface::class.java) })) return false
        }
        return talk(Quest.FILLIMAN, Quest.filliman, item = Quest.JOURNAL) { stage() >= Quest.RETURNED_JOURNAL }
    }

    private suspend fun ensureScroll(): Boolean = actions.has(Quest.SCROLL) ||
        reachCamp() && talk(Quest.FILLIMAN, Quest.filliman, Story.ANOTHER_SCROLL) { actions.has(Quest.SCROLL) }

    private suspend fun ritual(): Boolean {
        objective = "place the offerings and stand on the faith stone"
        if (Quest.offerings(bot) and Quest.NATURE_OFFERED == 0) {
            if (!actions.has(MortMyre.FUNGUS) && (!ensureScroll() || !leaveCamp() || !harvest(scroll = true))) return false
            if (!reachCamp() || !offer(MortMyre.FUNGUS, Quest.NATURE_STONE, Quest.natureStone, Quest.NATURE_OFFERED)) return false
        }
        if (Quest.offerings(bot) and Quest.SPIRIT_OFFERED == 0) {
            val scroll = if (actions.has(Quest.USED_SCROLL)) Quest.USED_SCROLL else Quest.SCROLL
            if (!actions.has(scroll) && !ensureScroll()) return false
            if (!reachCamp() || !offer(scroll, Quest.SPIRIT_STONE, Quest.spiritStone, Quest.SPIRIT_OFFERED)) return false
        }
        return reachCamp() && actions.walk(Quest.faithStone) &&
            talk(Quest.FILLIMAN, Quest.filliman, Story.SOLVED_PUZZLE) { stage() >= Quest.RITUAL }
    }

    private suspend fun offer(item: Int, stone: Int, tile: Position, flag: Int): Boolean {
        val obj = actions.objectAt(stone, tile) ?: return false
        return handler.inventory.useItem(item).onObject(obj, actions::live) &&
            actions.await { Quest.offerings(bot) and flag != 0 }
    }

    private suspend fun prepareOrFight(): Boolean {
        val previous = stage()
        if (previous >= Quest.FILLED_POUCH && BankFood.carriedHealing(bot, food) < 24 &&
            BankFood.availableHealing(BankFood.stock(bot.bank), food) > 0) {
            objective = "restock food before fighting ghasts"
            return restockFood()
        }
        if (previous >= Quest.FILLED_POUCH && charges() > 0) return fightGhast()
        if (previous >= Quest.FILLED_POUCH && visibleGhast(bot.position) != null) return fightGhast()
        if (!actions.has(MortMyre.EMPTY_POUCH) && charges() == 0) {
            objective = "recover a druid pouch"
            if (!enterGrotto() || !actions.loot(MortMyre.EMPTY_POUCH, pouchSpawn, wait = 25_000L)) return false
        }
        if (previous < Quest.PICKED_BLOOM || blossomCount() < 3) {
            objective = "cast the sickle's Bloom and collect swamp plants"
            if (!ensureSickle()) return false
            if (bot.prayer.level == 0 && (!enterGrotto() || !actions.click(MortMyre.NATURE_ALTAR, Quest.pool) ||
                    !actions.await { bot.prayer.level > 0 })) return false
            return leaveCamp() && harvest(scroll = false)
        }
        objective = "fill the druid pouch"
        val pouch = if (charges() > 0) MortMyre.DRUID_POUCH else MortMyre.EMPTY_POUCH
        val before = charges()
        return clickItem(1, pouch) && actions.await { charges() > before }
    }

    private suspend fun ensureSickle(): Boolean {
        if (actions.has(MortMyre.BLESSED_SICKLE)) return true
        if (MortMyre.BLESSED_SICKLE in bot.bank || MortMyre.BLESSED_SICKLE in bot.equipment) {
            return carry(MortMyre.BLESSED_SICKLE)
        }
        if (!carry(MortMyre.SILVER_SICKLE) || !enterGrotto()) return false
        val altar = actions.objectAt(MortMyre.NATURE_ALTAR, Quest.pool) ?: return false
        return handler.inventory.useItem(MortMyre.SILVER_SICKLE).onObject(altar, actions::live) &&
            actions.await { actions.has(MortMyre.BLESSED_SICKLE) }
    }

    private suspend fun harvest(scroll: Boolean): Boolean {
        if (!logs.isWithinDistance(bot.position, 12) && !actions.walk(logs.translate(0, -1), 2)) return false
        val blossoms = if (scroll) listOf(Blossom.LOG) else Blossom.entries
        val plants = bot.world.locator.findObjects(logs, 9) { plant ->
            plant.position.z == 0 && blossoms.any { plant.id == it.rotting || plant.id == it.bloomed }
        }.sortedBy { it.position.computeLongestDistance(bot.position) }
        val before = blossomCount()
        for (plant in plants.take(6)) {
            if (!handler.interactions.approach(plant, timeout = 16.seconds, allowOutOfView = true, canContinue = actions::live) ||
                !plant.position.isWithinDistance(bot.position, 1)) continue
            val blossom = blossoms.first { plant.id == it.rotting || plant.id == it.bloomed }
            val item = if (scroll) Quest.SCROLL else MortMyre.BLESSED_SICKLE
            if (actions.objectAt(blossom.bloomed, plant.position) == null) {
                if (!clickItem(if (scroll) 1 else 3, item)) continue
                if (!actions.await(4_000L) { actions.objectAt(blossom.bloomed, plant.position) != null }) continue
            }
            if (actions.click(blossom.bloomed, plant.position, 2) && actions.await(4_000L) { blossomCount() > before }) return true
        }
        return false
    }

    private suspend fun fightGhast(): Boolean {
        objective = "reveal and defeat the next ghast"
        if (!leaveCamp() || bot.y >= gate.y && !crossSwampGate(enter = true)) return false
        var target = visibleGhast(bot.position)
        if (target == null) {
            for (spot in ghasts.sortedBy { it.computeLongestDistance(bot.position) }) {
                if (!actions.walk(spot, 2)) continue
                target = visibleGhast(bot.position)
                if (target == null) {
                    val hidden = bot.world.locator.findNearestNpc(bot, 7) {
                        it.id == MortMyreGhasts.INVISIBLE && it.isAlive && it.isViewableFrom(bot)
                    }
                    if (hidden != null && charges() > 0) handler.inventory.useItem(MortMyre.DRUID_POUCH).onNpc(hidden, actions::live)
                    actions.await(20_000L) { visibleGhast(bot.position).also { target = it } != null }
                }
                if (target != null) break
            }
        }
        val npc = target ?: return false
        val before = stage()
        if (!actions.clickNpc(npc, 3, InteractionPolicy.STANDARD_SIZE)) return false
        val killed = withTimeoutOrNull(75.seconds) {
            while (actions.live() && npc.isAlive && npc.state == EntityState.ACTIVE && npc.id == MortMyreGhasts.VISIBLE) {
                if (bot.healthPercent < 45 && !BossFood.eat(bot, food) &&
                    BankFood.carriedHealing(bot, food) == 0) return@withTimeoutOrNull false
                delay(300)
            }
            !npc.isAlive
        } == true
        return killed && actions.await(6_000L) { stage() > before }
    }

    private fun visibleGhast(at: Position): Npc? = bot.world.locator.findNpcs(at, 9) {
        it.id == MortMyreGhasts.VISIBLE && it.isAlive && it.isViewableFrom(bot) &&
            (it.combat.target == null || it.combat.target === bot)
    }.minByOrNull { it.position.computeLongestDistance(bot.position) }

    private suspend fun enterGrotto(): Boolean {
        if (inGrotto()) return true
        return reachCamp() && cross(Entrance.GROTTO_IN.id, Quest.entrance, ::inGrotto)
    }

    private suspend fun reachCamp(): Boolean {
        if (inGrotto() && !exitGrotto()) return false
        return onIsland() || (actions.walk(MortMyre.SOUTH_BRIDGE, 1) &&
            cross(MortMyre.BRIDGE, MortMyre.SOUTH_BRIDGE, ::onIsland))
    }

    private suspend fun exitGrotto() = !inGrotto() || cross(Entrance.GROTTO_OUT_2.id, exit) { !inGrotto() }

    private suspend fun leaveCamp() = exitGrotto() &&
        (!onIsland() || cross(MortMyre.BRIDGE, MortMyre.NORTH_BRIDGE) { !onIsland() })

    private suspend fun cross(id: Int, at: Position, arrived: () -> Boolean): Boolean =
        actions.click(id, at) && actions.await(15_000L) { !bot.isLocked && arrived() }

    private suspend fun talk(id: Int, at: Position, vararg options: String, item: Int? = null,
                             playerSpeech: Set<String> = emptySet(), done: () -> Boolean): Boolean {
        if (done()) return true
        val speaker = bot.world.locator.findNpcs(at, 0) { it.id == id && NatureSpiritScene.owns(bot, it) }.firstOrNull()
            ?: return false
        if (!actions.walk(at.translate(0, -1))) return false
        return BotNpcDialogues.respond(bot, speaker, options.toList(), timeout = 20.seconds,
            allowed = actions::live, completed = done, playerSpeech = playerSpeech, advanceSpeech = true) {
            if (item == null) output.sendNpcInteraction(1, speaker)
            else handler.inventory.useItem(item).onNpc(speaker, actions::live)
        } || actions.await(4_000L, done)
    }

    private suspend fun restockFood(): Boolean {
        val available = BankFood.availableHealing(BankFood.stock(bot.bank), food)
        if (available == 0 || !leaveCamp()) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank, allowed = actions::live)) return false
        return try {
            val rotten = MortMyreGhasts.ROTTEN_FOOD
            if (actions.has(rotten) && !handler.banking.depositAll(rotten)) return false
            BankFood.takeHealing(bot, food.copy(requiredHealing = minOf(food.requiredHealing,
                BankFood.carriedHealing(bot, food) + available)))
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun carry(item: Int): Boolean {
        if (actions.has(item)) return true
        val equipped = bot.equipment.computeIndexForId(item)
        if (equipped >= 0) return handler.equipment.unequip(equipped)
        if (item !in bot.bank || !leaveCamp()) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank, allowed = actions::live)) return false
        return try {
            handler.banking.withdrawUnnoted(Item(item), actions::live)
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private fun clickItem(action: Int, item: Int): Boolean {
        val index = bot.inventory.computeIndexForId(item)
        return index >= 0 && output.sendInventoryItemClick(action, index, item)
    }

    private fun charges() = bot.inventory.computeAmountForId(MortMyre.DRUID_POUCH)
    private fun blossomCount() = Blossom.entries.sumOf { bot.inventory.computeAmountForId(it.item) }
}