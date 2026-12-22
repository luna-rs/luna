package game.obj.crossings

import api.predef.*

for (crossing in AreaCrossing.values()) {
    for (id in crossing.ids) {
        when (crossing.option) {
            1 -> object1(id, { _, _ -> crossing.policy }) { crossing.use(plr, gameObject) }
            4 -> object4(id, { _, _ -> crossing.policy }) { crossing.use(plr, gameObject) }
            else -> throw IllegalStateException("$crossing has no handler for option ${crossing.option}.")
        }
    }
}

for (id in AreaCrossing.UNKAH_PASSES.ids) {
    object2(id, { _, _ -> AreaCrossing.UNKAH_PASSES.policy }) {
        plr.newDialogue()
            .text("The Desert is a VERY Dangerous place. Do not enter if",
                  "you are scared of dying. Beware of high temperatures,", "sand storms, robbers, and slavers.")
            .open()
    }
}

object1(MeiyerditchBoat.BURGH_BOAT) { MeiyerditchBoat.toMeiyerditch(plr) }

for (boat in listOf(17955, 17961)) {
    object1(ImportedObjects.number(boat), { _, _ -> MeiyerditchBoat.POLICY }) { MeiyerditchBoat.toBurgh(plr) }
}
