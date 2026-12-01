package game.content.seasonalEvents

import api.predef.rand
import game.player.Sound
import io.luna.game.action.ActionType
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.interact.InteractionPolicy

/**
 * Opens an inventory cracker with another player and awards one prize to each participant.
 *
 * @author lare96
 */
object ChristmasCracker {
    const val ID = 962
    const val NOTED_ID = 963
    private val pullAnimation = Animation(365)

    internal fun available(player: Player): Boolean =
        player.state == EntityState.ACTIVE && player.isAlive && !player.isEventBot &&
            (player !is Bot || !player.isTemporary) &&
            !player.client.isPendingLogout && !player.isLocked && !player.overlays.hasWindow()

    internal fun canReceive(owner: Player, partner: Player): Boolean =
        validPair(owner, partner) && partnerReady(partner) && !partner.inventory.isFull

    private fun validPair(owner: Player, partner: Player): Boolean =
        owner !== partner && owner.world === partner.world && owner.position.z == partner.position.z

    private fun partnerReady(partner: Player): Boolean =
        available(partner) && partner.actions.size(ActionType.STRONG) == 0

    internal fun pull(owner: Player, partner: Player, slot: Int) {
        val inventory = owner.inventory
        if (slot !in 0 until inventory.capacity() || inventory[slot]?.id != ID || !available(owner)) return
        if (!validPair(owner, partner) ||
            !owner.world.collisionManager.reached(owner, partner, InteractionPolicy.STANDARD_SIZE)) return
        if (!partnerReady(partner)) {
            owner.sendMessage("${partner.username} is busy.")
            return
        }
        if (partner.inventory.isFull) {
            owner.sendMessage("${partner.username} needs room for a cracker prize.")
            return
        }

        val random = rand()
        val partyhat = Item(partyhatId(random.nextInt(128)))
        val consolation = consolationPrize(random.nextInt(128))
        val ownerWins = random.nextBoolean()
        val ownerPrize = if (ownerWins) partyhat else consolation
        val partnerPrize = if (ownerWins) consolation else partyhat
        if (inventory.computeSpaceFor(ownerPrize) > inventory.computeRemainingSize() + 1 ||
            !partner.inventory.hasSpaceFor(partnerPrize)) {
            owner.sendMessage("There isn't enough room for the cracker prizes.")
            return
        }

        if (!inventory.remove(slot, Item(ID))) return
        inventory.add(ownerPrize)
        partner.inventory.add(partnerPrize)
        owner.animation(pullAnimation)
        owner.playSound(Sound.EXPLODING_VIAL)
        partner.playSound(Sound.EXPLODING_VIAL)
        owner.sendMessage("You pull a Christmas cracker with ${partner.username}.")
        partner.sendMessage("${owner.username} pulls a Christmas cracker with you.")
        val hatWinner = if (ownerWins) owner else partner
        val other = if (ownerWins) partner else owner
        hatWinner.sendMessage("You get the partyhat from the cracker!")
        other.sendMessage("${hatWinner.username} gets the partyhat. You get a consolation prize.")
    }

    // Lost City Content, scripts/player/scripts/cracker.rs2 (3abf2e274).
    internal fun partyhatId(roll: Int): Int = when {
        roll < 10 -> 1046 // Purple
        roll < 25 -> 1042 // Blue
        roll < 45 -> 1044 // Green
        roll < 68 -> 1048 // White
        roll < 96 -> 1040 // Yellow
        else -> 1038 // Red
    }

    internal fun consolationPrize(roll: Int): Item = when {
        roll < 4 -> Item(563) // Law rune
        roll < 10 -> Item(1217) // Black dagger
        roll < 20 -> Item(1718) // Holy symbol
        roll < 30 -> Item(950) // Silk
        roll < 40 -> Item(1635) // Gold ring
        roll < 54 -> Item(441, 5) // Noted iron ore
        roll < 70 -> Item(1969) // Spinach roll
        roll < 86 -> Item(1897) // Chocolate cake
        roll < 104 -> Item(2355) // Silver bar
        else -> Item(1973) // Chocolate bar
    }
}
