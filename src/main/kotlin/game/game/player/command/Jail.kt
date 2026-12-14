package game.player.command

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.skill.magic.teleportSpells.TeleportAction
import io.luna.Luna
import io.luna.game.event.impl.CommandEvent
import io.luna.game.event.impl.ControllableEvent
import io.luna.game.event.impl.GroundItemClickEvent
import io.luna.game.event.impl.NpcClickEvent
import io.luna.game.event.impl.ObjectClickEvent
import io.luna.game.event.impl.PlayerClickEvent
import io.luna.game.event.impl.UseItemEvent
import io.luna.game.event.impl.UseItemEvent.ItemOnItemEvent
import io.luna.game.event.impl.UseSpellEvent
import io.luna.game.event.impl.WalkingEvent
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.controller.PlayerController

/**
 * Holds jailed players in the Taverley Dungeon jail cell until their time is up or staff release them. The release
 * time is saved with the player, so it survives logging out.
 *
 * @author cbartram
 */
object Jail {

    /**
     * Where jailed players stand: the tile bots walk to when they visit Velrak, inside the cell.
     */
    val CELL = Position(2931, 9685)

    /**
     * The cell. A jailed player found outside it is moved back.
     */
    private val CELL_AREA = Area.of(2927, 9681, 2935, 9689)

    /**
     * The release time of a player jailed until staff release them.
     */
    const val INDEFINITE = Long.MAX_VALUE

    /**
     * Commands a jailed player cannot use.
     */
    internal val BLOCKED_COMMANDS = setOf("home", "stuck")

    /**
     * When the player is released, in epoch milliseconds, or 0 when they are not jailed.
     */
    private var Player.jailedUntil by Attr.long().persist("jailed_until")

    /**
     * Whether a task is already keeping this player in the cell.
     */
    private var Player.held by Attr.boolean()

    /**
     * Whether [plr] is jailed at time [now].
     */
    fun isJailed(plr: Player, now: Long = System.currentTimeMillis()) = plr.jailedUntil > now

    /**
     * When [plr] will be released, in epoch milliseconds: [INDEFINITE] when staff must release them, or `null` when
     * they are not jailed.
     */
    fun releaseTime(plr: Player): Long? = plr.jailedUntil.takeIf { isJailed(plr) }

    /**
     * Jails [plr] until [until], in epoch milliseconds, and moves them into the cell.
     */
    fun jail(plr: Player, until: Long) {
        plr.jailedUntil = until
        plr.move(CELL)
        hold(plr)
    }

    /**
     * Releases [plr] now and moves them to the starting position.
     */
    fun unjail(plr: Player) {
        release(plr)
    }

    /**
     * Puts a player who logs in while jailed back in the cell, and releases one whose time ran out while offline.
     */
    fun onLogin(plr: Player) {
        if (isJailed(plr)) {
            hold(plr)
        } else if (plr.jailedUntil != 0L) {
            release(plr)
        }
    }

    /**
     * Clears the jail time, removes the jail controller, and moves [plr] out of the cell.
     */
    private fun release(plr: Player) {
        plr.jailedUntil = 0L
        if (plr.controllers.primary is JailController) {
            plr.controllers.unregister()
        }
        if (CELL_AREA.contains(plr.position)) {
            plr.move(Luna.settings().game().startingPosition())
        }
        plr.sendMessage("You have been released from jail.")
    }

    /**
     * Runs a task every tick that keeps [plr] in the cell with a [JailController], and releases them when their time
     * is up. Area listeners such as the Wilderness one can replace the controller when a player is moved, so the
     * task puts it back.
     */
    private fun hold(plr: Player) {
        if (plr.held) {
            return
        }
        plr.held = true
        world.schedule(1) { task ->
            when {
                plr.state == EntityState.INACTIVE -> {
                    plr.held = false
                    task.cancel()
                }
                !isJailed(plr) -> {
                    plr.held = false
                    task.cancel()
                    if (plr.jailedUntil != 0L) {
                        release(plr)
                    }
                }
                else -> {
                    if (plr.controllers.primary !is JailController) {
                        plr.controllers.register(JailController(plr))
                    }
                    if (!CELL_AREA.contains(plr.position)) {
                        plr.move(CELL)
                    }
                }
            }
        }
    }
}

/**
 * Stops a jailed player from walking, interacting with the world, fighting, teleporting, or using `::home` and
 * `::stuck`. Buttons, chat, eating and other commands still work, and logging out saves them in the cell.
 *
 * @author cbartram
 */
class JailController(private val plr: Player) : PlayerController(plr) {

    override fun event(event: ControllableEvent): Boolean {
        val blocked = when (event) {
            is CommandEvent -> event.name in Jail.BLOCKED_COMMANDS
            is ItemOnItemEvent -> false
            is WalkingEvent, is ObjectClickEvent, is NpcClickEvent, is PlayerClickEvent, is GroundItemClickEvent,
            is UseItemEvent, is UseSpellEvent -> true
            else -> false
        }
        if (blocked) {
            plr.sendMessage("You can't do that while you are in jail.")
        }
        return !blocked
    }

    override fun teleport(action: TeleportAction): Boolean {
        plr.sendMessage("You can't teleport out of jail.")
        return false
    }

    override fun combat(victim: Mob): Boolean {
        plr.sendMessage("You can't fight while you are in jail.")
        return false
    }

    override fun getPersistencePosition(): Position = Jail.CELL
}
