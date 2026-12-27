package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.bot.script.BotScriptData
import api.bot.script.QuestBotScript
import api.predef.mining
import com.google.gson.JsonObject
import game.combat.npcHooks.wallBeast.WallBeasts
import game.content.darkness.DarkArea
import game.content.tearsOfGuthix.AdventureStories
import game.content.tearsOfGuthix.Juna
import game.content.tearsOfGuthix.TearsOfGuthix
import game.content.tearsOfGuthix.TearsQuest as Quest
import game.obj.entrances.SwampCaveEntrance
import game.skill.firemaking.lightSource.LightSource
import game.skill.mining.Pickaxe
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Resumes the bowl quest from Juna's saved stage and the contents of the bot's inventory and bank.
 *
 * @author lare96
 */
class TearsQuestBotScript(bot: Bot) : QuestBotScript(bot) {
    companion object {
        private const val TINDERBOX = 590
        private const val SAPPHIRE = 1607
        private const val BULLSEYE = 4548
        private val unlit = LightSource.SAPPHIRE_LANTERN.unlit
        private val rock = Position(3229, 9497, 2)
        private var Bot.tearsQuestRetryAt by Attr.long().persist("tears_quest_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || !Quest.qualified(bot) || bot.state != EntityState.ACTIVE ||
                !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                (bot.controllers.primary.javaClass != PlayerController::class.java &&
                    DarkArea.forPosition(bot.position) != DarkArea.CHASM_OF_TEARS) ||
                System.currentTimeMillis() < bot.tearsQuestRetryAt) return false
            return kit(bot) != null
        }

        private fun owns(bot: Bot, id: Int) = id in bot.inventory || id in bot.bank

        private fun kit(bot: Bot): List<Int>? {
            val items = mutableListOf<Int>()
            when {
                owns(bot, Quest.LANTERN) -> items += Quest.LANTERN
                owns(bot, unlit) -> items += listOf(unlit, TINDERBOX)
                else -> items += listOf(BULLSEYE, SAPPHIRE, TINDERBOX)
            }
            if (DarkArea.forPosition(bot.position) != DarkArea.CHASM_OF_TEARS) {
                if (!SwampCaveEntrance.canEnter(bot)) items += SwampCaveEntrance.ROPE
                if (bot.equipment[Equipment.HEAD]?.id != WallBeasts.HELMET) items += WallBeasts.HELMET
            }
            if (!owns(bot, TearsOfGuthix.BOWL)) {
                items += Quest.CHISEL
                if (!owns(bot, Quest.STONE) && Pickaxe.computePickType(bot) == null) {
                    items += Pickaxe.values().firstOrNull { it.level <= bot.mining.level && owns(bot, it.id) }?.id
                        ?: return null
                }
            }
            if (owns(bot, TearsOfGuthix.BOWL)) items += TearsOfGuthix.BOWL
            else if (owns(bot, Quest.STONE)) items += Quest.STONE
            return items.takeIf { it.all { id -> owns(bot, id) } }
        }
    }

    /**
     * Inventory and quest progress determine the next interaction after a reload.
     *
     * @author lare96
     */
    class TearsQuestData : BotScriptData() {
        override fun load(data: JsonObject) {}
        override fun save(data: JsonObject) {}
    }

    private val actions = QuestBotActions(bot)

    override fun snapshot(): TearsQuestData = TearsQuestData()

    override val questName = "Tears of Guthix"

    override val attemptDeadline = 0L
    override val minimumAttemptTime = 12.minutes
    override val retryCooldown = 15.minutes
    override val startObjective = "prepare a sapphire lantern"

    override fun questStage() = Quest.stage(bot)

    override fun questComplete() = Quest.stage(bot) == Quest.COMPLETE

    override fun setRetryAt(timestamp: Long) {
        bot.tearsQuestRetryAt = timestamp
    }

    override suspend fun executeQuest(): Boolean {
        if (questComplete()) return true
        if (!live() || !prepare()) return false
        if (DarkArea.forPosition(bot.position) != DarkArea.CHASM_OF_TEARS &&
            bot.equipment[Equipment.HEAD]?.id != WallBeasts.HELMET &&
            !handler.equipment.equip(WallBeasts.HELMET)) return false
        if (questStage() == 0 && !talk(false)) return false
        if (!actions.has(TearsOfGuthix.BOWL)) {
            if (!actions.has(Quest.STONE)) {
                if (!south() && !cross(Quest.NORTH, Quest.SOUTH)) return false
                objective = "mine the blue stone"
                val target = actions.objectAt(6670, rock) ?: return false
                if (!handler.interactions.interactLocally(1, target, allowed = ::live) ||
                    !actions.await { actions.has(Quest.STONE) }) return false
            }
            objective = "carve the stone bowl"
            if (!use(Quest.CHISEL, Quest.STONE, TearsOfGuthix.BOWL)) return false
        }
        if (south() && !cross(Quest.SOUTH, Quest.NORTH)) return false
        return talk(true) && questComplete()
    }

    private fun south() = bot.position.z == 2 && bot.position.x in 3210..3238 && bot.position.y in 9480..9505

    private suspend fun prepare(): Boolean {
        val kit = kit(bot) ?: return false
        val missing = kit.filterNot { actions.has(it) }
        val needsRoom = bot.inventory.isFull && !actions.has(TearsOfGuthix.BOWL) && !actions.has(Quest.STONE)
        if (missing.isNotEmpty() || needsRoom) {
            if (!BankFetch.fetch(bot, allowed = ::live) {
                keep(kit)
                bankRest()
                for (id in missing) more(id)
            }.fetched) return false
        }
        if (!actions.has(Quest.LANTERN)) {
            if (!actions.has(unlit) && !use(SAPPHIRE, BULLSEYE, unlit)) return false
            if (!use(TINDERBOX, unlit, Quest.LANTERN)) return false
        }
        return live()
    }

    private suspend fun use(item: Int, target: Int, result: Int): Boolean =
        live() && handler.inventory.useItem(item).onItem(target) && actions.await { actions.has(result) }

    private suspend fun cross(from: Position, to: Position): Boolean {
        objective = "cross the chasm with a light creature"
        if (!actions.walk(from) || !live()) return false
        val creature = bot.world.locator.findNpcs(bot.position, Quest.REACH) {
            it.id == Quest.CREATURE && it.z == bot.position.z && it.state == EntityState.ACTIVE && it.isAlive
        }.firstOrNull() ?: return false
        val slot = bot.inventory.computeIndexForId(Quest.LANTERN)
        // The light creatures hover over void. A normal melee approach cannot reach them.
        return slot >= 0 && bot.output.useItemOnNpc(slot, Quest.LANTERN, creature) &&
            actions.await { bot.position == to && !bot.isLocked }
    }

    /**
     * A wall beast may interrupt the approach even with a spiny helmet. Resume after the normal
     * combat response instead of recording a failed quest attempt inside the swamp caves.
     */
    private suspend fun reachJuna(): Boolean {
        repeat(3) {
            if (!awaitActionSafety()) return false
            if (actions.walk(TearsOfGuthix.OUTSIDE)) return true
            if (DarkArea.forPosition(bot.position) != DarkArea.LUMBRIDGE_SWAMP_CAVES) return false
            if (!actions.await(30_000L) {
                    !bot.isLocked && bot.walking.isEmpty && bot.reflex.activeReflex == null && isActionSafe()
                }) return false
        }
        return false
    }

    private suspend fun talk(returning: Boolean): Boolean {
        objective = if (returning) "give Juna the bowl" else "tell Juna a story"
        if (!reachJuna()) return false
        val juna = actions.objectAt(TearsOfGuthix.JUNA, TearsOfGuthix.JUNA_POSITION) ?: return false
        val choice = if (returning) Juna.RETURN_BOWL else Juna.OFFER
        return BotNpcDialogues.respondVirtual(bot, TearsOfGuthix.JUNA_HEAD, listOf(choice),
            timeout = 40.seconds, allowed = ::live,
            completed = { if (returning) questComplete() else questStage() == Quest.STARTED },
            playerSpeech = AdventureStories.availableLines(bot), advanceSpeech = true,
            textPages = setOf(Juna.QUEST_SUMMARY)) {
            handler.interactions.interactLocally(1, juna, timeout = 6.seconds, allowed = ::live)
        }
    }

    private fun live() = actions.live() && isActionSafe()
}
