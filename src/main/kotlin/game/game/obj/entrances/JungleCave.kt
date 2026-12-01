package game.obj.entrances

import io.luna.game.model.Position
import io.luna.game.model.mob.Player

/**
 * The northern Karamja cavern and its passage to the surface.
 *
 * @author lare96
 */
object JungleCave {
    const val ENTRANCE = 2584
    const val EXIT = 2585
    const val ENTER_CHOICE = "Yes, I'll enter the cave."
    const val FOUND_ENTRANCE = "You search the rocks... You find an entrance into some caves."
    const val DESCENT = "You decide to enter the caves. You climb down several steep rock faces into the cavern below."
    const val ASCENT = "You attempt to climb the rocks back out."

    val entrancePosition = Position(2824, 3118)
    val exitPosition = Position(2830, 9522)
    val below = Position(2830, 9520)
    val above = Position(2823, 3120)

    fun enter(player: Player) {
        player.newDialogue().text(FOUND_ENTRANCE)
            .options(ENTER_CHOICE, {
                it.newDialogue().text(DESCENT).then { p -> p.move(below) }.open()
            }, "No thanks, I'll give it a miss.", {
                it.newDialogue().text("You decide to stay where you are!").open()
            }).title("Would you like to enter the caves?").open()
    }

    fun leave(player: Player) {
        player.newDialogue().text(ASCENT).then { it.move(above) }.open()
    }
}
