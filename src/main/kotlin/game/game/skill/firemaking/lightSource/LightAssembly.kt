package game.skill.firemaking.lightSource

import io.luna.game.model.item.Item

/**
 * The lights made by using one item on another with no level requirement, as `makeLantern.kts` handles them.
 *
 * @param part The item that is used.
 * @param base The item it is used on.
 * @param output The unlit light this makes.
 * @author cbartram
 */
enum class LightAssembly(val part: Int, val base: Int, val output: Int) {
    CANDLE_LANTERN(part = 36, base = 4527, output = LightSource.CANDLE_LANTERN.unlit),
    BLACK_CANDLE_LANTERN(part = 38, base = 4527, output = LightSource.BLACK_CANDLE_LANTERN.unlit);

    /**
     * One of each item, the inputs for a single light.
     */
    val materials = listOf(Item(part), Item(base))
}
