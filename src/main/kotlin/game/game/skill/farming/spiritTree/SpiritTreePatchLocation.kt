package game.skill.farming.spiritTree

import game.skill.farming.Farming
import game.skill.farming.patch.PatchLocation
import io.luna.game.model.Position

/**
 * Data for spirit tree patches. Every patch is drawn from six bits of [Farming.SPIRIT_TREE_PATCH_VARP] (varbits 720, 722
 * and 724).
 *
 * @property landing Where players arrive who travel to the tree grown here.
 * @property option What spirit trees call this place.
 * @author cbartram
 */
enum class SpiritTreePatchLocation(override val objectId: Int,
                                   override val shifts: Int,
                                   val landing: Position,
                                   val option: String) : PatchLocation {
    PORT_SARIM(8338, 0, Position(3058, 3257), "Port Sarim."),
    ETCETERIA(8382, 8, Position(2611, 3857), "Etceteria."),
    BRIMHAVEN(8383, 16, Position(2800, 3202), "Brimhaven.");

    override val varpId = Farming.SPIRIT_TREE_PATCH_VARP

    override val key = "spirit_tree_${name.lowercase()}"

    override fun createPatch() = SpiritTreePatch(this)
}
