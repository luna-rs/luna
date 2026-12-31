package game.content.partyRoom.dropParty

import api.attr.Attr
import api.attr.getValue
import api.predef.*
import api.predef.ext.*
import com.google.common.collect.ImmutableList
import game.content.partyRoom.PartyRoom
import game.content.partyRoom.PartyRoomOption
import engine.bot.coordinator.MinigameCoordinator
import engine.bot.event.BotEventLobby
import game.skill.cooking.cookFood.Food
import io.luna.Luna
import io.luna.game.model.EntityState
import io.luna.game.model.LocalGraphic
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType
import io.luna.game.task.Task
import java.time.Duration
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Handles the lever option for the "Drop Party" event.
 *
 * @author lare96
 */
object DropPartyOption : PartyRoomOption(1_000, "Drop Party") {
    internal val eventLobby = BotEventLobby(reset = ::resetForEvent)
    private var phase: Task? = null

    private fun resetForEvent() {
        if (PartyRoom.option != null && PartyRoom.option !== this) return
        val current = phase
        val items = when (current) {
            is DropPartyCountdown -> current.balloonItems
            is DropPartyTask -> current.balloonItems
            else -> mutableListOf()
        }
        availableBalloons(currentPartyId).forEach {
            if (world.removeObject(it)) items += it.item
        }
        if (items.isEmpty()) return
        current?.cancel()
        PartyRoom.option = this
        scheduleCountdown(items, countdownTime(), waitForRoster = true)
    }

    private fun scheduleCountdown(items: MutableList<Item>, countdown: Duration, waitForRoster: Boolean = false) {
        currentPartyDeadline = System.currentTimeMillis() + countdown.toMillis() +
            PATIENCE_THRESHOLD.plusMinutes(10).toMillis()
        secondsLeft = countdown.seconds.toInt()
        val task = DropPartyCountdown(items, countdown, waitForRoster)
        phase = task
        world.schedule(task)
    }

    /**
     * Handles the countdown.
     *
     * @property balloonItems The funded items and generated junk to drop after the countdown.
     * @param countdown The delay before the first balloon drop.
     * @param waitForRoster Whether this countdown was scheduled by the temporary bot event.
     *
     * @author lare96
     */
    private class DropPartyCountdown(
        val balloonItems: MutableList<Item>,
        countdown: Duration,
        waitForRoster: Boolean
    ) : Task(false, 1) {
        private var ticksLeft = ((countdown.toMillis() + 599) / 600).toInt()
        private var rosterWaitTicks = if (waitForRoster) ROSTER_WAIT_LIMIT.toTicks() else 0

        override fun execute() {
            if (rosterWaitTicks > 0 && eventLobby.waitingForRoster) {
                rosterWaitTicks--
                return
            }
            ticksLeft = (ticksLeft - 1).coerceAtLeast(0)
            secondsLeft = (ticksLeft * 600 + 999) / 1000
            if (ticksLeft == 0) {
                val task = DropPartyTask(balloonItems)
                phase = task
                currentPartyDeadline = System.currentTimeMillis() + PATIENCE_THRESHOLD.plusMinutes(10).toMillis()
                world.schedule(task)
                cancel()
            }
        }
    }

    /**
     * Handles the dropping of balloons.
     *
     * @property balloonItems The remaining rewards consumed as balloons are spawned.
     *
     * @author lare96
     */
    private class DropPartyTask(val balloonItems: MutableList<Item>) : Task(true, BALLOON_DROP_FREQUENCY.toTicks()) {
        private val spawnDeadline = world.currentTick + PATIENCE_THRESHOLD.toTicks()

        override fun execute() {
            if (world.currentTick < spawnDeadline) {
                var spawned = 0
                for (position in balloonPositions.shuffled()) {
                    if (balloonItems.isEmpty() || spawned == MAX_BALLOON_SPAWNS) break
                    if (!world.objects.isOccupied(position) &&
                        world.addObject(BalloonObject(position, balloonItems.last()))) {
                        balloonItems.removeAt(balloonItems.lastIndex)
                        spawned++
                    }
                }
            }
            if (balloonItems.isEmpty() || world.currentTick >= spawnDeadline) {
                cancel()
                if (phase === this) {
                    phase = null
                    secondsLeft = null
                    if (PartyRoom.option === DropPartyOption) PartyRoom.resetLeverOption()
                }
            }
        }
    }

    /**
     * Represents the chest in the party room.
     *
     * @author lare96
     */
    class DropPartyChest {

        /**
         * The items currently in the party room chest. In the event of graceful shutdowns, this data will be saved to
         * prevent the loss of items.
         */
        val items = ItemContainer(216, ItemContainer.StackPolicy.STANDARD, 2273)

        /**
         * If the party room chest is locked from regular players being able to deposit items.
         */
        var locked = false
    }

    /**
     * A data class representing a balloon object.
     *
     * @property pos The native spawn position of the balloon.
     * @property item The concealed reward released when the balloon is stomped.
     * @property partyId The runtime party that owns this balloon.
     *
     * @author lare96
     */
    data class BalloonObject(private val pos: Position, val item: Item, val partyId: Long = currentPartyId) :
        GameObject(ctx,
                   BALLOON_IDS.random(),
                   pos,
                   ObjectType.DEFAULT,
                   ObjectDirection.SOUTH,
                   ChunkUpdatableView.globalView(),
                   true) {
        /**
         * The exact native reward created for the claimant, including its ownership view.
         */
        var reward: GroundItem? = null
            private set

        /**
         * The first player to claim this balloon, or null while it remains available.
         */
        var stompedBy: Player? = null

        override fun onActive() {
            activeBalloons.add(this)
            startDespawnTask()
        }

        override fun onInactive() {
            activeBalloons.remove(this)
        }

        /**
         * Claims the balloon for [plr] and schedules its native, owner-visible reward drop.
         */
        fun stomp(plr: Player) {
            if (stompedBy == null) {
                stompedBy = plr
                plr.sendMessage("You stomp on the balloon.")
                plr.animation(Animation(794))
                world.scheduleOnce(1) {
                    LocalGraphic(ctx, 92, 0, 0, position, ChunkUpdatableView.globalView()).display()
                    if (world.removeObject(this)) {
                        reward = spawnReward(item, position, plr)
                    }
                }
            } else {
                plr.sendMessage("${stompedBy!!.username} has already claimed this balloon!")
            }
        }

        /**
         * Despawns this balloon after 10 minutes.
         */
        private fun startDespawnTask() {
            world.scheduleOnce(Duration.ofMinutes(10)) {
                if (state == EntityState.ACTIVE) {
                    world.removeObject(this)
                }
            }
        }
    }

    /**
     * Resolves the exact ground entity produced by the native drop, including a replacement stack created by merging.
     * Existing same-tile drops and other players' ownership views cannot be mistaken for a new reward.
     */
    internal fun spawnReward(item: Item, position: Position, plr: Player): GroundItem? {
        val previous = world.locator.findItems(position, 0) { true }
        val spawned = if (plr.isEventBot) world.addItem(item, position) else world.addItem(item, position, plr)
        if (spawned.state == EntityState.ACTIVE) return spawned
        return world.locator.findItems(position, 0) {
            it.id == item.id && it.view == spawned.view && it !in previous
        }.singleOrNull()
    }

    /**
     * Locations where balloons can potentially drop.
     */
    val BALLOON_LOCS = ImmutableList.of(
        Area.of(2730, 3463, 2744, 3467),
        Area.of(2731, 3469, 2744, 3476)
    )

    private val balloonPositions = BALLOON_LOCS.flatMap { it.positions }

    /**
     * Balloon object IDs mapped to their animation IDs.
     */
    val BALLOON_IDS = arrayListOf(115, 116, 117, 118, 119, 120)

    /**
     * The percentage of items that will be 'junk' relative to user-placed items. `1.0` = equal amount of junk items
     * as there are user-placed items, `0.0` = no junk items at all.
     */
    val JUNK_MULTIPLIER = 0.5

    /**
     * All possible junk items.
     */
    val JUNK_ITEMS = mutableListOf<Int>().apply {
        add(526)
        add(592)
        Food.RAW_TO_FOOD.values.forEach { add(it.burnt) }
    }

    /**
     * The max balloon spawns per cycle.
     */
    val MAX_BALLOON_SPAWNS = 15

    /**
     * How often balloons are dropped.
     */
    val BALLOON_DROP_FREQUENCY = Duration.ofSeconds(5)

    /**
     * Maximum time to finish spawning balloons when the floor remains occupied.
     */
    val PATIENCE_THRESHOLD = Duration.ofMinutes(30)

    private val ROSTER_WAIT_LIMIT = Duration.ofMinutes(2)

    /**
     * Items that a player has selected, but not yet confirmed to be deposited.
     */
    val Player.depositItems by Attr.obj { ItemContainer(8, ItemContainer.StackPolicy.STANDARD, 2274) }
        .persist("drop_party_items")

    /**
     * The party room chest.
     */
    val chest = DropPartyChest()

    /**
     * Active native balloons retained until removal, including those left after the lever resets.
     */
    private val activeBalloons = mutableSetOf<BalloonObject>()

    /**
     * Identifies the current runtime party; restored attendance cannot accidentally join a different party.
     */
    var currentPartyId = 0L
        private set
    /**
     * Maximum runtime lifetime including countdown, balloon spawning patience and final balloon expiry.
     */
    var currentPartyDeadline = 0L
        private set

    /**
     * Includes balloons remaining on the floor after the lever becomes available again.
     */
    fun isCurrentParty(id: Long): Boolean = id != 0L && id == currentPartyId &&
        System.currentTimeMillis() < currentPartyDeadline &&
        (PartyRoom.option === this || activeBalloons.any { it.partyId == id })

    /**
     * Returns only visible, unclaimed world objects belonging to this runtime party.
     */
    fun availableBalloons(id: Long): List<BalloonObject> = activeBalloons.filter {
        it.partyId == id && it.state == EntityState.ACTIVE && it.stompedBy == null
    }

    /**
     * Stages a donation through the same checked inventory transfer used by the chest interface.
     */
    fun stageDeposit(plr: Player, id: Int, index: Int, amount: Int): Boolean {
        if (plr.isEventBot || !plr.overlays.has(DropPartyInterface::class.java) || amount <= 0 ||
            chest.locked && plr.rights < RIGHTS_ADMIN) return false
        if (index !in 0 until plr.inventory.capacity()) return false
        val held = plr.inventory[index] ?: return false
        if (held.id != id || !held.itemDef.isTradeable) return false
        val count = minOf(amount, plr.inventory.computeNonDynamicAmountForId(id),
            if (held.itemDef.isStackable) Int.MAX_VALUE else 8)
        val transfer = if (held.isDynamic) held else held.withAmount(count)
        if (!plr.depositItems.hasSpaceFor(transfer) || !plr.inventory.removeFromIndex(index, transfer)) return false
        if (!plr.depositItems.add(transfer)) {
            check(plr.inventory.add(transfer)) { "Could not restore rejected party deposit." }
            return false
        }
        return true
    }

    /**
     * Transfers only accepted staged items; a full or locked chest leaves the remaining items with the player.
     */
    fun confirmDeposit(plr: Player): Boolean {
        if (plr.isEventBot || !plr.overlays.has(DropPartyInterface::class.java) ||
            chest.locked && plr.rights < RIGHTS_ADMIN) return false
        var moved = false
        for (item in plr.depositItems.filterNotNull().toList()) {
            if (!item.itemDef.isTradeable || !chest.items.hasSpaceFor(item)) continue
            if (chest.items.add(item)) {
                check(plr.depositItems.remove(item)) { "Staged party deposit changed during confirmation." }
                moved = true
            }
        }
        return moved
    }

    /**
     * How many seconds are left in the countdown.
     */
    var secondsLeft: Int? = null
        private set

    override fun canExecute(plr: Player): Boolean {
        val settings = Luna.settings().game()
        if (chest.items.size() < 8) {
            if (settings.partyRoomTestAutofillEnabled()) {
                ItemDefinition.ALL.filterNotNull().filter { (it.value > 20_000 || it.isStackable) && it.isTradeable }
                    .map { if (it.isStackable) Item(it.id(), rand(1..Int.MAX_VALUE)) else Item(it.id()) }
                    .shuffled().forEach { chest.items.add(it) }
                plr.sendMessage("[TEST] Filled the chest with test items.")
                return true
            }
            plr.sendMessage("There must be at least 8 items in the chest to start a drop party.")
            return false
        }
        return true
    }

    override fun execute(plr: Player) {
        val countdown = countdownTime()
        startParty(countdown)
        val time = if (countdown.seconds == 60L) "1 minute" else "${countdown.seconds} seconds"
        plr.sendMessage("The drop party starts in $time.")
    }

    /**
     * Splits a stack into random portions between 50% and 150% of the average, rounded to whole items.
     */
    private fun addPrizeBalloons(item: Item, balloons: MutableList<Item>) {
        val amount = item.amount
        val count = when {
            amount < 10 -> 1
            amount < 100 -> 2
            amount < 1_000 -> 4
            amount < 100_000 -> 6
            else -> 10
        }
        if (count == 1 || !item.itemDef.isStackable && !item.itemDef.isNoted) {
            balloons += item
            return
        }

        val average = amount.toDouble() / count
        val minimum = (average * 0.5).roundToLong()
        val maximum = (average * 1.5).roundToLong()
        var remaining = amount.toLong()
        // Leave enough for every later balloon without forcing the final prize above the maximum.
        for (left in count - 1 downTo 1) {
            val low = maxOf(minimum, remaining - left * maximum)
            val high = minOf(maximum, remaining - left * minimum)
            val portion = rand(low.toInt(), high.toInt())
            balloons += item.withAmount(portion)
            remaining -= portion
        }
        balloons += item.withAmount(remaining.toInt())
    }

    /**
     * Starts the party after a successful lever pull.
     */
    private fun startParty(countdown: Duration) {
        currentPartyId = maxOf(System.currentTimeMillis(), currentPartyId + 1)
        // Add all user-placed items.
        val balloonItems = mutableListOf<Item>()
        for (item in chest.items.filterNotNull()) {
            addPrizeBalloons(item, balloonItems)
        }

        // Add junk items.
        val junkCount = floor(chest.items.size() * JUNK_MULTIPLIER).roundToInt()
        repeat(junkCount) { balloonItems += Item(JUNK_ITEMS.random()) }
        balloonItems.shuffle()

        // Start countdown, clear chest.
        chest.items.clear()
        scheduleCountdown(balloonItems, countdown)
        val attendingParty = currentPartyId
        world.schedule(object : Task(true, 5) {
            override fun execute() {
                if (!isCurrentParty(attendingParty)) {
                    cancel()
                    return
                }
                MinigameCoordinator.onPartyStarted()
            }
        })
    }

    /**
     * Moves the items [plr] offered but didn't accept back to their inventory. Items that don't fit stay offered.
     */
    fun returnOffers(plr: Player) {
        val offered = plr.depositItems
        for (index in 0 until offered.capacity()) {
            val item = offered[index] ?: continue
            if (plr.inventory.hasSpaceFor(item) && plr.inventory.add(item)) {
                offered[index] = null
            }
        }
    }

    private fun countdownTime(): Duration =
        if (Luna.settings().game().betaMode()) Duration.ofSeconds(10) else Duration.ofMinutes(1)
}
