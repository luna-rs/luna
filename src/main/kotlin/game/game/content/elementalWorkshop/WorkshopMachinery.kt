package game.content.elementalWorkshop

import api.predef.crafting
import api.predef.ext.addObject
import api.predef.ext.removeObject
import api.predef.ext.scheduleOnce
import api.predef.smithing
import api.predef.world
import game.obj.entrances.Entrances
import game.player.Animations
import game.player.Sound
import io.luna.game.action.impl.ItemContainerAction.AnimatedInventoryAction
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType

/**
 * The public waterwheel, bellows, furnace and shield workbench under Seers' Village.
 *
 * @author lare96
 */
object WorkshopMachinery {
    const val BOWL = 2888
    const val LAVA = 2889
    const val ORE = 2892
    const val BAR = 2893
    const val SHIELD = 2890
    const val NEEDLE = 1733
    const val THREAD = 1734
    const val LEATHER = 1741
    const val COAL = 453
    const val HAMMER = 2347

    const val BOWL_CRATE = 3394
    const val NEEDLE_CRATE = 3395
    const val LEATHER_CRATE = 3397
    const val BENCH = 3402
    const val ROCK = 3403
    const val RIGHT_VALVE = 3404
    const val LEFT_VALVE = 3405
    const val WATER_LEVER = 3406
    const val AIR_LEVER = 3409
    const val BELLOWS = 3410
    const val FURNACE = 3413
    const val TROUGH = 3414

    const val LEFT_OPEN = 1 shl 3
    const val RIGHT_OPEN = 1 shl 4
    private const val VALVES_OPEN = LEFT_OPEN or RIGHT_OPEN
    const val WATER_FLOWING = 1 shl 5
    const val BELLOWS_FIXED = 1 shl 6
    const val FURNACE_LIT = 1 shl 7
    const val AIR_FLOWING = 1 shl 9
    private const val LEATHER_TAKEN = 1 shl 14
    private const val NEEDLE_TAKEN = 1 shl 15
    private const val LEVER_PULLED = 3417
    private const val BELLOW_PUMP = 1049
    private const val WHEEL_SPIN = 1051

    val bowlCrate = Position(2717, 9894)
    val needleCrate = Position(2700, 9887)
    val leatherCrate = Position(2724, 9894)
    val rightValve = Position(2726, 9908)
    val leftValve = Position(2713, 9908)
    val waterLever = Position(2722, 9906)
    val airLever = Position(2734, 9887)
    val bellows = Position(2734, 9882)
    val furnace = Position(2724, 9874)
    val trough = Position(2714, 9871)
    val workbench = Position(2717, 9887)

    fun flag(player: Player, mask: Int): Boolean = ElementalWorkshop.settings(player) and mask == mask

    private fun set(player: Player, mask: Int) =
        ElementalWorkshop.updateSettings(player, ElementalWorkshop.settings(player) or mask)

    private fun clear(player: Player, mask: Int) =
        ElementalWorkshop.updateSettings(player, ElementalWorkshop.settings(player) and mask.inv())

    fun searchCrate(player: Player, crate: Int) {
        val (item, taken, message) = when (crate) {
            BOWL_CRATE -> Triple(BOWL, 0, "a stone bowl")
            NEEDLE_CRATE -> Triple(NEEDLE, NEEDLE_TAKEN, "a needle")
            LEATHER_CRATE -> Triple(LEATHER, LEATHER_TAKEN, "some leather")
            else -> {
                player.sendMessage("It's empty.")
                return
            }
        }
        if (player.inventory.contains(item) || (item == BOWL && player.inventory.contains(LAVA)) ||
            (taken != 0 && flag(player, taken))) {
            player.sendMessage("It's empty.")
        } else if (ElementalWorkshop.give(player, item)) {
            if (taken != 0) set(player, taken)
            player.sendMessage("You find $message.")
        }
    }

    fun turnValve(player: Player, valve: Int) {
        if (flag(player, WATER_FLOWING)) {
            player.sendMessage("The valve is locked while the waterwheel is running.")
            return
        }
        if (valve == LEFT_OPEN || !flag(player, LEFT_OPEN)) {
            ElementalWorkshop.updateSettings(player, ElementalWorkshop.settings(player) xor valve)
        }
        player.sendMessage("You turn the handle.")
        player.playSound(Sound.SQUEAKY_VALVE)
    }

    fun pullWaterLever(player: Player, lever: GameObject) {
        if (!Entrances.replace(lever, LEVER_PULLED, 3)) return
        player.sendMessage("You pull the lever.")
        when {
            flag(player, WATER_FLOWING) -> {
                clear(player, WATER_FLOWING or AIR_FLOWING)
                player.sendMessage("You hear the waterwheel come to a standstill.")
                player.playSound(Sound.WATER_WHEEL_STOP)
            }
            flag(player, VALVES_OPEN) -> {
                set(player, WATER_FLOWING)
                objectAt(3407, Position(2719, 9907))?.animate(WHEEL_SPIN)
                foam(2016, Position(2722, 9907), ObjectDirection.EAST)
                foam(2018, Position(2718, 9907), ObjectDirection.WEST)
                player.sendMessage("You hear the waterwheel start up.")
                player.playSound(Sound.WATER_WHEEL_START)
            }
            else -> {
                clear(player, VALVES_OPEN)
                player.sendMessage("You hear the flow gates reset.")
                player.playSound(Sound.SLUICE_GATE)
            }
        }
    }

    fun fixBellows(player: Player) {
        val materials = listOf(Item(LEATHER), Item(THREAD))
        when {
            flag(player, BELLOWS_FIXED) -> player.sendMessage("The bellows already look fixed to you.")
            player.crafting.level < ElementalWorkshop.LEVEL ->
                player.sendMessage("You need level 20 Crafting to fix this.")
            !player.inventory.contains(NEEDLE) || !player.inventory.containsAll(materials) ->
                player.sendMessage("You need a piece of leather, some thread and a needle to fix this.")
            else -> {
                player.inventory.removeAll(materials)
                set(player, BELLOWS_FIXED)
                player.sendMessage("You stitch the leather over the hole in the bellows.")
            }
        }
    }

    fun pullAirLever(player: Player, lever: GameObject) {
        if (!Entrances.replace(lever, LEVER_PULLED, 3)) return
        player.sendMessage("You pull the lever.")
        player.playSound(Sound.LEVER)
        when {
            flag(player, AIR_FLOWING) -> {
                clear(player, AIR_FLOWING)
                player.sendMessage("The bellows stop pumping air.")
            }
            flag(player, WATER_FLOWING or BELLOWS_FIXED) -> {
                set(player, AIR_FLOWING)
                objectAt(BELLOWS, bellows)?.animate(BELLOW_PUMP)
                objectAt(BELLOWS + 1, bellows.translate(2, 0))?.animate(BELLOW_PUMP + 1)
                player.sendMessage("The bellows pump air down the pipe.")
            }
            else -> player.sendMessage("Nothing happens. The lever resets itself.")
        }
    }

    fun fillBowl(player: Player, slot: Int) {
        if (!player.inventory.contains(slot, BOWL)) return
        player.inventory.set(slot, Item(LAVA))
        player.sendMessage("You fill the bowl with hot lava.")
        player.playSound(Sound.LAVA_BOWL_FILL)
    }

    fun lightFurnace(player: Player, slot: Int) {
        if (!player.inventory.contains(slot, LAVA)) return
        player.inventory.set(slot, Item(BOWL))
        player.sendMessage("You empty the lava into the furnace.")
        player.playSound(Sound.LAVA_BOWL_POUR)
        if (flag(player, FURNACE_LIT)) {
            player.sendMessage("The lava makes little difference to the furnace's searing heat.")
        } else {
            set(player, FURNACE_LIT)
            player.sendMessage("The furnace bursts into life.")
        }
    }

    fun smelt(player: Player, slot: Int) {
        player.submitAction(Production(player, slot, Recipe.SMELT))
    }

    fun smith(player: Player, slot: Int) {
        player.submitAction(Production(player, slot, Recipe.SHIELD))
    }

    private fun objectAt(id: Int, position: Position): GameObject? =
        world.locator.findObjectsOnTile(position) { it.id == id }.firstOrNull()

    private fun foam(id: Int, position: Position, direction: ObjectDirection) {
        if (objectAt(id, position) != null) return
        val foam = world.addObject(id, position, ObjectType.DEFAULT, direction)
        world.scheduleOnce(4) { world.removeObject(foam) }
    }

    /**
     * Elemental metal and shield recipes, with XP in whole Luna experience units.
     *
     * @author lare96
     */
    private enum class Recipe(val material: Int, val product: Int, val xp: Double, val sequence: Animations) {
        SMELT(ORE, BAR, 8.0, Animations.SMELT),
        SHIELD(BAR, WorkshopMachinery.SHIELD, 20.0, Animations.RANGE_COOKING)
    }

    /**
     * Rechecks the workshop and inventory after the animation so interruption leaves the materials intact.
     *
     * @author lare96
     */
    private class Production(player: Player, private val slot: Int, private val recipe: Recipe) :
        AnimatedInventoryAction(player, 3, 4, 1) {

        override fun animation() = Animation(recipe.sequence.id)

        override fun executeIf(start: Boolean): Boolean {
            if (!mob.isAlive || !mob.inventory.contains(slot, recipe.material)) return false
            val message = when (recipe) {
                Recipe.SMELT -> when {
                    !flag(mob, FURNACE_LIT) -> "The furnace is cold and useless for anything."
                    !flag(mob, AIR_FLOWING) -> "The furnace needs to be hotter to be of any use."
                    mob.inventory.computeAmountForId(COAL) < 4 -> "You need four heaps of coal to smelt elemental ore."
                    else -> null
                }
                Recipe.SHIELD -> when {
                    !mob.inventory.contains(HAMMER) -> "You need a hammer to work the metal with."
                    mob.smithing.level < ElementalWorkshop.LEVEL ->
                        "You need level 20 Smithing to work elemental metal."
                    else -> null
                }
            }
            if (message != null) mob.sendMessage(message)
            return message == null
        }

        override fun remove() = when (recipe) {
            Recipe.SMELT -> listOf(Item(ORE), Item(COAL, 4))
            Recipe.SHIELD -> listOf(Item(BAR))
        }

        override fun add() = listOf(Item(recipe.product))

        override fun execute() {
            mob.smithing.addExperience(recipe.xp)
            when (recipe) {
                Recipe.SMELT -> mob.sendMessage("You retrieve a bar of elemental metal.")
                Recipe.SHIELD -> {
                    mob.sendMessage("You make an Elemental shield.")
                    ElementalWorkshop.finish(mob)
                }
            }
        }
    }
}
