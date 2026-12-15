package game.obj.doors

import api.predef.*

useItem(AntiSantaGates.FACTORY_KEY).onObject(AntiSantaGates.CLOSED_GATE) {
    AntiSantaGates.unlock(plr, gameObject, AntiSantaGates.FACTORY_KEY)
}

useItem(AntiSantaGates.PRESENT_ROOM_KEY).onObject(AntiSantaGates.CLOSED_GATE) {
    AntiSantaGates.unlock(plr, gameObject, AntiSantaGates.PRESENT_ROOM_KEY)
}
