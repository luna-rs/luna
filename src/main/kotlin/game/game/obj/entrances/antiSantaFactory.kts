package game.obj.entrances

import api.predef.*
import game.content.christmasCrisis.ChristmasFactory
import game.content.christmasCrisis.ChristmasFactorySearch
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.ObjectClickEvent.ObjectFirstClickEvent
import io.luna.game.model.Position

object1(14978) {
    if (gameObject.position == ChristmasFactory.cellarTable) {
        ChristmasFactory.enter(plr, gameObject.position)
    }
}

pipelines.get(ObjectFirstClickEvent::class.java).wrapInteractions(ChristmasFactorySearch::wrapSearch)

val factoryGearbox = Position(3760, 4449)

on(LoginEvent::class) {
    if (!ChristmasFactory.isQuestFactory(plr)) ChristmasFactory.sendPublicPower(plr)
}

object1(14990) {
    if (ChristmasFactory.realTile(plr, gameObject.position) == factoryGearbox) {
        ChristmasFactory.togglePower(plr)
    }
}
