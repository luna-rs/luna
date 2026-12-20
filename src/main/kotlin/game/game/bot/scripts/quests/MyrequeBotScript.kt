package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.bot.bank.BankFood
import api.bot.boss.BossFood
import api.bot.script.BotScript
import api.predef.*
import game.content.mortMyre.MortMyre
import game.content.myreque.MyrequeBoat
import game.content.myreque.MyrequeDialogue as Story
import game.content.myreque.MyrequeQuest as Quest
import game.content.myreque.MyrequeScene
import game.skill.agility.MortMyreBridge
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Carries the weapons through the real boat journey, bridge repair, quiz and Myreque encounter.
 *
 * @author lare96
 */
class MyrequeBotScript(bot: Bot, private val data: MyrequeData = MyrequeData()) : BotScript(bot) {
    companion object {
        private var Bot.myrequeRetryAt by Attr.long().persist("myreque_bot_retry_at")
        private val food = BankFood.Budget(minimumBiteHealing = 5, requiredHealing = 60)
        private val supplies = Quest.weapons + listOf(Item(Quest.PLANK, 6), Item(Quest.NAILS, 30),
            Item(Quest.HAMMER), Item(MortMyre.DRUID_POUCH, 5), Item(995, 10))

        private fun canReceiveRewards(bot: Bot) = listOf(Skill.ATTACK, Skill.DEFENCE, Skill.STRENGTH, Skill.HITPOINTS).all {
            BotCombatActionHandler.limitExperience(bot, bot.skill(it), Quest.REWARD_XP) == Quest.REWARD_XP
        }

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (!Quest.canStart(bot) || !canReceiveRewards(bot) || stage == Quest.COMPLETE || bot.state != EntityState.ACTIVE ||
                bot.agility.staticLevel < 25 || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.controllers.primary.javaClass != PlayerController::class.java ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.myrequeRetryAt) return false
            return stage > Quest.UNSTARTED || (bot.position.isWithinDistance(Quest.tavern, 20) &&
                bot.attack.staticLevel >= 40 && bot.strength.staticLevel >= 40 && bot.hitpoints.staticLevel >= 40 &&
                supplies.all { item -> bot.inventory.computeAmountForId(item.id) + bot.bank.computeAmountForId(item.id) >= item.amount })
        }
    }

    /**
     * Retains the attempt deadline. The saved quest stages and actual carried supplies determine the next step.
     *
     * @author lare96
     */
    class MyrequeData : QuestAttemptData(35.minutes.inWholeMilliseconds)

    private val actions = QuestBotActions(bot)
    private var objective = "start the quest"
    var failure: String? = null
        private set

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val reflex = bot.reflex.isDisableCombatReflex
        bot.reflex.isDisableCombatReflex = true
        try {
            withTimeoutOrNull((data.deadline - System.currentTimeMillis()).coerceAtLeast(1)) {
                var misses = 0
                while (actions.live() && stage() < Quest.COMPLETE) {
                    val previousStage = stage()
                    val previousPosition = bot.position
                    if (step() || stage() != previousStage || bot.position != previousPosition) misses = 0
                    else if (++misses >= 3) break
                    delay(650)
                }
            }
        } finally {
            bot.reflex.isDisableCombatReflex = reflex
        }
        if (stage() < Quest.COMPLETE) {
            failure = "Could not $objective at ${bot.position}, stage ${stage()}."
            bot.log("In Search of the Myreque: $failure")
            bot.myrequeRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private fun stage() = Quest.stage(bot)

    private suspend fun step(): Boolean {
        if (!canReceiveRewards(bot)) {
            objective = "accept the quest's combat experience within the bot's permanent build"
            return false
        }
        if (bot.overlays.has(DialogueInterface::class.java) &&
            (!output.sendCloseInterface() || !actions.await(4_000) { !bot.overlays.has(DialogueInterface::class.java) })) return false
        if (bot.healthPercent < 45 && !BossFood.eat(bot, food)) return false
        if (stage() != Quest.AMBUSH && bot.combat.inCombat()) return recoverCombat()
        return when (stage()) {
            Quest.UNSTARTED -> {
                objective = "prepare the weapons, tools, pouch and supplies"
                if (!carry(supplies) || !prepareFood()) return false
                objective = "accept Vanstrom's request"
                tavern(Quest.VANSTROM, listOf(Story.ASK_HELP, Story.OFFER, Story.ACCEPT)) { stage() >= Quest.STARTED }
            }
            Quest.STARTED, Quest.SPOKE_TO_BOATMAN -> {
                objective = "persuade Cyreg"
                if (!carry(Quest.weapons + listOf(Item(Quest.PLANK, 6), Item(MortMyre.DRUID_POUCH, 5)))) return false
                // The existing return boat is freely available from the Hollows, even before the quest.
                if (bot.position.isWithinDistance(Quest.tavern, 120) && bot.y >= MyrequeBoat.hollowsBoat.y &&
                    actions.click(6970, MyrequeBoat.hollowsBoat) && actions.await(20_000) {
                        bot.position.isWithinDistance(MyrequeBoat.morttonLanding, 2)
                    }) return true
                actions.talk(Quest.CYREG, Quest.boatman, Story.PERSUADE_1, Story.PERSUADE_2, Story.PERSUADE_3,
                    Story.PERSUADE_4, Story.GIVE_PLANKS) { stage() >= Quest.BOAT_REPAIRED }
            }
            Quest.BOATMAN_AGREED -> {
                objective = "show Cyreg the pouch and give him three planks"
                carry(listOf(Item(Quest.PLANK, 3), Item(MortMyre.DRUID_POUCH, 5))) &&
                    actions.talk(Quest.CYREG, Quest.boatman, Story.GIVE_PLANKS) { stage() >= Quest.BOAT_REPAIRED }
            }
            Quest.BOAT_REPAIRED -> {
                objective = "take the swamp boat"
                carry(listOf(Item(995, 10))) && actions.click(6969, Quest.boat, 2) &&
                    actions.await { stage() >= Quest.HOLLOWS }
            }
            Quest.HOLLOWS -> repairBridge()
            Quest.FOUND_GUARD -> quiz()
            Quest.ANSWERED_QUESTIONS -> {
                objective = "open the wooden doors"
                actions.click(5060, Quest.door) && actions.await { stage() >= Quest.UNDERGROUND }
            }
            Quest.UNDERGROUND -> {
                objective = "find Veliaf in the hideout"
                enterHideout(beforeAmbush = true) &&
                    actions.talk(Quest.VELIAF, upstairs(Quest.veliaf)) { stage() >= Quest.MET_VELIAF }
            }
            Quest.MET_VELIAF -> {
                objective = "introduce myself to the five members and deliver the weapons"
                if (!enterHideout(beforeAmbush = true)) return false
                val member = Quest.members.entries.firstOrNull { !Quest.introduced(bot, it.key) }
                if (member != null) actions.talk(member.key, member.value) { Quest.introduced(bot, member.key) }
                else if (Quest.hasWeapons(bot)) actions.talk(Quest.VELIAF, upstairs(Quest.veliaf)) { stage() >= Quest.WEAPONS_DELIVERED }
                else leaveHideout() && carry(Quest.weapons)
            }
            Quest.WEAPONS_DELIVERED -> {
                objective = "witness Vanstrom's ambush"
                if (bot.isLocked || bot.z == 2) actions.await(30_000) { stage() >= Quest.AMBUSH }
                else {
                    if (!enterHideout(beforeAmbush = true)) return false
                    val npc = actions.npc(Quest.VELIAF, upstairs(Quest.veliaf)) ?: return false
                    actions.walk(npc.position, 1) && output.sendNpcInteraction(1, npc) &&
                        actions.await(30_000) { stage() >= Quest.AMBUSH }
                }
            }
            Quest.AMBUSH -> {
                objective = "defeat the skeleton hellhound"
                if (!enterHideout(beforeAmbush = false)) return false
                if (!actions.await { hound() != null }) return false
                val target = hound() ?: return false
                actions.fight(target) { stage() >= Quest.SAVED_MYREQUE } && stage() >= Quest.SAVED_MYREQUE
            }
            Quest.SAVED_MYREQUE -> {
                objective = "ask Veliaf about the exit"
                enterHideout(beforeAmbush = false) && collectHoundLoot() &&
                    actions.talk(Quest.VELIAF, Quest.veliaf, Story.EXIT) { stage() >= Quest.TOLD_EXIT }
            }
            Quest.TOLD_EXIT -> {
                objective = "search the secret wall"
                leaveHideout() && reachTunnel() && actions.click(5052, Quest.wall) && actions.await { stage() >= Quest.DISCOVERED_WALL }
            }
            Quest.DISCOVERED_WALL -> {
                objective = "climb the basement ladder"
                reachBasement() && actions.click(5054, Quest.ladder) && actions.await { stage() >= Quest.FOUND_EXIT }
            }
            Quest.FOUND_EXIT, Quest.SPOKE_TO_STRANGER -> {
                objective = "return to the stranger in Canifis"
                val before = stage()
                tavern(Quest.STRANGER, emptyList()) { stage() > before }
            }
            else -> false
        }
    }

    private suspend fun recoverCombat(): Boolean {
        objective = "finish the fight interrupting the journey"
        val target = (bot.combat.target as? Npc)?.takeIf { it.isAlive && it.combat.isAttackable }
            ?: bot.world.locator.findNpcs(bot.position, 12) {
                it.combat.target === bot && it.isAlive && it.combat.isAttackable
            }.firstOrNull()
        if (target != null && !actions.fight(target) { !target.isAlive }) return false
        return actions.await(15_000) { !bot.combat.inCombat() }
    }

    private suspend fun carry(items: List<Item>): Boolean {
        if (items.all { actions.has(it.id, it.amount) }) return true
        return BankFetch.fetch(bot, allowed = actions::live) { take(items) }.fetched
    }

    private suspend fun tavern(id: Int, options: List<String>, done: () -> Boolean): Boolean {
        if (!actions.walk(Quest.tavern, 2) || !actions.await {
                privateNpc(id, Quest.tavern) != null
            }) return false
        val npc = privateNpc(id, Quest.tavern) ?: return false
        if (!handler.interactions.approach(npc, timeout = 25.seconds, canContinue = actions::live)) return false
        return BotNpcDialogues.respond(bot, npc, options, timeout = 35.seconds, allowed = actions::live,
            completed = done, advanceSpeech = true) { output.sendNpcInteraction(1, npc) }
    }

    private fun privateNpc(id: Int, at: Position): Npc? = bot.world.locator.findNpcs(at, 12) {
        it.id == id && it.z == at.z && MyrequeScene.owns(bot, it) && it.isAlive
    }.firstOrNull()

    private fun hound() = privateNpc(Quest.HELLHOUND, Quest.hound)

    private suspend fun repairBridge(): Boolean {
        objective = "repair and cross the rope bridge"
        val end = MortMyreBridge.End.SOUTH
        val remaining = Quest.remainingRungs(bot)
        val materials = if (remaining == 0) emptyList() else listOf(Item(Quest.PLANK, remaining),
            Item(Quest.NAILS, remaining * 10), Item(Quest.HAMMER))
        if (!carry(materials) || !actions.walk(end.bank)) return false
        val tree = actions.objectAt(MortMyreBridge.TREE, end.tree) ?: return false
        val sent = if (remaining == 0) output.sendObjectInteraction(1, tree)
            else handler.inventory.useItem(Quest.PLANK).onObject(tree, actions::live)
        return sent && actions.await(25_000) { stage() >= Quest.FOUND_GUARD }
    }

    private suspend fun quiz(): Boolean {
        objective = "answer Curpile's three questions"
        val guard = actions.npc(Quest.CURPILE, Quest.guard) ?: return false
        if (!actions.walk(guard.position, 1)) return false
        return BotNpcDialogues.answerQuiz(bot, guard, 45.seconds, actions::live,
            { stage() >= Quest.ANSWERED_QUESTIONS }, answer = { page ->
                if (Story.HELP_GUARD in page.options) Story.HELP_GUARD
                else Story.questions.firstOrNull { it.answers.all(page.options::contains) }?.correct
            }) { output.sendNpcInteraction(1, guard) }
    }

    private fun upstairs(tile: Position) = Position(tile.x, tile.y, 3)

    private suspend fun enterHideout(beforeAmbush: Boolean): Boolean {
        val landing = if (beforeAmbush) upstairs(Quest.hideout) else Quest.hideout
        if (bot.position.isWithinDistance(landing, 15) && bot.z == landing.z && bot.x >= 3504) return true
        return reachTunnel() && actions.click(5050, Quest.stalagmite, 2) && actions.await {
            bot.position.isWithinDistance(landing, 4) && bot.z == landing.z
        }
    }

    private suspend fun prepareFood(): Boolean {
        if (BankFood.carriedHealing(bot, food) >= food.requiredHealing) return true
        return BankFetch.fetch(bot, allowed = actions::live) { healing(food) }.fetched
    }

    private suspend fun collectHoundLoot(): Boolean {
        for ((item, count) in listOf(532 to 4, 1619 to 2)) {
            repeat(count) {
                if (bot.inventory.isFull || !actions.loot(item, Quest.hound)) return@repeat
            }
        }
        return true
    }

    private fun inTunnel() = bot.z == 0 && bot.x in 3456..3519 && bot.y in 9792..9855
    private fun inBasement() = inTunnel() && bot.x <= Quest.wall.x && bot.y >= Quest.wall.y

    private suspend fun reachTunnel(): Boolean {
        if (inTunnel() && !inBasement()) return true
        if (!inTunnel() && bot.z == 0 && bot.y < 6400) {
            if (bot.position.isWithinDistance(Quest.tavern, 30)) {
                if (!reachBasement()) return false
            } else {
                return actions.click(5060, Quest.door) && actions.await { inTunnel() }
            }
        }
        return inBasement() && actions.click(5052, Quest.wall) && actions.await { inTunnel() && !inBasement() }
    }

    private suspend fun reachBasement(): Boolean {
        if (inBasement()) return true
        if (inTunnel()) return actions.click(5052, Quest.wall) && actions.await { inBasement() }
        return actions.click(5055, Position(3494, 3464)) && actions.await { inBasement() }
    }

    private suspend fun leaveHideout(): Boolean {
        if (bot.x < 3504 || bot.y !in 9831..9847) return true
        return actions.click(5046, Position(3505, 9831, bot.z)) && actions.await { bot.x < 3504 && bot.z == 0 }
    }
}
