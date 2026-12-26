package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.bot.script.QuestBotScript
import api.predef.attack
import api.predef.strength
import api.predef.ext.totalItemAmount
import game.content.blackKnightsFortress.BlackKnightsFortress as Fortress
import game.content.makeover.MakeoverMage as Mage
import game.content.makeover.MakeoverMageInterface
import game.content.quests.QuestGates
import game.content.recruitmentDrive.RecruitmentDrive as Quest
import game.content.recruitmentDrive.Riddles
import game.content.recruitmentDrive.Trial
import game.content.recruitmentDrive.TrialSession
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.mob.movement.NavigationResult
import kotlinx.coroutines.future.await
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Uses the same nomination, makeover, bank, room controls and report as a player.
 *
 * @author lare96
 */
class RecruitmentDriveBotScript(bot: Bot, private val data: QuestAttemptData = QuestAttemptData()) : QuestBotScript(bot) {
    companion object {
        private var Bot.nextRecruitment by Attr.long().persist("recruitment_drive_retry_at")
        private val mage = Position(2916, 3323)

        fun eligible(bot: Bot): Boolean {
            if (bot.isTemporary || bot.preferences.isSkiller || bot.state != EntityState.ACTIVE ||
                !ActionSafety.NON_COMBAT.allows(bot) || bot.overlays.hasWindow() ||
                bot.overlays.has(DialogueInterface::class.java) || System.currentTimeMillis() < bot.nextRecruitment ||
                bot.controllers.primary.javaClass != PlayerController::class.java || !Quest.qualified(bot)) return false
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE) return false
            if (stage == Quest.PASSED) return true
            return bot.attack.staticLevel >= 25 && bot.strength.staticLevel >= 25 &&
                bot.healthPercent >= 90 && (!bot.appearance.isMale || bot.totalItemAmount(995) >= Mage.FEE)
        }
    }

    private val actions = QuestBotActions(bot)
    private val native = bot.actionHandler

    override val questName = "Recruitment Drive"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 20.minutes
    override val actionSafety = ActionSafety.COMBAT
    override fun snapshot() = data
    override fun questStage() = Quest.stage(bot)
    override fun questComplete() = questStage() == Quest.COMPLETE
    override fun setRetryAt(timestamp: Long) { bot.nextRecruitment = timestamp }

    override suspend fun executeQuest(): Boolean {
        if (!Quest.qualified(bot)) return false
        if (questStage() == 0) {
            objective = "get Sir Amik's recommendation"
            if (!actions.talk(Fortress.SIR_AMIK, Fortress.sirAmikPosition, Quest.ACCEPT) { questStage() > 0 }) return false
        }
        if (questStage() < Quest.PASSED && session() == null) {
            objective = "prepare for Sir Leye"
            if (bot.appearance.isMale && !makeover(true)) return false
            objective = "bank all carried and worn items"
            if (bot.inventory.size() != 0 || bot.equipment.size() != 0) {
                if (!BankFetch.depositAll(bot, worn = true, allowed = actions::live).fetched ||
                    bot.inventory.size() != 0 || bot.equipment.size() != 0) return false
            }
            objective = "enter the training grounds"
            val choices = if (QuestGates.enabled()) arrayOf(Quest.START) else arrayOf(Quest.RECRUIT, Quest.START)
            if (!actions.talk(Quest.TIFFY, Quest.park, *choices) { session() != null }) return false
        }
        while (session() != null) {
            val s = session() ?: break
            objective = "pass ${s.room.nameText}'s trial"
            if (!solve(s)) {
                if (session() === s && bot.isAlive && click(s, s.room.portal))
                    actions.await { session() == null }
                return false
            }
        }
        if (questStage() != Quest.PASSED) return false
        objective = "report to Sir Tiffy"
        if (!actions.talk(Quest.TIFFY, Quest.park, Quest.REPORT) { questComplete() }) return false
        if (actions.has(Quest.VOUCHER) && bot.appearance.isFemale) {
            native.widgets.clickCloseInterface()
            makeover(false)
        }
        return questComplete()
    }

    private suspend fun makeover(female: Boolean): Boolean {
        if (female && !actions.has(995, Mage.FEE) &&
            !BankFetch.fetch(bot, allowed = actions::live) { take(995, Mage.FEE) }.fetched) return false
        if (!actions.walk(mage, 4)) return false
        fun window() = bot.overlays.getOverlay(MakeoverMageInterface::class.java)
        // The mage can change form while we are walking up to the conversation.
        val forms = setOf(Mage.MALE_MAGE, Mage.FEMALE_MAGE)
        repeat(3) {
            if (window() == null) {
                val npc = forms.firstNotNullOfOrNull { actions.npc(it, mage) } ?: return false
                if (!native.interactions.approachLocally(npc, InteractionPolicy.STANDARD_SIZE)) return@repeat
                BotNpcDialogues.respond(bot, npc, listOf("Sure. Do it."), timeout = 15.seconds,
                    allowed = actions::live, completed = { window() != null }, advanceSpeech = true,
                    textPages = emptySet(), additionalSpeakers = forms) {
                    bot.output.sendNpcInteraction(1, npc)
                }
                if (window() == null && bot.overlays.has(DialogueInterface::class.java)) {
                    bot.output.sendCloseInterface()
                    if (!actions.await { !bot.overlays.has(DialogueInterface::class.java) }) return false
                }
            }
        }
        val gender = if (female) Mage.FEMALE_BUTTONS.first() else Mage.MALE_BUTTONS.first()
        val page = window() ?: return false
        val original = page.gender
        if (!bot.output.clickButton(gender) || !actions.await { page.gender != original } ||
            window() !== page || !bot.output.clickButton(Mage.CONFIRM_BUTTON) ||
            !actions.await { bot.appearance.isFemale == female }) return false
        delay(1200)
        if (bot.overlays.has(DialogueInterface::class.java)) bot.output.sendCloseInterface()
        return actions.await { !bot.overlays.has(DialogueInterface::class.java) }
    }

    private fun session() = TrialSession.current(bot)

    private suspend fun solve(s: TrialSession): Boolean {
        val room = s.room
        val at = s.tile(room.desk)
        if (!s.started) {
            if (!actions.await { actions.npc(room.examiner, at) != null }) return false
            when (room) {
                Trial.RIDDLE -> if (!actions.talk(room.examiner, at, s.question.answer) { s.passed }) return false
                Trial.LOCK -> if (!actions.talk(room.examiner, at) { s.started && !bot.overlays.has(DialogueInterface::class.java) }) return false
                else -> {
                    val npc = actions.npc(room.examiner, at) ?: return false
                    if (!native.interactions.approachLocally(npc, InteractionPolicy.STANDARD_SIZE) || !bot.output.sendNpcInteraction(1, npc) ||
                        !actions.await { s.started }) return false
                }
            }
        }
        if (!s.passed) when (room) {
            Trial.BRIDGE -> if (!bridge(s)) return false
            Trial.STATUES -> {
                val statue = Riddles.statues.getOrNull(s.missing - 1) ?: return false
                if (!actions.await { s.restored } || !click(s, statue)) return false
            }
            Trial.DUEL -> {
                val opponent = s.opponent ?: return false
                if (!native.interactions.approachLocally(opponent, InteractionPolicy.STANDARD_SIZE) || !bot.output.sendNpcInteraction(3, opponent) ||
                    !actions.await(120_000) { s.passed || session() !== s }) return false
            }
            Trial.PATIENCE -> if (!actions.await(18_000) { s.passed }) return false
            Trial.LOCK -> if (!unlock(s)) return false
            Trial.LAB -> if (!lab(s)) return false
            Trial.RIDDLE -> return false
        }
        return actions.await { s.passed } && click(s, room.door) &&
            actions.await { session() !== s || s.room != room }
    }

    private fun target(s: TrialSession, id: Int): GameObject? {
        if (session() !== s) return null
        if (id == 7286 || id == 7287) {
            val anchor = s.tile(Position(if (id == 7286) 2483 else 2477, 4972, 1))
            return bot.world.locator.findObjectsOnTile(anchor) {
                it.id == id && it.state == EntityState.ACTIVE && bot.world.collisionManager.isLoweredOnto(it, bot.z)
            }.firstOrNull()
        }
        return bot.world.locator.findObjects(bot.position, 22) {
            it.id == id && it.state == EntityState.ACTIVE && it.view.isViewableFor(bot) &&
                (id != 7347 || it.position == s.tile(Position(2476, 4943))) &&
                (id != 7348 || it.position == s.tile(Position(2476, 4937))) &&
                bot.dynamicMap?.contains(it.position) == true
        }.firstOrNull()
    }

    private suspend fun click(s: TrialSession, id: Int): Boolean {
        val obj = target(s, id) ?: return false
        if (id == 7286 || id == 7287) {
            // Navigate to the visible bank. The native bridge anchor is a level above the route.
            val bank = s.tile(Position(if (id == 7286) 2484 else 2476, 4972))
            if (bot.position != bank && bot.navigator.navigate(bank, false).await() != NavigationResult.REACHED)
                return false
            return session() === s && bot.position == bank && bot.output.sendObjectInteraction(1, obj)
        }
        val policy = native.interactions.interactionPolicy(1, obj)
        return native.interactions.approachLocally(obj, policy) && session() === s &&
            bot.output.sendObjectInteraction(1, obj)
    }

    private suspend fun bridge(s: TrialSession): Boolean {
        // Carry the chicken back before moving the grain. Return alone after the first and third loads.
        for (cargo in listOf(7279, 0, 7275, 7280, 7282, 0, 7279).drop(s.crossing.trips)) {
            val item = when (cargo) {
                7279, 7280 -> 5609
                7275 -> 5608
                else -> 5607
            }
            if (cargo != 0 && !actions.has(item) && (!click(s, cargo) || !actions.await { actions.has(item) })) return false
            val side = s.crossing.west
            if (!click(s, if (side) 7287 else 7286) || !actions.await { side != s.crossing.west }) return false
            if (cargo != 0 && (!native.inventory.clickItem(5, item) || !actions.await { !actions.has(item) })) return false
        }
        return true
    }

    private suspend fun unlock(s: TrialSession): Boolean {
        if (!click(s, s.room.door)) return false
        val answer = s.poem.map { it.first() }
        for (slot in answer.indices) {
            val advances = (answer[slot] - s.lock[slot] + 26) % 26
            repeat(minOf(advances, 26 - advances)) {
                val old = s.lock[slot]
                if (!choice(if (advances <= 13) 0 else 1) || !actions.await { s.lock[slot] != old }) return false
            }
            if (slot < 3 && !choice(2)) return false
        }
        return choice(3)
    }

    private suspend fun choice(index: Int): Boolean {
        if (!actions.await { bot.overlays.has(OptionDialogue::class.java) }) return false
        val page = bot.overlays.getOverlay(OptionDialogue::class.java) ?: return false
        return native.widgets.clickDialogueOption(page.options[index]) &&
            actions.await { bot.overlays.getOverlay(OptionDialogue::class.java) !== page }
    }

    private suspend fun lab(s: TrialSession): Boolean {
        suspend fun find(id: Int, item: Int) = actions.has(item) ||
            click(s, id) && actions.await { actions.has(item) }
        suspend fun use(item: Int, id: Int, result: () -> Boolean): Boolean {
            val obj = target(s, id) ?: return false
            val policy = native.interactions.interactionPolicy(1, obj)
            return native.interactions.approachLocally(obj, policy) && session() === s &&
                native.inventory.useItem(item).onObject(obj) &&
                actions.await(done = result)
        }
        suspend fun combine(a: Int, b: Int, result: Int) =
            native.inventory.useItem(a).onItem(b) && actions.await { actions.has(result) }

        if (!find(7334, 5577) || !find(7340, 5582) || !find(7335, 5579) ||
            !find(7338, 5583) || !find(7339, 5584) || !find(7347, 5600) || !find(7348, 5601)) return false
        if (!use(5586, 7332) { actions.has(5587) } || !use(5587, 7342) { s.lab.door == 1 } ||
            !use(5577, 7342) { s.lab.copper } || !use(5582, 7342) { s.lab.water } ||
            !click(s, 7342) || !actions.await { s.lab.door == 3 } || !find(7340, 5582)) return false
        if (!combine(5600, 5579, 5592) || !combine(5592, 5582, 5593) ||
            !use(5593, 7346) { actions.has(5594) } || !combine(5594, 5583, 5595) ||
            !combine(5595, 5584, 5597) || !use(5597, 7332) { actions.has(5598) } ||
            !combine(5598, 5601, 5585)) return false
        return click(s, 7342) && actions.await { bot.position == s.tile(Position(2478, 4940)) } &&
            use(5585, s.room.door) { s.passed }
    }
}
