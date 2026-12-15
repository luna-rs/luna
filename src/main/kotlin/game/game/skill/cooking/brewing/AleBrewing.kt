package game.skill.cooking.brewing

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.cooking
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.varp.Varp
import java.util.concurrent.ThreadLocalRandom

/**
 * Applies brewing transactions to the inventory and publishes both breweries' packed client state.
 *
 * @author lare96
 */
internal object AleBrewing {
    private const val VARP = 510
    private const val CALQUAT_FRUIT = 5980
    private var Player.keldagrimBrew by Attr.obj { BrewingBatch() }.persist("cooking_brew_keldagrim")
    private var Player.phasmatysBrew by Attr.obj { BrewingBatch() }.persist("cooking_brew_phasmatys")

    fun batch(player: Player, site: Brewery): BrewingBatch = when (site) {
        Brewery.KELDAGRIM -> player.keldagrimBrew
        Brewery.PORT_PHASMATYS -> player.phasmatysBrew
    }

    fun update(player: Player, force: Boolean = false, now: Long = System.currentTimeMillis()) {
        val value = Brewery.entries.fold(0) { value, site ->
            val batch = batch(player, site)
            batch.advance(now)
            value or (batch.vatVarbit shl site.vatShift) or (batch.barrel.varbit shl site.barrelShift)
        }
        if (force || value != player.cachedVarps.getOrDefault(VARP, 0)) player.sendVarp(Varp(VARP, value))
    }

    fun add(player: Player, site: Brewery, index: Int, item: Int) {
        if (!player.inventory.contains(index, item)) return
        val now = System.currentTimeMillis()
        val batch = batch(player, site)
        batch.advance(now)
        val error = batch.add(item, player.cooking.level, site, now) { ThreadLocalRandom.current().nextInt(128) }
        if (error != null) {
            player.sendMessage(error)
            update(player, now = now)
            return
        }
        val empty = when (item) {
            BrewingBatch.WATER, BrewingBatch.APPLE_MUSH -> BrewingBatch.BUCKET
            BrewingBatch.YEAST -> BrewingBatch.POT
            else -> null
        }
        if (empty == null) player.inventory.remove(index, Item(item))
        else player.inventory[index] = Item(empty)
        update(player, now = now)
        player.sendMessage(if (item == BrewingBatch.YEAST) "The batch starts fermenting." else "You add the ingredient to the vat.")
    }

    fun turnValve(player: Player, site: Brewery, confirmed: Boolean = false) {
        val batch = batch(player, site)
        batch.advance(System.currentTimeMillis())
        if (!confirmed && !batch.ready && batch.vatVarbit != 0 && batch.barrel.varbit == 0) {
            player.newDialogue().text("This batch is unfinished. Drain it anyway?")
                .options("Drain the vat", { turnValve(it, site, confirmed = true) }, "Leave it", {}).open()
            return
        }
        val experience = batch.transfer()
        if (experience == null) {
            player.sendMessage(if (batch.vatVarbit == 0) "The vat is empty." else "Empty the barrel before turning the valve.")
        } else {
            player.sendMessage("You drain the vat into the barrel.")
            if (experience > 0) player.cooking.addExperience(experience)
        }
        update(player)
    }

    fun useBarrel(player: Player, site: Brewery) {
        val batch = batch(player, site)
        if (batch.discard()) {
            update(player)
            player.sendMessage("You drain the spoiled contents onto the floor.")
        } else {
            val pints = batch.barrel.pints
            player.sendMessage(if (pints == 0) "The barrel is empty." else "Pints remaining in the barrel: $pints.")
        }
    }

    fun draw(player: Player, site: Brewery, index: Int, container: Int) {
        if (!player.inventory.contains(index, container)) return
        val batch = batch(player, site)
        val item = batch.draw(container)
        if (item == null) {
            player.sendMessage(
                when {
                    batch.barrel.waste -> "Drain the barrel to discard its contents."
                    batch.barrel.pints > 0 -> "Use a beer glass to collect this stout."
                    else -> "The barrel is empty."
                }
            )
            return
        }
        player.inventory[index] = Item(item)
        update(player)
        player.sendMessage("You fill the container from the barrel.")
    }

    fun talk(player: Player, site: Brewery) {
        if (site == Brewery.PORT_PHASMATYS && player.equipment[Equipment.AMULET]?.id !in setOf(552, 4250)) {
            player.newDialogue().npc(site.brewer, "Wooo?").text("The ghost gestures towards an empty pot.").open()
            return
        }
        val currency = if (site == Brewery.KELDAGRIM) "coins" else "ecto-tokens"
        player.newDialogue()
            .npc(site.brewer, "I can fill an empty pot with yeast for ${site.yeastPrice} $currency.")
            .options("Buy ale yeast", {
                buyYeast(it, site, it.inventory.computeIndexForId(BrewingBatch.POT))
            }, "Leave", {}).open()
    }

    fun buyYeast(player: Player, site: Brewery, index: Int) {
        if (index < 0 || !player.inventory.contains(index, BrewingBatch.POT)) {
            player.sendMessage("You need an empty pot for the yeast.")
            return
        }
        val price = Item(site.currency, site.yeastPrice)
        if (!player.inventory.contains(price)) {
            player.sendMessage(if (site == Brewery.KELDAGRIM) "You need 25 coins." else "You need 5 ecto-tokens.")
            return
        }
        player.inventory.remove(price)
        player.inventory[index] = Item(BrewingBatch.YEAST)
        player.sendMessage("The brewer fills your pot with ale yeast.")
    }

    fun pressApples(player: Player, site: Brewery) {
        val batch = batch(player, site)
        val apples = Item(BrewingBatch.APPLE, 4)
        if (batch.pressed) {
            player.sendMessage("Fill an empty bucket from the tap before pressing more apples.")
        } else if (!player.inventory.contains(apples)) {
            player.sendMessage("You need four cooking apples to make a bucket of apple mush.")
        } else {
            player.inventory.remove(apples)
            batch.pressed = true
            player.sendMessage("You crush four apples in the press.")
        }
    }

    fun drawMush(player: Player, site: Brewery, index: Int) {
        if (!player.inventory.contains(index, BrewingBatch.BUCKET)) return
        val batch = batch(player, site)
        if (!batch.pressed) {
            player.sendMessage("The apple press is empty.")
            return
        }
        player.inventory[index] = Item(BrewingBatch.APPLE_MUSH)
        batch.pressed = false
        player.sendMessage("You fill the bucket with apple mush.")
    }

    fun hollowCalquat(player: Player, index: Int) {
        if (!player.inventory.contains(index, CALQUAT_FRUIT)) return
        player.inventory[index] = Item(BrewingBatch.KEG)
        player.sendMessage("You hollow out the calquat to make a keg.")
    }
}
