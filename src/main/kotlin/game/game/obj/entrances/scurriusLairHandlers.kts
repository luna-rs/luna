package game.obj.entrances

import api.predef.*
import api.predef.ext.*

for (id in ScurriusLair.bars()) {
    object1(id) { ScurriusLair.enter(plr) }
    // TODO Give players a lair of their own once Scurrius is added.
    object2(id) { plr.sendMessage("There is no private lair yet. Climb through to the shared one instead.") }
    object3(id) { ScurriusLair.peek(plr) }
}

for (id in ScurriusLair.water()) {
    object1(id) { ScurriusLair.leave(plr) }
    object2(id) { ScurriusLair.leave(plr) }
}
