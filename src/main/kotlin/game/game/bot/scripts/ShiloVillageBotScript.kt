package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.bank.BankFood
import api.bot.boss.BossFood
import api.combat.death.DeathHookHandler.deathItems
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.webwalk.plan.PathfinderWalkEstimator
import com.google.gson.JsonObject
import game.content.junglePotion.JunglePotion
import game.content.shiloVillage.AhZaRhoon as Temple
import game.content.shiloVillage.Nazastarool
import game.content.shiloVillage.ShiloArtifacts
import game.content.shiloVillage.ShiloDialogue as Dialogue
import game.content.shiloVillage.ShiloTombs as Tombs
import game.content.shiloVillage.ShiloVillage as Quest
import game.content.shiloVillage.ShiloVillage.Clue
import game.skill.smithing.BarType
import game.skill.smithing.Smithing
import game.skill.smithing.smithBar.SmithingInterface
import game.skill.smithing.smithBar.SmithingTable
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.GiveItemDialogue
import io.luna.game.model.mob.dialogue.NpcDialogue
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.PlayerDialogue
import io.luna.game.model.mob.dialogue.TextDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Plays Shilo Village using the same dialogue, exploration, crafting and combat interactions as a player.
 *
 * @author lare96
 */
class ShiloVillageBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {

    companion object {
        private const val ATTEMPT_MS = 45 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private val food = BankFood.Budget(minimumBiteHealing = 5, requiredHealing = 0)
        private var Bot.shiloRetryAt by Attr.long().persist("shilo_village_bot_retry_at")
        private val lightSources = Quest.lights + Quest.UNLIT_TORCH
        private val berviriusEntranceOptions = listOf(Tombs.ENTER_BERVIRIUS)
        private val cairnApproach = Position(2803, 3007)
        private val taiBwoAnvil = Position(2790, 3101)

        fun eligible(bot: Bot): Boolean = Quest.canStart(bot) && !Quest.complete(bot) &&
            bot.state == EntityState.ACTIVE && bot.isAlive && !bot.preferences.isSkiller &&
            bot.skill(Skill.AGILITY).staticLevel >= 32 && bot.skill(Skill.CRAFTING).staticLevel >= 20 &&
            bot.skill(Skill.HITPOINTS).staticLevel >= 55 && !bot.overlays.hasWindow() && !bot.combat.inCombat() &&
            bot.controllers.primary.javaClass == PlayerController::class.java &&
            System.currentTimeMillis() >= bot.shiloRetryAt &&
            (Quest.stage(bot) != Quest.NOT_STARTED || bot.position.isWithinDistance(Dialogue.mosolPosition, 150))
    }

    /**
     * Persists the attempt's deadline when the normal bot stack saves the script.
     *
     * @author lare96
     */
    class Data : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS
            private set

        override fun load(data: JsonObject) {
            deadline = data.get("deadline")?.asLong ?: deadline
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override fun allowsLoot(item: GroundItem) = item.id == Quest.REMAINS || item in bot.deathItems
    private val localPaths = PathfinderWalkEstimator(bot.world.collisionManager, longRange = false)
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        if (Quest.complete(bot)) return true
        var objective = "check the Jungle Potion prerequisite"
        suspend fun step(label: String, action: suspend () -> Boolean): Boolean {
            objective = label
            bot.log("Shilo Village: " + label + ".")
            repeat(8) {
                if (!live()) return false
                if (action()) return true
                delay(600)
            }
            return false
        }

        val result = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            if (!Quest.canStart(bot)) return@withTimeoutOrNull false
            if (stage() < Quest.ENTERED_TEMPLE &&
                !step("prepare tools, supplies and food", ::prepare)) return@withTimeoutOrNull false
            if (stage() == Quest.NOT_STARTED) {
                if (bot.bank.contains(Quest.BELT) && !has(Quest.BELT) &&
                    !step("withdraw Mosol Rei's belt") { ensure(Quest.BELT, 1) }) return@withTimeoutOrNull false
                if (!has(Quest.BELT) && !step("accept Mosol Rei's request") {
                        surface() && talk(Quest.MOSOL, Dialogue.mosolPosition,
                            listOf(Dialogue.WHY_RUN, Dialogue.WHO_IS_SHE, Dialogue.WHAT_CAN_WE_DO,
                                Dialogue.SEE_SHAMAN, Dialogue.TAKE_BELT), done = { has(Quest.BELT) })
                    }) return@withTimeoutOrNull false
                if (!step("show the Wampum belt to Trufitus and agree to investigate") {
                        show(Quest.BELT, listOf(Dialogue.LEGEND, Dialogue.LOOK_FOR_TEMPLE, Dialogue.ACCEPT)) {
                            stage() >= Quest.STARTED
                        }
                    }) return@withTimeoutOrNull false
            }
            if (stage() < Quest.ENTERED_TEMPLE && !step("excavate, light and rope the fissure", ::enterTemple)) {
                return@withTimeoutOrNull false
            }
            if (stage() <= Quest.LEFT_TEMPLE && !step("investigate Ah Za Rhoon", ::investigateTemple)) {
                return@withTimeoutOrNull false
            }
            if (stage() <= Quest.ENTERED_BERVIRIUS && !step("study the evidence and inspect Bervirius' tomb", ::investigateBervirius)) {
                return@withTimeoutOrNull false
            }
            if (stage() == Quest.ENTERED_BERVIRIUS && !step("make the ward and unlock Rashiliyia's tomb", ::unlockTomb)) {
                return@withTimeoutOrNull false
            }
            if (!has(Quest.REMAINS) && !step("challenge Nazastarool and retrieve the remains", ::tombEncounter)) {
                return@withTimeoutOrNull false
            }
            step("lay Rashiliyia to rest with Bervirius", ::finale)
        } == true

        if (!result && !Quest.complete(bot)) {
            failure = "Could not " + objective + " at " + bot.position + " (stage " + stage() + ")."
            bot.log("Shilo Village: " + failure)
            bot.shiloRetryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun prepare(): Boolean {
        val stage = stage()
        val supplies = linkedMapOf(Quest.CHISEL to 1, Quest.BONES to 3)
        if (stage < Quest.DUG_MOUND) supplies[Quest.SPADE] = 1
        if (stage < Quest.LIT_MOUND && lightSources.none(::has)) supplies[Quest.UNLIT_TORCH] = 1
        if (stage < Quest.LIT_MOUND && Quest.lights.none(::has)) supplies[Quest.TINDERBOX] = 1
        if (stage < Quest.ROPED_MOUND) supplies[Quest.ROPE] = 1
        for ((id, amount) in supplies) if (!ensure(id, amount)) return false
        return handler.inventory.hasAnyFood(5) || ensure(379, 6)
    }

    private suspend fun ensure(id: Int, amount: Int): Boolean {
        val missing = amount - bot.inventory.computeAmountForId(id)
        if (missing <= 0) return true
        if (bot.bank.contains(Item(id, missing))) {
            val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
            if (!handler.banking.open(bank)) return false
            return try {
                handler.banking.withdrawUnnoted(Item(id, missing), ::live)
            } finally {
                bot.overlays.closeWindows()
            }
        }
        return handler.shop.obtainWantedItem(id, amount)
    }

    private suspend fun enterTemple(): Boolean {
        if (Temple.inside(bot.position)) return stage() >= Quest.ENTERED_TEMPLE
        val mound = objectAt(Temple.mound, 2217..2219) ?: return false
        if (stage() == Quest.STARTED && !click(mound, done = { stage() >= Quest.FOUND_MOUND })) return false
        if (stage() == Quest.FOUND_MOUND &&
            !click(mound, 2, done = { stage() >= Quest.SEARCHED_MOUND })) return false
        if (stage() == Quest.SEARCHED_MOUND &&
            !use(Quest.SPADE, mound) { stage() >= Quest.DUG_MOUND }) return false
        if (stage() == Quest.DUG_MOUND) {
            if (Quest.lights.none(::has) && !combine(Quest.TINDERBOX, Quest.UNLIT_TORCH, Quest.TORCH)) return false
            val lit = Quest.lights.firstOrNull(::has) ?: return false
            if (!use(lit, mound) { stage() >= Quest.LIT_MOUND }) return false
        }
        if (stage() == Quest.LIT_MOUND &&
            !use(Quest.ROPE, mound) { stage() >= Quest.ROPED_MOUND }) return false
        return click(mound, 2, listOf(Temple.ENTER), done = { Temple.inside(bot.position) })
    }

    private suspend fun investigateTemple(): Boolean {
        if (!has(Quest.PLAQUE) && !clue(Clue.PLAQUE)) {
            if (!enterTemple() || !useAt(Quest.CHISEL, Temple.stone, 2221) { has(Quest.PLAQUE) }) return false
        }
        if ((!has(Quest.TATTERED) && !clue(Clue.TATTERED)) || (!has(Quest.CRUMPLED) && !clue(Clue.CRUMPLED)) ||
            listOf(Quest.ZADIMUS_REMAINS, Quest.SHARD, Quest.KEY).none(::has)) {
            if (!enterTemple()) return false
            if (bot.y >= 9344 && !clickAt(Temple.northRubble, 2220, 2, listOf(Temple.WRIGGLE)) { bot.y < 9344 }) return false
            if (!has(Quest.TATTERED) && !clue(Clue.TATTERED) &&
                !clickAt(Temple.bookcase, 2222, 2, listOf(Temple.SEARCH_BOOKCASE)) { has(Quest.TATTERED) }) return false
            if (!has(Quest.CRUMPLED) && !clue(Clue.CRUMPLED) &&
                !clickAt(Temple.sacks, 2223, 2) { has(Quest.CRUMPLED) }) return false
            if (listOf(Quest.ZADIMUS_REMAINS, Quest.SHARD, Quest.KEY).none(::has) &&
                !clickAt(Temple.gallows, 2224, 2, listOf(Temple.REMOVE_REMAINS)) { has(Quest.ZADIMUS_REMAINS) }) return false
        }
        if (!clue(Clue.TATTERED) && !read(Quest.TATTERED, listOf("Yes please.")) { clue(Clue.TATTERED) }) return false
        if (!clue(Clue.CRUMPLED) && !read(Quest.CRUMPLED, listOf("Yes please.")) { clue(Clue.CRUMPLED) }) return false
        return leaveTemple()
    }

    private suspend fun investigateBervirius(): Boolean {
        if (!clue(Clue.PLAQUE) && !show(Quest.PLAQUE) { clue(Clue.PLAQUE) }) return false
        if (has(Quest.ZADIMUS_REMAINS)) {
            if (!walk(Quest.burialGround) ||
                !read(Quest.ZADIMUS_REMAINS, speakers = setOf(Quest.ZADIMUS)) { has(Quest.SHARD) }) return false
        }
        if (stage() == Quest.ENTERED_BERVIRIUS && clue(Clue.NOTES) &&
            (has(Quest.POMMEL) || has(Quest.IVORY) || has(Quest.BEADS) || Quest.wearingBeads(bot))) return true
        if (!Quest.wearingBeads(bot) && !has(Quest.BEADS) && !obtainWire()) return false
        val spaces = listOf(Quest.NOTES, Quest.CRYSTAL).count { !has(it) } +
            if (listOf(Quest.POMMEL, Quest.IVORY, Quest.BEADS).none(::has) && !Quest.wearingBeads(bot)) 1 else 0
        if (!makeSpaceForEvidence(spaces) || !enterBervirius()) return false
        return clickAt(Tombs.berviriusDolmen, Tombs.BERVIRIUS_DOLMEN, 2) {
            clue(Clue.NOTES) && (has(Quest.POMMEL) || has(Quest.IVORY) || has(Quest.BEADS) || Quest.wearingBeads(bot))
        }
    }

    private suspend fun obtainWire(): Boolean {
        if (has(Quest.BRONZE_WIRE)) return true
        if (!mainland()) return false
        val table = SmithingTable.OTHER
        val recipe = SmithingTable.ID_TO_ITEM.getValue(Quest.BRONZE_WIRE)
        if (bot.bank.contains(Quest.BRONZE_WIRE) || bot.skill(Skill.SMITHING).level < recipe.level) {
            return ensure(Quest.BRONZE_WIRE, 1)
        }

        val bar = BarType.BRONZE.id
        if (!ensure(bar, 1) || !ensure(Smithing.HAMMER, 1)) return false
        val anvil = bot.world.locator.findObjectsOnTile(taiBwoAnvil) {
            it.id in Smithing.ANVIL_OBJECTS && it.state == EntityState.ACTIVE
        }.firstOrNull() ?: return false
        if (!approach(anvil) || !handler.inventory.useItem(bar).onObject(anvil, ::live) ||
            !waitFor { bot.overlays.getOverlay(SmithingInterface::class.java) != null }) return false
        return bot.output.sendItemWidgetClick(1, table.slotId, table.widgetId, Quest.BRONZE_WIRE) &&
            waitFor { has(Quest.BRONZE_WIRE) }
    }

    private suspend fun makeSpaceForEvidence(spaces: Int): Boolean {
        if (bot.inventory.computeRemainingSize() >= spaces) return true
        for (usedTool in listOf(Quest.SPADE, Quest.TINDERBOX)) {
            if (has(usedTool)) handler.inventory.dropItem(usedTool)
            if (bot.inventory.computeRemainingSize() >= spaces) return true
        }
        return false
    }

    private suspend fun unlockTomb(): Boolean {
        if (!Quest.wearingBeads(bot) && !has(Quest.BEADS)) {
            if (!obtainWire()) return false
            if (!has(Quest.IVORY) && !combine(Quest.CHISEL, Quest.POMMEL, Quest.IVORY)) return false
            if (!combine(Quest.IVORY, Quest.BRONZE_WIRE, Quest.BEADS)) return false
        }
        if (!Quest.wearingBeads(bot) && !handler.equipment.equip(Quest.BEADS)) return false
        if (!mainland()) return false
        if (has(Quest.CRYSTAL) && bot.skill(Skill.PRAYER).level >= 10 && !clue(Clue.DOOR)) {
            if (!walk(Tombs.outside)) return false
            read(Quest.CRYSTAL, listOf(ShiloArtifacts.ACTIVATE_ONCE))
        }
        if (!clue(Clue.DOOR)) {
            val door = reveal() ?: return false
            if (!click(door, 2, done = { clue(Clue.DOOR) })) return false
        }
        if (!has(Quest.KEY) && !combine(Quest.CHISEL, Quest.SHARD, Quest.KEY)) return false
        val door = reveal() ?: return false
        return use(Quest.KEY, door) { stage() >= Quest.KEY_USED && Tombs.inRashiliyia(bot.position) }
    }

    private suspend fun tombEncounter(): Boolean {
        if (!Quest.wearingBeads(bot) && !handler.equipment.equip(Quest.BEADS)) return false
        if (!Tombs.inRashiliyia(bot.position)) {
            if (!surface()) return false
            val door = reveal() ?: return false
            if (!click(door, done = { Tombs.inRashiliyia(bot.position) })) return false
        }
        if (bot.x >= 2927 && bot.y > 9516 &&
            !clickAt(Tombs.ancientGate, 2256) { bot.y == 9516 }) return false
        if (bot.x >= 2927 && bot.y in 9513..9516 &&
            !clickAt(Tombs.upperRocks, Tombs.TOMB_ROCKS) { bot.y <= 9511 }) return false

        if (stage() == Quest.ENTERED_WITH_BEADS) {
            val door = objectAt(Tombs.innerDoor, Tombs.skeletalDoors) ?: return false
            while (stage() == Quest.ENTERED_WITH_BEADS) {
                val count = bot.inventory.computeAmountForId(Quest.BONES)
                if (!use(Quest.BONES, door) { bot.inventory.computeAmountForId(Quest.BONES) < count }) return false
            }
            // The final offering starts the native door action, which owns navigation until its crossing is done.
            waitFor(15_000) { bot.y > door.y }
        }

        val dolmen = objectAt(Tombs.dolmen, Tombs.RASH_DOLMEN..Tombs.RASH_DOLMEN) ?: return false
        if (!approach(dolmen)) {
            val shell = objectAt(Tombs.innerDoor, Tombs.skeletalDoors) ?: return false
            val before = bot.y
            if (!click(shell, done = { bot.y != before && bot.position.isWithinDistance(Tombs.innerDoor, 2) }) ||
                !approach(dolmen)) return false
        }
        while (!has(Quest.REMAINS) && live()) {
            if (clue(Clue.GHOST)) {
                val drop = bot.world.locator.findItems(dolmen.position, 2) { it.id == Quest.REMAINS && it.isVisibleTo(bot) }
                    .firstOrNull()
                if (drop != null && handler.loot.pickup(drop, ::live) && waitFor { has(Quest.REMAINS) }) return true
                return click(dolmen, 2, done = { has(Quest.REMAINS) })
            }
            val index = Quest.forms.indexOfFirst { !clue(it) }
            val phase = Quest.forms[index]
            if (form(index) == null && !click(dolmen, 2, done = { form(index) != null || clue(phase) })) return false
            if (clue(phase)) continue
            val target = form(index) ?: return false
            if (!handler.combat.prepareTrainingStyle() || !bot.output.sendNpcInteraction(3, target)) return false
            if (!waitFor(145_000) {
                    if (bot.healthPercent < 60) BossFood.eat(bot, food)
                    clue(phase)
                }) return false
        }
        return has(Quest.REMAINS)
    }

    private suspend fun finale(): Boolean {
        if (Quest.complete(bot)) return true
        if (!has(Quest.REMAINS)) return false
        if (!enterBervirius()) return false
        val dolmen = objectAt(Tombs.berviriusDolmen, Tombs.BERVIRIUS_DOLMEN..Tombs.BERVIRIUS_DOLMEN) ?: return false
        if (!approach(dolmen)) return false
        return dialogue(speakers = setOf(Quest.RASHILIYIA), done = { Quest.complete(bot) }) {
            handler.inventory.useItem(Quest.REMAINS).onObject(dolmen, ::live)
        }
    }

    private suspend fun reveal(): GameObject? {
        objectAt(Tombs.hillsideDoor, Tombs.hillsideDoors)?.let { return it }
        if (!clickAt(Tombs.hiddenPalm, Tombs.PALM, 2) { objectAt(Tombs.hillsideDoor, Tombs.hillsideDoors) != null }) return null
        return objectAt(Tombs.hillsideDoor, Tombs.hillsideDoors)
    }

    private suspend fun enterBervirius(): Boolean {
        if (Tombs.inBervirius(bot.position)) return true
        if (!surface()) return false
        if (!onCairn() && !crossToCairn()) return false
        if (!walk(Tombs.berviriusRocks.translate(0, -1))) return false
        return clickAt(Tombs.berviriusRocks, Tombs.BERVIRIUS_ROCKS, 2, berviriusEntranceOptions) {
            Tombs.inBervirius(bot.position)
        }
    }

    private suspend fun leaveTemple(): Boolean {
        if (!Temple.inside(bot.position)) return true
        if (bot.y < 9344 && !clickAt(Temple.southRubble, 2220, 2, listOf(Temple.WRIGGLE)) { bot.y >= 9344 }) return false
        if (clickAt(Temple.raftTable, 2226, 2, listOf(Temple.MAKE_RAFT)) { !Temple.inside(bot.position) }) return true
        return Temple.waterfalls.sortedBy { it.computeLongestDistance(bot.position) }.any {
            clickAt(it, 2225, 2, listOf(Temple.FOLLOW_PATH)) { !Temple.inside(bot.position) }
        }
    }

    private suspend fun surface(): Boolean {
        if (Temple.inside(bot.position)) return leaveTemple()
        if (Tombs.inBervirius(bot.position)) {
            return clickAt(Tombs.berviriusExit, Tombs.BERVIRIUS_EXIT) { !Tombs.inBervirius(bot.position) }
        }
        if (!Tombs.inRashiliyia(bot.position)) return bot.y < 6400 && bot.z == 0

        val exit = objectAt(Tombs.tombExit, Tombs.tombExitDoors) ?: return false
        if (bot.y <= 9516 || !approach(exit)) {
            if (bot.x < 2900 && bot.y in 9481..9490) {
                val door = objectAt(Tombs.innerDoor, Tombs.skeletalDoors) ?: return false
                if (!click(door, done = { bot.y <= 9480 })) return false
            }
            if (bot.y < 9516 && !clickAt(Tombs.lowerRocks, Tombs.TOMB_ROCKS) { bot.y == 9516 }) return false
            if (!clickAt(Tombs.ancientGate, 2256) { bot.y >= 9518 }) return false
        }
        return click(exit, done = { !Tombs.inRashiliyia(bot.position) })
    }

    private suspend fun crossToCairn(): Boolean {
        val mainland = Tombs.cairnMainland
        if (!bot.position.isWithinDistance(mainland, 36) || !walk(mainland)) {
            if (!walk(cairnApproach) || !walk(mainland)) return false
        }
        return clickAt(Tombs.cairnRock, Tombs.CAIRN_ROCKS) { bot.position == Tombs.cairnLanding }
    }

    private fun onCairn() = bot.z == 0 && bot.x in 2752..2791 && bot.y in 2955..3008 &&
        localPaths.ticks(bot.position, Tombs.cairnLanding) != null

    private suspend fun mainland() = surface() &&
        (!onCairn() || clickAt(Tombs.cairnReturn, Tombs.CAIRN_ROCKS) { bot.position == Tombs.cairnMainland })

    private suspend fun show(id: Int, choices: List<String> = emptyList(), done: (() -> Boolean)? = null): Boolean =
        mainland() && talk(JunglePotion.TRUFITUS, Dialogue.trufitusPosition, choices, id, done)

    private suspend fun talk(id: Int, at: Position, choices: List<String>, item: Int? = null, done: (() -> Boolean)?): Boolean {
        val npc = bot.world.locator.findNpcs(at, 10) { it.id == id && it.state == EntityState.ACTIVE && it.isAlive }
            .firstOrNull() ?: return false
        if (!handler.interactions.approach(npc, timeout = 180.seconds, allowOutOfView = true, canContinue = ::live)) return false
        return dialogue(choices, setOf(id), done) {
            if (item == null) bot.output.sendNpcInteraction(1, npc)
            else handler.inventory.useItem(item).onNpc(npc, ::live)
        }
    }

    private suspend fun read(id: Int, choices: List<String> = emptyList(), speakers: Set<Int> = emptySet(), done: (() -> Boolean)? = null) =
        dialogue(choices, speakers, done) { handler.inventory.clickItem(1, id) }

    private suspend fun combine(first: Int, second: Int, result: Int) =
        dialogue(done = { has(result) }) { handler.inventory.useItem(first).onItem(second) }

    private suspend fun useAt(id: Int, at: Position, objectId: Int, done: () -> Boolean): Boolean =
        objectAt(at, objectId..objectId)?.let { use(id, it, done) } == true

    private suspend fun use(id: Int, obj: GameObject, done: () -> Boolean): Boolean =
        approach(obj) && dialogue(done = done) { handler.inventory.useItem(id).onObject(obj, ::live) }

    private suspend fun clickAt(at: Position, id: Int, option: Int = 1, choices: List<String> = emptyList(),
                                done: () -> Boolean): Boolean =
        objectAt(at, id..id)?.let { click(it, option, choices, done) } == true

    private suspend fun click(obj: GameObject, option: Int = 1, choices: List<String> = emptyList(),
                              done: () -> Boolean): Boolean =
        approach(obj) && dialogue(choices, done = done) { bot.output.sendObjectInteraction(option, obj) }

    private suspend fun approach(obj: GameObject): Boolean {
        return try {
            if (obj.y >= 6400 || bot.position.isWithinDistance(obj.position, 35)) {
                val timeout = if (obj.y >= 6400) 100_000L else 30_000L
                withTimeoutOrNull(timeout) {
                    handler.interactions.approachLocally(obj, InteractionPolicy.STANDARD_SIZE)
                } == true
            } else {
                handler.interactions.approach(obj, timeout = 180.seconds, canContinue = ::live)
            }
        } catch (interrupted: CancellationException) {
            currentCoroutineContext().ensureActive()
            false
        }
    }

    private suspend fun walk(at: Position): Boolean {
        if (bot.position == at) return true
        return try {
            if (bot.position.isWithinDistance(at, 36)) {
                withTimeoutOrNull(45_000) { bot.navigator.navigate(at, false).await() == NavigationResult.REACHED } == true
            } else {
                handler.webWalkTo(at)
            }
        } catch (interrupted: CancellationException) {
            currentCoroutineContext().ensureActive()
            false
        }
    }

    private fun objectAt(at: Position, ids: IntRange): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id in ids && it.state == EntityState.ACTIVE }.firstOrNull()

    private fun form(index: Int): Npc? = bot.world.locator.findNpcs(bot.position, 12) {
        it is Nazastarool.Form && it.owner === bot && it.formNumber == index && it.isAlive && it.state == EntityState.ACTIVE
    }.firstOrNull()

    /**
     * Responds only to pages and exact choices opened by the initiating interaction.
     */
    private suspend fun dialogue(choices: List<String> = emptyList(), speakers: Set<Int> = emptySet(),
                                 done: (() -> Boolean)? = null, start: suspend () -> Boolean): Boolean {
        val previousReflex = bot.reflex.isDisableDialogueReflex
        fun page() = bot.overlays.getOverlay(DialogueInterface::class.java)
        val previousPage = page()
        if (previousPage != null) return false
        var expected = 0
        var handled: DialogueInterface? = null
        var sawPage = false
        var lastAction = System.currentTimeMillis()
        try {
            bot.reflex.isDisableDialogueReflex = true
            if (!start()) return false
            return withTimeoutOrNull(26_000) {
                while (live()) {
                    val current = page()
                    if (current == null) {
                        if ((done?.invoke() == true || done == null && sawPage && expected == choices.size) &&
                            !bot.isLocked) return@withTimeoutOrNull true
                        if (sawPage && System.currentTimeMillis() - lastAction >= 3500) return@withTimeoutOrNull false
                    } else if (current !== handled) {
                        val sent = when (current) {
                            is OptionDialogue -> {
                                val response = choices.getOrNull(expected)
                                if (response == null && done?.invoke() == true) {
                                    bot.actionHandler.widgets.clickCloseInterface()
                                    return@withTimeoutOrNull true
                                }
                                if (response == null || response !in current.options) return@withTimeoutOrNull false
                                expected++
                                handler.widgets.clickDialogueOption(response)
                            }
                            is NpcDialogue -> current.npcId in speakers && bot.output.sendContinueDialogue()
                            is PlayerDialogue, is TextDialogue, is GiveItemDialogue -> bot.output.sendContinueDialogue()
                            else -> false
                        }
                        if (!sent) return@withTimeoutOrNull false
                        handled = current
                        sawPage = true
                        lastAction = System.currentTimeMillis()
                    }
                    delay(120)
                }
                false
            } == true
        } finally {
            bot.reflex.isDisableDialogueReflex = previousReflex
        }
    }

    private suspend fun waitFor(timeout: Long = 10_000, condition: suspend () -> Boolean): Boolean =
        withTimeoutOrNull(timeout) {
            while (live()) {
                if (condition()) return@withTimeoutOrNull true
                delay(120)
            }
            false
        } == true

    private fun stage() = Quest.stage(bot)
    private fun clue(clue: Clue) = Quest.hasClue(bot, clue)
    private fun has(id: Int) = bot.inventory.contains(id)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
}
