package game.skill.crafting.jewelleryMaking

import api.predef.*
import api.predef.ext.*
import game.content.familyCrest.FamilyCrestQuest
import game.content.randomEvents.RandomEvents
import game.player.Animations
import game.player.Sound
import game.skill.smithing.BarType
import io.luna.game.action.impl.ItemContainerAction.InventoryAction
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.net.client.ClientPacketValidator

/**
 * Crafts one configured gold or silver jewellery recipe using the existing inventory action.
 *
 * The selected recipe must belong to the supplied metal table. Its exact mould and current Crafting level
 * are checked on submission and before every conversion, so an open interface cannot bypass requirements.
 * Moulds are retained; the inventory action consumes the bar and optional gem only after checking supplies
 * and output space. Successful cycles retain the existing timing, animation, sound, and recipe experience.
 * Initial attempts offer the source general random-event pool before consuming the bar or gem.
 *
 * @author lare96
 */
class CraftJewelleryAction @JvmOverloads constructor(plr: Player, private val barType: BarType,
                           private val jewellery: JewelleryItem, times: Int, private val furnace: GameObject, private val perfectGold: Boolean = false) :
    InventoryAction(plr, true, 3, times) {

    private val perfectOutput = when (jewellery.id) {
        1641 -> FamilyCrestQuest.PERFECT_RING
        1660 -> FamilyCrestQuest.PERFECT_NECKLACE
        else -> null
    }

    /**
     * Mould for this output in the supplied metal table, or null for an unsupported recipe/metal pair.
     */
    private val requiredMould: Int? = when (barType) {
        BarType.GOLD -> GoldJewelleryTable.VALUES.firstOrNull { table ->
            table.jewelleryItems.any { it.id == jewellery.id }
        }?.mouldId
        BarType.SILVER -> SilverJewelleryTable.ID_TO_TABLE[jewellery.id]?.mouldId
        else -> null
    }

    override fun executeIf(start: Boolean): Boolean =
        when {
            !ClientPacketValidator.reaches(mob, furnace, InteractionPolicy.STANDARD_SIZE) -> false
            requiredMould == null -> false
            perfectGold && (barType != BarType.GOLD || perfectOutput == null || !FamilyCrestQuest.canWorkPerfectGold(mob)) -> {
                mob.sendMessage("Use perfect gold for Avan's ruby ring and necklace.")
                false
            }
            mob.crafting.level < jewellery.level -> {
                mob.sendMessage("You need a Crafting level of ${jewellery.level} to make this.")
                false
            }

            !mob.inventory.contains(requiredMould) -> {
                mob.sendMessage("You need ${addArticle(requiredMould)} to make this.")
                false
            }

            start && RandomEvents.offerProduction(mob, remove()) -> false
            else -> true
        }

    override fun execute() {
        mob.playSound(Sound.FURNACE)
        mob.animation(Animations.SMELT)
        mob.crafting.addExperience(jewellery.xp)
    }

    override fun add(): List<Item> = listOf(if (perfectGold) Item(checkNotNull(perfectOutput)) else jewellery.item)

    override fun remove(): List<Item> {
        val items = ArrayList<Item>()
        items += Item(if (perfectGold) FamilyCrestQuest.PERFECT_BAR else barType.id)
        jewellery.requiredItem?.let(items::add)
        return items
    }
}
