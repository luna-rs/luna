package game.bot.scripts

import api.bot.zone.SubZone
import game.bot.scripts.quests.QuestBotActions
import game.content.christmasCrisis.ChristmasFactory
import game.obj.doors.AntiSantaGates
import engine.obj.Trapdoor
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.movement.NavigationResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Uses the public cellar and factory entrances through standard object and dialogue interactions.
 *
 * @author lare96
 */
internal class ChristmasFactoryTravel(private val bot: Bot, private val allowed: () -> Boolean) {
    private val actions = QuestBotActions(bot)
    private val handler = bot.actionHandler
    private val kitchenDoor = Position(3208, 3211)
    private val kitchenHatch = Position(3209, 3216)
    private val cellarLadder = Position(3209, 9616)
    private val gate = Position(3736, 4442)
    private val hatch = Trapdoor.LUMBRIDGE_CASTLE_CELLAR

    private suspend fun enter(): Boolean {
        if (!active() || !ChristmasFactory.canVisitPublic(bot)) return false
        if (inFactory()) return true
        if (!reachCellar() || !localWalk(ChristmasFactory.cellarLanding) ||
            !click(14978, ChristmasFactory.cellarTable)) return false
        return dialogue("Yes, I'm fearless.") { inFactory() && !bot.isActionLocked }
    }

    suspend fun enterTraining(): Boolean {
        if (!enter() || bot.x > gate.x && !passGate(entering = false)) return false
        return bot.position in SubZone.CHRISTMAS_FACTORY_TRAINING.area ||
            localWalk(SubZone.CHRISTMAS_FACTORY_TRAINING.inside)
    }

    suspend fun enterBossRoom(): Boolean {
        if (!enter()) return false
        if (bot.x <= gate.x && !passGate(entering = true)) return false
        return ChristmasFactory.isPublicBossRoom(bot.position) ||
            localWalk(SubZone.ANTI_SANTA_BOSS_ROOM.inside) && ChristmasFactory.isPublicBossRoom(bot.position)
    }

    suspend fun leave(): Boolean {
        if (inFactory()) {
            if (bot.x > gate.x && !passGate(entering = false)) return false
            if (!click(1755, ChristmasFactory.ladder) || !await { inCellar() }) return false
        }
        if (inCellar() && (!click(1755, cellarLadder) || !await { inKitchen() })) return false
        return !inKitchen() || openKitchenDoor() && localWalk(kitchenDoor)
    }

    private suspend fun passGate(entering: Boolean): Boolean {
        fun crossed() = if (entering) bot.x > gate.x else bot.x <= gate.x
        repeat(3) {
            if (!active()) return false
            if (crossed()) return true
            if (!await { actions.objectAt(AntiSantaGates.CLOSED_GATE, gate) != null }) return false
            if (!click(AntiSantaGates.CLOSED_GATE, gate)) return@repeat
            if (entering && dialogue("Yes, enter.", ::crossed) || !entering && await(::crossed)) return true
        }
        return false
    }

    private suspend fun reachCellar(): Boolean {
        if (inCellar()) return true
        if (!inKitchen()) {
            if (!descendCastle()) return false
            if (!bot.position.isWithinDistance(kitchenDoor, 8) && (!active() || !actions.walk(kitchenDoor, 1))) return false
            if (!openKitchenDoor()) return false
        }
        if (actions.objectAt(hatch.open, kitchenHatch) == null &&
            (!click(hatch.closed ?: return false, kitchenHatch) ||
                !await { actions.objectAt(hatch.open, kitchenHatch) != null })) return false
        return click(hatch.open, kitchenHatch) && await { inCellar() }
    }

    private suspend fun descendCastle(): Boolean {
        if (bot.x !in 3204..3217 || bot.y !in 3207..3226) return true
        if (bot.z == 2 && (!click(1740, Position(3205, 3208, 2)) || !await { bot.z == 1 })) return false
        return bot.z != 1 || click(1739, Position(3204, 3207, 1), 3) && await { bot.z == 0 }
    }

    private suspend fun openKitchenDoor(): Boolean =
        actions.objectAt(1530, kitchenDoor) == null ||
            click(1530, kitchenDoor) && await { actions.objectAt(1530, kitchenDoor) == null }

    private suspend fun click(id: Int, tile: Position, option: Int = 1): Boolean {
        val target = actions.objectAt(id, tile) ?: return false
        return active() && withTimeoutOrNull(20_000) {
            handler.interactions.approachLocally(target, InteractionPolicy.STANDARD_SIZE)
        } == true && active() && bot.output.sendObjectInteraction(option, target)
    }

    private suspend fun localWalk(tile: Position): Boolean {
        if (!active()) return false
        if (bot.position == tile) return true
        val travel = bot.navigator.navigate(tile, true)
        return try {
            withTimeoutOrNull(25_000) { travel.await() } == NavigationResult.REACHED && active()
        } finally {
            if (bot.navigator.currentPending === travel) {
                bot.navigator.cancel()
                bot.walking.clear()
            }
        }
    }

    private suspend fun await(done: () -> Boolean): Boolean = actions.await { !active() || done() } && active() && done()

    private suspend fun dialogue(choice: String, done: () -> Boolean): Boolean {
        val previousReflex = bot.reflex.isDisableDialogueReflex
        bot.reflex.isDisableDialogueReflex = true
        return try {
            withTimeoutOrNull(15_000) {
                while (active()) {
                    if (done()) return@withTimeoutOrNull true
                    when (val page = bot.overlays.getOverlay(DialogueInterface::class.java)) {
                        is OptionDialogue -> {
                            if (choice !in page.options) return@withTimeoutOrNull false
                            handler.widgets.clickDialogueOption(choice)
                        }
                        null -> Unit
                        else -> bot.output.sendContinueDialogue()
                    }
                    delay(610)
                }
                false
            } == true
        } finally {
            bot.reflex.isDisableDialogueReflex = previousReflex
        }
    }

    private fun active(): Boolean = actions.live() && bot.dynamicMap == null && allowed()
    private fun inFactory(): Boolean = bot.dynamicMap == null && ChristmasFactory.isPublicFactory(bot.position)
    private fun inCellar(): Boolean = bot.position.isWithinDistance(cellarLadder, 20)
    private fun inKitchen(): Boolean = bot.z == 0 && bot.x in 3205..3214 && bot.y in 3212..3217
}
