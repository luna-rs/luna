package io.luna.net.msg;

import io.luna.game.event.Event;
import io.luna.game.event.impl.ArrangeItemEvent;
import io.luna.game.event.impl.CloseInterfaceEvent;
import io.luna.game.event.impl.ControllableEvent;
import io.luna.game.event.impl.ContinueDialogueEvent;
import io.luna.game.event.impl.DesignPlayerEvent;
import io.luna.game.event.impl.FlashingTabClickEvent;
import io.luna.game.event.impl.InteractableEvent;
import io.luna.game.event.impl.NumberInputEvent;
import io.luna.game.event.impl.TextInputEvent;
import io.luna.game.event.impl.VoidEvent;
import io.luna.game.event.impl.WalkingEvent;
import io.luna.game.model.Entity;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.interact.InteractionAction;
import io.luna.game.model.mob.interact.InteractionActionListener;
import io.luna.net.client.Client;
import io.luna.net.client.ClientInterfaceState;
import io.luna.net.client.ClientPacketValidator;
import io.luna.net.msg.in.ArrowKeyMessageReader;
import io.luna.net.msg.in.MouseClickMessageReader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Iterator;
import java.util.List;

/**
 * Decodes, validates, and dispatches inbound {@link GameMessage}s from a {@link Client}.
 * <p>
 * Each reader is responsible for translating raw network data into an event of type {@code E}, optionally validating
 * and handling that event, and then routing it into the plugin or interaction system.
 *
 * @param <E> The event type produced by this reader.
 * @author lare96
 */
public abstract class GameMessageReader<E extends Event> {

    /**
     * The asynchronous logger.
     */
    protected static final Logger logger = LogManager.getLogger();

    /**
     * The client opcode handled by this reader.
     */
    protected final int opcode;

    /**
     * The encoded packet size handled by this reader.
     */
    protected final int size;

    /**
     * Creates a new {@link GameMessageReader}.
     */
    public GameMessageReader() {
        // These values are injected using reflection.
        opcode = 0;
        size = 0;
    }

    /**
     * Decodes raw network data into an event.
     * <p>
     * Readers that do not need to create a real event should return {@link VoidEvent#INSTANCE}.
     *
     * @param player The player that sent the message.
     * @param msg The raw message data.
     * @return The decoded event.
     */
    public abstract E decode(Player player, GameMessage msg);

    /**
     * Validates a decoded event before it is handled and dispatched.
     *
     * @param player The player that sent the message.
     * @param event The decoded event.
     * @return {@code true} if the event should continue processing, otherwise {@code false}.
     */
    public boolean validate(Player player, E event) {
        return true;
    }

    /**
     * Performs reader-specific handling before the event is dispatched.
     * <p>
     * Subclasses may override this to mutate player state, normalize event data, or perform lightweight side
     * effects before plugin processing.
     *
     * @param player The player that sent the message.
     * @param event The decoded and validated event.
     */
    public void handle(Player player, E event) {

    }

    /**
     * Submits a raw {@link GameMessage} for decoding and dispatch.
     * <p>
     * This method decodes the message, validates the produced event, checks controller restrictions for
     * {@link ControllableEvent}s, performs reader-specific handling, and then dispatches the event either through
     * the interaction system or directly to plugins.
     * <p>
     * Any exception during this flow is treated as fatal to the session and causes the player to be logged out.
     *
     * @param player The player that sent the message.
     * @param msg The raw game message.
     */
    public final void submitMessage(Player player, GameMessage msg) {
        submitMessage(player, msg, true);
    }

    /**
     * Dispatches an in-memory bot message without recording human activity.
     *
     * @param player The player entity that produced the simulated message.
     * @param msg The simulated game message.
     */
    public final void submitSimulatedMessage(Player player, GameMessage msg) {
        submitMessage(player, msg, false);
    }

    private void submitMessage(Player player, GameMessage msg, boolean trackActivity) {
        try {
            // Decode event object from raw client data.
            if (msg.getPayload().refCnt() == 0 || !msg.canDispatch()) {
                return;
            }
            E event = decode(player, msg);

            try {
                if (event == VoidEvent.INSTANCE) {
                    // Canvas clicks and camera keys carry input even though they have no game event.
                    if (trackActivity && (this instanceof MouseClickMessageReader || this instanceof ArrowKeyMessageReader)) {
                        player.resetIdleTimer();
                    }
                    return;
                }

                ClientInterfaceState state = trackActivity ? player.getClient().getInterfaceState() : null;
                if (trackActivity && (state == null || !ClientPacketValidator.allows(player, event, state))) {
                    if (state != null) {
                        int rejected = state.recordRejectedInput();
                        if (rejected > 0) {
                            logger.warn("{} rejected {} unauthorized client actions (latest: {}).", player, rejected,
                                    event.getClass().getSimpleName());
                        }
                    }
                    return;
                }
                Event previous = state == null ? null : state.beginEvent(event);
                try {
                    processEvent(player, event, trackActivity);
                } finally {
                    if (state != null) state.endEvent(previous);
                }
            } finally {
                if (trackActivity && event instanceof ArrangeItemEvent arrangement) {
                    reconcileInventoryArrangement(player, arrangement);
                }
            }
        } catch (Exception e) {

            // Disconnect on exception. Not forced, since the client sent this message.
            logger.error("{} failed in reading game message.", player, e);
            player.disconnect();
        }
    }

    /**
     * Reconciles the client's immediate inventory rearrangement against the authoritative container.
     * A rejected request or a swap that changes no slots may produce no incremental item updates.
     */
    private void reconcileInventoryArrangement(Player player, ArrangeItemEvent event) {
        int widget = event.getWidgetId();
        if (widget != 3214 && widget != 5064 && widget != 7423) return;
        var inventory = player.getInventory();
        inventory.updatePrimaryWidget(player);
        inventory.updateSecondaryWidget(player);
    }

    /**
     * Validates and dispatches a decoded event.
     *
     * @param player The player who sent the event.
     * @param event The decoded event.
     * @param trackActivity Whether accepted input resets the player's idle timer.
     */
    protected void processEvent(Player player, E event, boolean trackActivity) {
        if (validate(player, event)) {
            dispatchValidatedEvent(player, event, trackActivity);
        }
    }

    /**
     * Checks dispatch-time restrictions and delivers an event whose reader has validated its payload.
     *
     * @param player The player who sent the event.
     * @param event The validated event.
     * @param trackActivity Whether accepted input resets the player's idle timer.
     */
    protected final void dispatchValidatedEvent(Player player, E event, boolean trackActivity) {
        if (isLocked(player, event) ||
                event instanceof ControllableEvent controllable && !player.getControllers().checkEvent(controllable)) {
            return;
        }
        if (trackActivity && isPlayerActivity(event)) {
            player.resetIdleTimer();
        }

        handle(player, event);
        if (event instanceof InteractableEvent) {
            player.getWalking().discardClickRoute();
            handleInteractableEvent(player, event, trackActivity);
        } else {
            player.getPlugins().post(event);
        }
    }

    /**
     * Determines whether an accepted event represents player input for the idle timer.
     *
     * @param event The decoded and validated event.
     * @return Whether the event resets the idle timer.
     */
    protected boolean isPlayerActivity(E event) {
        return event instanceof ControllableEvent || event instanceof ArrangeItemEvent ||
                event instanceof CloseInterfaceEvent || event instanceof ContinueDialogueEvent ||
                event instanceof DesignPlayerEvent || event instanceof FlashingTabClickEvent ||
                event instanceof NumberInputEvent || event instanceof TextInputEvent;
    }

    /**
     * Determines if {@code player} is locked out of {@code event}. A stun only stops moving and interacting, so a
     * stunned player can still eat, drink, and use their inventory and interfaces.
     *
     * @param player The player that sent the message.
     * @param event The decoded event.
     * @return {@code true} if the event should be dropped.
     */
    private boolean isLocked(Player player, E event) {
        if (player.isActionLocked()) {
            return true;
        }
        if (player.getStatus().isStunned() && (event instanceof WalkingEvent || event instanceof InteractableEvent)) {
            player.sendMessage("You're stunned!");
            return true;
        }
        return false;
    }

    /**
     * Routes an {@link InteractableEvent} through the interaction system.
     * <p>
     * Matching interaction listeners are resolved from the appropriate event pipeline. If the player does not already
     * have an active {@link InteractionAction}, a new one is submitted. Otherwise, the existing interaction action is
     * updated with the new listener set, target, and event, and any duplicate interaction actions are removed.
     *
     * @param player The player that triggered the interaction.
     * @param event The interactable event to route.
     */
    private void handleInteractableEvent(Player player, E event, boolean clientInput) {

        Iterator<InteractionAction> actions = player.getActions().getAll(InteractionAction.class).iterator();
        Entity target = ((InteractableEvent) event).target();
        List<InteractionActionListener> listeners = player.getPlugins().getPipelines().
                get((Class<E>) event.getClass()).getInteractionListeners(player, target, event);

        if (!actions.hasNext()) {
            // We have no interaction action, submit a new one.
            InteractionAction action = new InteractionAction(player, listeners, target, (InteractableEvent) event);
            action.setClientInput(clientInput);
            player.submitAction(action);
        } else {
            // We have an interaction action, we need to update it.
            InteractionAction first = actions.next();

            // Change listeners, target, and event within active interaction action.
            first.setListeners(listeners);
            first.setTarget(target);
            first.setEvent((InteractableEvent) event);
            first.setClientInput(clientInput);

            // Remove any potential duplicate actions (shouldn't happen, but just in case).
            while (actions.hasNext()) {
                actions.next().interrupt();
                actions.remove();
            }
        }
    }

    /**
     * @return The message opcode.
     */
    public final int getOpcode() {
        return opcode;
    }

    /**
     * @return The message size.
     */
    public final int getSize() {
        return size;
    }
}
