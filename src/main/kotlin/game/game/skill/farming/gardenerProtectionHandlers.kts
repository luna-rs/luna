package game.skill.farming

import api.predef.*

GardenerProtection.locationsByGardener.keys.forEach { id ->
    npc1(id) { GardenerProtection.talk(plr, targetNpc) }
}
