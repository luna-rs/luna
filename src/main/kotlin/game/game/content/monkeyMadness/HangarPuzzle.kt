package game.content.monkeyMadness

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.*
import game.content.monkeyMadness.MonkeyMadness as Mm
import game.player.Sound
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.CameraShakeMessageWriter
import io.luna.net.msg.out.CameraTargetMessageWriter
import io.luna.net.msg.out.ResetCameraMessageWriter
import io.luna.net.msg.out.WidgetItemsMessageWriter
import kotlin.math.abs
import kotlin.random.Random

/**
 * The hangar's reinitialisation panel: a five-by-five sliding puzzle that powers the military gliders once it is
 * in order. It is shuffled through legal moves, so it can always be solved.
 *
 * @author TheLining
 */
object HangarPuzzle {
    const val PANEL = 4871
    const val CRATE = 4746
    const val GRID = 11130
    private const val INTERFACE = 11126
    private const val GLIDER = 4866
    private const val UNFOLD = 1410
    private const val SHUFFLE_MOVES = 255
    private val solved = (1..24).toList() + 0
    private val unpowered = Position(2393, 9892)
    private val showroom = Position(2585, 4516)
    private val powered = Position(2649, 4507)
    private val gliders = listOf(Position(2576, 4510), Position(2576, 4514), Position(2576, 4518),
        Position(2576, 4526))

    private var Player.reinitTiles by Attr.string().persist("mm_reinit_tiles")

    /**
     * The live panel, so packets from any other grid can't move its buttons.
     *
     * @author TheLining
     */
    class PanelInterface : StandardInterface(INTERFACE)

    /**
     * The spare controls from the crate, which only show the finished order.
     *
     * @author TheLining
     */
    private class SpareInterface : StandardInterface(INTERFACE)

    internal fun button(number: Int) = 3902 + number * 2

    private fun spare(number: Int) = 3950 + number * 2

    fun inUnpoweredHangar(position: Position) = position.x in 2368..2431 && position.y in 9856..9919

    private fun adjacent(a: Int, b: Int) = a in 0..24 && b in 0..24 && abs(a / 5 - b / 5) + abs(a % 5 - b % 5) == 1

    private fun shuffled(moves: Int): List<Int> {
        val tiles = solved.toMutableList()
        var blank = 24
        repeat(moves) {
            val next = (0..24).filter { adjacent(it, blank) }.random(Random)
            tiles[blank] = tiles[next]
            tiles[next] = 0
            blank = next
        }
        return tiles
    }

    internal fun tiles(player: Player): List<Int>? {
        val tiles = player.reinitTiles.split(',').map { it.toIntOrNull() ?: return null }
        return tiles.takeIf { it.size == 25 && it.toSet() == solved.toSet() }
    }

    private fun display(player: Player, tiles: List<Int>) {
        player.queue(WidgetItemsMessageWriter(GRID, tiles.map { if (it == 0) null else Item(button(it)) }.toTypedArray()))
    }

    /**
     * The control panel by the hangar wall.
     */
    fun panel(player: Player) {
        val daero = Mm.daero[player]
        when {
            daero > Mm.DAERO_REINIT -> player.talk { text("You have already completed reinitialisation.") }
            daero < Mm.DAERO_REINIT -> player.talk { text("You do not know what you are doing.") }
            else -> {
                // Glough's price buys a panel one move from finished.
                if (Mm.puzzleSolved.on(player)) player.reinitTiles = shuffled(1).joinToString(",")
                else if (tiles(player) == null) player.reinitTiles = shuffled(SHUFFLE_MOVES).joinToString(",")
                player.overlays.open(PanelInterface())
                display(player, tiles(player) ?: return)
            }
        }
    }

    fun validClick(player: Player, index: Int, itemId: Int): Boolean {
        if (!player.isAlive || player.isLocked || Mm.daero[player] != Mm.DAERO_REINIT ||
            !player.overlays.has(PanelInterface::class.java)) return false
        val tiles = tiles(player) ?: return false
        return index in tiles.indices && tiles[index] != 0 && itemId == button(tiles[index])
    }

    fun move(player: Player, index: Int, itemId: Int) {
        if (!validClick(player, index, itemId)) return
        val tiles = tiles(player)!!.toMutableList()
        val blank = tiles.indexOf(0)
        if (!adjacent(index, blank)) return
        tiles[blank] = tiles[index]
        tiles[index] = 0
        player.reinitTiles = tiles.joinToString(",")
        player.playSound(Sound.SLIDE_PUZZLE)
        display(player, tiles)
        if (tiles == solved) finish(player)
    }

    private fun finish(player: Player) {
        player.overlays.closeWindows()
        player.sendMessage("As you slide the final piece into place you begin to hear a low rumbling")
        player.sendMessage("sound...")
        player.queue(CameraShakeMessageWriter(0, 10, 0, 0))
        Mm.puzzleSolved.mark(player)
        player.world.scheduleOnce(3) { reveal(player) }
    }

    /**
     * The gliders unfold in front of the player, who is then put in the powered hangar.
     */
    private fun reveal(player: Player) {
        if (!player.isAlive || player.isLocked || !inUnpoweredHangar(player.position) ||
            Mm.daero[player] != Mm.DAERO_REINIT) {
            player.queue(ResetCameraMessageWriter())
            return
        }
        // Kept from the first tick, so a player who leaves during the scene still wakes in the powered hangar.
        Mm.daero[player] = Mm.DAERO_REINIT_DONE
        MmScenes.timeline(player, powered,
            0 to { it: Player ->
                it.overlays.closeWindows()
                MmScenes.fade(it, MmScenes.FADE_OUT)
            },
            4 to { it: Player ->
                it.move(showroom)
                it.queue(ResetCameraMessageWriter())
                it.queue(CameraTargetMessageWriter(Position(2591, 4506), 600, 232, 100, false))
                it.queue(CameraTargetMessageWriter(Position(2576, 4518), 350, 232, 100, true))
                it.face(Position(2576, 4518))
                MmScenes.fade(it, MmScenes.FADE_IN)
            },
            7 to { it: Player ->
                for (position in gliders) {
                    it.world.objects.findAll(position).filter { glider -> glider.id == GLIDER }
                        .forEach { glider -> glider.animate(UNFOLD) }
                }
                it.playSound(Sound.WING_UNFOLD)
            },
            15 to { it: Player ->
                it.queue(ResetCameraMessageWriter())
                it.move(powered)
                MmScenes.clearFade(it)
            })
    }

    /**
     * The crate of spare controls in the hangar.
     */
    fun crate(player: Player) {
        player.sendMessage("You search the crate.")
        MmScenes.timeline(player, null, 2 to { it: Player ->
            if (it.inventory.computeRemainingSize() == 0) {
                it.talk { box(Mm.SPARE_CONTROLS, "This crate is full of... spare controls! You don't have space to take any.") }
            } else {
                it.talk {
                    box(Mm.SPARE_CONTROLS, "This crate is full of... spare controls!")
                    choose(option("Yes") { taker -> taker.inventory.add(Item(Mm.SPARE_CONTROLS)) }, option("No") {})
                    title("Do you wish to take one?")
                }
            }
        })
    }

    /**
     * Viewing the spare controls shows the panel as it should be left.
     */
    fun view(player: Player) {
        player.overlays.open(SpareInterface())
        player.queue(WidgetItemsMessageWriter(GRID, ((1..24).map { Item(spare(it)) } + null).toTypedArray()))
    }

    internal fun unpoweredHangar() = unpowered
}
