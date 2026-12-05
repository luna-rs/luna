package game.content.undergroundPass

import api.predef.*
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType

object1(PassObstacles.ROCKSLIDE) { PassObstacles.climbRockslide(plr, gameObject) }
object1(PassObstacles.SWAMP) { PassObstacles.crossSwamp(plr) }
object1(PassObstacles.PILE_OF_ROCKS) { PassObstacles.climbPileOfRocks(plr) }
object1(PassObstacles.WELL) { PassObstacles.climbDownWell(plr) }
object1(PassObstacles.WELL_ROCKPILE) { PassObstacles.climbOutOfWell(plr) }
object1(PassObstacles.TUNNEL_RIGHT) { PassObstacles.passTunnel(plr, gameObject) }
object1(PassObstacles.TUNNEL_LEFT) { PassObstacles.passTunnel(plr, gameObject) }
object1(PassObstacles.GRATED_PIPE) { PassObstacles.squeezeThroughGratedPipe(plr, gameObject) }
object1(PassObstacles.GRILLED_PIPE) {
    plr.sendMessage("The other end of the pipe is blocked by a grill.")
    plr.sendMessage("You cannot open the grill from this side.")
}
object1(PassObstacles.CAVE_PIPE, { _, _ -> PassObstacles.NEARBY }) {
    PassObstacles.squeezeThroughCavePipe(plr, gameObject)
}
object1(PassObstacles.LEDGE, { _, _ -> PassObstacles.NEARBY }) { PassObstacles.crossLedge(plr) }
object1(PassObstacles.STONE_BRIDGE) { PassObstacles.crossStoneBridge(plr, gameObject) }
object1(PassObstacles.BRIDGE) { PassObstacles.crossBrokenBridge(plr, gameObject) }
object1(PassObstacles.BRIDGE_2) { PassObstacles.crossBrokenBridge(plr, gameObject) }
object1(PassObstacles.MUD_CAVE) { PassObstacles.enterMudCave(plr) }
useItem(UndergroundPass.SPADE).onObject(PassObstacles.MUD) { PassObstacles.digMud(plr, gameObject) }
for (orb in PassObstacles.ORBS) {
    useItem(orb).onObject(PassObstacles.WELL) { PassObstacles.orbOnWell(plr) }
}

object1(PassBridge.GUIDE_ROPE, { _, _ -> PassBridge.IN_RANGE }) { PassBridge.fireAtRope(plr, gameObject) }
object1(PassBridge.LEVER) { PassBridge.pullLever(plr, gameObject) }
object1(PassBridge.ROPE_SWING, { _, _ -> PassObstacles.NEARBY }) { PassBridge.swingBack(plr, gameObject) }
for (rock in listOf(PassBridge.ROPE_ROCK, PassBridge.ROPE_ROCK_END)) {
    useItem(UndergroundPass.ROPE).onObject(rock, { _, _ -> PassObstacles.NEARBY }) { PassBridge.swingFromRock(plr) }
}
npc1(PassBridge.KOFTIK) { PassBridge.talkToKoftik(plr) }
for (arrow in PassBridge.ARROWS.keys) {
    useItem(UndergroundPass.DAMP_CLOTH).onItem(arrow) { PassBridge.wrapArrow(plr, arrow) }
}
for (arrow in PassBridge.LIT.keys) {
    useItem(arrow).onObject(PassBridge.FIRE) { PassBridge.lightArrow(plr, arrow) }
}

object1(PassTraps.PORTCULLIS_LEVER) { PassTraps.pullPortcullisLever(plr, gameObject) }
object1(PassTraps.HAND_HOLDS, { _, _ -> PassObstacles.NEARBY }) { PassTraps.climbOutOfPit(plr) }
object1(PassTraps.SPEARS) { PassTraps.searchSpears(plr, gameObject) }
object1(PassTraps.FLAT_ROCK) { PassTraps.searchFlatRock(plr) }
useItem(UndergroundPass.PLANK).onObject(PassTraps.FLAT_ROCK) { PassTraps.plankFlatRock(plr, gameObject) }
object1(PassTraps.LOG_TRAP_ROCK, { _, _ -> InteractionPolicy(InteractionType.DISTANCE, 1) }) {
    PassTraps.searchLogTrap(plr)
}
object3(PassTraps.ORB) { PassTraps.swingLog(plr) }

object1(PassScenery.CAGE_DOOR) { PassScenery.pickLock(plr, gameObject) }
object1(PassScenery.LOCKED_CAGE_DOOR) { PassScenery.pickLock(plr, gameObject) }
object2(PassScenery.CAGE_DOOR) { PassScenery.searchBars(plr) }
object2(PassScenery.LOCKED_CAGE_DOOR) { PassScenery.searchBars(plr) }
object2(PassScenery.UNICORN_CAGE) { PassScenery.searchUnicornCage(plr) }
object1(PassScenery.SMASHED_CAGE) { PassScenery.searchSmashedCage(plr) }
object1(PassScenery.FOOD_CRATE) { PassScenery.searchFoodCrate(plr) }
object1(PassScenery.WELL_OF_BLOOD) { PassScenery.searchWellOfBlood(plr) }
object1(PassScenery.SOULLESS_CAGE) { PassScenery.searchSoullessCage(plr, gameObject.id) }
object1(PassScenery.SOULLESS_CAGE_2) { PassScenery.searchSoullessCage(plr, gameObject.id) }
object1(PassScenery.TOMB_LEFT) { PassScenery.searchTomb(plr) }
object1(PassScenery.TOMB_RIGHT) { PassScenery.searchTomb(plr) }
object1(PassScenery.SEALED_CHEST) { PassScenery.openSealedChest(plr) }
object1(PassScenery.LAST_EXIT) { PassScenery.leaveWithKoftik(plr) }
for (tablet in PassScenery.TABLETS.keys) {
    object1(tablet) { PassScenery.readTablet(plr, gameObject) }
}
npc1(PassScenery.BOULDER) { PassScenery.talkToBoulder(plr) }
npc1(PassScenery.KOFTIK_AT_GRID) { PassScenery.talkToKoftikAtGrid(plr) }
npc1(PassScenery.KOFTIK_AT_EXIT) { PassScenery.leaveWithKoftik(plr) }
