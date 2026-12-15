package game.content.templeTrekking

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import io.luna.game.model.item.DynamicItem
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import java.util.UUID
import kotlin.random.Random

/**
 * What Burgh de Rott's banker gives for a reward token, and the tomes of learning.
 *
 * @author TheLining
 */
object TrekRewards {

    /**
     * One kind of reward and the range of amounts a trek pays out in it.
     *
     * @property id The item.
     * @property low The amount for a trek with the fewest points.
     * @property high The amount for a trek with the most.
     * @property noted Whether it's handed over as notes.
     */
    enum class Reward(val id: Int, val low: Int, val high: Int, val noted: Boolean = true) {
        COAL(453, 17, 102),
        BOWSTRINGS(1777, 29, 169),
        SILVER_BARS(2355, 18, 107),
        RUNE_ESSENCE(1436, 81, 468),
        WILDBLOOD_SEEDS(5311, 9, 55, noted = false),
        HERBS(205, 12, 70),
        RAW_LOBSTERS(377, 9, 56)
    }

    /**
     * A skill's tomes, from level 1 to level 3.
     */
    enum class Tome(val skill: Int, val ids: List<Int>) {
        FISHING(Skill.FISHING, listOf(7779, 7780, 7781)),
        AGILITY(Skill.AGILITY, listOf(7782, 7783, 7784)),
        THIEVING(Skill.THIEVING, listOf(7785, 7786, 7787)),
        SLAYER(Skill.SLAYER, listOf(7788, 7789, 7790)),
        MINING(Skill.MINING, listOf(7791, 7792, 7793)),
        FIREMAKING(Skill.FIREMAKING, listOf(7794, 7795, 7796)),
        WOODCUTTING(Skill.WOODCUTTING, listOf(7797, 7798, 7799));

        companion object {
            val BY_ID = entries.flatMap { tome -> tome.ids.mapIndexed { level, id -> id to (tome to level + 1) } }
                .toMap()
        }
    }

    /**
     * The XP a tome of each level gives.
     */
    val TOME_XP = listOf(550..1100, 990..2035, 990..4015)

    /**
     * The chance a token pays out a tome instead of supplies: one in this many.
     */
    const val TOME_CHANCE = 10

    const val IRON_ORE = 440
    const val GRIMY_TARROMIN = 203
    const val GRIMY_HARRALANDER = 205
    const val GRIMY_TOADFLAX = 3049

    /**
     * How much of [reward] a trek worth [points] pays. A trek that met no events gets only a token amount.
     */
    fun amount(reward: Reward, points: Int, events: Boolean): Int {
        if (!events) return maxOf(1, reward.high * Trek.MIN_POINTS / Trek.MAX_POINTS)
        val clamped = points.coerceIn(Trek.MIN_POINTS, Trek.MAX_POINTS)
        return reward.low + (reward.high - reward.low) * (clamped - Trek.MIN_POINTS) /
            (Trek.MAX_POINTS - Trek.MIN_POINTS)
    }

    /**
     * An account-owned claim for one completed route. The token can move between containers independently.
     *
     * @author lare96
     */
    private data class Entitlement(
        val id: String,
        val route: TrekRoute,
        val points: Int,
        val events: Boolean,
        val payout: List<Item>? = null,
        val copies: Int = 1
    )

    private var Player.rewards by Attr.obj { emptyArray<Entitlement>() }.persist("temple_trek_rewards")
    private var Player.migratedRewards by Attr.boolean().persist("temple_trek_rewards_migrated")
    private var Player.legacyPoints by Attr.int().persist("temple_trek_token_points")
    private var Player.legacyEvents by Attr.boolean().persist("temple_trek_token_events")
    private val tokenClaim = Attr.string().persist("temple_trek_claim")

    /**
     * Reports a claim even if the token is in storage or was never delivered.
     */
    fun pendingRewardCount(plr: Player): Long {
        migrateRewards(plr)
        return plr.rewards.sumOf { it.copies.toLong() }
    }

    fun hasPendingReward(plr: Player): Boolean = pendingRewardCount(plr) > 0

    /**
     * Records a completed route before issuing its token. Cornelius can deliver the reward without a physical token.
     */
    fun recordCompletion(plr: Player, route: TrekRoute, points: Int, events: Boolean): Boolean {
        migrateRewards(plr)
        val reward = newEntitlement(route, points, events)
        plr.rewards += reward
        return plr.inventory.addExactly(tokenFor(reward))
    }

    private fun newEntitlement(route: TrekRoute, points: Int, events: Boolean): Entitlement =
        Entitlement(UUID.randomUUID().toString(), route, points, events)

    private fun tokenFor(reward: Entitlement): DynamicItem = DynamicItem(reward.route.token).apply {
        attributes()[tokenClaim] = reward.id
    }

    private fun Item?.claimId(): String? = (this as? DynamicItem)?.attributes()?.get(tokenClaim)

    private fun migrateRewards(plr: Player) {
        if (plr.migratedRewards) return
        val rewards = mutableListOf<Entitlement>()
        val inventory = plr.inventory.workingCopy()
        val bank = plr.bank.workingCopy()
        for (container in listOf(inventory, bank)) {
            for ((slot, item) in container.withIndex()) {
                if (item == null || item.isDynamic) continue
                val route = TrekRoute.forToken(item.id) ?: continue
                // The old points belonged to at most one trek. Other tokens retain their route and base reward.
                val reward = newEntitlement(route, if (rewards.isEmpty()) plr.legacyPoints else 0,
                    rewards.isEmpty() && plr.legacyEvents).copy(copies = item.amount)
                rewards.add(reward)
                container[slot] = tokenFor(reward)
            }
        }
        if (rewards.isEmpty() && (plr.legacyPoints > 0 || plr.legacyEvents)) {
            rewards.add(newEntitlement(TrekRoute.ROUTE_ONE, plr.legacyPoints, plr.legacyEvents))
        }
        plr.rewards = rewards.toTypedArray()
        plr.legacyPoints = 0
        plr.legacyEvents = false
        plr.migratedRewards = true
        if (rewards.isNotEmpty()) plr.inventory.replaceContents(inventory, plr.bank, bank)
    }

    private fun exchange(plr: Player, claimId: String) {
        val index = plr.rewards.indexOfFirst { it.id == claimId }
        if (index == -1) return
        val reward = plr.rewards[index]
        val payout = reward.payout ?: rollPayout(reward)
        if (reward.payout == null) {
            plr.rewards = plr.rewards.copyOf().apply { this[index] = reward.copy(payout = payout) }
        }

        val inventory = plr.inventory.workingCopy()
        val bank = plr.bank.workingCopy()
        if (!removeToken(inventory, reward)) removeToken(bank, reward)
        for (item in payout) {
            val bankId = item.itemDef.unnotedId.orElse(item.id)
            if (!inventory.addExactly(item) && !bank.addExactly(item.withId(bankId))) {
                plr.sendMessage("Make room in your inventory or bank, then ask Cornelius for your reward again.")
                return
            }
        }
        val remaining = plr.rewards.toMutableList()
        if (reward.copies == 1) remaining.removeAt(index)
        else remaining[index] = newEntitlement(reward.route, 0, false).copy(copies = reward.copies - 1)
        plr.rewards = remaining.toTypedArray()
        plr.inventory.replaceContents(inventory, plr.bank, bank)
        plr.sendMessage("Cornelius places your trek reward in your inventory or bank.")
    }

    private fun removeToken(container: ItemContainer, reward: Entitlement): Boolean {
        val index = container.indexOfFirst { it?.id == reward.route.token && it.claimId() == reward.id }
        return index >= 0 && container.removeExactly(index, container[index])
    }

    private fun rollPayout(entitlement: Entitlement): List<Item> {
        if (Random.nextInt(TOME_CHANCE) == 0) {
            val tome = Tome.entries.random()
            return listOf(Item(tome.ids[entitlement.route.level - 1]))
        }
        val reward = Reward.entries.random()
        val count = amount(reward, entitlement.points, entitlement.events)
        return when (reward) {
            Reward.COAL -> listOf(rewardItem(reward.id, count, true), rewardItem(IRON_ORE, maxOf(1, count / 2), true))
            Reward.HERBS -> buildList {
                val toadflax = count / 3
                add(rewardItem(if (Random.nextBoolean()) GRIMY_TARROMIN else GRIMY_HARRALANDER, count - toadflax, true))
                if (toadflax > 0) add(rewardItem(GRIMY_TOADFLAX, toadflax, true))
            }
            else -> listOf(rewardItem(reward.id, count, reward.noted))
        }
    }

    private fun rewardItem(id: Int, amount: Int, noted: Boolean): Item =
        Item(if (noted) itemDef(id).notedId.orElse(id) else id, amount)

    /**
     * Reads a tome of learning, which gives its XP and is used up.
     */
    fun read(plr: Player, id: Int, index: Int) {
        val (tome, level) = Tome.BY_ID[id] ?: return
        if (!plr.inventory.removeExactly(index, Item(id))) return
        val xp = TOME_XP[level - 1].random()
        plr.skill(tome.skill).addExperience(xp.toDouble())
        plr.sendMessage("You read the tome and gain $xp ${Skill.getName(tome.skill)} experience.")
    }

    /**
     * Talks to Cornelius, the banker, who exchanges a reward token for its reward.
     */
    fun talkToBanker(plr: Player) {
        val id = TempleTrekking.CORNELIUS
        val dialogue = plr.newDialogue().npc(id, "Good day, how may I help you?")
        if (hasPendingReward(plr)) {
            dialogue.options("I'd like to access my bank account, please.", { it.bank.open() },
                             "I'd like to trade in my reward token.", { offerExchange(it) },
                             "Never mind.", { it.newDialogue().player("Never mind.").open() })
        } else {
            dialogue.options("I'd like to access my bank account, please.", { it.bank.open() },
                             "Never mind.", { it.newDialogue().player("Never mind.").open() })
        }
        dialogue.open()
    }

    /**
     * Cornelius offers to trade the player's reward token for its reward.
     */
    fun offerExchange(plr: Player, tokenIndex: Int? = null) {
        if (!hasPendingReward(plr)) return
        val claim = if (tokenIndex == null) plr.rewards.first() else {
            val token = plr.inventory[tokenIndex]
            val id = token.claimId()
            plr.rewards.firstOrNull { it.id == id && it.route.token == token?.id } ?: return
        }
        val id = TempleTrekking.CORNELIUS
        plr.newDialogue()
            .npc(id, "Would you like to collect your reward for guiding a villager to Paterdomus?")
            .options("Yes please.", {
                it.newDialogue().player("Yes please.")
                    .then { p -> exchange(p, claim.id) }.open()
            }, "Not right now.", { it.newDialogue().player("Not right now.").open() })
            .open()
    }
}
