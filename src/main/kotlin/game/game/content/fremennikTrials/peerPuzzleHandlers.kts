package game.content.fremennikTrials

import api.predef.*

for (id in PeerPuzzle.FIRST_ARROW..PeerPuzzle.LAST_ARROW) button(id) { PeerPuzzle.turn(plr, id) }
button(PeerPuzzle.SUBMIT) { PeerPuzzle.submit(plr) }

object1(PeerPuzzle.CHEST) { PeerPuzzle.inspectChest(plr) }
object1(PeerPuzzle.MURAL) { PeerPuzzle.inspectMural(plr) }
object1(PeerPuzzle.LOCKED_CHEST) { PeerPuzzle.changeContainer(plr, gameObject, PeerPuzzle.OPEN_CHEST) }
object1(PeerPuzzle.OPEN_CHEST) { PeerPuzzle.changeContainer(plr, gameObject, PeerPuzzle.LOCKED_CHEST) }
object2(PeerPuzzle.OPEN_CHEST) { PeerPuzzle.find(plr, PeerPuzzle.EMPTY_JUG, 3729..3733) }
object1(PeerPuzzle.CLOSED_CUPBOARD) { PeerPuzzle.changeContainer(plr, gameObject, PeerPuzzle.OPEN_CUPBOARD) }
object1(PeerPuzzle.OPEN_CUPBOARD) { PeerPuzzle.changeContainer(plr, gameObject, PeerPuzzle.CLOSED_CUPBOARD) }
object2(PeerPuzzle.OPEN_CUPBOARD) { PeerPuzzle.find(plr, PeerPuzzle.EMPTY_BUCKET, 3722..3728) }

val sceneryProps = mapOf(4171 to PeerPuzzle.RED_HERRING, 4185 to 3720, 4186 to 3721, 4183 to 3718,
    4184 to 3719, 4181 to PeerPuzzle.RED_DISK, 4182 to PeerPuzzle.WOODEN_DISK)
for ((id, item) in sceneryProps) {
    object1(id) { PeerPuzzle.find(plr, item) }
}

val waterContainers = (3722..3728).toList() + (3729..3733).toList()
for (obj in listOf(PeerPuzzle.TAP, PeerPuzzle.DRAIN, PeerPuzzle.FROZEN_TABLE, PeerPuzzle.RANGE, PeerPuzzle.CHEST)) {
    for (item in waterContainers + listOf(PeerPuzzle.VASE, PeerPuzzle.VASE_WATER, 3736,
        PeerPuzzle.SEALED_WATER, PeerPuzzle.RED_HERRING, PeerPuzzle.FROZEN_KEY)) {
        useItem(item).onObject(obj) { PeerPuzzle.useOnObject(plr, item, usedItemIndex, obj) }
    }
}
useItem(PeerPuzzle.RED_DISK).onObject(PeerPuzzle.MURAL) {
    PeerPuzzle.useOnObject(plr, PeerPuzzle.RED_DISK, usedItemIndex, PeerPuzzle.MURAL)
}

fun match(used: Int, target: Int) {
    useItem(used).onItem(target) { PeerPuzzle.combine(plr, used, usedItemIndex, target, targetItemIndex) }
}

for (bucket in 3722..3727) {
    for (jug in 3729..3732) {
        match(bucket, jug)
        match(jug, bucket)
    }
}
for ((one, two) in listOf(PeerPuzzle.VASE to PeerPuzzle.LID, PeerPuzzle.VASE_WATER to PeerPuzzle.LID,
    PeerPuzzle.WOODEN_DISK to PeerPuzzle.RED_GOOP)) {
    match(one, two)
    match(two, one)
}
