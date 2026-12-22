package game.skill.farming.calquat

import game.skill.farming.Farming
import game.skill.farming.patch.PatchLocation

/**
 * Data for the calquat patch north of Tai Bwo Wannai. It is drawn from the last six bits of
 * [Farming.SPIRIT_TREE_PATCH_VARP] (varbit 726), which it shares with the spirit tree patches.
 *
 * @author cbartram
 */
enum class CalquatPatchLocation(override val objectId: Int, override val shifts: Int) : PatchLocation {
    TAI_BWO_WANNAI(7807, 24);

    override val varpId = Farming.SPIRIT_TREE_PATCH_VARP

    override val key = "calquat_${name.lowercase()}"

    override fun createPatch() = CalquatPatch(this)
}
