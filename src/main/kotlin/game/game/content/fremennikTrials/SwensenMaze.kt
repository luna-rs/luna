package game.content.fremennikTrials

import game.content.fremennikTrials.FremennikTrials.Trial
import io.luna.game.model.Position
import io.luna.game.model.mob.Player

/**
 * Swensen's maze keeps its normal ladder access. Reaching the far ladder during the trial earns the vote.
 *
 * @author lare96
 */
object SwensenMaze {
    const val SWENSEN = 1283
    const val DOWN = 4158
    const val EXIT = 4160
    const val ESCAPE = 4161
    const val CHALLENGE = "Ask about the Navigator's trial"
    const val ACCEPT = "Yes, I'll try your maze."

    val retreat = Position(2647, 3658)
    val exitLadder = Position(2665, 10037)
    val entranceLadder = Position(2644, 3657)

    // Portal positions and exits are in the maze's revision-377 map square, 41,156.
    val route = listOf(
        Position(2631, 10002), Position(2639, 10015), Position(2656, 10004), Position(2665, 10018),
        Position(2630, 10023), Position(2656, 10037), Position(2666, 10029)
    )
    val arrivals = listOf(
        Position(2642, 10017), Position(2651, 10004), Position(2667, 10015), Position(2630, 10028),
        Position(2653, 10035), Position(2668, 10026), Position(2665, 10038)
    )
    private val wrongArrivals = listOf(
        Position(2632, 10037), Position(2642, 10037), Position(2631, 10017), Position(2631, 10013),
        Position(2655, 10015), Position(2662, 10004), Position(2631, 10003), Position(2644, 10039),
        Position(2628, 10037), Position(2653, 10017), Position(2656, 10026), Position(2666, 10004),
        Position(2628, 10037), Position(2642, 10028), Position(2652, 10026), Position(2642, 10024),
        Position(2640, 10005), Position(2629, 10015), Position(2644, 10005), Position(2651, 10015)
    )

    fun takePortal(player: Player, id: Int) {
        val arrival = if (id == 4157) wrongArrivals.random() else arrivals[id - 4150]
        player.walking.clear()
        player.move(arrival)
    }

    fun offer(player: Player) {
        val dialogue = player.newDialogue()
        when (FremennikTrials.trialStage(player, Trial.SWENSEN)) {
            0 -> dialogue.npc(SWENSEN, "A Fremennik must be able to find the way home.",
                "Reach the far side of my maze and you will have my vote.")
                .options(ACCEPT, {
                    if (FremennikTrials.advanceTrial(it, Trial.SWENSEN, 0, 1)) {
                        it.newDialogue().npc(SWENSEN, "The ladder is here in my house.",
                            "I'll be impressed if you can find your way through.").open()
                    }
                }, "No, thank you.", { it.overlays.closeWindows() })
            1 -> dialogue.npc(SWENSEN, "It's my maze or nothing, outerlander.",
                "A good navigator always remembers the important names.")
            else -> dialogue.npc(SWENSEN, "You have my vote, outerlander.")
        }
        dialogue.open()
    }

    fun climbedOut(player: Player) {
        if (FremennikTrials.advanceTrial(player, Trial.SWENSEN, 1, Trial.SWENSEN.passed)) {
            player.newDialogue().npc(SWENSEN, "You found your way through my maze!",
                "You can count on my vote at the council.").open()
        }
    }
}
