package game.npc.spawn.whiteWolfMountain

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import game.player.item.consume.food.Food.Companion.lastEat
import game.player.Messages
import game.player.Sound
import io.luna.game.action.impl.ConsumeAction
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.DynamicItem
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import java.util.concurrent.TimeUnit

/**
 * The hot and cooled dwarven rock cakes made by Rohak beneath White Wolf Mountain.
 *
 * @author lare96
 */
object DwarvenRockCake {
    const val HOT = 7509
    const val COOLED = 7510
    const val ICE_GLOVES = 1580
    const val PRICE = 100
    val table = Position(2867, 9878)

    private val coolingTime = TimeUnit.HOURS.toMillis(2)
    private var DynamicItem.coolAt by Attr.long().persist("dwarven_rock_cake_cool_at")
    private var Player.nextCoolingCheck by Attr.long()

    fun buy(player: Player) {
        val inventory = player.inventory
        val prepared = inventory.workingCopy()
        if (!prepared.removeExactly(Item(995, PRICE))) {
            player.sendMessage("You need $PRICE coins to buy a dwarven rock cake.")
            return
        }
        val cake = DynamicItem(HOT).also { it.coolAt = System.currentTimeMillis() + coolingTime }
        val drop = GroundItem(player.context, cake, table, ChunkUpdatableView.localView(player))
        if (player.world.items.register(drop)) {
            inventory.replaceContents(prepared)
            player.sendMessage("Rohak places a hot dwarven rock cake on the table.")
        }
    }

    fun pickUp(player: Player, groundItem: GroundItem) {
        if (groundItem.state != EntityState.ACTIVE || !groundItem.isVisibleTo(player)) {
            player.sendMessage("You were too late!")
            return
        }
        val gloves = player.equipment[Equipment.HANDS]
        val cake = groundItem.toItem()
        if (gloves == null) {
            if (groundItem.position != player.position) {
                if (!player.world.items.pickUp(groundItem, player)) return
                player.world.items.register(GroundItem(player.context, cake, player.position, ChunkUpdatableView.localView(player)))
            }
            if (player.health > 3) player.damage(2)
            player.playSound(Sound.HUNDRED_ROCKCAKE_BURN_FINGERS)
            player.sendMessage("The hot rock cake burns your fingers and you drop it.")
            return
        }

        val cooled = gloves.id == ICE_GLOVES
        val inventory = player.inventory
        val prepared = inventory.workingCopy()
        if (!prepared.addExactly(if (cooled) Item(COOLED) else cake)) {
            player.sendMessage(Messages.inventoryFull())
            return
        }
        if (!player.world.items.pickUp(groundItem, player)) {
            player.sendMessage("You were too late!")
            return
        }
        inventory.replaceContents(prepared)
        player.playSound(Sound.PICKUP_ITEM)
        if (cooled) {
            player.sendMessage("Your ice gloves cool the rock cake down.")
        } else {
            player.sendMessage("Your gloves sizzle with the heat from the hot rock cake.")
        }
    }

    fun coolAfterIcefiend(player: Player) {
        if (cool(player.inventory, force = true)) player.sendMessage("Your dwarven rock cake cools down.")
    }

    fun checkCooling(player: Player) {
        val now = System.currentTimeMillis()
        if (player.nextCoolingCheck > now) return
        player.nextCoolingCheck = now + TimeUnit.SECONDS.toMillis(30)
        val inventoryCooled = cool(player.inventory)
        val bankCooled = cool(player.bank)
        if (inventoryCooled || bankCooled) player.sendMessage("Your dwarven rock cake cools down.")
    }

    private fun cool(container: ItemContainer, force: Boolean = false): Boolean {
        if (!container.contains(HOT)) return false
        val now = System.currentTimeMillis()
        val prepared = container.workingCopy()
        var changed = false
        for ((index, item) in container.withIndex()) {
            if (item?.id != HOT) continue
            val ready = item is DynamicItem && item.coolAt in 1..now
            if (!force && !ready) continue
            if (prepared.removeExactly(index, item)) {
                check(prepared.addExactly(Item(COOLED, item.amount)))
                changed = true
            }
        }
        if (changed) container.replaceContents(prepared)
        return changed
    }

    fun eat(player: Player, index: Int) {
        player.submitAction(object : ConsumeAction(player, player.lastEat, 3) {
            override fun execute() {
                val item = player.inventory[index] ?: return
                if (item.id != HOT && item.id != COOLED) return
                if (player.health <= 2) return
                player.animation(Animation(829))
                player.playSound(Sound.HUNDRED_EAT_ROCKCAKE)
                player.damage(1)
                player.sendMessage("You bite the rock cake. Your teeth hurt.")
            }
        })
    }
}
