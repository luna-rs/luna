package game.content.monkeyMadness

import api.predef.ext.*
import game.item.greegree.Greegree
import game.item.greegree.GreegreeController
import game.player.Jingles
import game.player.Sound
import game.skill.magic.teleportSpells.TeleportAction
import io.luna.game.action.impl.LockedAction
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.event.impl.ControllableEvent
import io.luna.game.model.Position
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.overlay.WalkableInterface
import io.luna.net.msg.out.CameraTargetMessageWriter
import io.luna.net.msg.out.ResetCameraMessageWriter
import io.luna.net.msg.out.WidgetAnimationMessageWriter
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The quest's screen fades, title cards, timed scenes and its three "meanwhile" cutscenes.
 *
 * @author TheLining
 */
internal object MmScenes {
    const val FADE_OUT = 1377
    const val FADE_IN = 1378
    private const val FADE_OVERLAY = 11124
    private const val FADE_MODEL = 11125
    private const val FADE_ITEM = 4032
    private const val CARD = 11104
    private const val CARD_TITLE = 11114
    private const val CARD_FIRST_LINE = 11117
    private const val CARD_SECOND_LINE = 11118
    private val CARD_LINES = 11112..11123
    private const val LOGOUT_BUTTON = 2458
    private const val SUSPICIOUS = 308
    private const val WHITE = 0xffffff

    fun fade(player: Player, animation: Int) {
        player.queue(WidgetAnimationMessageWriter(FADE_MODEL, -1))
        player.overlays.open(WalkableInterface(FADE_OVERLAY))
        player.queue(WidgetItemModelMessageWriter(FADE_MODEL, 1000, FADE_ITEM))
        player.queue(WidgetAnimationMessageWriter(FADE_MODEL, animation))
    }

    fun clearFade(player: Player) {
        if (player.overlays.getOverlay(WalkableInterface::class.java)?.id == FADE_OVERLAY) {
            player.overlays.closeWalkable()
        }
    }

    /**
     * Steps run at set ticks under one lock. A player who leaves the game part way is saved at [safe].
     *
     * @author TheLining
     */
    private class Timeline(player: Player, private val safe: Position?,
                           private val steps: Map<Int, (Player) -> Unit>) : LockedAction(player) {
        private val last = steps.keys.max()

        override fun onLock() {
            mob.walking.clear()
        }

        override fun run(): Boolean {
            steps[executions]?.invoke(mob)
            return executions >= last
        }

        override fun getPersistencePosition(): Position = safe ?: mob.position
    }

    fun timeline(player: Player, safe: Position? = null, vararg steps: Pair<Int, (Player) -> Unit>) {
        player.submitAction(Timeline(player, safe, steps.toMap()))
    }

    /**
     * Fades the screen out, moves [player] to [destination] and fades back in. [arrive] runs with the move, [after]
     * once the screen is clear.
     */
    fun fadeTravel(player: Player, destination: Position, out: Int = 4, back: Int = 4,
                   start: (Player) -> Unit = {}, arrive: (Player) -> Unit = {}, after: (Player) -> Unit = {}) {
        player.overlays.closeWindows()
        timeline(player, destination,
            0 to { it: Player -> start(it); fade(it, FADE_OUT) },
            out to { it: Player -> it.move(destination); arrive(it); fade(it, FADE_IN) },
            out + back to { it: Player -> clearFade(it); after(it) })
    }

    /**
     * A black card with a heading and up to two lines under it.
     *
     * @author TheLining
     */
    private class Card(private val title: String, private val first: String, private val second: String) :
        StandardInterface(CARD) {
        override fun onOpen(plr: Player) {
            for (id in CARD_LINES) plr.sendText("", id)
            for (id in listOf(CARD_TITLE, CARD_FIRST_LINE, CARD_SECOND_LINE)) {
                plr.queue(WidgetColourMessageWriter(id, WHITE))
            }
            plr.sendText(title, CARD_TITLE)
            plr.sendText(first, CARD_FIRST_LINE)
            plr.sendText(second, CARD_SECOND_LINE)
        }
    }

    fun card(player: Player, title: String = "", first: String = "", second: String = "") {
        player.overlays.open(Card(title, first, second))
    }

    internal fun isChapterCard(player: Player) = player.overlays.has(Card::class.java) && !isWatching(player)

    internal fun isWatching(player: Player) = player.controllers.primary is SceneController

    private fun hero(player: Player) = if (player.appearance.isMale) "hero" else "heroine"

    private fun self(player: Player) = if (player.appearance.isMale) "himself" else "herself"

    fun chapter(player: Player, number: Int) {
        player.playJingle(Jingles.NEW_CHAPTER)
        player.playSound(Sound.OOKS)
        val (first, second) = when (number) {
            1 -> "In which our ${hero(player)} finds ${self(player)} drawn back into" to
                "Glough's web of deception and deceit."
            2 -> "In which our ${hero(player)} finds ${self(player)} engaging in" to
                "severe quantities of monkey business."
            3 -> "In which our ${hero(player)} finds ${self(player)} contending" to "with life as a monkey."
            else -> "The Final Battle" to ""
        }
        card(player, "Monkey Madness: Chapter $number", first, second)
    }

    /**
     * One of the scenes the player is shown from elsewhere.
     *
     * @param caption The card shown as the screen goes dark.
     * @param viewer Where the watching player stands, out of shot.
     * @param landing Where the player is put afterwards, or `null` for where they came from.
     * @param script The conversation.
     * @param finish The progress the scene earns. It also runs for a player who leaves part way.
     * @param after Runs once the player has the screen back.
     * @author TheLining
     */
    class Scene(val caption: String, val viewer: Position, val camera: Position, val cameraHeight: Int,
                val focus: Position, val focusHeight: Int, val landing: Position?,
                val script: (DialogueQueueBuilder, Player) -> DialogueQueueBuilder,
                val finish: (Player) -> Unit, val after: (Player) -> Unit)

    /**
     * Holds a player through a [Scene]: they can only read on, or log out.
     *
     * @author TheLining
     */
    private class SceneController(player: Player, private val scene: Scene, private val home: Position) :
        PlayerController(player) {
        private var ticks = 0
        private var ending = -1
        private var finished = false

        override fun register() {
            player.walking.clear()
            player.overlays.closeWindows()
            player.playJingle(Jingles.MEANWHILE)
            card(player, first = scene.caption)
            fade(player, FADE_OUT)
        }

        override fun process() {
            val tick = ticks++
            when {
                !player.isAlive -> leave()
                tick == 4 -> {
                    player.overlays.closeWindows()
                    player.move(scene.viewer)
                    player.queue(CameraTargetMessageWriter(scene.camera, scene.cameraHeight, 232, 232, false))
                    player.queue(CameraTargetMessageWriter(scene.focus, scene.focusHeight, 232, 232, true))
                    player.music.unlock(SUSPICIOUS)
                    player.music.play(SUSPICIOUS)
                    fade(player, FADE_IN)
                }
                tick == 6 -> scene.script(player.newDialogue(), player).then { end() }.open()
                ending < 0 && tick > 6 && !player.overlays.has(DialogueInterface::class.java) -> end()
                ending >= 0 && tick == ending + 4 -> {
                    player.queue(ResetCameraMessageWriter())
                    player.move(home)
                    complete()
                    fade(player, FADE_IN)
                }
                ending >= 0 && tick == ending + 8 -> leave()
            }
        }

        private fun end() {
            if (ending >= 0) return
            ending = ticks
            player.overlays.closeWindows()
            fade(player, FADE_OUT)
        }

        private fun complete() {
            if (finished) return
            finished = true
            scene.finish(player)
        }

        private fun leave() {
            complete()
            clearFade(player)
            player.queue(ResetCameraMessageWriter())
            player.music.updatePosition()
            player.controllers.unregister()
            // A monkey keeps its greegree's rules once the scene lets go of it.
            Greegree.held(player)?.takeIf { Greegree.worksAt(player.position) }?.transform(player)
            scene.after(player)
        }

        override fun event(event: ControllableEvent): Boolean = event is ButtonClickEvent && event.id == LOGOUT_BUTTON

        override fun teleport(action: TeleportAction): Boolean = false

        override fun combat(victim: Mob): Boolean = false

        override fun getPersistencePosition(): Position = home

        override fun beforeLogout() = complete()
    }

    /**
     * Shows [scene] to [player], unless something else already holds them.
     */
    fun play(player: Player, scene: Scene): Boolean {
        val primary = player.controllers.primary.javaClass
        if (!player.isAlive || player.isLocked || player.combat.inCombat() ||
            (primary != PlayerController::class.java && primary != GreegreeController::class.java)) return false
        player.controllers.register(SceneController(player, scene, scene.landing ?: player.position))
        return true
    }
}
