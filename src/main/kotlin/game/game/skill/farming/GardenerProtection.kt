package game.skill.farming

import game.skill.farming.ProduceContainer.*
import game.skill.farming.allotment.AllotmentPatchLocation
import game.skill.farming.allotment.AllotmentSeed
import game.skill.farming.bush.BushPatchLocation
import game.skill.farming.bush.BushSeed
import game.skill.farming.fruitTree.FruitTreePatchLocation
import game.skill.farming.fruitTree.FruitTreeSapling
import game.skill.farming.hops.HopsPatchLocation
import game.skill.farming.hops.HopsSeed
import game.skill.farming.patch.Crop
import game.skill.farming.patch.FarmingPatch
import game.skill.farming.patch.PatchLocation
import game.skill.farming.tree.TreePatch
import game.skill.farming.tree.TreePatchLocation
import game.skill.farming.tree.TreeSapling
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * Handles gardener payments for crop protection and for clearing grown trees.
 *
 * @author lare96
 */
object GardenerProtection {
    private const val TREE_REMOVAL_COST = 200

    // Gardener IDs from Lost City Content 377-wip and locations from Luna's NPC spawns.
    val locationsByGardener: Map<Int, List<PatchLocation>> = mapOf(
        2323 to listOf(AllotmentPatchLocation.FALADOR_NW, AllotmentPatchLocation.FALADOR_SE),
        2324 to listOf(AllotmentPatchLocation.CATHERBY_NORTH, AllotmentPatchLocation.CATHERBY_SOUTH),
        2325 to listOf(AllotmentPatchLocation.ARDOUGNE_NORTH, AllotmentPatchLocation.ARDOUGNE_SOUTH),
        2326 to listOf(AllotmentPatchLocation.PORT_PHASMATYS_NORTH, AllotmentPatchLocation.PORT_PHASMATYS_SOUTH),
        2327 to listOf(HopsPatchLocation.ENTRANA),
        2330 to listOf(FruitTreePatchLocation.BRIMHAVEN),
        2331 to listOf(FruitTreePatchLocation.CATHERBY),
        2332 to listOf(HopsPatchLocation.YANILLE),
        2333 to listOf(HopsPatchLocation.LUMBRIDGE),
        2334 to listOf(HopsPatchLocation.MCGRUBORS_WOOD),
        2335 to listOf(BushPatchLocation.CHAMPIONS_GUILD),
        2336 to listOf(BushPatchLocation.RIMMINGTON),
        2337 to listOf(BushPatchLocation.ETCETERIA),
        2338 to listOf(BushPatchLocation.ARDOUGNE),
        2339 to listOf(TreePatchLocation.TAVERLEY),
        2340 to listOf(TreePatchLocation.FALADOR),
        2341 to listOf(TreePatchLocation.VARROCK),
        2342 to listOf(TreePatchLocation.LUMBRIDGE),
        2343 to listOf(FruitTreePatchLocation.GNOME_STRONGHOLD),
        2344 to listOf(FruitTreePatchLocation.GNOME_VILLAGE)
    )

    private val fees = mapOf<Crop, Item>(
        AllotmentSeed.POTATO to Item(6032, 2), // Compost
        AllotmentSeed.ONION to Item(POTATOES.fullId),
        AllotmentSeed.CABBAGE to Item(ONIONS.fullId),
        AllotmentSeed.TOMATO to Item(CABBAGES.fullId, 2),
        AllotmentSeed.SWEETCORN to Item(5931, 10), // Jute fibre
        AllotmentSeed.STRAWBERRY to Item(APPLES.fullId),
        AllotmentSeed.WATERMELON to Item(5970, 10), // Curry leaf
        HopsSeed.BARLEY to Item(6032, 3),
        HopsSeed.HAMMERSTONE to Item(6010), // Marigolds
        HopsSeed.ASGARNIAN to Item(ONIONS.fullId),
        HopsSeed.JUTE to Item(6008, 6), // Barley malt
        HopsSeed.YANILLIAN to Item(TOMATOES.fullId),
        HopsSeed.KRANDORIAN to Item(CABBAGES.fullId, 3),
        HopsSeed.WILDBLOOD to Item(6012), // Nasturtiums
        BushSeed.REDBERRY to Item(CABBAGES.fullId, 4),
        BushSeed.CADAVABERRY to Item(TOMATOES.fullId, 3),
        BushSeed.DWELLBERRY to Item(STRAWBERRIES.fullId, 3),
        BushSeed.JANGERBERRY to Item(5982, 6), // Watermelon
        BushSeed.WHITEBERRY to Item(6004, 8), // Bittercap mushroom
        TreeSapling.OAK to Item(TOMATOES.fullId),
        TreeSapling.WILLOW to Item(APPLES.fullId),
        TreeSapling.MAPLE to Item(ORANGES.fullId),
        TreeSapling.YEW to Item(6016, 10), // Cactus spine
        TreeSapling.MAGIC to Item(5974, 25), // Coconut
        FruitTreeSapling.APPLE to Item(5986, 9), // Raw sweetcorn
        FruitTreeSapling.BANANA to Item(APPLES.fullId, 4),
        FruitTreeSapling.ORANGE to Item(STRAWBERRIES.fullId, 3),
        FruitTreeSapling.CURRY to Item(BANANAS.fullId, 5),
        FruitTreeSapling.PINEAPPLE to Item(5982, 10),
        FruitTreeSapling.PAPAYA to Item(2114, 10), // Pineapple
        FruitTreeSapling.PALM to Item(5972, 15) // Papaya
    )

    /**
     * A fee for one planting in one patch. The planting is checked again when the player accepts.
     *
     * @author lare96
     */
    private data class Offer(val patch: FarmingPatch, val version: Long, val fee: Item, val label: String)

    /**
     * Offers the gardener's services for the current state of their patches.
     */
    fun talk(plr: Player, gardener: Npc) {
        game.content.gardenOfTranquillity.Gardening.talk(plr, gardener) { services(plr, gardener) }
    }

    private fun services(plr: Player, gardener: Npc) {
        val locations = locationsByGardener[gardener.id] ?: return
        Farming.update(plr)
        val patches = locations.map { Farming.patches(plr).getValue(it) }
        val tree = patches.singleOrNull() as? TreePatch
        if (tree != null && !tree.diseased && tree.harvestReady() && !tree.stump) {
            if (tree.healthChecked) {
                quoteTreeRemoval(plr, gardener, tree)
            } else {
                plr.newDialogue().npc(gardener.id, "Check the health of your tree first.").open()
            }
            return
        }

        val offers = patches.mapIndexedNotNull { index, patch ->
            val fee = feeFor(patch) ?: return@mapIndexedNotNull null
            val label = if (patches.size == 1) patch.patchName else allotmentLabel(locations[index])
            Offer(patch, patch.plantingVersion, fee, label)
        }
        when (offers.size) {
            0 -> {
                val message = when {
                    patches.any { it.diseased } -> "Cure your diseased crop first, then I can watch over it."
                    patches.any { it.isGrowing() && it.gardenerProtected } -> "I'm already watching over your crop."
                    else -> "I can watch over a healthy crop while it's growing."
                }
                plr.newDialogue().npc(gardener.id, message).open()
            }
            1 -> quote(plr, gardener, offers.single())
            else -> {
                val options = offers.map { offer ->
                    DialogueOption("Protect the ${offer.label}.") { quote(it, gardener, offer) }
                } + DialogueOption("No, thanks.") {}
                plr.newDialogue().npc(gardener.id, "Which allotment should I look after?").options(options).open()
            }
        }
    }

    private fun allotmentLabel(location: PatchLocation): String = when (location) {
        AllotmentPatchLocation.FALADOR_NW -> "north-west allotment"
        AllotmentPatchLocation.FALADOR_SE -> "south-east allotment"
        AllotmentPatchLocation.CATHERBY_NORTH, AllotmentPatchLocation.ARDOUGNE_NORTH,
        AllotmentPatchLocation.PORT_PHASMATYS_NORTH -> "north allotment"
        else -> "south allotment"
    }

    private fun feeFor(patch: FarmingPatch): Item? =
        if (patch.isGrowing() && !patch.gardenerProtected) fees[patch.crop] else null

    private fun quote(plr: Player, gardener: Npc, offer: Offer) {
        val feeText = "${offer.fee.amount} x ${offer.fee.itemDef.name}"
        plr.newDialogue().npc(gardener.id, "I'll look after your ${offer.label} for ${feeText}.")
            .options("Pay the gardener.", { pay(it, gardener, offer, feeText) }, "No, thanks.", {})
            .open()
    }

    private fun pay(plr: Player, gardener: Npc, offer: Offer, feeText: String) {
        if (!canPay(plr, gardener)) return
        Farming.update(plr)
        val patch = offer.patch
        if (patch.plantingVersion != offer.version || feeFor(patch) != offer.fee) {
            plr.newDialogue().npc(gardener.id, "That crop no longer needs this payment.").open()
            return
        }
        if (!collectPayment(plr, offer.fee)) {
            plr.newDialogue().npc(gardener.id, "You'll need ${feeText} for me to look after that patch.").open()
            return
        }
        patch.protectByGardener()
        Farming.commit(plr)
        plr.newDialogue().npc(gardener.id, "I'll keep an eye on your crop while it grows.").open()
    }

    private fun quoteTreeRemoval(plr: Player, gardener: Npc, patch: TreePatch) {
        val version = patch.plantingVersion
        plr.newDialogue().npc(gardener.id, "I can chop down your tree and clear the patch for $TREE_REMOVAL_COST coins.")
            .options("Pay $TREE_REMOVAL_COST coins.", { removeTree(it, gardener, patch, version) }, "No, thanks.", {})
            .open()
    }

    private fun removeTree(plr: Player, gardener: Npc, patch: TreePatch, version: Long) {
        if (!canPay(plr, gardener)) return
        Farming.update(plr)
        val fee = Item(995, TREE_REMOVAL_COST)
        val message = when {
            patch.plantingVersion != version || !patch.canChop() || patch.diseased ->
                "That tree is no longer ready to be removed."
            !plr.inventory.contains(fee) || !plr.inventory.remove(fee) ->
                "You'll need $TREE_REMOVAL_COST coins for me to clear the patch."
            else -> {
                patch.clear()
                Farming.commit(plr)
                "I've cleared the patch for you."
            }
        }
        plr.newDialogue().npc(gardener.id, message).open()
    }

    private fun canPay(plr: Player, gardener: Npc): Boolean {
        if (gardener.state == EntityState.ACTIVE && plr.position.isWithinDistance(gardener.position, 3)) return true
        plr.sendMessage("You're too far from the gardener.")
        return false
    }

    /**
     * Collects the exact fee, accepting loose items, bank notes, or a mix.
     */
    internal fun collectPayment(plr: Player, fee: Item): Boolean {
        val inventory = plr.inventory
        val loose = minOf(fee.amount, inventory.computeAmountForId(fee.id))
        val noted = fee.amount - loose
        val noteId = fee.itemDef.notedId.orElse(-1)
        if (noted > 0 && (noteId == -1 || inventory.computeAmountForId(noteId) < noted)) return false

        val payment = buildList {
            if (loose > 0) add(Item(fee.id, loose))
            if (noted > 0) add(Item(noteId, noted))
        }
        return inventory.removeAll(payment)
    }
}
