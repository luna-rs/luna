package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.social.BotIdleEmotes
import engine.widget.settings.Emote
import game.content.nativeTravel.NativeVoyages
import game.content.throneOfMiscellania.MiscellaniaCourtship as Courtship
import game.content.throneOfMiscellania.ThroneOfMiscellania as Quest
import game.skill.fishing.catchFish.CatchFishAction
import game.skill.fishing.catchFish.Tool
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Pursues the treaty, courts the heir and earns approval through ordinary Miscellania fishing.
 *
 * @author lare96
 */
class ThroneOfMiscellaniaBotScript(bot: Bot,
                                    private val data: QuestAttemptData = QuestAttemptData(40 * 60_000L)) :
        BotScript(bot) {

    companion object {
        private const val COINS = 995
        private const val FISHING_SPOT = 1399
        private const val RETRY_DELAY = 30 * 60_000L
        private val king = Position(2501, 3859, 1)
        private val queen = Position(2612, 3877, 1)
        private val brand = Position(2502, 3852, 1)
        private val astrid = Position(2502, 3868, 1)
        private val advisor = Position(2499, 3857, 1)
        private val smith = Position(2551, 3897)
        private val florist = Position(2514, 3866)
        private val fishing = Position(2577, 3854)
        private var Bot.miscellaniaRetryAt by Attr.long().persist("miscellania_quest_bot_retry_at")

        private fun canFish(bot: Bot): Boolean =
            bot.skill(Skill.FISHING).staticLevel >= Tool.HARPOON.level && bot.inventory.contains(Tool.HARPOON.id) ||
                bot.skill(Skill.FISHING).staticLevel >= Tool.LOBSTER_POT.level && bot.inventory.contains(Tool.LOBSTER_POT.id)

        fun eligible(bot: Bot): Boolean =
            Quest.stage(bot) < Quest.COMPLETE && ActionSafety.NON_COMBAT.allows(bot) && !bot.overlays.hasWindow() &&
                System.currentTimeMillis() >= bot.miscellaniaRetryAt &&
                (Quest.stage(bot) > Quest.NOT_STARTED || Quest.canStart(bot) && canFish(bot) &&
                    bot.inventory.contains(Quest.IRON_BAR) && Quest.penLogs.any(bot.inventory::contains) &&
                    (Courtship.flowerItems.any(bot.inventory::contains) || bot.inventory.computeAmountForId(COINS) >= 15) &&
                    giftItems(bot).any(bot.inventory::contains) && rings(bot).any(bot.inventory::contains))

        private fun giftItems(bot: Bot): Set<Int> =
            if (bot.appearance.isMale) Courtship.bowItems else Courtship.cakeItems

        private fun rings(bot: Bot): Set<Int> =
            if (bot.appearance.isMale) Courtship.astridRings else Courtship.brandRings

        private fun onIsland(bot: Bot) = bot.x in 2496..2623 && bot.y in 3840..3903
    }

    private val actions = QuestBotActions(bot)
    override val actionSafety = ActionSafety.NON_COMBAT
    var failure: String? = null
        private set
    private var objective = "reach Miscellania"

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val done = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            while (actions.live() && stage() < Quest.COMPLETE) {
                if (!onIsland(bot)) {
                    val route = NativeVoyages.Route.TO_MISCELLANIA
                    if (!attempt("take the Rellekka longboat") {
                            actions.talk(route.npcId, route.departure, NativeVoyages.AGREE) { onIsland(bot) }
                        }) return@withTimeoutOrNull false
                    if (!actions.await(20_000) { !bot.isLocked && !bot.overlays.hasWindow() }) {
                        return@withTimeoutOrNull false
                    }
                }
                val before = stage()
                if (before == Quest.SIGNED) {
                    if (!Courtship.engaged(bot)) {
                        if (!attempt("continue courtship at affection ${Courtship.affection(bot)}", ::court)) {
                            return@withTimeoutOrNull false
                        }
                    } else if (Quest.approval(bot) < Quest.REQUIRED_APPROVAL) {
                        if (!attempt("fish for Fisherman Frodi", ::gainApproval)) return@withTimeoutOrNull false
                    } else if (!attempt("attend the regency ceremony", ::attendCeremony)) return@withTimeoutOrNull false
                } else if (!attempt("continue the treaty at stage $before") { treaty(before) }) {
                    return@withTimeoutOrNull false
                }
            }
            stage() == Quest.COMPLETE
        } == true
        if (!done && stage() != Quest.COMPLETE) {
            failure = "Could not $objective at ${bot.position}, stage ${stage()}."
            bot.log("Throne of Miscellania: $failure")
            bot.miscellaniaRetryAt = System.currentTimeMillis() + RETRY_DELAY
        }
        return true
    }

    private suspend fun attempt(label: String, action: suspend () -> Boolean): Boolean {
        objective = label
        bot.log("Throne of Miscellania: $label.")
        repeat(3) {
            if (!actions.live()) return false
            if (action()) return true
            delay(600)
        }
        return false
    }

    private fun stage() = Quest.stage(bot)

    private suspend fun treaty(current: Int): Boolean {
        if (stage() > current) return true
        val advanced = { stage() > current }
        return when (current) {
            Quest.NOT_STARTED -> Quest.canStart(bot) && actions.talk(Quest.VARGAS, king, Quest.ACCEPT, done = advanced)
            Quest.MET_VARGAS, Quest.RECOGNITION -> actions.talk(Quest.SIGRID, queen, done = advanced)
            Quest.MET_SIGRID -> actions.talk(Quest.VARGAS, king, done = advanced)
            Quest.NEED_ANTHEM -> actions.talk(Quest.BRAND, brand, done = advanced)
            Quest.BRAND_ANTHEM, Quest.GHRIM_ANTHEM -> {
                if (!actions.has(Quest.GOOD_ANTHEM) && !carry(Quest.GOOD_ANTHEM)) {
                    if (!carry(Quest.BAD_ANTHEM) &&
                        !actions.talk(Quest.BRAND, brand) { actions.has(Quest.BAD_ANTHEM) }) return false
                    if (!actions.talk(Quest.GHRIM, advisor, Quest.CORRECT_ANTHEM) { actions.has(Quest.GOOD_ANTHEM) }) {
                        return false
                    }
                }
                current == Quest.BRAND_ANTHEM || actions.talk(Quest.SIGRID, queen, done = advanced)
            }
            Quest.GOT_TREATY -> {
                if (!carry(Quest.TREATY) &&
                    !actions.talk(Quest.SIGRID, queen) { actions.has(Quest.TREATY) }) return false
                actions.talk(Quest.VARGAS, king, done = advanced)
            }
            Quest.NEED_PEN -> {
                if (!carry(Quest.PEN)) {
                    if (!carry(Quest.NIB) && (!carry(Quest.IRON_BAR) ||
                            !actions.talk(Quest.DERRIK, smith, Quest.ASK_NIB) { actions.has(Quest.NIB) })) return false
                    val log = carryOne(Quest.penLogs) ?: return false
                    if (!bot.actionHandler.inventory.useItem(Quest.NIB).onItem(log) ||
                        !actions.await { actions.has(Quest.PEN) }) return false
                }
                actions.talk(Quest.VARGAS, king, done = advanced)
            }
            else -> false
        }
    }

    private suspend fun carry(item: Int): Boolean {
        if (actions.has(item)) return true
        if (!bot.bank.contains(item)) return false
        val handler = bot.actionHandler
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank)) return false
        return try {
            handler.banking.withdraw(Item(item)) && actions.has(item)
        } finally {
            handler.widgets.clickCloseInterface()
            actions.await { !bot.bank.isOpen }
        }
    }

    private suspend fun carryOne(items: Set<Int>): Int? =
        items.firstOrNull { actions.has(it) } ?: items.firstOrNull { bot.bank.contains(it) }?.takeIf { carry(it) }

    private suspend fun court(): Boolean {
        val before = Courtship.affection(bot)
        val target = Courtship.prospectivePartner(bot)
        val at = if (target == Quest.ASTRID) astrid else brand
        val progressed = { Courtship.affection(bot) > before }
        if (before in setOf(0, 15, 24)) return actions.talk(target, at, done = progressed)
        val reply = Courtship.goodReply(bot)
        if (reply != null) return actions.talk(target, at, reply, done = progressed)
        return when (before / 10) {
            1 -> {
                if (!Courtship.flag(bot, Courtship.FLOWERS)) {
                    val flowers = carryOne(Courtship.flowerItems) ?: run {
                        if (!actions.talk(Quest.FLOWER_GIRL, florist, Quest.BUY_FLOWERS) {
                                actions.has(Quest.MIXED_FLOWERS)
                            }) return false
                        Quest.MIXED_FLOWERS
                    }
                    offer(target, at, flowers, progressed)
                } else emote(at, Courtship.firstEmote(bot), progressed)
            }
            2 -> offer(target, at, carryOne(giftItems(bot)) ?: return false, progressed)
            3 -> {
                if (!Courtship.flag(bot, Courtship.KISS)) emote(at, Emote.BLOW_KISS, progressed)
                else offer(target, at, carryOne(rings(bot)) ?: return false, progressed, setOf("Will you marry me?"))
            }
            else -> false
        }
    }

    private suspend fun offer(id: Int, at: Position, item: Int, progressed: () -> Boolean,
                              speech: Set<String> = emptySet()): Boolean {
        val npc = actions.npc(id, at) ?: return false
        val interaction = bot.actionHandler.inventory.useItem(item)
        val approached = bot.actionHandler.interactions.approach(npc, InteractionPolicy.STANDARD_SIZE,
            timeout = 300.seconds, allowOutOfView = true, canContinue = actions::live)
        return approached && BotNpcDialogues.respond(bot, npc, listOf("Yes"), completed = progressed,
            playerSpeech = speech, advanceSpeech = true, allowed = actions::live) {
            interaction.onNpc(npc, actions::live)
        }
    }

    private suspend fun emote(at: Position, emote: Emote, progressed: () -> Boolean): Boolean =
        actions.walk(at, 1) && actions.await { BotIdleEmotes.ready(bot) } &&
            BotIdleEmotes.request(bot, emote, actions::live) && actions.await(done = progressed)

    private suspend fun gainApproval(): Boolean {
        if (Quest.approval(bot) >= Quest.REQUIRED_APPROVAL) return true
        if (!canFish(bot) && !carry(Tool.HARPOON.id) && !carry(Tool.LOBSTER_POT.id)) return false
        if (!canFish(bot)) return false
        val tool = if (bot.skill(Skill.FISHING).staticLevel >= Tool.HARPOON.level && actions.has(Tool.HARPOON.id)) {
            Tool.HARPOON
        } else Tool.LOBSTER_POT
        val option = if (tool == Tool.HARPOON) 2 else 1
        val before = Quest.approval(bot)
        val progressed = { Quest.approval(bot) > before }
        val active = bot.actions.first(CatchFishAction::class.java)
        if (active != null) {
            actions.await(16_000) { progressed() || bot.actions.first(CatchFishAction::class.java) !== active }
            if (progressed()) return true
        }
        val spots = bot.world.locator.findNpcs(fishing, 10) { it.id == FISHING_SPOT && it.z == fishing.z && it.isAlive }
        for (spot in spots.sortedBy { kotlin.math.abs(bot.x - it.x) + kotlin.math.abs(bot.y - it.y) }) {
            if (actions.clickNpc(spot, option, InteractionPolicy.STANDARD_SIZE) &&
                actions.await(12_000, progressed)) return true
            if (bot.actionHandler.inventory.useItem(tool.id).onNpc(spot, actions::live) &&
                actions.await(12_000, progressed)) return true
        }
        return false
    }

    private suspend fun attendCeremony(): Boolean {
        val npc = actions.npc(Quest.VARGAS, king) ?: return false
        return bot.actionHandler.interactions.approach(npc, InteractionPolicy.STANDARD_SIZE,
            timeout = 300.seconds, allowOutOfView = true, canContinue = actions::live) &&
            BotNpcDialogues.respond(bot, npc, emptyList(), completed = { stage() == Quest.COMPLETE },
                allowed = actions::live, advanceSpeech = true, textPages = emptySet(), additionalSpeakers = setOf(Quest.GHRIM)) {
                bot.output.sendNpcInteraction(1, npc)
            }
    }
}
