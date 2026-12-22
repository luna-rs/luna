package game.skill.farming.toolLeprechaun

import game.skill.farming.allotment.AllotmentSeed
import game.skill.farming.bush.BushSeed
import game.skill.farming.calquat.CalquatSapling
import game.skill.farming.flower.FlowerSeed
import game.skill.farming.fruitTree.FruitTreeSapling
import game.skill.farming.herb.HerbSeed
import game.skill.farming.hops.HopsSeed
import game.skill.farming.patch.Crop
import game.skill.farming.special.SpecialSeed
import game.skill.farming.tree.TreeSapling
import game.skill.herblore.identifyHerb.Herb
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.mob.Player

/**
 * The Tool Leprechaun's banknote service for farmed crops, identified herbs and tree roots.
 *
 * @author lare96
 */
object CropNoting {
    const val TOOL_LEPRECHAUN_ID = 3021

    val produceIds = buildSet {
        val crops = listOf<List<Crop>>(AllotmentSeed.entries, BushSeed.entries, FlowerSeed.entries,
                                      FruitTreeSapling.entries, HerbSeed.entries, HopsSeed.entries, SpecialSeed.entries,
                                      CalquatSapling.entries)
        crops.flatten().forEach { add(it.produce.id) }
        HerbSeed.entries.mapNotNull { Herb.UNID_TO_HERB[it.produce.id] }.forEach { add(it.identified) }
        TreeSapling.entries.forEach { add(it.roots) }
    }

    /**
     * Resolves the cache's reciprocal banknote for eligible loose produce.
     */
    fun noteId(crop: Item): Int? {
        if (crop.isDynamic || crop.id !in produceIds) return null
        val id = crop.itemDef.notedId.orElse(-1)
        if (!ItemDefinition.isIdValid(id)) return null
        val note = ItemDefinition.ALL.get(id).orElse(null) ?: return null
        return id.takeIf { note.isStackable && note.unnotedId.orElse(-1) == crop.id }
    }

    /**
     * Exchanges every ordinary copy of the selected crop in one inventory update.
     */
    fun note(plr: Player, index: Int, id: Int) {
        val inventory = plr.inventory
        if (index !in 0 until inventory.capacity()) return
        val crop = inventory[index]?.takeIf { it.id == id && !it.isDynamic } ?: return
        val noteId = noteId(crop)
        if (noteId == null) {
            plr.sendMessage("The tool leprechaun can't note that crop.")
            return
        }

        val amount = inventory.computeNonDynamicAmountForId(id)
        val prepared = ItemContainer(inventory.capacity(), inventory.policy, inventory.primaryWidget)
        prepared.replaceContents(inventory)
        check(prepared.removeFromIndex(index, Item(id, amount)))
        if (!prepared.add(Item(noteId, amount))) {
            plr.sendMessage("You cannot carry any more of those banknotes.")
            return
        }
        inventory.replaceContents(prepared)
        plr.sendMessage("The tool leprechaun exchanges your produce for banknotes.")
    }
}
