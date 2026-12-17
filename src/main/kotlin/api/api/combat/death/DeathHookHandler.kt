package api.combat.death

import api.attr.Attr
import api.bot.social.BotMoleLures
import api.combat.death.dsl.DeathHookReceiver
import api.predef.*
import game.bot.scripts.NpcCombatScript
import io.luna.game.model.item.GroundItem
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.MobDeathAction.DeathStage
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.net.msg.out.SoundMessageWriter
import kotlin.reflect.KClass

private typealias DeathHook<T> = DeathHookReceiver<T>.() -> Unit

/**
 * A global handler that manages and dispatches **death hooks**.
 *
 * This system defines how player and NPC deaths are processed at the content layer.
 * Each death hook represents a callback invoked when an entity reaches a particular
 * [DeathStage] within its death sequence.
 *
 * Hooks are separated by type and can be registered for:
 *
 *  - **Players**, using a [PlayerController] type that identifies a gameplay controller or zone
 *  - **NPCs**, using a numeric NPC identifier
 *  - **Defaults**, which act as fallbacks when no hook is found for the entity
 *
 * @author lare96
 */
object DeathHookHandler {

    /**
     * Registered player death hooks mapped to [PlayerController] types.
     */
    private val playerHooks = HashMap<Class<out PlayerController>, DeathHook<Player>>()

    /**
     * Registered NPC death hooks mapped to their respective IDs.
     */
    private val npcHooks = HashMap<Int, DeathHook<Npc>>()

    /**
     * The ground item references of the last items lost on death.
     */
    var Player.deathItems by Attr.hashSet { HashSet<GroundItem>() }

    /**
     * The default player death hook.
     */
    var defaultPlayerHook: DeathHook<Player>? = null

    /**
     * The default NPC death hook.
     */
    var defaultNpcHook: DeathHook<Npc>? = null
    /**
     * Registers a player death hook.
     * Accepts controller subclasses so their registered death behavior can replace the default player death hook.
     *
     * @param key The class type identifying the controlling system or zone that owns this hook.
     * @param hook The callback executed during the death sequence.
     */
    fun addPlayerHook(key: Class<out PlayerController>, hook: DeathHook<Player>) {
        if (PlayerController::class.java.isAssignableFrom(key)) {
            playerHooks[key] = hook
        }
    }

    /**
     * Whether a death of [player] now would run the hook of their primary controller instead of the default one, by
     * the same rule [onDeath] uses.
     */
    fun hasControllerHook(player: Player): Boolean {
        val type = player.controllers.primary.javaClass
        return type != PlayerController::class.java && playerHooks.containsKey(type)
    }

    /**
     * Registers an NPC death hook.
     *
     * @param id The  NPC identifier that this hook applies to.
     * @param hook The callback executed during the death sequence.
     */
    fun addNpcHook(id: Int, hook: DeathHook<Npc>) {
        npcHooks[id] = hook
    }

    /**
     * Sets the default death hook.
     *
     * @param hook The default player death handler.
     */
    fun <T : Mob> setDefaultHook(type: KClass<T>, hook: DeathHook<T>) {
        when (type) {
            Player::class -> {
                if (defaultPlayerHook == null) {
                    defaultPlayerHook = hook as DeathHook<Player>
                } else {
                    logger.warn("Default player death hook has already been set.")
                }
            }

            Npc::class -> {
                if (defaultNpcHook == null) {
                    defaultNpcHook = hook as DeathHook<Npc>
                } else {
                    logger.warn("Default NPC death hook has already been set.")
                }
            }
        }

    }

    /**
     * Invoked by the combat engine whenever a [Mob] transitions into a new [DeathStage].
     *
     * This method determines which hook to execute for the given [victim], builds a [DeathHookReceiver] for the
     * current context, and invokes the matching callback.
     *
     * @param victim The [Mob] that has died.
     * @param source The [Mob] responsible for the kill.
     * @param stage The current [DeathStage] of the death sequence.
     */
    fun onDeath(victim: Mob, source: Mob?, stage: DeathStage) {
        if (victim is Npc) {
            if (stage == DeathStage.DEATH && source is Bot) {
                source.scriptStack.findActive(NpcCombatScript::class.java).orElse(null)
                    ?.creditedKill(victim)
            }
            if (stage == DeathStage.PRE_DEATH) {
                val soundId = victim.combatDef()?.deathSound ?: -1
                val listener = victim.combat.lastAttackingPlayer
                if (soundId >= 0 && listener?.state == EntityState.ACTIVE &&
                    victim.position.computeLongestDistance(listener.position) <= 12) {
                    listener.queue(SoundMessageWriter(soundId, 1, 0))
                }
            }
            val receiver = DeathHookReceiver(victim, source, stage)
            val hook = npcHooks[victim.id]
            if (hook != null) {
                hook.invoke(receiver)
            } else {
                defaultNpcHook?.invoke(receiver)
            }
        } else if (victim is Player) {
            if (stage == DeathStage.DEATH) {
                PlayerDeathItems.bankBotTeamCapes(victim)
            }
            val receiver = DeathHookReceiver(victim, source, stage)
            val type = victim.controllers.primary.javaClass
            val hook = playerHooks[type]
            if(hook != null && type != PlayerController::class.java) {
                 hook.invoke(receiver)
            } else {
                defaultPlayerHook?.invoke(receiver)
            }
            if (stage == DeathStage.DEATH && victim is Bot) BotMoleLures.onDeathDrops(victim, source)
        }
    }
}
