package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotLightSources
import api.bot.action.BotNpcDialogues
import api.bot.script.DynamicBotScript
import api.bot.webwalk.plan.BankAccess
import api.bot.webwalk.walk.WebWalkFailure
import game.combat.npcHooks.wallBeast.WallBeasts
import game.content.darkness.DarkArea
import game.content.tearsOfGuthix.AdventureStories
import game.content.tearsOfGuthix.Juna
import game.content.tearsOfGuthix.TearsQuest
import game.content.tearsOfGuthix.TearStreams
import game.content.tearsOfGuthix.TearsController
import game.content.tearsOfGuthix.TearsOfGuthix
import game.content.tearsOfGuthix.TearsOfGuthix.tearsLastDrunk
import game.obj.entrances.SwampCaveEntrance
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Visits Juna and follows the blue streams through the ordinary cave interactions.
 *
 * @author lare96
 */
internal class TearsOfGuthixBotScript private constructor(bot: Bot) : DynamicBotScript(bot) {
    companion object {
        private val SWAMP_ENTRANCE = Position(3169, 3172)
        private val HANDS = listOf(Equipment.WEAPON, Equipment.SHIELD)
        private var Bot.tearsRetryAt by Attr.long()

        fun select(bot: Bot): TearsOfGuthixBotScript? {
            if (!TearsQuest.finished(bot) || !TearsOfGuthix.eligible(bot) || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.isEventBot || bot.reflex.activeReflex != null ||
                System.currentTimeMillis() < bot.tearsRetryAt ||
                !bot.inventory.hasSpaceForAll(HANDS.mapNotNull { bot.equipment[it] })) return null
            val cave = DarkArea.forPosition(bot.position)
            val nearJuna = cave == DarkArea.CHASM_OF_TEARS && bot.position.isWithinDistance(TearsOfGuthix.OUTSIDE, 24)
            val lit = BotLightSources.carried(bot, sealed = true)
            val protected = bot.equipment[Equipment.HEAD]?.id == WallBeasts.HELMET ||
                bot.inventory.contains(WallBeasts.HELMET)
            val readyForSwamp = lit && protected && (cave == DarkArea.LUMBRIDGE_SWAMP_CAVES ||
                bot.position.isWithinDistance(SWAMP_ENTRANCE, 40) && SwampCaveEntrance.canEnter(bot))
            return if (nearJuna || lit && cave == DarkArea.CHASM_OF_TEARS || readyForSwamp)
                TearsOfGuthixBotScript(bot) else null
        }
    }

    override suspend fun run(): Boolean {
        if (!TearsOfGuthix.eligible(bot)) return true
        val start = bot.position
        val lastDrink = bot.tearsLastDrunk
        val completed = withTimeoutOrNull(7.minutes) {
            if (DarkArea.forPosition(start) != DarkArea.CHASM_OF_TEARS &&
                bot.equipment[Equipment.HEAD]?.id != WallBeasts.HELMET &&
                !handler.equipment.equip(WallBeasts.HELMET)) return@withTimeoutOrNull false
            if (!start.isWithinDistance(TearsOfGuthix.OUTSIDE, 1) && !travel(TearsOfGuthix.OUTSIDE))
                return@withTimeoutOrNull false
            for (slot in HANDS) {
                if (bot.equipment.occupied(slot) && !handler.equipment.unequip(slot)) return@withTimeoutOrNull false
            }
            if (!enter()) return@withTimeoutOrNull false
            val session = TearsOfGuthix.session(bot) ?: return@withTimeoutOrNull false
            while (bot.state == EntityState.ACTIVE && bot.isAlive && TearsOfGuthix.session(bot) === session) {
                if (!session.entering && !session.leaving && session.left > 0) collect(session)
                delay(350.milliseconds)
            }
            bot.tearsLastDrunk > lastDrink
        } == true
        if (!completed) {
            bot.tearsRetryAt = System.currentTimeMillis() + 20.minutes.inWholeMilliseconds
            return true
        }
        if (!start.isWithinDistance(TearsOfGuthix.OUTSIDE, 6)) {
            withTimeoutOrNull(5.minutes) { travel(start, radius = 2) }
        }
        return true
    }

    private suspend fun travel(destination: Position, radius: Int = 0): Boolean {
        repeat(3) {
            if (!ActionSafety.NON_COMBAT.await(bot) || bot.scriptStack.current() !== this) return false
            val walk = handler.webWalk(destination, radius, attempts = 2, bank = BankAccess.NONE, fallback = false)
            if (walk.success) return true
            if (walk.failure != WebWalkFailure.INTERRUPTED) return false
            if (withTimeoutOrNull(20.seconds) {
                    while (!bot.walking.isEmpty || bot.reflex.activeReflex != null) delay(350.milliseconds)
                    true
                } != true) return false
        }
        return false
    }

    private suspend fun enter(): Boolean {
        val juna = bot.world.locator.findObjectsOnTile(TearsOfGuthix.JUNA_POSITION) {
            it.id == TearsOfGuthix.JUNA && it.state == EntityState.ACTIVE && it.view.isViewableFor(bot)
        }.firstOrNull() ?: return false
        val conversation = BotNpcDialogues.respondVirtual(bot, TearsOfGuthix.JUNA_HEAD, listOf(Juna.ACCEPT_STORY),
            timeout = 35.seconds, allowed = { TearsOfGuthix.eligible(bot) && !TearsOfGuthix.handsFull(bot) },
            completed = { TearsOfGuthix.session(bot) != null },
            playerSpeech = AdventureStories.availableLines(bot), advanceSpeech = true,
            textPages = setOf(Juna.STORY_SUMMARY)) {
            handler.interactions.interactLocally(1, juna, timeout = 6.seconds)
        }
        // The successful dialogue locks the bot as it hands over the bowl.
        return conversation || TearsOfGuthix.session(bot) != null
    }

    private suspend fun collect(session: TearsController) {
        if (session.wall?.stream == TearStreams.Stream.BLUE || !ActionSafety.NON_COMBAT.allows(bot)) return
        val wall = TearStreams.WALLS.filter { it.stream == TearStreams.Stream.BLUE }
            .minByOrNull { bot.position.computeLongestDistance(it.stand) } ?: return
        if (bot.position.computeLongestDistance(wall.stand) + 2 >= session.left) return
        val target = bot.world.locator.findObjectsOnTile(wall.position) {
            it.id == TearsOfGuthix.WEEPING_WALL && it.state == EntityState.ACTIVE && it.view.isViewableFor(bot)
        }.firstOrNull() ?: return
        handler.interactions.interactLocally(1, target, timeout = 5.seconds) {
            TearsOfGuthix.session(bot) === session && !session.leaving && wall.stream == TearStreams.Stream.BLUE
        }
    }
}
