package api.bot.social

import api.bot.action.trading.BotMarketplace
import api.predef.rand
import engine.controllers.WildernessLocatableController.levelAt
import io.luna.game.model.Position
import io.luna.game.model.collision.CollisionFlag
import io.luna.game.model.mob.bot.Bot

/**
 * Surface walking links surveyed against the revision 377 map. Each Edgeville approach can end behind the
 * lower Wilderness ridge or continue around the camps to a different side of the central ruins.
 *
 * @author lare96
 */
internal object BotWildernessLureRoutes {
    private const val DEEP_ROUTE_CHANCE = 0.25
    private const val TILE_BLOCKERS = CollisionFlag.LOC or CollisionFlag.GROUND_DECOR or CollisionFlag.BLOCK_WALK

    private val westApproach = listOf(
        Position(3084, 3506), Position(3081, 3520), Position(3078, 3532), Position(3080, 3546)
    )
    private val eastApproach = listOf(
        Position(3102, 3505), Position(3107, 3518), Position(3109, 3532), Position(3108, 3546)
    )

    val near = listOf(westApproach, eastApproach)
    val deep = listOf(
        westApproach + listOf(
            Position(3078, 3570), Position(3073, 3594), Position(3070, 3618), Position(3072, 3642),
            Position(3077, 3665), Position(3098, 3684), Position(3107, 3698), Position(3112, 3710),
            Position(3120, 3733), Position(3133, 3756)
        ),
        eastApproach + listOf(
            Position(3119, 3550), Position(3136, 3570), Position(3144, 3594), Position(3151, 3618),
            Position(3166, 3642), Position(3194, 3662), Position(3202, 3687), Position(3201, 3710),
            Position(3201, 3733), Position(3199, 3755)
        )
    )

    /**
     * Most invitations stay near Edgeville. Both choices use standing tiles the live map still permits.
     */
    fun choose(actor: Bot): List<Position>? {
        if (!BotMarketplace.EDGEVILLE.contains(actor.position)) return null
        val preferred = if (rand(DEEP_ROUTE_CHANCE)) deep else near
        val alternate = if (preferred === deep) near else deep
        val collision = actor.world.collisionManager.view(false)
        return (preferred.shuffled() + alternate.shuffled()).firstOrNull { route ->
            levelAt(route.last()) > 0 &&
                route.none { collision.get(it.x, it.y, it.z) and TILE_BLOCKERS != 0 }
        }
    }
}
