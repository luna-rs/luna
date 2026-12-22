package game.skill.prayer.offerbone

import api.predef.*
import game.skill.prayer.Bone

/**
 * Lets every supported bone type be used on the Wilderness chaos altar. Other altars sharing its id refuse them.
 *
 * @author cbartram
 */
Bone.ID_TO_BONE.forEach { (id, bone) ->
    useItem(id).onObject(OfferBoneAction.ALTAR) {
        if (gameObject.position == OfferBoneAction.ALTAR_POSITION) {
            plr.submitAction(OfferBoneAction(plr, bone))
        } else {
            plr.sendMessage("Nothing interesting happens.")
        }
    }
}
