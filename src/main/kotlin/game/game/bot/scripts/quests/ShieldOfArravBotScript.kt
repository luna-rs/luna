package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.trading.ExactBotTrade
import api.bot.bank.BankFetch
import api.bot.script.BotScript
import com.google.gson.JsonObject
import game.content.shieldOfArrav.ShieldOfArrav as Quest
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Acquires one shield half, exchanges it with a real partner, and collects the royal reward.
 *
 * @author lare96
 */
class ShieldOfArravBotScript(bot: Bot, private val data: ArravData = ArravData()) : BotScript(bot) {
    companion object {
        private val reldo = Position(3209, 3495)
        private val bookcase = Position(3212, 3493)
        private val baraek = Position(3218, 3435)
        private val straven = Position(3246, 9780)
        private val jonny = Position(3223, 3395)
        private val tramp = Position(3208, 3391)
        private val katrine = Position(3186, 3385)
        private val store = Position(3245, 3385, 1)
        private val storeLadder = Position(3252, 3384)
        private val storeDoor = Position(3251, 3385)
        private val chest = Position(3235, 9761)
        private val phoenixDoor = Position(3247, 9779)
        private const val PHOENIX_HIDEOUT_DOOR = 2397
        private const val BLACK_ARM_STAIR_DOOR = 2399
        private val cupboard = Position(3189, 3385, 1)
        private val cupboardUp = Position(3188, 3389)
        private val cupboardStairFoot = Position(3188, 3388)
        private val cupboardDown = Position(3188, 3390, 1)
        private val cupboardStairHead = Position(3188, 3392, 1)
        private val cupboardDoor = Position(3185, 3388)
        private val square = Position(3207, 3428)
        private val curator = Position(3255, 3445)
        private val king = Position(3222, 3476)
        private val questItems = listOf(Quest.BOOK, Quest.REPORT, Quest.STORE_KEY, Quest.CROSSBOW, Quest.PHOENIX_HALF,
            Quest.BLACK_ARM_HALF, Quest.CERTIFICATE)
        private var Bot.arravRetryAt by Attr.long().persist("shield_of_arrav_bot_retry_at")

        fun eligible(bot: Bot): Boolean = !Quest.completed(bot) && ActionSafety.NON_COMBAT.allows(bot) &&
            !bot.overlays.hasWindow() && bot.skill(Skill.HITPOINTS).staticLevel >= 20 &&
            System.currentTimeMillis() >= bot.arravRetryAt &&
            (Quest.phoenixStage(bot) > 0 || Quest.blackArmStage(bot) > 0 ||
                (bot.position.isWithinDistance(square, 30) && bot.inventory.contains(Item(Quest.COINS, Quest.BRIBE))))
    }

    /**
     * Carries the selected side across a pause before the first native interaction.
     *
     * @author lare96
     */
    class ArravData : QuestAttemptData() {
        var phoenix: Boolean? = null
        var sharedKey = false
        var sharedHalf = false

        override fun load(data: JsonObject) {
            super.load(data)
            phoenix = data.get("phoenix")?.asBoolean
            sharedKey = data.get("sharedKey")?.asBoolean ?: false
            sharedHalf = data.get("sharedHalf")?.asBoolean ?: false
        }

        override fun save(data: JsonObject) {
            super.save(data)
            phoenix?.let { data.addProperty("phoenix", it) }
            data.addProperty("sharedKey", sharedKey)
            data.addProperty("sharedHalf", sharedHalf)
        }
    }

    private val actions = QuestBotActions(bot)
    private var objective = "choose a gang"
    private var handoffs = emptyList<Handoff>()
    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    var failure: String? = null
        private set

    override fun snapshot() = data

    private val phoenixSide: Boolean
        get() = when {
            Quest.phoenixStage(bot) >= Quest.PHOENIX_JOINED -> true
            Quest.blackArmStage(bot) > 0 -> false
            Quest.phoenixStage(bot) > 0 -> true
            else -> data.phoenix ?: (bot.username.hashCode() and 1 == 0)
        }

    override suspend fun run(): Boolean {
        if (Quest.completed(bot)) return true
        data.phoenix = phoenixSide
        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            while (actions.live() && !Quest.completed(bot)) {
                val before = progress()
                if (!step()) {
                    delay(600)
                    if (!actions.live() || progress() == before && !step() && progress() == before) {
                        return@withTimeoutOrNull false
                    }
                }
            }
            Quest.completed(bot)
        } == true
        if (!finished && !Quest.completed(bot)) {
            failure = "Could not $objective at ${bot.position}."
            bot.log("Shield of Arrav: $failure")
            bot.arravRetryAt = System.currentTimeMillis() + 30 * 60_000L
        }
        return true
    }

    /** Both gang stages and the quest items held, banked ones included, so a bank withdrawal is not progress. */
    private fun progress() = listOf(Quest.phoenixStage(bot), Quest.blackArmStage(bot)) + questItems.map {
        bot.inventory.computeAmountForId(it) + bot.bank.computeAmountForId(it)
    }

    private suspend fun step(): Boolean {
        if (Quest.completed(bot)) return true
        return if (phoenixSide && Quest.phoenixStage(bot) < Quest.PHOENIX_JOINED) joinPhoenix()
        else if (!phoenixSide && Quest.blackArmStage(bot) < Quest.BLACK_ARM_JOINED) joinBlackArm()
        else completeWithPartner()
    }

    private suspend fun joinPhoenix(): Boolean {
        val stage = Quest.phoenixStage(bot)
        objective = "finish Phoenix stage $stage"
        return when (stage) {
            0 -> actions.talk(Quest.RELDO, reldo, Quest.ASK_QUEST, portrait = Quest.RELDO_PORTRAIT) {
                Quest.phoenixStage(bot) > stage
            }
            1 -> {
                if (!retrieveBanked(Quest.BOOK)) return false
                if (!actions.has(Quest.BOOK) && (!actions.click(Quest.BOOKCASE, bookcase, 2) ||
                        !actions.await { actions.has(Quest.BOOK) })) return false
                val read = handler.inventory.clickItem(1, Quest.BOOK) && actions.await { Quest.phoenixStage(bot) > stage }
                if (bot.overlays.has(QuestJournalInterface::class.java)) handler.widgets.clickCloseInterface()
                read
            }
            Quest.READ_BOOK -> actions.talk(Quest.RELDO, reldo, portrait = Quest.RELDO_PORTRAIT) {
                Quest.phoenixStage(bot) > stage
            }
            Quest.ASKED_RELDO -> actions.talk(Quest.BARAEK, baraek, Quest.ASK_GANG, Quest.PAY_BARAEK) {
                Quest.phoenixStage(bot) > stage
            }
            Quest.PAID_BARAEK -> actions.talk(Quest.STRAVEN, straven, Quest.JOIN_PHOENIX) { Quest.phoenixStage(bot) > stage }
            Quest.ASSIGNED_REPORT -> {
                if (!retrieveBanked(Quest.REPORT)) return false
                if (!actions.has(Quest.REPORT) && !actions.loot(Quest.REPORT, jonny)) {
                    if (!actions.fight(Quest.JONNY, jonny) { actions.has(Quest.REPORT) }) return false
                    if (!actions.has(Quest.REPORT) && !actions.loot(Quest.REPORT, jonny, wait = 10_000)) return false
                }
                actions.talk(Quest.STRAVEN, straven) { Quest.phoenixStage(bot) > stage }
            }
            else -> false
        }
    }

    private suspend fun joinBlackArm(): Boolean {
        val stage = Quest.blackArmStage(bot)
        objective = "finish Black Arm stage $stage"
        return when (stage) {
            0 -> actions.talk(Quest.TRAMP, tramp, Quest.FIND_ALLEY) { Quest.blackArmStage(bot) > stage }
            1 -> actions.talk(Quest.KATRINE, katrine, Quest.JOIN_BLACK_ARM) { Quest.blackArmStage(bot) > stage }
            Quest.ASSIGNED_CROSSBOWS -> {
                if (!retrieveBanked(Quest.CROSSBOW, 2)) return false
                if (!actions.has(Quest.CROSSBOW, 2) && !inStoreUpperFloor()) {
                    if (!atStoreLadder()) {
                        objective = "receive the weapons store key from a Phoenix partner"
                        if (!retrieveBanked(Quest.STORE_KEY)) return false
                        if (!actions.has(Quest.STORE_KEY) && !trade(Handoff.STORE_KEY)) return false
                    }
                    objective = "use the key and collect the crossbows"
                    if (!enterWeaponsStore()) return false
                }
                val missing = 2 - bot.inventory.computeAmountForId(Quest.CROSSBOW).coerceAtMost(2)
                if (missing > 0 && !actions.await { isActionSafe() }) return false
                repeat(missing) {
                    if (!actions.loot(Quest.CROSSBOW, store, wait = 65_000)) return false
                }
                if (inStoreUpperFloor() && (!actions.click(1746, storeLadder.translate(0, 0, 1)) ||
                        !actions.await { bot.z == 0 && isActionSafe() })) return false
                if (atStoreLadder() && !leaveWeaponsStore()) return false
                actions.talk(Quest.KATRINE, katrine) { Quest.blackArmStage(bot) > stage }
            }
            else -> false
        }
    }

    private fun inStoreUpperFloor(): Boolean = bot.z == store.z && bot.position.isWithinDistance(store, 10)

    private fun atStoreLadder(): Boolean =
        bot.position == storeDoor || bot.position == storeLadder || bot.position == storeLadder.translate(-1, 0)

    private suspend fun enterWeaponsStore(): Boolean {
        if (!atStoreLadder()) {
            if (!actions.walk(storeDoor.translate(0, 1))) return false
            val door = actions.objectAt(Quest.WEAPONS_STORE_DOOR, storeDoor) ?: return false
            if (!handler.inventory.useItem(Quest.STORE_KEY).onObject(door, actions::live) ||
                !actions.await { bot.position == storeDoor && !bot.isLocked }) return false
        }
        return actions.click(1747, storeLadder) && actions.await { inStoreUpperFloor() && isActionSafe() }
    }

    private suspend fun leaveWeaponsStore(): Boolean {
        val outside = storeDoor.translate(0, 1)
        return actions.walk(storeDoor) && actions.click(Quest.WEAPONS_STORE_DOOR, storeDoor) &&
            actions.await { bot.position == outside && !bot.isLocked }
    }

    private suspend fun completeWithPartner(): Boolean {
        objective = "retrieve banked quest items"
        if (!retrieveBanked(Quest.CERTIFICATE, if (phoenixSide) 2 else 1)) return false
        if (!(if (phoenixSide) certifyShield() else receiveCertificate())) return false
        objective = "claim the reward from King Roald"
        return actions.talk(Quest.ROALD, king) { Quest.completed(bot) }
    }

    private suspend fun certifyShield(): Boolean {
        if (!actions.has(Quest.CERTIFICATE)) {
            objective = "help the Black Arm partner enter the weapons store"
            if (!retrieveBanked(Quest.BLACK_ARM_HALF)) return false
            if (!data.sharedKey && !actions.has(Quest.BLACK_ARM_HALF)) {
                if (!leavePhoenixHideout() || !retrieveBanked(Quest.STORE_KEY)) return false
                if (!actions.has(Quest.STORE_KEY) &&
                    !actions.talk(Quest.STRAVEN, straven) { actions.has(Quest.STORE_KEY) }) return false
                if (!trade(Handoff.STORE_KEY, Handoff.SHIELD_HALF)) return false
            }

            objective = "retrieve the Phoenix shield half"
            if (!retrieveBanked(Quest.PHOENIX_HALF) ||
                (!actions.has(Quest.PHOENIX_HALF) && !phoenixHalf())) return false
            objective = "receive the Black Arm shield half"
            if (!actions.has(Quest.BLACK_ARM_HALF) && !trade(Handoff.SHIELD_HALF)) {
                data.sharedKey = false
                return false
            }
            objective = "certify both halves with the curator"
            if (!leavePhoenixHideout() ||
                !actions.talk(Quest.CURATOR, curator) { actions.has(Quest.CERTIFICATE, 2) }) return false
        }
        objective = "give the spare certificate to a partner"
        return !actions.has(Quest.CERTIFICATE, 2) || trade(Handoff.CERTIFICATE)
    }

    private suspend fun receiveCertificate(): Boolean {
        if (actions.has(Quest.CERTIFICATE)) return true
        if (!data.sharedHalf) {
            objective = "retrieve the Black Arm shield half"
            if (!retrieveBanked(Quest.BLACK_ARM_HALF) ||
                (!actions.has(Quest.BLACK_ARM_HALF) && !blackArmHalf())) return false
        }
        objective = "receive a certificate from a partner"
        if (actions.has(Quest.BLACK_ARM_HALF) && !trade(Handoff.CERTIFICATE, Handoff.SHIELD_HALF)) return false
        if (actions.has(Quest.CERTIFICATE)) return true
        if (trade(Handoff.CERTIFICATE)) return true
        data.sharedHalf = false
        return false
    }

    private suspend fun retrieveBanked(id: Int, amount: Int = 1): Boolean {
        val needed = minOf(amount - bot.inventory.computeAmountForId(id), bot.bank.computeAmountForId(id))
        if (needed <= 0) return true
        return BankFetch.fetch(bot, allowed = actions::live) { more(id, needed); makeRoom() }.fetched
    }

    private suspend fun takeHalf(at: Position, closed: Int, open: Int, searchOption: Int, item: Int): Boolean {
        if (actions.objectAt(open, at) == null &&
            (!actions.click(closed, at) || !actions.await { actions.objectAt(open, at) != null })) return false
        return actions.click(open, at, searchOption) && actions.await { actions.has(item) }
    }

    private suspend fun phoenixHalf(): Boolean {
        suspend fun search() = takeHalf(chest, Quest.PHOENIX_CHEST, Quest.PHOENIX_CHEST_OPEN, 1, Quest.PHOENIX_HALF)
        if (search()) return true
        if (!actions.walk(phoenixDoor.translate(0, 1)) || !actions.click(PHOENIX_HIDEOUT_DOOR, phoenixDoor) ||
            !actions.await { bot.position == phoenixDoor && !bot.isLocked }) return false
        return search()
    }

    private suspend fun leavePhoenixHideout(): Boolean {
        if (bot.z != 0 || bot.x !in 3229..3258 || bot.y !in 9757..9779) return true
        return actions.walk(phoenixDoor) && actions.click(PHOENIX_HIDEOUT_DOOR, phoenixDoor) &&
            actions.await { bot.position == phoenixDoor.translate(0, 1) && !bot.isLocked }
    }

    private suspend fun blackArmHalf(): Boolean {
        if (bot.z != cupboard.z || !bot.position.isWithinDistance(cupboard, 10)) {
            if (!actions.walk(cupboardStairFoot) &&
                (!crossCupboardDoor(entering = true) || !actions.walk(cupboardStairFoot))) return false
            if (!actions.click(1722, cupboardUp) || !actions.await {
                    bot.z == cupboard.z && bot.position.isWithinDistance(cupboard, 10)
                }) return false
        }
        return takeHalf(cupboard, Quest.BLACK_ARM_CUPBOARD, Quest.BLACK_ARM_CUPBOARD_OPEN, 2, Quest.BLACK_ARM_HALF)
    }

    /**
     * The direction of each native trade in the quest.
     *
     * @author lare96
     */
    private enum class Handoff(val item: Int, val phoenixGives: Boolean) {
        STORE_KEY(Quest.STORE_KEY, true),
        SHIELD_HALF(Quest.BLACK_ARM_HALF, false),
        CERTIFICATE(Quest.CERTIFICATE, true)
    }

    private suspend fun trade(vararg choices: Handoff): Boolean {
        if (bot.z == cupboard.z && bot.position.isWithinDistance(cupboard, 10)) {
            if (!actions.walk(cupboardStairHead) || !actions.click(1723, cupboardDown) ||
                !actions.await { bot.position == cupboardStairFoot && !bot.isLocked } ||
                !crossCupboardDoor(entering = false)) return false
        }
        if (!leavePhoenixHideout()) return false
        val phoenix = phoenixSide
        val blackArmTile = square.translate(-1, 0)
        if (!actions.walk(if (phoenix) square else blackArmTile)) return false
        val partnerTile = if (phoenix) blackArmTile else square
        handoffs = choices.toList()
        try {
            var other: Bot? = null
            var matched: Handoff? = null
            val ready = actions.await(150_000) {
                for (candidate in bot.world.locator.findPlayers(partnerTile, 1) {
                    it is Bot && it !== bot && it.isAlive && it.position == partnerTile && it.walking.isEmpty
                }.filterIsInstance<Bot>().sortedBy { it.username }) {
                    val script = candidate.scriptStack.findActive(ShieldOfArravBotScript::class.java)
                        .orElse(null) ?: continue
                    if (script.phoenixSide == phoenix) continue
                    val handoff = handoffs.firstOrNull { it in script.handoffs } ?: continue
                    val giver = if (handoff.phoenixGives == phoenix) bot else candidate
                    if (!giver.inventory.contains(handoff.item)) continue
                    other = candidate
                    matched = handoff
                    break
                }
                matched != null
            }
            if (!ready) return false
            val partner = other ?: return false
            val handoff = matched ?: return false
            val basket = listOf(Item(handoff.item))
            val give = handoff.phoenixGives == phoenix
            return ExactBotTrade.exchange(bot, partner, if (give) basket else emptyList(),
                if (give) emptyList() else basket, onPaid = {
                    if (phoenix && handoff == Handoff.STORE_KEY) data.sharedKey = true
                    if (!phoenix && handoff == Handoff.SHIELD_HALF) data.sharedHalf = true
                }) { actions.live() }
        } finally {
            handoffs = emptyList()
        }
    }

    private suspend fun crossCupboardDoor(entering: Boolean): Boolean {
        val outside = cupboardDoor.translate(0, -1)
        return actions.walk(if (entering) outside else cupboardDoor) &&
            actions.click(BLACK_ARM_STAIR_DOOR, cupboardDoor) &&
            actions.await { bot.position == (if (entering) cupboardDoor else outside) && !bot.isLocked }
    }
}
