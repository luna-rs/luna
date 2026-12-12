package game.content.fishingContest

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.fishing
import game.content.fishingContest.FishingContest as Quest
import game.content.vampireSlayer.VampireSlayer
import game.player.Sound
import game.skill.fishing.catchFish.Tool
import io.luna.game.action.Action
import io.luna.game.action.ActionType
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.dialogue.Expression.HAPPY
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.mob.varp.Varbit

/**
 * A player's entry fee, assigned fishing spot, and catch for the current Hemenster round.
 *
 * @author lare96
 */
object HemensterContest {
    const val BONZO = 225
    const val STRANGER = 226
    const val MORRIS = 227
    const val BIG_DAVE = 228
    const val JOSHUA = 229
    const val GRANDPA_JACK = 230
    const val WILLOW_SPOT = 233
    const val PIPE_SPOT = 234
    const val DAVE_SPOT = 235
    const val JOSHUA_SPOT = 236
    const val PIPE = 41
    const val SPADE = 952
    const val WORM = 25
    const val GARLIC = VampireSlayer.GARLIC
    val ROD = Tool.FISHING_ROD.id

    const val ENTER = "I'll enter the competition please."
    const val SUBMIT = "I'd like to hand in my catch."
    const val REPLACE = "I lost my fishing trophy."
    const val FEE = 5
    private const val ROUND_LIMIT = 3
    private const val STRANGER_REPELLED = 2054
    private const val STRANGER_AT_PIPE = 3677
    private const val STRANGER_AWAY = 3678

    val bonzo = Position(2641, 3437)
    val pipesSpot = Position(2637, 3444)
    val pipeReach = InteractionPolicy(InteractionType.LINE_OF_SIGHT, 1)
    val vines = setOf(58, 2013) + (2989..2994)

    private val fee = Item(Currency.COINS.id, FEE)
    private var Player.entryPaid by Attr.boolean().persist("fishing_contest_entry_paid")
    private var Player.garlicInPipe by Attr.boolean().persist("fishing_contest_garlic")
    // Each fish occupies two bits, with a maximum of three catches total.
    private var Player.roundFish by Attr.int().persist("fishing_contest_catch")

    /**
     * The possible catches in the contest and their offsets in the saved catch.
     *
     * @author lare96
     */
    private enum class Catch(val item: Int, val shift: Int, val message: String) {
        SHRIMPS(317, 0, "You catch some shrimps."),
        SARDINE(327, 2, "You catch a sardine."),
        CARP(338, 4, "You catch a giant carp.");

        fun count(player: Player): Int = (player.roundFish ushr shift) and 3
    }

    fun inRound(player: Player): Boolean = Quest.stage(player) in Quest.WILLOW..Quest.PIPES && player.entryPaid

    fun catches(player: Player): Int = Catch.entries.sumOf { it.count(player) }

    fun caughtCarp(player: Player): Boolean = Catch.CARP.count(player) > 0

    fun garlicStashed(player: Player): Boolean = player.garlicInPipe

    internal fun strangerHead(player: Player): Int =
        if (Quest.stage(player) == Quest.PIPES) STRANGER_AWAY else STRANGER_AT_PIPE

    internal fun updateStranger(player: Player) {
        player.sendVarbit(Varbit(STRANGER_REPELLED, if (Quest.stage(player) == Quest.PIPES) 1 else 0))
    }

    fun dig(player: Player) {
        if (SPADE !in player.inventory) {
            player.sendMessage("You need a spade to dig around the vine.")
            return
        }
        if (!player.inventory.add(WORM)) {
            player.sendMessage("You do not have room for any more worms.")
            return
        }
        player.animation(Animation(830))
        player.sendMessage("You dig around the vine and find a red vine worm.")
    }

    internal fun pay(player: Player) {
        if (!player.isAlive) return
        if (Quest.stage(player) !in Quest.STARTED until Quest.WON || inRound(player)) {
            talk(player)
            return
        }
        if (Quest.PASS !in player.inventory) {
            player.newDialogue().npc(BONZO, "Show me your fishing pass to enter the contest.").open()
            return
        }
        if (player.inventory.computeAmountForId(fee.id) < FEE) {
            player.newDialogue().npc(BONZO, "The entry fee is five coins.").open()
            return
        }
        player.inventory.remove(fee)
        player.entryPaid = true
        player.roundFish = 0
        Quest.advance(player, if (player.garlicInPipe) Quest.PIPES else Quest.WILLOW)
        updateStranger(player)
        val place = if (Quest.stage(player) == Quest.PIPES) "the pipes" else "the willow tree"
        player.sendMessage("You pay Bonzo 5 coins.")
        player.newDialogue().npc(BONZO, HAPPY, "You're in. Your spot is beside $place.").open()
    }

    fun stashGarlic(player: Player, slot: Int) {
        if (player.garlicInPipe || Quest.stage(player) >= Quest.WON) {
            player.sendMessage("There is already enough garlic in the pipe.")
            return
        }
        if (!player.inventory.removeFromIndex(slot, Item(GARLIC))) return
        player.garlicInPipe = true
        player.sendMessage("You stash the garlic in the pipe.")
        if (inRound(player) && catches(player) == 0) {
            Quest.advance(player, Quest.PIPES)
            updateStranger(player)
            player.sendMessage("The Sinister Stranger recoils from the smell. Bonzo assigns you the spot by the pipes.")
        }
    }

    private fun bait(player: Player): Int = if (WORM in player.inventory) WORM else Tool.FISHING_ROD.bait!!

    fun fish(player: Player, spot: Npc) {
        if (!inRound(player)) {
            val message = if (Quest.stage(player) >= Quest.WON) "You have already won the competition."
                          else "Talk to Bonzo about entering the fishing competition."
            player.sendMessage(message)
            return
        }
        if (catches(player) >= ROUND_LIMIT) {
            player.sendMessage("Time's up. Take your catch to Bonzo.")
            return
        }
        if (spot.id != assignedSpot(player)) {
            val owner = when (spot.id) {
                DAVE_SPOT -> BIG_DAVE
                JOSHUA_SPOT -> JOSHUA
                else -> strangerHead(player)
            }
            player.newDialogue().npc(owner, "You've got the wrong spot. This one's mine.").open()
            return
        }
        val bait = bait(player)
        if (!canCast(player, bait)) return
        if (player.actions.first(ContestCast::class.java) == null) player.submitAction(ContestCast(player, spot, bait))
    }

    private fun assignedSpot(player: Player): Int = if (Quest.stage(player) == Quest.PIPES) PIPE_SPOT else WILLOW_SPOT

    private fun canCast(player: Player, bait: Int): Boolean {
        if (!player.isAlive) return false
        val message = when {
            player.fishing.level < Quest.REQUIRED_FISHING -> "You need level 10 Fishing to lure these fish."
            ROD !in player.inventory -> "You need a fishing rod to catch these fish."
            bait !in player.inventory -> "You need bait to catch these fish."
            player.inventory.isFull && player.inventory.computeAmountForId(bait) > 1 -> "You can't carry any more fish."
            else -> return true
        }
        player.sendMessage(message)
        return false
    }

    /**
     * Runs one cast and rechecks the round, location, and inventory before consuming bait.
     *
     * @author lare96
     */
    private class ContestCast(player: Player, private val spot: Npc, private val bait: Int) :
        Action<Player>(player, ActionType.WEAK, false, 4) {

        private val from = player.position
        private val target = spot.position

        override fun onSubmit() {
            mob.animation(Animation(Tool.FISHING_ROD.castAnimation))
            mob.playSound(Sound.FISHING_CAST)
        }

        override fun run(): Boolean {
            if (mob.position != from || spot.state != EntityState.ACTIVE || spot.position != target ||
                !inRound(mob) || spot.id != assignedSpot(mob) || catches(mob) >= ROUND_LIMIT ||
                !canCast(mob, bait)) return true
            val fish = when {
                spot.id == PIPE_SPOT && bait == WORM -> Catch.CARP
                spot.id == PIPE_SPOT || bait == WORM -> Catch.SARDINE
                else -> Catch.SHRIMPS
            }
            mob.inventory.updateAll(listOf(Item(fish.item)), listOf(Item(bait)))
            mob.roundFish += 1 shl fish.shift
            mob.sendMessage(fish.message)
            if (catches(mob) == ROUND_LIMIT) mob.sendMessage("Time's up. Take your catch to Bonzo.")
            return true
        }
    }

    internal fun submit(player: Player) {
        if (!player.isAlive || !inRound(player) || catches(player) == 0) return
        val carried = Catch.entries.mapNotNull { fish ->
            val amount = minOf(fish.count(player), player.inventory.computeAmountForId(fish.item))
            if (amount > 0) Item(fish.item, amount) else null
        }
        val winner = carried.any { it.id == Catch.CARP.item }
        player.entryPaid = false
        player.roundFish = 0
        if (winner) {
            val trophy = if (Quest.hasAnywhere(player, Quest.TROPHY)) emptyList() else listOf(Item(Quest.TROPHY))
            player.inventory.updateAll(trophy, carried)
            Quest.advance(player, Quest.WON)
            updateStranger(player)
            player.newDialogue().npc(BONZO, HAPPY, "We have a winner! That's the biggest carp I've seen",
                "since Grandpa Jack used to compete. Here's your trophy!").open()
        } else {
            player.inventory.removeAll(carried)
            player.newDialogue().npc(BONZO, "The stranger in black wins this round.",
                "You can pay to enter another round.").open()
        }
    }

    fun talk(player: Player) {
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.NOT_STARTED -> dialogue.npc(BONZO, "Welcome to the Hemenster fishing competition.")
            Quest.COMPLETE -> dialogue.npc(BONZO, HAPPY, "Hello, champion!")
            Quest.WON -> {
                dialogue.npc(BONZO, HAPPY, "Hello, champion! Have you taken the trophy to the dwarves?")
                if (!Quest.hasAnywhere(player, Quest.TROPHY)) {
                    dialogue.options(REPLACE, ::replaceTrophy, "I'll be on my way.", {})
                }
            }
            else -> if (!inRound(player)) {
                dialogue.npc(BONZO, HAPPY, "Roll up! Enter the Hemenster fishing competition!",
                    "Only five coins to enter.")
                    .options(ENTER, ::pay, "No thanks, I'll just watch.", {})
            } else if (catches(player) > 0) {
                dialogue.npc(BONZO, HAPPY, "How are you doing so far?")
                    .options(SUBMIT, ::submit, "I'm still fishing.", {})
            } else {
                val place = if (Quest.stage(player) == Quest.PIPES) "the pipes" else "the willow tree"
                dialogue.npc(BONZO, "Your fishing spot is by $place.")
            }
        }
        dialogue.open()
    }

    private fun replaceTrophy(player: Player) {
        if (Quest.stage(player) != Quest.WON || Quest.hasAnywhere(player, Quest.TROPHY)) return
        val reply = if (player.inventory.add(Quest.TROPHY)) "Don't worry, I have a spare trophy."
                    else "Make room for the trophy first."
        player.newDialogue().npc(BONZO, reply).open()
    }
}