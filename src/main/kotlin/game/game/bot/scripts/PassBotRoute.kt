package game.bot.scripts

import io.luna.game.model.Position

/**
 * Native obstacle crossings between Underground Pass platforms.
 *
 * @author lare96
 */
internal object PassBotRoute {
    /**
     * One interactable crossing and its standing tiles.
     *
     * @author lare96
     */
    data class Crossing(val id: Int, val at: Position, val from: Position, val to: Position) {
        fun reverse() = Crossing(id, at, to, from)
    }

    val maze = listOf(
        Crossing(3238, Position(2374, 9644), Position(2375, 9644), Position(2374, 9638)),
        stone(2380, 9634), stone(2387, 9631), stone(2392, 9627), stone(2399, 9632), stone(2406, 9637)
    )

    val orbRocks = listOf(
        flatRock(2393, 9676), flatRock(2396, 9677), flatRock(2401, 9675),
        flatRock(2404, 9675), flatRock(2408, 9674), flatRock(2416, 9689, northSouth = true),
        flatRock(2418, 9681, northSouth = true), flatRock(2418, 9685, northSouth = true)
    ).associateBy { it.at }

    private fun flatRock(x: Int, y: Int, northSouth: Boolean = false): Crossing {
        val tile = Position(x, y)
        val dx = if (northSouth) 0 else 1
        val dy = if (northSouth) 1 else 0
        return Crossing(3230, tile, tile.translate(-dx, -dy), tile.translate(dx, dy))
    }

    private val witchApproach = crossing(3255, 2156, 4582, 2159, 4582, 2155, 4582)
    private val catApproach = crossing(3255, 2147, 4583, 2150, 4583, 2146, 4583)
    private val demonsApproach = crossing(3254, 2142, 4562, 2142, 4565, 2142, 4561)
    private val firstDemon = crossing(3255, 2126, 4566, 2129, 4566, 2125, 4566)
    private val doveApproach = crossing(3255, 2121, 4686, 2120, 4686, 2124, 4686)
    private val templeApproach = listOf(
        crossing(3254, 2162, 4663, 2162, 4666, 2162, 4662),
        crossing(3255, 2161, 4654, 2161, 4657, 2161, 4653)
    )
    private val templeFromDemons = listOf(
        crossing(3255, 2143, 4604, 2142, 4604, 2146, 4604),
        crossing(3255, 2160, 4625, 2160, 4624, 2160, 4628),
        crossing(3254, 2161, 4637, 2161, 4636, 2161, 4640)
    )

    private val southernPlatforms = listOf(witchApproach, catApproach, demonsApproach, firstDemon)
    private val northernPlatforms = listOf(doveApproach) + templeApproach

    fun cavernRoutes(at: Position): List<List<Crossing>> {
        val toRim = listOf(southernPlatforms.asReversed().map { it.reverse() },
            northernPlatforms.asReversed().map { it.reverse() })
        val fromRim = when {
            at.y in 4564..4570 && at.x >= 2155 -> southernPlatforms.take(1)
            at.y == 4562 && at.x < 2126 -> southernPlatforms
            at.y in 4550..4580 && at.x < 2144 -> southernPlatforms.take(3)
            at.y in 4580..4620 -> southernPlatforms.take(2)
            at.y in 4639..4660 && at.x != 2113 -> northernPlatforms
            at.x in 2133..2135 && at.y in 4698..4703 -> northernPlatforms.take(1)
            else -> emptyList()
        }
        val direct = listOf(southernPlatforms, southernPlatforms.asReversed().map { it.reverse() },
            northernPlatforms, northernPlatforms.asReversed().map { it.reverse() })
        val viaRim = toRim.map { it + fromRim }
        val fromDemons = listOf(listOf(firstDemon.reverse(), demonsApproach.reverse()) + templeFromDemons)
        return listOf(fromRim) + (if (fromRim == northernPlatforms) fromDemons else emptyList()) + viaRim + direct
    }

    private fun stone(x: Int, y: Int) = Crossing(3276, Position(x, y), Position(x - 1, y), Position(x + 1, y))

    private fun crossing(id: Int, x: Int, y: Int, fromX: Int, fromY: Int, toX: Int, toY: Int) =
        Crossing(id, Position(x, y, 1), Position(fromX, fromY, 1), Position(toX, toY, 1))
}
