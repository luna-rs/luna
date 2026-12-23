package game.content.blastFurnace

import engine.bot.economy.BotProductionMetrics
import io.luna.game.model.mob.bot.Bot
import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.obj.resource.fillable.WaterResource
import game.skill.smithing.BarType
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.varp.Varp
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType
import java.util.WeakHashMap

/**
 * Manual Blast Furnace with personal saved stock and shared player-operated machinery.
 * Cache identifiers and geometry come from Lost City's pinned 377 unpack and maps/m30_77.jm2.
 * No surviving gameplay script is present there: heat, fuel, wear, operating XP, and access timing below
 * are explicit reconstruction parameters. There are no later workers, coffer or basement bank chest.
 * The later OSRS Wiki manual-operation section corroborates level 30 Strength, Agility, Crafting and Firemaking,
 * and unboosted level 60 Smithing for free access; these checks are not established by cache assets alone.
 * Jagex's 2006 manual ties the fee to putting ore on the belt and using the bar dispenser, so the sink, coke,
 * stove, pump, pedals and repairs are free. The same manual gives workers Smithing experience and says pedalling
 * slowly drains run energy; the helper XP follows the later wiki, while the helping window and the drain rate
 * are reconstruction parameters.
 * All mutations, inventory transactions and machine steps belong to the game thread.
 *
 * @author lare96
 */
object BlastFurnace {
    const val FEE = 2500
    const val ACCESS_MILLIS = 600_000L

    /**
     * Time left on paid access when the player is warned. A chosen value.
     */
    const val ACCESS_WARNING_MILLIS = 60_000L

    /**
     * Smithing XP each helper gains per bar made for another player, from the later wiki's manual-operation rate.
     */
    const val HELPER_XP = 1.0

    /**
     * Machine ticks after a pump, pedal, stove or repair action during which a player still counts as helping.
     * A reconstruction parameter: pedals only move ore before it smelts and the pump is worked in short bursts.
     */
    const val HELP_TICKS = 100

    /**
     * Run energy percent drained per pedalling tick that moves ore. A reconstruction parameter: Jagex 2006 says
     * only that energy slowly drains to nothing. It exceeds standing regeneration at every Agility level, so the
     * net loss is about 0.27 per tick at level 30 and 0.16 at level 99. Pedalling continues at zero energy.
     */
    const val PEDAL_DRAIN = 0.4

    /**
     * Temperatures that smelt: the green band of the gauge dial, which Jagex 2006 calls "just right". In the 377
     * client the needle reaches the green edge at 50 and the red edge at 66.
     */
    val SMELTING_HEAT = 50..66
    const val SPADE = 952
    const val COKE_SPADE = 6448
    const val HAMMER = 2347
    const val BUCKET = 1925
    const val WATER = 1929
    const val ICE_GLOVES = 1580
    val ENTRY = Position(1940, 4958)
    val FOREMAN = Position(1944, 4958)
    val BELT = Position(1943, 4967)
    val PEDALS = Position(1947, 4966)
    val PUMP = Position(1950, 4961)
    val STOVE = Position(1948, 4963)
    val COKE = Position(1950, 4964)
    val DISPENSER = Position(1940, 4963)
    val SINK = Position(1942, 4956)

    private val oreFields = linkedMapOf(453 to BlastFurnaceVarbit.COAL, 438 to BlastFurnaceVarbit.TIN_ORE,
        440 to BlastFurnaceVarbit.IRON_ORE, 447 to BlastFurnaceVarbit.MITHRIL_ORE,
        449 to BlastFurnaceVarbit.ADAMANT_ORE, 451 to BlastFurnaceVarbit.RUNE_ORE,
        444 to BlastFurnaceVarbit.GOLD_ORE, 442 to BlastFurnaceVarbit.SILVER_ORE, 436 to BlastFurnaceVarbit.COPPER_ORE)
    private val barFields = linkedMapOf(BarType.BRONZE to BlastFurnaceVarbit.BRONZE,
        BarType.IRON to BlastFurnaceVarbit.IRON, BarType.STEEL to BlastFurnaceVarbit.STEEL,
        BarType.MITHRIL to BlastFurnaceVarbit.MITHRIL, BarType.ADAMANT to BlastFurnaceVarbit.ADAMANT,
        BarType.RUNE to BlastFurnaceVarbit.RUNE, BarType.GOLD to BlastFurnaceVarbit.GOLD,
        BarType.SILVER to BlastFurnaceVarbit.SILVER)
    private val oreIds = oreFields.keys.toList()
    private var Player.furnaceStock by Attr.obj { Stock() }.persist("blast_furnace_stock")
    private val machines = WeakHashMap<World, Machine>()

    /**
     * Deposited ores include the subset still on the belt. Moving the belt never creates a second copy.
     * Counts are bounded by the eight-bit client fields; payment and hot bars survive logout.
     *
     * @author lare96
     */
    class Stock {
        var ores = IntArray(9)
        var belt = IntArray(9)
        var bars = IntArray(BarType.entries.size)
        var hot = false
        var paidUntil = 0L
    }

    /**
     * Shared damage locations read from the 377 map. Replacements retain normal world collision and views.
     *
     * @author lare96
     */
    enum class Damage(val intact: Int, val broken: Int, val position: Position, val pipe: Boolean) {
        DRIVE(9102, 9103, Position(1944, 4967), false), COG(9104, 9105, Position(1945, 4967), false),
        PIPE_WEST(9116, 9117, Position(1943, 4961), true), PIPE_EAST(9120, 9121, Position(1947, 4961), true)
    }

    /**
     * World machinery is transient; ore and earned bars are personal saved assets instead.
     *
     * @author lare96
     */
    internal class Machine {
        var fuel = 0
        var temperature = 0
        var ticks = 0
        var wear = 0
        var nextDamage = 0
        var damage: Damage? = null
        var pump: Player? = null
        var pedals: Player? = null
        val players = linkedSetOf<Player>()
        val helped = linkedMapOf<Player, Int>()
        val warned = WeakHashMap<Player, Long>()
        var started = false
        var stove = 9085
    }

    internal fun machine(world: World): Machine = machines.getOrPut(world) { Machine() }
    internal fun stock(player: Player): Stock = player.furnaceStock
    fun inside(position: Position): Boolean = position.z == 0 && position.x in 1920..1983 && position.y in 4928..4991
    fun present(player: Player): Boolean = player.state == EntityState.ACTIVE && player.isAlive && inside(player.position)
    fun hasAccess(player: Player, now: Long = System.currentTimeMillis()): Boolean =
        player.smithing.staticLevel >= 60 || stock(player).paidUntil > now
    internal fun accessRemainingMillis(player: Player, now: Long): Long =
        (stock(player).paidUntil - now).coerceAtLeast(0L)

    fun oreCount(player: Player, id: Int): Int = oreIds.indexOf(id).takeIf { it >= 0 }?.let { stock(player).ores[it] } ?: 0
    fun barCount(player: Player, bar: BarType): Int = stock(player).bars[bar.ordinal]
    fun beltCount(player: Player): Int = stock(player).belt.sum()
    fun totalOre(player: Player): Int = stock(player).ores.sum()
    fun totalBars(player: Player): Int = stock(player).bars.sum()
    fun hot(player: Player): Boolean = stock(player).hot && totalBars(player) > 0
    fun temperature(player: Player): Int = machine(player.world).temperature
    fun fuel(player: Player): Int = machine(player.world).fuel
    fun damage(player: Player): Damage? = machine(player.world).damage

    /**
     * Includes every present ore owner's belt, including human participants outside the bot crew.
     */
    fun hasBeltWork(player: Player): Boolean = machine(player.world).players.any {
        present(it) && beltCount(it) > 0
    }

    /**
     * Reports complete, eligible batches owned by anyone in the room, including ore still on the belt.
     */
    internal fun hasSmeltingWork(player: Player): Boolean = machine(player.world).players.any { owner ->
        if (!present(owner) || !hasAccess(owner) || totalOre(owner) == 0) return@any false
        val stock = stock(owner)
        val level = owner.smithing.level
        BarType.entries.any { bar ->
            level >= bar.level && stock.bars[bar.ordinal] < 255 && hasOre(stock, ingredients(bar), includeBelt = true)
        }
    }

    /**
     * Reports an actual native station operator, including humans, after validating its current action.
     */
    fun operator(player: Player, role: BlastFurnaceWorkAction.Role): Player? {
        val machine = machine(player.world)
        val operator = if (role == BlastFurnaceWorkAction.Role.PUMP) machine.pump else machine.pedals
        return operator?.takeIf { present(it) && operatorLevel(it, role) &&
            it.position.isWithinDistance(role.position, 4) &&
            it.actions.first(BlastFurnaceWorkAction::class.java)?.role == role }
    }

    /**
     * Reuses Smithing recipes, halving only coal. Iron is guaranteed; no normal-furnace failure roll is used.
     */
    fun ingredients(bar: BarType): List<Item> = bar.oreList.map {
        if (it.id == 453) Item(it.id, it.amount / 2) else it
    }

    /**
     * Measures reach from the [foreman] himself, who wanders away from his spawn tile.
     */
    fun pay(player: Player, foreman: Npc, now: Long = System.currentTimeMillis()): Boolean {
        if (!present(player) || !player.position.isWithinDistance(foreman.position, 4)) return false
        if (player.smithing.staticLevel >= 60) {
            player.sendMessage("You can use the furnace for free at level 60 Smithing.")
            return true
        }
        if (hasAccess(player, now)) {
            player.sendMessage("You have already paid to use the furnace.")
            return true
        }
        val fee = Item(995, FEE)
        val paid = if (player.isBot) player.inventory.remove(fee) else player.inventory.removeExactly(fee)
        if (!paid) {
            player.sendMessage("You need $FEE coins to use the furnace below level 60 Smithing.")
            return false
        }
        stock(player).paidUntil = now + ACCESS_MILLIS
        player.sendMessage("You may use the furnace for ten minutes.")
        return true
    }

    /**
     * Checks presence and reach. Only the belt and the bar dispenser, marked by [fee], need paid or free access.
     */
    private fun allowed(player: Player, position: Position, fee: Boolean = false): Boolean {
        if (!present(player) || !player.position.isWithinDistance(position, 4)) return false
        if (fee && !hasAccess(player)) {
            player.sendMessage("Speak to the Blast Furnace Foreman before using the furnace.")
            return false
        }
        restore(player)
        return true
    }

    /**
     * Activates saved stock on every login, including surface logins that may save again before returning.
     */
    fun restore(player: Player) {
        stock(player)
        if (!present(player)) return
        val machine = machine(player.world)
        machine.players += player
        if (!machine.started) {
            machine.started = true
            player.world.schedule(1) { step(player.world) }
        }
        publish(player)
    }

    fun deposit(player: Player): Int {
        if (!allowed(player, BELT, fee = true)) return 0
        player.actions.interruptWeak()
        val stock = stock(player)
        var deposited = 0
        for ((index, id) in oreIds.withIndex()) {
            if (id != 453 && BarType.entries.none { it.level <= player.smithing.level &&
                    it.oreList.any { ore -> ore.id == id } }) continue
            val count = minOf(255 - stock.ores[index], player.inventory.computeAmountForId(id))
            if (count > 0 && player.inventory.remove(Item(id, count))) {
                stock.ores[index] += count
                stock.belt[index] += count
                deposited += count
            }
        }
        player.sendMessage(if (deposited == 0) "You have no suitable ore, or the furnace stock is full."
            else "You put your ore on the conveyor belt.")
        publish(player)
        return deposited
    }

    fun collectCoke(player: Player): Boolean {
        if (!allowed(player, COKE)) return false
        player.actions.interruptWeak()
        if (!player.inventory.replace(SPADE, COKE_SPADE)) {
            player.sendMessage("You need a spade to collect some coke.")
            return false
        }
        player.animation(Animation(2441))
        return true
    }

    fun refuel(player: Player): Boolean {
        if (!allowed(player, STOVE)) return false
        player.actions.interruptWeak()
        if (player.firemaking.level < 30) {
            player.sendMessage("You need level 30 Firemaking to refuel the stove.")
            return false
        }
        val machine = machine(player.world)
        if (machine.fuel >= 200) {
            player.sendMessage("The stove is already full.")
            return false
        }
        if (!player.inventory.replace(COKE_SPADE, SPADE)) {
            player.sendMessage("Collect some coke on a spade first.")
            return false
        }
        // The follow-through is a separate sequence that starts once the shovelling one ends.
        player.animation(Animation(2442))
        player.lock(2) { if (present(player)) player.animation(Animation(2443)) }
        machine.fuel = minOf(200, machine.fuel + 60)
        machine.helped[player] = machine.ticks
        updateStove(player.world)
        player.firemaking.addExperience(5.0)
        publishAll(machine)
        return true
    }

    fun fillBucket(player: Player, sink: GameObject) {
        if (allowed(player, SINK)) WaterResource.fill(player, BUCKET, sink)
    }

    fun cool(player: Player): Boolean {
        if (!allowed(player, DISPENSER, fee = true)) return false
        if (!hot(player)) {
            player.sendMessage("Your bars are not hot.")
            return false
        }
        player.actions.interruptWeak()
        if (!player.inventory.replace(WATER, BUCKET)) {
            player.sendMessage("You need a bucket of water to cool the bars.")
            return false
        }
        stock(player).hot = false
        player.animation(Animation(2450))
        publish(player)
        return true
    }

    fun repair(player: Player, damage: Damage): Boolean {
        if (!allowed(player, damage.position)) return false
        player.actions.interruptWeak()
        val machine = machine(player.world)
        if (machine.damage != damage) return false
        if (player.crafting.level < 30) {
            player.sendMessage("You need level 30 Crafting to repair the machinery.")
            return false
        }
        if (!player.inventory.contains(HAMMER)) {
            player.sendMessage("You need a hammer to repair the machinery.")
            return false
        }
        player.animation(Animation(898))
        player.lock(3)
        replace(player.world, damage, false)
        machine.damage = null
        machine.helped[player] = machine.ticks
        player.crafting.addExperience(50.0)
        publishAll(machine)
        return true
    }

    private fun replace(world: World, damage: Damage, broken: Boolean) {
        val old = world.locator.findObjects(damage.position, 0) { it.id == damage.intact || it.id == damage.broken }
            .firstOrNull() ?: return
        if (!world.objects.unregister(old)) return
        world.objects.register(GameObject.createDynamic(world.context, if (broken) damage.broken else damage.intact,
            damage.position, old.objectType, old.direction, ChunkUpdatableView.globalView()))
    }

    private fun updateStove(world: World) {
        val machine = machine(world)
        val id = if (machine.fuel > 120) 9087 else if (machine.fuel > 20) 9086 else 9085
        if (id == machine.stove) return
        val old = world.locator.findObjects(STOVE, 0) { it.id in 9085..9087 }.firstOrNull()
        if (old != null && world.objects.unregister(old)) {
            world.objects.register(GameObject.createDynamic(world.context, id, old.position,
                old.objectType, old.direction, ChunkUpdatableView.globalView()))
        }
        machine.stove = id
    }

    /**
     * Starts one exclusive native operator action. Walking, logout or another interaction stops it.
     */
    fun operate(player: Player, role: BlastFurnaceWorkAction.Role): Boolean {
        if (!allowed(player, role.position)) return false
        if (!operatorLevel(player, role)) {
            player.sendMessage("You need level 30 ${if (role == BlastFurnaceWorkAction.Role.PUMP) "Strength" else "Agility"} to operate that.")
            return false
        }
        val machine = machine(player.world)
        val operator = if (role == BlastFurnaceWorkAction.Role.PUMP) machine.pump else machine.pedals
        if (operator != null && operator !== player && present(operator)) {
            player.sendMessage("Someone is already operating that.")
            return false
        }
        player.actions.interruptWeak()
        if (role == BlastFurnaceWorkAction.Role.PUMP) machine.pump = player else machine.pedals = player
        player.submitAction(BlastFurnaceWorkAction(player, role))
        return true
    }

    internal fun operatorLevel(player: Player, role: BlastFurnaceWorkAction.Role): Boolean =
        (if (role == BlastFurnaceWorkAction.Role.PUMP) player.strength else player.agility).level >= 30

    internal fun work(player: Player, role: BlastFurnaceWorkAction.Role): Boolean {
        val machine = machine(player.world)
        if (role == BlastFurnaceWorkAction.Role.PUMP) {
            machine.pump = player
            if (machine.fuel == 0) {
                player.sendMessage("The stove needs refuelling before you can pump.")
                return false
            }
            if (machine.damage?.pipe == true) {
                player.sendMessage("The pipes are broken and need repairing.")
                return false
            }
            if (machine.temperature >= 100) {
                player.damage(5)
                player.sendMessage("The furnace is dangerously hot!")
                return false
            }
            machine.temperature = minOf(100, machine.temperature + 4)
            player.strength.addExperience(2.0)
        } else {
            machine.pedals = player
            if (machine.damage?.pipe == false) {
                player.sendMessage("The conveyor belt is broken and needs repairing.")
                return false
            }
            var transferred = 0
            for (participant in machine.players.toList()) {
                if (!present(participant)) continue
                val stock = stock(participant)
                for (index in stock.belt.indices) {
                    val count = minOf(stock.belt[index], 4)
                    stock.belt[index] -= count
                    transferred += count
                }
            }
            // An empty belt keeps the pedaller on the pedals for the next load, with no XP, drain or wear.
            if (transferred == 0) return true
            player.agility.addExperience(1.0)
            player.increaseRunEnergy(-PEDAL_DRAIN)
        }
        machine.helped[player] = machine.ticks
        if (++machine.wear % 120 == 0 && machine.damage == null) {
            val damage = Damage.entries[machine.nextDamage++ % Damage.entries.size]
            machine.damage = damage
            replace(player.world, damage, true)
        }
        publishAll(machine)
        return true
    }

    internal fun release(player: Player, role: BlastFurnaceWorkAction.Role) {
        val machine = machine(player.world)
        if (role == BlastFurnaceWorkAction.Role.PUMP && machine.pump === player) machine.pump = null
        if (role == BlastFurnaceWorkAction.Role.PEDALS && machine.pedals === player) machine.pedals = null
    }

    /**
     * Fuel and heat are shared; saved ore and earned bars remain private to their depositor.
     * One bar per player per two ticks is tuning, not a recovered historical production rate.
     */
    fun step(world: World) {
        val machine = machine(world)
        machine.players.removeIf { !present(it) }
        machine.helped.keys.removeIf { !present(it) }
        machine.ticks++
        if (machine.ticks % 5 == 0 && machine.temperature > 0) machine.temperature--
        if (machine.ticks % 2 == 0 && machine.fuel > 0 && machine.temperature in SMELTING_HEAT && machine.damage?.pipe != true) {
            for (player in machine.players.toList()) {
                if (hasAccess(player) && smelt(player)) {
                    machine.fuel--
                    if (machine.fuel == 0) break
                }
            }
        }
        if (machine.ticks % 5 == 0) {
            publishAll(machine)
            checkAccess(machine)
        }
        updateStove(world)
    }

    /**
     * Warns each present paying player once per payment shortly before access ends, and again when it ends.
     */
    private fun checkAccess(machine: Machine) {
        val now = System.currentTimeMillis()
        for (player in machine.players) {
            val paidUntil = stock(player).paidUntil
            if (paidUntil == 0L || player.smithing.staticLevel >= 60) continue
            val left = paidUntil - now
            if (left <= 0) {
                stock(player).paidUntil = 0L
                player.sendMessage("Your time to use the furnace has run out. Pay the foreman to use it again.")
            } else if (left <= ACCESS_WARNING_MILLIS && machine.warned.put(player, paidUntil) != paidUntil) {
                player.sendMessage("You have about one minute left to use the furnace.")
            }
        }
    }

    internal fun smelt(player: Player): Boolean {
        val stock = stock(player)
        val candidates = listOf(BarType.RUNE, BarType.ADAMANT, BarType.MITHRIL, BarType.STEEL,
            BarType.IRON, BarType.GOLD, BarType.SILVER, BarType.BRONZE)
        for (bar in candidates) {
            if (player.smithing.level < bar.level || stock.bars[bar.ordinal] >= 255) continue
            val recipe = ingredients(bar)
            if (!hasOre(stock, recipe, includeBelt = false)) continue
            for (ore in recipe) stock.ores[oreIds.indexOf(ore.id)] -= ore.amount
            stock.bars[bar.ordinal]++
            if (player is Bot) {
                BotProductionMetrics.recordFurnace(BotProductionMetrics.FurnaceStage.ORE_CONSUMED,
                    recipe.sumOf { it.amount }.toLong())
                BotProductionMetrics.recordFurnace(BotProductionMetrics.FurnaceStage.BAR_CREATED)
                recipe.forEachIndexed { index, ore ->
                    BotProductionMetrics.recordConversion(ore.id, ore.amount.toLong(),
                        bar.id.takeIf { index == 0 }, if (index == 0) 1L else 0L)
                }
            }
            stock.hot = true
            val goldsmith = bar == BarType.GOLD && player.equipment.computeIdForIndex(Equipment.HANDS) == 776
            player.smithing.addExperience(bar.smeltXp * if (goldsmith) 2.5 else 1.0)
            rewardHelpers(player)
            publish(player)
            return true
        }
        return false
    }

    private fun hasOre(stock: Stock, recipe: List<Item>, includeBelt: Boolean): Boolean = recipe.all { ore ->
        val index = oreIds.indexOf(ore.id)
        val onBelt = if (includeBelt) 0 else stock.belt[index]
        stock.ores[index] - onBelt >= ore.amount
    }

    /**
     * Gives [HELPER_XP] Smithing to every other present player who worked a station within [HELP_TICKS].
     */
    private fun rewardHelpers(owner: Player) {
        val machine = machine(owner.world)
        for ((helper, tick) in machine.helped) {
            if (helper !== owner && present(helper) && machine.ticks - tick <= HELP_TICKS)
                helper.smithing.addExperience(HELPER_XP)
        }
    }

    fun openStock(player: Player) {
        if (!allowed(player, DISPENSER, fee = true)) return
        if (hot(player) && player.equipment.computeIdForIndex(Equipment.HANDS) != ICE_GLOVES) {
            player.sendMessage("The bars are too hot. Cool them with water or wear ice gloves.")
            return
        }
        player.overlays.open(BlastFurnaceInterface(player.position))
        publish(player)
    }

    /**
     * Transfers only the bars that actually fit. Full inventories retain every unclaimed bar for another trip.
     */
    fun take(player: Player, bar: BarType, amount: Int): Int {
        if (amount <= 0 || !allowed(player, DISPENSER, fee = true) ||
            hot(player) && player.equipment.computeIdForIndex(Equipment.HANDS) != ICE_GLOVES) return 0
        val stock = stock(player)
        val count = minOf(amount, stock.bars[bar.ordinal], player.inventory.computeRemainingSize())
        if (count == 0) {
            player.sendMessage("You need more inventory space to take the bars.")
            return 0
        }
        if (!player.inventory.add(Item(bar.id, count))) return 0
        stock.bars[bar.ordinal] -= count
        if (player is Bot) BotProductionMetrics.recordFurnace(BotProductionMetrics.FurnaceStage.BAR_COLLECTED, count.toLong())
        if (totalBars(player) == 0) stock.hot = false
        publish(player)
        return count
    }

    /**
     * Updates only verified fields, including preserving perfect-gold quest fields and unused high bits.
     */
    fun publish(player: Player) {
        val stock = stock(player)
        val machine = machine(player.world)
        val parents = linkedMapOf<Int, Int>()
        fun set(field: BlastFurnaceVarbit, value: Int) {
            parents[field.parent] = field.write(parents[field.parent] ?: player.cachedVarps[field.parent] ?: 0, value)
        }
        for ((index, entry) in oreFields.entries.withIndex()) set(entry.value, stock.ores[index])
        for ((bar, field) in barFields) set(field, stock.bars[bar.ordinal])
        val gloves = player.equipment.computeIdForIndex(Equipment.HANDS) == ICE_GLOVES
        set(BlastFurnaceVarbit.HOT, if (totalBars(player) == 0) 0 else if (stock.hot && !gloves) 2 else 3)
        set(BlastFurnaceVarbit.TEMPERATURE, machine.temperature)
        set(BlastFurnaceVarbit.PIPE, if (machine.damage?.pipe == true) 1 else 0)
        set(BlastFurnaceVarbit.FUEL, if (machine.fuel < 20) 1 else 0)
        val coalNeeded = listOf(BarType.STEEL, BarType.MITHRIL, BarType.ADAMANT, BarType.RUNE)
            .sumOf { oreCount(player, it.oreRequired.first.id) * (ingredients(it).firstOrNull { ore -> ore.id == 453 }?.amount ?: 0) }
        set(BlastFurnaceVarbit.COAL_REQUIRED, maxOf(0, coalNeeded - oreCount(player, 453)))
        parents.forEach { (id, value) -> player.sendVarp(Varp(id, value)) }
        BlastFurnaceGauge.update(player)
    }

    private fun publishAll(machine: Machine) = machine.players.filter(::present).forEach(::publish)
}
