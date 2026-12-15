package game.content.christmasCrisis

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.scheduleOnce
import game.content.christmasCrisis.ChristmasCrisis.Stage
import game.content.monkeyMadness.MmScenes
import game.skill.agility.AgilityApproach
import game.skill.magic.teleportSpells.TeleportAction
import io.luna.game.action.impl.LockedAction
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.event.impl.ControllableEvent
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.Region
import io.luna.game.model.map.DynamicMapController
import io.luna.game.model.map.DynamicMapSpacePool
import io.luna.game.model.map.builder.DynamicMapBuilder
import io.luna.game.model.map.builder.DynamicMapPalette
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.Expression
import io.luna.game.model.mob.varp.Varbit
import io.luna.game.model.mob.varp.Varp
import io.luna.game.model.`object`.GameObject
import io.luna.net.client.GameClient

/**
 * Entry, private map and saved search time for the Christmas Crisis factory.
 *
 * @author lare96
 */
internal object ChristmasFactory {
    const val REGION = 14917
    const val TIMER_VARP = 727
    const val SEARCH_TICKS = 500
    val cellarTable = Position(3213, 9622)
    val cellarLanding = Position(3212, 9622)
    val factoryLanding = Position(3720, 4449)
    val ladder = Position(3720, 4450)

    private const val NEWBIE_MELODY = 62
    private const val POWER_VARBIT = 2113
    private const val CRAWL = 844
    private const val NOT_STARTED = -1
    private const val MAIN_FACTORY_ENTERED = -2
    private const val LOGOUT_BUTTON = 2458
    private var Player.searchTicks by Attr.int { NOT_STARTED }.persist("christmas_factory_search_ticks")
    private var Player.factoryPowerOff by Attr.boolean().persist("christmas_factory_power_off")
    private var Player.foundFactoryKey by Attr.boolean().persist("christmas_factory_key_found")
    private var Player.resumeFactory by Attr.boolean().persist("christmas_factory_resume")
    private var Player.factoryTile by Attr.int().persist("christmas_factory_tile")
    private var Player.retryAfterFight by Attr.boolean().persist("christmas_factory_retry_after_fight")

    internal fun isPublicFactory(tile: Position): Boolean = tile.z == 0 &&
        tile.x in 3719..3764 && tile.y in 4438..4459

    internal fun isPublicBossRoom(tile: Position): Boolean = tile.z == 0 &&
        (tile.x in 3749..3762 && tile.y in 4441..4452 || tile.x in 3753..3758 && tile.y in 4453..4454)

    fun canVisitPublic(player: Player): Boolean {
        if (!ChristmasCrisis.isAvailable() || player.dynamicMap != null) return false
        val stage = ChristmasCrisis.stage(player)
        return !stage.isFactoryQuest && stage != Stage.RETURN_SECRET_AFTER_ESCAPE &&
            !(stage == Stage.INVESTIGATE_LUMBRIDGE && ChristmasCrisis.isChristmasSeason())
    }

    fun realTile(player: Player, tile: Position): Position =
        player.dynamicMap?.getRealPosition(tile) ?: tile

    fun isQuestFactory(player: Player): Boolean = player.controllers.primary is FactoryController

    fun connected(player: Player): Boolean = !player.client.isPendingLogout &&
        (player.isBot || player.client.channel.isActive)

    fun canSearch(player: Player): Boolean =
        (player.controllers.primary as? FactoryController)?.canSearch() == true

    fun onKeyFound(player: Player) {
        player.foundFactoryKey = true
    }

    fun isFactoryKeyFound(player: Player) = player.foundFactoryKey || player.searchTicks == MAIN_FACTORY_ENTERED

    fun isRetrying(player: Player) = player.retryAfterFight

    fun expectMainFactoryArrival(player: Player, destination: Position) {
        (player.controllers.primary as? FactoryController)?.expectMainFactoryArrival(destination)
    }

    fun blocksMainFactoryAfterCapture(player: Player): Boolean {
        if (!isQuestFactory(player) || player.searchTicks == MAIN_FACTORY_ENTERED) return false
        val stage = ChristmasCrisis.stage(player)
        return stage == Stage.ALLIED_WITH_ANTI_SANTA || stage == Stage.FORGERY_DELIVERED
    }

    fun cutPower(player: Player) {
        player.factoryPowerOff = true
        if (isQuestFactory(player)) sendPower(player, false)
    }

    fun sendPublicPower(player: Player) {
        if (ChristmasCrisis.isAvailable()) sendPower(player, true)
    }

    private fun sendPower(player: Player, powered: Boolean) {
        player.sendVarbit(Varbit(POWER_VARBIT, if (powered) 1 else 0))
    }

    fun togglePower(player: Player) {
        if (!isQuestFactory(player)) {
            player.newDialogue().player(Expression.WORRIED, "I probably shouldn't touch this.").open()
            return
        }
        if (!canSearch(player)) return
        cutPower(player)
        player.sendMessage("You cut the factory power and open a panel in the gearbox.")
        ChristmasEnding.giveSecret(player, "You find the Christmas secret under the panel.")
    }

    fun catchAtGate(player: Player): Boolean {
        if (!isQuestFactory(player) || ChristmasCrisis.stage(player) != Stage.EXPLORE_FACTORY ||
            !ChristmasEnding.hasDiscoveredSecret(player)) return false
        ChristmasCrisis.advance(player, Stage.CONFRONT_ANTI_SANTA)
        player.walking.clear()
        hideTimer(player)
        return true
    }

    fun enter(player: Player, table: Position) = enter(player, table, publicConfirmed = false)

    private fun enter(player: Player, table: Position, publicConfirmed: Boolean) {
        if (!ChristmasCrisis.isAvailable() || !player.isAlive || player.isLocked || player.dynamicMap != null) return
        val stage = ChristmasCrisis.stage(player)
        if (stage == Stage.RETURN_SECRET_AFTER_ESCAPE) {
            ChristmasEnding.recoverEscapedSecret(player)
            player.newDialogue().player(Expression.WORRIED,
                "I'm not going back in there! I should bring the secret back to Santa.").open()
            return
        }
        val inSeason = ChristmasCrisis.isChristmasSeason()
        if (inSeason && stage == Stage.INVESTIGATE_LUMBRIDGE) {
            player.newDialogue().player(Expression.QUIZZICAL, "Why would I crawl under there?").open()
            return
        }
        if ((stage == Stage.INVESTIGATE_CELLAR || stage == Stage.EXPLORE_FACTORY) &&
            !player.retryAfterFight && player.inventory.size() != 0) {
            player.newDialogue().player(Expression.WORRIED, "I don't know what's down here... I should empty my inventory just in case.").open()
            return
        }
        if (!stage.isFactoryQuest && !publicConfirmed) {
            val initialPosition = player.position
            player.newDialogue()
                .text("You hear the hissing of what sounds like dangerous monsters. Are you sure you want to enter?")
                .options("Yes, I'm fearless.", {
                    it.overlays.closeWindows()
                    if (it.position == initialPosition) enter(it, table, publicConfirmed = true)
                }, "No, I'll stay up here.", { it.overlays.closeWindows() })
                .open()
            return
        }
        if (player.position != cellarLanding) {
            player.submitAction(AgilityApproach(player, cellarLanding) {
                if (player.position == cellarLanding) enter(player, table, publicConfirmed)
            })
            return
        }
        player.submitAction(EntranceAction(player, table, stage.isFactoryQuest))
    }

    internal fun blockExitBeforeSecret(player: Player): Boolean {
        if (!ChristmasCrisis.stage(player).isFactoryQuest ||
            player.searchTicks == NOT_STARTED || ChristmasEnding.hasDiscoveredSecret(player)) return false
        player.newDialogue().player(Expression.WORRIED,
            "I should find the Christmas secret before trying to leave.").open()
        return true
    }

    fun climbOut(player: Player, obj: GameObject): Boolean {
        val ladderTile = obj.position
        if (!isQuestFactory(player) || realTile(player, ladderTile) != ladder) return false
        if (!player.position.isWithinDistance(ladderTile, 1)) {
            player.sendMessage("You need to be next to the ladder to climb it.")
            return true
        }
        val fleeing = ChristmasCrisis.stage(player) == Stage.FIGHT_ANTI_SANTA
        if (!fleeing && blockExitBeforeSecret(player)) return true
        player.submitAction(object : LockedAction(player) {
            override fun onLock() {
                mob.walking.clear()
                mob.face(ladderTile)
                mob.animation(Animation(828))
                mob.sendMessage("You climb up the ladder.")
            }

            override fun run(): Boolean {
                if (executions < 1) return false
                if (!mob.isAlive || !isQuestFactory(mob) || !mob.position.isWithinDistance(ladderTile, 1)) return true
                if (ChristmasCrisis.stage(mob) == Stage.FIGHT_ANTI_SANTA) {
                    prepareEscape(mob)
                }
                if (mob.dynamicMap?.remove(mob) == true) playLadderArrivalMusic(mob)
                return true
            }
        })
        return true
    }

    fun prepareEscape(player: Player) {
        player.resumeFactory = false
        if (ChristmasEnding.hasDiscoveredSecret(player)) {
            ChristmasCrisis.advance(player, Stage.RETURN_SECRET_AFTER_ESCAPE)
        } else {
            player.searchTicks = NOT_STARTED
            player.factoryPowerOff = false
            player.foundFactoryKey = false
            player.retryAfterFight = true
            ChristmasCrisis.advance(player, Stage.INVESTIGATE_CELLAR)
        }
    }

    fun respawnAfterFight(player: Player) {
        player.move(cellarLanding)
        playLadderArrivalMusic(player)
        MmScenes.fade(player, MmScenes.FADE_IN)
        MmScenes.timeline(player, cellarLanding, 4 to { survivor ->
            MmScenes.clearFade(survivor)
            if (ChristmasCrisis.stage(survivor) == Stage.INVESTIGATE_CELLAR) {
                survivor.newDialogue().player(Expression.WORRIED,
                    "He's too strong for me... I should run or look harder next time.").open()
            }
        })
    }

    fun playLadderArrivalMusic(player: Player) {
        if (player.music.isAutomatic) player.music.play(NEWBIE_MELODY)
    }

    fun resume(player: Player) {
        if (!player.resumeFactory) return
        if (!ChristmasCrisis.stage(player).isFactoryQuest) {
            player.resumeFactory = false
            return
        }
        val tile = Position(player.factoryTile shr 14, player.factoryTile and 0x3fff)
        val landing = tile.takeIf(::isPublicFactory) ?: factoryLanding
        if (createInstance(player, landing)) {
            (player.controllers.primary as FactoryController).afterEntrance()
        }
    }

    private fun createInstance(player: Player, tile: Position): Boolean {
        val palette = DynamicMapPalette()
        for (plane in 0..3) palette.setRegion(4, plane, Region(REGION), plane)
        val map = DynamicMapBuilder(player.context).setPalette(palette.getChunk(6, 6, 0).chunk, palette)
            .setController(::FactoryController).build()
        map.create()
        try {
            if (map.add(player, map.getInstancePosition(tile))) {
                ChristmasFactorySearch.assignLocation(player)
                ChristmasCrisis.enteredFactory(player)
                player.resumeFactory = true
                return true
            }
        } catch (failure: RuntimeException) {
            map.delete()
            throw failure
        }
        map.delete()
        return false
    }

    private fun hideTimer(player: Player) {
        if (player.cachedVarps.getOrDefault(TIMER_VARP, 0) != 0) player.sendVarp(Varp(TIMER_VARP, 0))
    }

    internal fun secondsLeft(ticks: Int): Int = (ticks.coerceAtLeast(0) * 3 + 4) / 5

    /**
     * Faces the table and plays the crawl, then swaps the map while the screen is black.
     *
     * @author lare96
     */
    private class EntranceAction(player: Player, private val table: Position, private val questVisit: Boolean) :
        LockedAction(player) {
        private val entry = player.position
        private var arrived = false

        override fun onLock() {
            mob.walking.clear()
            mob.face(table)
            mob.animation(Animation(CRAWL))
            MmScenes.fade(mob, MmScenes.FADE_OUT)
        }

        override fun run(): Boolean {
            when (executions) {
                6 -> {
                    if (questVisit) {
                        arrived = createInstance(mob, factoryLanding)
                        if (!arrived) mob.sendMessage("You can't get into the factory right now.")
                    } else {
                        mob.move(factoryLanding)
                        arrived = true
                    }
                    MmScenes.fade(mob, MmScenes.FADE_IN)
                }
                10 -> return true
            }
            return false
        }

        override fun onUnlock() {
            MmScenes.clearFade(mob)
            if (arrived) (mob.controllers.primary as? FactoryController)?.afterEntrance()
        }

        override fun getPersistencePosition(): Position = if (arrived && !questVisit) factoryLanding else entry
    }

    /**
     * Owns the private map, and counts time only while its player is present and connected.
     *
     * @author lare96
     */
    internal class FactoryController(player: Player) : DynamicMapController(player) {
        private var ready = false
        private var briefingClient: GameClient? = null
        private var capturePlaying = false
        private var capturePlaced = false
        private var safeFightDeath = false
        private var loggingOut = false
        private var worldExit: Position? = null
        private var mainFactoryArrival: Position? = null
        private var actor: ChristmasConfrontation.Actor? = null

        override fun enter(player: Player) {
            rememberTile()
            sendPower(player, !player.factoryPowerOff)
        }

        fun afterEntrance() {
            if (ready || loggingOut || !player.isAlive) return
            ready = true
            when (ChristmasCrisis.stage(player)) {
                Stage.EXPLORE_FACTORY -> if (player.searchTicks == NOT_STARTED) showBriefing() else showTimer()
                else -> Unit
            }
        }

        private fun showBriefing() {
            briefingClient = player.client
            player.newDialogue().player(Expression.WORRIED,
                "I need to find Santa's Christmas secret and get out of here before he gets back!").open()
        }

        fun canSearch(): Boolean {
            if (!ready || briefingClient != null) return false
            return when (ChristmasCrisis.stage(player)) {
                Stage.EXPLORE_FACTORY -> player.searchTicks != 0
                Stage.DEFEATED_ANTI_SANTA, Stage.ALLIED_WITH_ANTI_SANTA, Stage.FORGERY_DELIVERED -> true
                else -> false
            }
        }

        fun isSafeFightDeath(source: Mob?): Boolean {
            if (safeFightDeath) return true
            val fighter = (source ?: player.combat.lastDamageReceived?.attacker) as? ChristmasConfrontation.Actor
            return fighter?.id == ChristmasConfrontation.FIGHTER && fighter.owner === player
        }

        fun beginSafeFightDeath() {
            safeFightDeath = true
            prepareEscape(player)
            player.overlays.closeWindows()
            MmScenes.fade(player, MmScenes.FADE_OUT)
        }

        override fun process() {
            if (!ready || loggingOut || !connected(player) || !player.isAlive) return
            when (ChristmasCrisis.stage(player)) {
                Stage.EXPLORE_FACTORY -> tickSearch()
                Stage.CONFRONT_ANTI_SANTA -> tickConfrontation()
                Stage.FIGHT_ANTI_SANTA -> {
                    val fighter = ensureActor(ChristmasConfrontation.FIGHTER) ?: return
                    if (fighter.isAlive && fighter.combat.target !== player) fighter.combat.attack(player)
                }
                Stage.ALLIED_WITH_ANTI_SANTA, Stage.FORGERY_DELIVERED -> ensureActor(ChristmasConfrontation.SPEAKER)
                else -> Unit
            }
        }

        private fun tickSearch() {
            if (briefingClient != null) {
                if (briefingClient !== player.client) {
                    showBriefing()
                    return
                }
                if (player.overlays.has(DialogueInterface::class.java)) return
                briefingClient = null
                player.searchTicks = SEARCH_TICKS
                showTimer()
                return
            }
            if (player.searchTicks == MAIN_FACTORY_ENTERED) return
            if (player.searchTicks > 0) player.searchTicks--
            if (player.searchTicks == 0) {
                player.walking.clear()
                hideTimer(player)
                if (player.isActionLocked) return
                ChristmasCrisis.advance(player, Stage.CONFRONT_ANTI_SANTA)
                tickConfrontation()
            } else {
                showTimer()
            }
        }

        private fun tickConfrontation() {
            if (capturePlaying || player.isActionLocked) return
            if (!capturePlaced) {
                capturePlaying = true
                player.overlays.closeWindows()
                player.submitAction(CaptureAction(player, this))
            } else if (!player.overlays.has(DialogueInterface::class.java)) {
                ensureActor(ChristmasConfrontation.SPEAKER)?.let { ChristmasConfrontation.show(player, it) }
            }
        }

        fun placeConfrontation() {
            val map = player.dynamicMap ?: return
            player.move(map.getInstancePosition(ChristmasConfrontation.playerTile))
            ensureActor(ChristmasConfrontation.SPEAKER)?.let {
                it.face(player.position)
                player.face(it.position)
            }
            capturePlaced = true
        }

        fun releaseCapture() {
            capturePlaying = false
        }

        private fun ensureActor(id: Int): ChristmasConfrontation.Actor? {
            val existing = actor
            if (existing != null && existing.id == id && existing.state == EntityState.ACTIVE) return existing
            if (existing != null && existing.state == EntityState.ACTIVE) player.world.npcs.remove(existing)
            val tile = player.dynamicMap.getInstancePosition(ChristmasConfrontation.actorTile)
            val next = ChristmasConfrontation.Actor(player, id, tile)
            if (!player.world.npcs.add(next)) return null
            actor = next
            return next
        }

        override fun event(event: ControllableEvent): Boolean {
            val stage = ChristmasCrisis.stage(player)
            val frozen = briefingClient != null || stage == Stage.CONFRONT_ANTI_SANTA ||
                stage == Stage.EXPLORE_FACTORY && player.searchTicks == 0
            return !frozen || event is ButtonClickEvent && event.id == LOGOUT_BUTTON
        }

        override fun teleport(action: TeleportAction): Boolean {
            val stage = ChristmasCrisis.stage(player)
            if (stage == Stage.CONFRONT_ANTI_SANTA || stage == Stage.FIGHT_ANTI_SANTA) return false
            if (blockExitBeforeSecret(player)) return false
            return stage != Stage.EXPLORE_FACTORY || canSearch() && !ChristmasEnding.hasDiscoveredSecret(player)
        }

        fun expectMainFactoryArrival(destination: Position) {
            if (ChristmasCrisis.stage(player) == Stage.EXPLORE_FACTORY && player.searchTicks > 0) {
                mainFactoryArrival = destination
            }
        }

        override fun move() {
            val destination = player.position
            if (destination == mainFactoryArrival && player.searchTicks > 0) {
                player.searchTicks = MAIN_FACTORY_ENTERED
                hideTimer(player)
            }
            mainFactoryArrival = null
            if (destination.x < DynamicMapSpacePool.MIN_X) worldExit = destination
            super.move()
            rememberTile()
        }

        override fun beforeLogout() {
            loggingOut = true
            rememberTile()
        }

        private fun rememberTile() {
            val tile = player.dynamicMap?.getRealPosition(player.position) ?: return
            if (isPublicFactory(tile)) player.factoryTile = (tile.x shl 14) or tile.y
        }

        private fun showTimer() {
            val seconds = secondsLeft(player.searchTicks)
            if (player.cachedVarps.getOrDefault(TIMER_VARP, 0) != seconds) {
                player.sendVarp(Varp(TIMER_VARP, seconds))
            }
        }

        override fun exit(player: Player): Position {
            val map = player.dynamicMap
            if (!loggingOut) {
                player.resumeFactory = false
                sendPublicPower(player)
            }
            hideTimer(player)
            player.world.scheduleOnce(1) { map.delete() }
            return worldExit ?: cellarLanding
        }

        override fun recovery(player: Player): Position = cellarLanding
    }

    /**
     * Brings the player and Anti-Santa face to face in the same private factory.
     *
     * @author lare96
     */
    private class CaptureAction(player: Player, private val controller: FactoryController) : LockedAction(player) {
        override fun onLock() {
            mob.walking.clear()
            MmScenes.fade(mob, MmScenes.FADE_OUT)
        }

        override fun run(): Boolean {
            if (!connected(mob) || mob.dynamicMap == null) return true
            if (executions == 4) {
                controller.placeConfrontation()
                MmScenes.fade(mob, MmScenes.FADE_IN)
            }
            return executions >= 8
        }

        override fun onUnlock() {
            MmScenes.clearFade(mob)
            controller.releaseCapture()
        }
    }
}
