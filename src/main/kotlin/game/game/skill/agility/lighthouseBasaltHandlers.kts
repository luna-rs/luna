package game.skill.agility

import api.predef.*
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType

val basaltApproach = InteractionPolicy(InteractionType.DISTANCE, AgilityApproach.RADIUS)
for (id in LighthouseBasalt.ids) {
    object1(id, { _, _ -> basaltApproach }) { LighthouseBasalt.cross(plr, gameObject) }
}
