package game.skill.cooking.brewing

import io.luna.game.model.Position

/**
 * The two breweries, including the map fixtures used for player interaction and bot travel.
 *
 * @author lare96
 */
enum class Brewery(
    val vat: Int, val valve: Int, val barrel: Int, val brewer: Int, val currency: Int,
    val yeastPrice: Int, val approach: Position, val press: Position, val tap: Position, val vatShift: Int
) {
    KELDAGRIM(7494, 7442, 7431, 2321, 995, 25, Position(2915, 10194, 1),
        Position(2914, 10192, 1), Position(2915, 10192, 1), 0),
    PORT_PHASMATYS(7495, 7443, 7432, 2322, 4278, 5, Position(3680, 9958),
        Position(3676, 9958), Position(3677, 9958), 8);

    val barrelShift get() = vatShift + 16

    companion object {
        fun atPress(position: Position): Brewery? = entries.firstOrNull { it.press == position || it.tap == position }
    }
}
