package game.content.lostTribe

import game.content.lostTribe.LostTribe as Quest
import game.obj.entrances.Entrance
import game.obj.entrances.Entrances
import game.skill.firemaking.lightSource.LightSource
import game.skill.mining.Pickaxe
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation

/**
 * Handles the two breaches, unsafe passages and the guides at either end of the mine.
 *
 * @author lare96
 */
object TribeCaves {
    val cellar = Position(3219, 9618)
    val mouth = Position(3222, 9618)
    val mine = Position(3319, 9615)
    val guide = Position(3231, 9610)
    val brooch = Position(3230, 9609)
    private val traps = setOf(
        Position(3241, 9614), Position(3257, 9616), Position(3258, 9633), Position(3244, 9635),
        Position(3233, 9626), Position(3249, 9646), Position(3260, 9638), Position(3273, 9641),
        Position(3275, 9631), Position(3287, 9631), Position(3302, 9618)
    )

    fun dig(p: Player, tool: Int, shortcut: Boolean) {
        val pick = Pickaxe.ID_TO_PICKAXE[tool] ?: return
        val stage = Quest.stage(p)
        when {
            shortcut && p.y < 9602 -> p.sendMessage("I can only clear this from the mine side.")
            stage < Quest.RUBBLE -> p.sendMessage("I need the Duke's permission to dig here.")
            if (shortcut) Quest.flag(p, Quest.SHORTCUT) else stage >= Quest.TUNNEL ->
                p.sendMessage("The passage is already open.")
            !p.inventory.contains(tool) || p.skill(Skill.MINING).level < maxOf(17, pick.level) ->
                p.sendMessage("You need 17 Mining and a pickaxe you can use.")
            else -> {
                p.animation(pick.animation)
                Entrances.sequence(p, null, {
                    if (p.isAlive && p.inventory.contains(tool) && Quest.stage(p) == stage) {
                        if (shortcut) Quest.mark(p, Quest.SHORTCUT) else Quest.advance(p, Quest.RUBBLE)
                        p.sendMessage("You chip away the last rocks, leaving a narrow opening.")
                    }
                })
            }
        }
    }

    fun squeeze(p: Player) {
        when {
            Quest.stage(p) < Quest.TUNNEL -> p.sendMessage("I need a pickaxe to clear the rubble first.")
            p.skill(Skill.AGILITY).level < 13 -> p.sendMessage("You need 13 Agility to squeeze through.")
            p.x >= 3221 -> Entrances.travel(p, cellar, "You squeeze back into the cellar.", 2)
            LightSource.brightness(p) == 0 -> p.sendMessage("It's pitch black through there. I should light a lamp.")
            else -> Entrances.travel(p, mouth, "You squeeze through the opening.", 2)
        }
    }

    fun swamp(p: Player) {
        if (Quest.flag(p, Quest.SHORTCUT)) Entrances.use(p, Entrance.LOST_TRIBE_TUNNEL)
        else p.sendMessage("The passage is blocked. Try a pickaxe from the mine side.")
    }

    fun guide(p: Player, id: Int) {
        val toMine = id == 2086
        if (!p.position.isWithinDistance(if (toMine) guide else mine, 8)) return
        if (Quest.stage(p) < Quest.THEFT) return
        if (LightSource.brightness(p) == 0) {
            p.sendMessage("You'll need a light for the journey.")
            return
        }
        Entrances.travel(p, if (toMine) mine.translate(-1, 0) else guide.translate(1, 0),
            "You follow the cave goblin through the winding passages.", 4)
    }

    fun safe(tile: Position) = tile !in traps

    fun trap(p: Player) {
        if (p.position !in traps || p.isLocked || !p.isAlive) return
        p.walking.clear()
        p.animation(Animation(1950))
        LightSource.extinguish(p) { it.naked }
        Entrances.travel(p, Position(3159, 9546), "The floor collapses! You fall into the swamp caves.", 2)
    }
}
