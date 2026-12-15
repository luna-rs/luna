package game.content.seasonalEvents

import api.predef.*

useItem(ChristmasCracker.ID).onPlayer {
    ChristmasCracker.pull(plr, targetPlr, usedItemIndex)
}
