/* Base treasury and production mechanics adapted from LostCityRS/Content game_managing_miscellania. */
package game.content.throneOfMiscellania

import game.content.questRewards.QuestRewards
import game.content.throneOfMiscellania.ThroneOfMiscellania as Quest
import game.player.book.BookInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.NumberInput
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.varp.Varp
import kotlin.random.Random

/**
 * Advisor Ghrim's base kingdom service and revision-377 allocation interface.
 *
 * @author lare96
 */
object ManagingMiscellania {
    const val INTERFACE = 10984
    const val DEPOSIT = 11073
    const val WITHDRAW = 11074
    const val HELP = 11080
    val cookedButtons = listOf(11144, 11145)
    const val BOOK = 3901
    const val BOOKCASE = 4671
    const val MANAGE = "How is the kingdom faring?"
    const val COLLECT = "Yes, please."
    const val QUEST_BONUS = 10_000

    private const val COINS = 995
    private const val BALANCE_WIDGET = 11072
    private const val IDLE_VARP = 261
    private const val HELP_VARP = 262
    private const val COFFER_LIMIT = 5_000_000
    private const val COFFER_MASK = (1 shl 27) - 1
    private const val RESOURCE_MASK = (1 shl 18) - 1
    private const val WORKERS = 10
    private const val DAY_MINUTES = 1_440
    private const val DAYS_MAX = 30
    private val lastUpdate = PersistentVarp.MISCELLANIA_LAST_UPDATE

    /**
     * Effort bars and buttons from the 377 widget archive.
     *
     * @author lare96
     */
    enum class Resource(val shift: Int, val increase: Int, val decrease: Int) {
        MINING(12, 10996, 10997),
        HERBS(0, 11012, 11013),
        WOOD(4, 11031, 11032),
        FISHING(8, 11047, 11048)
    }

    fun coffers(player: Player): Int = Quest.field(player, Quest.treasury, 0, COFFER_MASK)
    private fun setCoffers(player: Player, value: Int) = Quest.setField(player, Quest.treasury, 0, COFFER_MASK, value)
    private fun storedWork(player: Player): Int = Quest.field(player, Quest.rating, 0, RESOURCE_MASK)

    fun allocation(player: Player, resource: Resource): Int = Quest.field(player, Quest.flags, resource.shift, 15)
    private fun idle(player: Player): Int = (WORKERS - Resource.entries.sumOf { allocation(player, it) }).coerceAtLeast(0)

    fun creditQuestBonus(player: Player) {
        activate(player)
        update(player)
        setCoffers(player, coffers(player) + QUEST_BONUS)
    }

    /**
     * Evaluates elapsed work for both regents and pre-quest visitors who have used the service.
     */
    fun update(player: Player) {
        val now = (System.currentTimeMillis() / 60_000).toInt()
        val previous = player.varpManager.getValue(lastUpdate)
        if (previous == 0) return
        val days = ((now - previous) / DAY_MINUTES).coerceIn(0, DAYS_MAX)
        if (days == 0) return
        var balance = coffers(player)
        var approval = Quest.approval(player)
        var work = storedWork(player)
        repeat(days) {
            val wages = (5 + balance / 10).coerceAtMost(50_000).coerceAtMost(balance)
            balance -= wages
            work = (work + wages * 100 / 8333 * approval / 100).coerceAtMost(RESOURCE_MASK)
            approval = (approval - 3 - 2 * (127 - approval) / 29).coerceAtLeast(32)
        }
        setCoffers(player, balance)
        Quest.setField(player, Quest.rating, 0, RESOURCE_MASK, work)
        Quest.setField(player, Quest.rating, 18, 127, approval)
        player.varpManager.setValue(lastUpdate, now)
    }

    private fun activate(player: Player) {
        if (player.varpManager.getValue(lastUpdate) == 0) {
            val now = (System.currentTimeMillis() / 60_000).toInt()
            player.varpManager.setValue(lastUpdate, now)
            if (Quest.approval(player) < 32) Quest.setField(player, Quest.rating, 18, 127, 32)
        }
    }

    fun explain(player: Player, advisor: Npc) {
        val speech = player.newDialogue()
            .npc(Quest.GHRIM, "Your subjects can gather coal, maple logs, herbs and fish.")
            .npc(Quest.GHRIM, "Their daily wages come from the coffers. Their output depends on pay, approval and effort.")
        if (!QuestRewards.owns(player, BOOK)) {
            speech.npc(Quest.GHRIM, "Have a copy of my book. It explains the details.")
                .then { if (Quest.nearby(it, advisor)) giveBook(it) }
        }
        speech.open()
    }

    fun giveBook(player: Player) {
        if (!QuestRewards.owns(player, BOOK) && QuestRewards.give(player, BOOK)) {
            player.sendMessage("You receive a copy of Advisor Ghrim's book.")
        }
    }

    fun readBook(player: Player) {
        player.overlays.open(BookInterface("Managing Thine Kingdom for Noobes", listOf(listOf(
            "Managing Thine Kingdom\nfor Noobes\nby A. Ghrim\n\n" +
                "Your subjects work each day.\nSpeak to the advisor when\nyou want to collect their\nresources.",
            "Approval\n\nThe happier your subjects,\nthe more they collect.\n" +
                "Your approval falls over\ntime. Helping the islanders\nwill raise it."
        ), listOf(
            "Royal Coffers\n\nYour subjects are paid\nout of the royal coffers.\n" +
                "They can draw up to\n50,000 coins each day.\nThe coffers hold up to\nfive million coins.",
            "Division of Labour\n\nAssign workers to the\nresources you need.\n" +
                "You can also choose\nwhether to collect\nraw or cooked fish."
        ))))
    }

    fun discuss(player: Player, advisor: Npc) {
        if (!Quest.nearby(player, advisor)) return
        activate(player)
        update(player)
        val approval = Quest.approval(player) * 100 / 127
        val speech = player.newDialogue().npc(Quest.GHRIM, "Your approval rating is $approval%.")
        if (storedWork(player) > 0) {
            speech.npc(Quest.GHRIM, "Would you like to collect what your subjects have gathered?")
                .options(COLLECT, {
                    if (Quest.nearby(it, advisor)) {
                        collect(it)
                        open(it, advisor)
                    }
                }, "No, thank you.", { open(it, advisor) })
        } else {
            speech.npc(Quest.GHRIM, "Your subjects have nothing ready to collect yet.")
                .then { open(it, advisor) }
        }
        speech.open()
    }

    private fun collect(player: Player) {
        val work = storedWork(player)
        if (work == 0) return
        fun quantity(resource: Resource, rate: Int): Int = rate * work * allocation(player, resource) / 2048

        val fish = quantity(Resource.FISHING, 100)
        val cooked = Quest.field(player, Quest.treasury, 27, 1) == 1
        val candidates = listOf(454 to quantity(Resource.MINING, 60), 1518 to quantity(Resource.WOOD, 102),
            (if (cooked) 362 else 360) to fish / 2, (if (cooked) 374 else 372) to fish * 3 / 20)
        val herbs = quantity(Resource.HERBS, 5)
        val rolls = listOf(204, 256, 258, 260, 262, 264, 266, 2482, 268)
        val ends = listOf(10, 19, 22, 28, 34, 37, 40, 43, 46)
        // Reserve space for any herb roll before consuming work or rolling a selection.
        val potential = candidates.filter { it.second > 0 }.map { it.first }
        val inventory = player.inventory
        val newStacks = potential.count { !inventory.contains(it) } +
            minOf(herbs, rolls.count { !inventory.contains(it) })
        if (newStacks > inventory.computeRemainingSize() ||
            candidates.any { (id, count) -> count > Int.MAX_VALUE - inventory.computeAmountForId(id) } ||
            herbs > 0 && rolls.any { herbs > Int.MAX_VALUE - inventory.computeAmountForId(it) }) {
            player.sendMessage("Make room in your inventory before collecting your kingdom's resources.")
            return
        }
        val rolled = List(herbs) { Random.nextInt(46) }.groupingBy { roll -> rolls[ends.indexOfFirst { roll < it }] }.eachCount()
        val items = (candidates + rolled.toList()).filter { it.second > 0 }.map { (id, count) -> Item(id, count) }
        val delivered = mutableListOf<Item>()
        for (item in items) {
            if (!inventory.add(item)) {
                delivered.forEach { inventory.remove(it) }
                return
            }
            delivered.add(item)
        }
        Quest.setField(player, Quest.rating, 0, RESOURCE_MASK, 0)
        player.sendMessage(if (delivered.isEmpty()) "There were no resources to collect." else
            "You collect the resources your subjects gathered.")
    }

    private fun open(player: Player, advisor: Npc) {
        if (Quest.nearby(player, advisor)) player.overlays.open(KingdomInterface(advisor))
    }

    fun allocate(player: Player, resource: Resource, change: Int) = use(player) { window ->
        val assigned = allocation(player, resource)
        if ((change > 0 && idle(player) > 0) || (change < 0 && assigned > 0)) {
            update(player)
            Quest.setField(player, Quest.flags, resource.shift, 15, assigned + change)
            window.render(player)
        }
    }

    fun cooked(player: Player) = use(player) {
        update(player)
        Quest.setField(player, Quest.treasury, 27, 1, 1 - Quest.field(player, Quest.treasury, 27, 1))
    }

    fun help(player: Player) = use(player) {
        it.help = !it.help
        it.render(player)
    }

    fun transfer(player: Player, deposit: Boolean) = use(player) { window ->
        player.overlays.open(object : NumberInput() {
            override fun input(player: Player, value: Int) {
                if (value <= 0 || player.overlays.getOverlay(KingdomInterface::class.java) !== window ||
                    !Quest.nearby(player, window.advisor)) return
                update(player)
                val balance = coffers(player)
                val inventory = player.inventory
                val held = inventory.computeAmountForId(COINS)
                if (deposit) {
                    val amount = minOf(value, held, COFFER_LIMIT - balance)
                    if (amount > 0 && inventory.remove(Item(COINS, amount))) setCoffers(player, balance + amount)
                } else {
                    val amount = minOf(value, balance, Int.MAX_VALUE - held)
                    if (amount > 0 && inventory.add(Item(COINS, amount))) setCoffers(player, balance - amount)
                }
                window.render(player)
            }
        })
    }

    private inline fun use(player: Player, action: (KingdomInterface) -> Unit) {
        val overlay = player.overlays.getOverlay(KingdomInterface::class.java) ?: return
        if (Quest.nearby(player, overlay.advisor)) action(overlay)
    }

    /**
     * A live management window tied to the advisor who opened it.
     *
     * @author lare96
     */
    private class KingdomInterface(val advisor: Npc) : StandardInterface(INTERFACE) {
        var help = false

        override fun onOpen(plr: Player) = render(plr)

        fun render(player: Player) {
            player.sendText(coffers(player).toString(), BALANCE_WIDGET)
            player.sendVarp(Varp(IDLE_VARP, idle(player)))
            player.sendVarp(Varp(HELP_VARP, if (help) 1 else 0))
        }

        override fun onClose(plr: Player) {
            plr.varpManager.sendValue(PersistentVarp.XP_LAMP)
            plr.sendVarp(Varp(HELP_VARP, 0))
        }
    }
}
