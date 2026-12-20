package game.skill.agility

import api.predef.*

object1(MortMyreBridge.TREE) { MortMyreBridge.cross(plr, gameObject) }
object2(MortMyreBridge.TREE) { MortMyreBridge.climbDown(plr, gameObject) }

// Repair the rungs during the quest using the same traversal as the ordinary crossing.
useItem(game.content.myreque.MyrequeQuest.PLANK).onObject(MortMyreBridge.TREE) {
    MortMyreBridge.cross(plr, gameObject, repair = true)
}
