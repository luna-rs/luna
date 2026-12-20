package api.predef

import api.bot.dsl.ActionContextInjectorReceiver
import api.event.Matcher
import api.event.dsl.InterceptBy
import api.event.dsl.InterceptUseItem
import io.luna.game.event.Event
import io.luna.game.event.EventListener
import io.luna.game.event.EventPriority
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.event.impl.CommandEvent
import io.luna.game.event.impl.GroundItemClickEvent.GroundItemSecondClickEvent
import io.luna.game.event.impl.InjectableEvent
import io.luna.game.event.impl.InteractableEvent
import io.luna.game.event.impl.UseSpellEvent
import io.luna.game.event.impl.ItemClickEvent.*
import io.luna.game.event.impl.NpcClickEvent.*
import io.luna.game.event.impl.ObjectClickEvent.*
import io.luna.game.event.impl.UseItemEvent.ItemOnItemEvent
import io.luna.game.event.impl.UseItemEvent.ItemOnObjectEvent
import io.luna.game.model.Entity
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerCredentials
import io.luna.game.model.mob.PlayerRights
import io.luna.game.model.mob.interact.InteractionPolicy
import java.util.*
import kotlin.reflect.KClass

/**
 * The player dedicated event listener consumer alias.
 */
typealias EventAction<E> = E.() -> Unit

/**
 * The player dedicated interaction policy function alias.
 */
typealias InteractionPolicySupplier = java.util.function.BiFunction<Player, Entity, InteractionPolicy>

/**
 * The command key, used to match [CommandEvent]s.
 */
class CommandKey(val name: String, val rights: PlayerRights) {
    override fun hashCode() = Objects.hash(name)
    override fun equals(other: Any?) =
        when (other) {
            is CommandKey -> name == other.name
            else -> false
        }
}

/**
 * Defaults world interactions to their usual reach. Exceptional actions such as following or remote
 * inspection must explicitly request a different policy.
 */
private fun defaultInteraction(eventClass: KClass<out Event>): InteractionPolicySupplier = when {
    !InteractableEvent::class.java.isAssignableFrom(eventClass.java) -> InteractionPolicy.UNSPECIFIED_BIF
    UseSpellEvent::class.java.isAssignableFrom(eventClass.java) -> InteractionPolicy.STANDARD_LINE_OF_SIGHT_BIF
    else -> InteractionPolicy.STANDARD_SIZE_BIF
}

/**
 * The main event interception function. Forwards to [InterceptBy].
 */
fun <E : Event> on(eventClass: KClass<E>, interaction: InteractionPolicySupplier = defaultInteraction(eventClass)) =
    InterceptBy(eventClass, interaction)

/**
 * The main event interception function. Runs the action without any forwarding.
 */
fun <E : Event> on(eventClass: KClass<E>, priority: EventPriority = EventPriority.LOW,
                   interaction: InteractionPolicySupplier = defaultInteraction(eventClass),
                   action: EventAction<E>) {
    scriptListeners += EventListener(eventClass.java, action, priority, interaction)
}

/**
 * The context injection event interception function.
 */
fun <E : InjectableEvent> inject(eventClass: KClass<E>) = ActionContextInjectorReceiver(eventClass)

/**
 * The [ItemOnItemEvent] and [ItemOnObjectEvent] matcher function. Forwards to [InterceptUseItem].
 */
fun useItem(id: Int) = InterceptUseItem(id)

/**
 * The [ButtonClickEvent] matcher function.
 */
fun button(id: Int,
           action: EventAction<ButtonClickEvent>) =
    Matcher.get<ButtonClickEvent, Int>().set(id, action, InteractionPolicy.UNSPECIFIED_BIF)

/**
 * The [NpcFirstClickEvent] matcher function.
 */
fun npc1(
    id: Int,
    interaction: InteractionPolicySupplier,
    focus: Boolean,
    action: EventAction<NpcFirstClickEvent>
) = Matcher.get<NpcFirstClickEvent, Int>().set(id, {
    action(this)
    if (focus) {
        targetNpc.interact(plr)
    }
}, interaction)

fun npc1(
    id: Int,
    interaction: InteractionPolicySupplier,
    action: EventAction<NpcFirstClickEvent>
) = npc1(id, interaction, true, action)

fun npc1(
    id: Int,
    focus: Boolean,
    action: EventAction<NpcFirstClickEvent>
) = npc1(id, InteractionPolicy.STANDARD_SIZE_BIF, focus, action)

fun npc1(
    id: Int,
    action: EventAction<NpcFirstClickEvent>
) = npc1(id, InteractionPolicy.STANDARD_SIZE_BIF, true, action)

/**
 * The [NpcSecondClickEvent] matcher function.
 */
fun npc2(
    id: Int,
    interaction: InteractionPolicySupplier,
    focus: Boolean,
    action: EventAction<NpcSecondClickEvent>
) = Matcher.get<NpcSecondClickEvent, Int>().set(id, {
    action(this)
    if (focus) {
        targetNpc.interact(plr)
    }
}, interaction)

fun npc2(
    id: Int,
    interaction: InteractionPolicySupplier,
    action: EventAction<NpcSecondClickEvent>
) = npc2(id, interaction, true, action)

fun npc2(
    id: Int,
    focus: Boolean,
    action: EventAction<NpcSecondClickEvent>
) = npc2(id, InteractionPolicy.STANDARD_SIZE_BIF, focus, action)

fun npc2(
    id: Int,
    action: EventAction<NpcSecondClickEvent>
) = npc2(id, InteractionPolicy.STANDARD_SIZE_BIF, true, action)

/**
 * The [NpcThirdClickEvent] matcher function.
 */
fun npc3(
    id: Int,
    interaction: InteractionPolicySupplier,
    focus: Boolean,
    action: EventAction<NpcThirdClickEvent>
) = Matcher.get<NpcThirdClickEvent, Int>().set(id, {
    action(this)
    if (focus) {
        targetNpc.interact(plr)
    }
}, interaction)

fun npc3(
    id: Int,
    interaction: InteractionPolicySupplier,
    action: EventAction<NpcThirdClickEvent>
) = npc3(id, interaction, true, action)

fun npc3(
    id: Int,
    focus: Boolean,
    action: EventAction<NpcThirdClickEvent>
) = npc3(id, InteractionPolicy.STANDARD_SIZE_BIF, focus, action)

fun npc3(
    id: Int,
    action: EventAction<NpcThirdClickEvent>
) = npc3(id, InteractionPolicy.STANDARD_SIZE_BIF, true, action)

/**
 * The [NpcFourthClickEvent] matcher function.
 */
fun npc4(
    id: Int,
    interaction: InteractionPolicySupplier,
    focus: Boolean,
    action: EventAction<NpcFourthClickEvent>
) = Matcher.get<NpcFourthClickEvent, Int>().set(id, {
    action(this)
    if (focus) {
        targetNpc.interact(plr)
    }
}, interaction)

fun npc4(
    id: Int,
    interaction: InteractionPolicySupplier,
    action: EventAction<NpcFourthClickEvent>
) = npc4(id, interaction, true, action)

fun npc4(
    id: Int,
    focus: Boolean,
    action: EventAction<NpcFourthClickEvent>
) = npc4(id, InteractionPolicy.STANDARD_SIZE_BIF, focus, action)

fun npc4(
    id: Int,
    action: EventAction<NpcFourthClickEvent>
) = npc4(id, InteractionPolicy.STANDARD_SIZE_BIF, true, action)

/**
 * The [GroundItemSecondClickEvent] matcher function.
 */
fun groundItem2(id: Int,
                interaction: InteractionPolicySupplier,
                action: EventAction<GroundItemSecondClickEvent>) =
    Matcher.get<GroundItemSecondClickEvent, Int>().set(id, action, interaction)

fun groundItem2(id: Int,
                action: EventAction<GroundItemSecondClickEvent>) =
    groundItem2(id, InteractionPolicy.EQUAL_POSITION_BIF, action)

/** The [ItemFirstClickEvent] matcher function. */
fun item1(id: Int,
          action: EventAction<ItemFirstClickEvent>) =
    Matcher.get<ItemFirstClickEvent, Int>().set(id, action, InteractionPolicy.UNSPECIFIED_BIF)

/** The [ItemSecondClickEvent] matcher function. */
fun item2(id: Int,
          action: EventAction<ItemSecondClickEvent>) =
    Matcher.get<ItemSecondClickEvent, Int>().set(id, action, InteractionPolicy.UNSPECIFIED_BIF)

/** The [ItemThirdClickEvent] matcher function. */
fun item3(id: Int,
          action: EventAction<ItemThirdClickEvent>) =
    Matcher.get<ItemThirdClickEvent, Int>().set(id, action, InteractionPolicy.UNSPECIFIED_BIF)

/** The [ItemFourthClickEvent] matcher function. */
fun item4(id: Int,
          action: EventAction<ItemFourthClickEvent>) =
    Matcher.get<ItemFourthClickEvent, Int>().set(id, action, InteractionPolicy.UNSPECIFIED_BIF)

/** The [ItemFifthClickEvent] matcher function. */
fun item5(id: Int,
          action: EventAction<ItemFifthClickEvent>) =
    Matcher.get<ItemFifthClickEvent, Int>().set(id, action, InteractionPolicy.UNSPECIFIED_BIF)

/** The [ObjectFirstClickEvent] matcher function. */
fun object1(id: Int,
            interaction: InteractionPolicySupplier,
            action: EventAction<ObjectFirstClickEvent>) =
    Matcher.get<ObjectFirstClickEvent, Int>().set(id, action, interaction)

fun object1(id: Int,
            action: EventAction<ObjectFirstClickEvent>) =
    object1(id, InteractionPolicy.STANDARD_SIZE_BIF, action)

/** The [ObjectSecondClickEvent] matcher function. */
fun object2(id: Int,
            interaction: InteractionPolicySupplier,
            action: EventAction<ObjectSecondClickEvent>) =
    Matcher.get<ObjectSecondClickEvent, Int>().set(id, action, interaction)

fun object2(id: Int,
            action: EventAction<ObjectSecondClickEvent>) =
    object2(id, InteractionPolicy.STANDARD_SIZE_BIF, action)

/** The [ObjectThirdClickEvent] matcher function. */
fun object3(id: Int,
            interaction: InteractionPolicySupplier,
            action: EventAction<ObjectThirdClickEvent>) =
    Matcher.get<ObjectThirdClickEvent, Int>().set(id, action, interaction)

fun object3(id: Int,
            action: EventAction<ObjectThirdClickEvent>) =
    object3(id, InteractionPolicy.STANDARD_SIZE_BIF, action)

/** The [ObjectFourthClickEvent] matcher function. */
fun object4(id: Int,
            interaction: InteractionPolicySupplier,
            action: EventAction<ObjectFourthClickEvent>) =
    Matcher.get<ObjectFourthClickEvent, Int>().set(id, action, interaction)

fun object4(id: Int,
            action: EventAction<ObjectFourthClickEvent>) =
    object4(id, InteractionPolicy.STANDARD_SIZE_BIF, action)

/** The [ObjectFifthClickEvent] matcher function. */
fun object5(id: Int,
            interaction: InteractionPolicySupplier,
            action: EventAction<ObjectFifthClickEvent>) =
    Matcher.get<ObjectFifthClickEvent, Int>().set(id, action, interaction)

fun object5(id: Int,
            action: EventAction<ObjectFifthClickEvent>) =
    object5(id, InteractionPolicy.STANDARD_SIZE_BIF, action)

/**
 * The [CommandEvent] matcher function.
 */
fun cmd(name: String, rights: PlayerRights = RIGHTS_PLAYER, action: CommandEvent.() -> Unit) {
    val matcher = Matcher.get<CommandEvent, CommandKey>()
    matcher.set(CommandKey(name, rights), {
        if (plr.rights >= rights) {
            action(this)
        }
    }, InteractionPolicy.UNSPECIFIED_BIF)
}

/**
 * Returns the account name in the arguments from [index] onwards, spelled the way logins store it. Input that isn't a
 * valid name is returned lower-case and trimmed.
 */
fun usernameFrom(msg: CommandEvent, index: Int = 0): String {
    val name = msg.getInputFrom(index).lowercase().trim()
    return PlayerCredentials.canonicalUsername(name).orElse(name)
}

/**
 * Performs a lookup for a player based on the arguments from [index] onwards. By default, it starts from index 0.
 */
fun getPlayer(msg: CommandEvent, index: Int = 0, action: (Player) -> Unit) =
    world.getPlayer(usernameFrom(msg, index)).ifPresent(action)