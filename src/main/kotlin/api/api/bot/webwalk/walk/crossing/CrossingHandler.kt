package api.bot.webwalk.walk.crossing

import api.bot.webwalk.plan.PlanLeg
import api.bot.webwalk.walk.LegContext

/**
 * Crosses the edges of the web that are more than a click on a door, ladder or the like, such as a gate that charges a toll.
 * An edge names its handler in the `handler` field of its data, and [CrossingHandlers] finds it.
 *
 * @author Hydrozoa
 */
fun interface CrossingHandler {

    /**
     * Takes the bot across the edge of a leg. The bot is at or near where the leg starts, and the requirements of the leg
     * have just been checked.
     *
     * @param context What a handler needs to move the bot and find things.
     * @param leg The leg to cross.
     * @return `null` if the bot crossed, or why it didn't.
     */
    suspend fun cross(context: LegContext, leg: PlanLeg): String?
}

/**
 * The crossing handlers, keyed by the name that the data gives them.
 *
 * @author Hydrozoa
 */
object CrossingHandlers {

    /**
     * The handlers. A crossing in the data whose handler is not here is a mistake, which [api.bot.webwalk.walk.WebWalker]
     * reports when the web is loaded.
     */
    private val handlers: Map<String, CrossingHandler> = mapOf(AltarCrossing.ID to AltarCrossing,
                                                               GliderCrossing.ID to GliderCrossing,
                                                               CanoeCrossing.ID to CanoeCrossing,
                                                               SpiritTreeCrossing.ID to SpiritTreeCrossing,
                                                               ContextualItemCrossing.ID to ContextualItemCrossing,
                                                               JarvaldCrossing.ID to JarvaldCrossing,
                                                               WaterbirthCrossing.ID to WaterbirthCrossing,
                                                               WaterbirthPartyCrossing.ID to WaterbirthPartyCrossing,
                                                               EssenceMineCrossing.ID to EssenceMineCrossing,
                                                               RopeEntranceCrossing.ID to RopeEntranceCrossing,
                                                               EvilChickenShrineCrossing.ID to EvilChickenShrineCrossing,
                                                               BorderGateCrossing.ID to BorderGateCrossing,
                                                               HamTrapdoorCrossing.ID to HamTrapdoorCrossing,
                                                               ConditionalDoorCrossing.ID to ConditionalDoorCrossing,
                                                               AgilityShortcutCrossing.ID to AgilityShortcutCrossing,
                                                               WebCrossing.ID to WebCrossing,
                                                               ZanarisCrossing.ID to ZanarisCrossing,
                                                               ShiloVillageTravelCrossing.ID to ShiloVillageTravelCrossing,
                                                               PiscatorisCrossing.ID to PiscatorisCrossing,
                                                               AbyssCrossing.ID to AbyssCrossing,
                                                               ShantayPassCrossing.ID to ShantayPassCrossing,
                                                               ArandarCrossing.ID to ArandarCrossing,
                                                               IsafdarLogCrossing.ID to IsafdarLogCrossing,
                                                               IsafdarForestCrossing.ID to IsafdarForestCrossing,
                                                               BrimhavenCrossing.ID to BrimhavenCrossing,
                                                               KillerwattCrossing.ID to KillerwattCrossing,
                                                               ProductionAccessCrossing.ID to ProductionAccessCrossing,
                                                               SubzoneEntranceCrossing.ID to SubzoneEntranceCrossing,
                                                               LighthouseBridgeCrossing.ID to LighthouseBridgeCrossing,
                                                               PaterdomusGateCrossing.ID to PaterdomusGateCrossing,
                                                               TrollClimbingCrossing.ID to TrollClimbingCrossing,
                                                               KharaziJungleCrossing.ID to KharaziJungleCrossing,
                                                               MoleCrossing.ID to MoleCrossing,
                                                               NativeVoyageCrossing.ID to NativeVoyageCrossing,
                                                               BillTeachCrossing.ID to BillTeachCrossing,
                                                               NativeAccessCrossing.ID to NativeAccessCrossing,
                                                               PyramidRockSlideCrossing.ID to PyramidRockSlideCrossing,
                                                               KaramjaLogCrossing.ID to KaramjaLogCrossing,
                                                               MortMyreBridgeCrossing.ID to MortMyreBridgeCrossing,
                                                               TrollSlopeCrossing.ID to TrollSlopeCrossing,
                                                               HangarExitCrossing.ID to HangarExitCrossing,
                                                               ApeGateCrossing.ID to ApeGateCrossing,
                                                               YanilleDungeonCrossing.ID to YanilleDungeonCrossing,
                                                               NativeAgilityShortcutCrossing.ID to NativeAgilityShortcutCrossing)

    /**
     * The names of every handler.
     */
    val ids: Set<String>
        get() = handlers.keys

    /**
     * @return The handler with [id], or `null` if there is none.
     */
    fun forId(id: String): CrossingHandler? = handlers[id]
}
