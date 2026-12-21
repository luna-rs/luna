package io.luna.net.client;

import io.luna.game.event.Event;
import io.luna.game.event.impl.*;
import io.luna.game.event.impl.UseSpellEvent.MagicOnItemEvent;
import io.luna.game.model.Entity;
import io.luna.game.model.EntityState;
import io.luna.game.model.Position;
import io.luna.game.model.StationaryEntity;
import io.luna.game.model.def.WidgetDefinition;
import io.luna.game.model.item.Bank;
import io.luna.game.model.item.ItemContainer;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.interact.InteractionPolicy;
import io.luna.game.model.mob.dialogue.DialogueInterface;
import io.luna.game.model.object.GameObject;

/**
 * Common authorization for client-generated requests, before any gameplay handler runs.
 * Content still decides the requirements and consequences of an authorized action.
 */
public final class ClientPacketValidator {

    private ClientPacketValidator() {

    }

    public static boolean allows(Player player, Event event, ClientInterfaceState state) {
        return switch (event) {
            case ButtonClickEvent click -> state.allowsButton(click.getId()) ||
                    DrawnClientControls.allowsButton(player, click.getId(), state);
            case WidgetItemClickEvent click -> allowsWidgetItem(player, click, state);
            case ArrangeItemEvent arrange -> allowsArrangement(player, arrange, state);
            case ContinueDialogueEvent click -> allowsContinuation(player, click, state);
            case NumberInputEvent input -> input.getNumber() >= 0 && state.allowsPrompt(player);
            case TextInputEvent ignored -> state.allowsPrompt(player);
            case ItemClickEvent click -> state.owns(click.getInterfaceId());
            case DropItemEvent drop -> state.owns(drop.getWidgetId());
            case EquipItemEvent equip -> state.owns(equip.getInterfaceId());
            case MagicOnItemEvent cast -> state.owns(cast.getSpellId()) && state.owns(cast.getTargetItemInterface());
            case UseSpellEvent cast -> state.owns(cast.getSpellId()) &&
                    (!(cast instanceof InteractableEvent interaction) || state.allowsWorldInteraction() && allowsInteraction(player, interaction));
            case UseItemEvent.ItemOnItemEvent use -> state.owns(use.getUsedItemInterface()) &&
                    state.owns(use.getTargetItemInterface());
            case UseItemEvent use -> state.owns(use.getUsedItemInterface()) &&
                    (!(use instanceof InteractableEvent interaction) || state.allowsWorldInteraction() && allowsInteraction(player, interaction));
            case InteractableEvent interaction -> state.allowsWorldInteraction() && allowsInteraction(player, interaction);
            case GroundItemOptionEvent option -> state.allowsWorldInteraction() &&
                    option.getOption() >= 0 && option.getOption() <= 1 &&
                    option.getGroundItem() != null && option.getGroundItem().getState() == EntityState.ACTIVE &&
                    option.getGroundItem().isVisibleTo(player);
            // These request types already have dedicated validation of their payload and gameplay rules.
            case ChatEvent ignored -> true;
            case PrivateChatEvent ignored -> true;
            case PrivacyListChangeEvent ignored -> true;
            case CommandEvent ignored -> true;
            case WalkingEvent ignored -> true;
            // A new gameplay input must declare its authorization before it can dispatch.
            case ControllableEvent ignored -> false;
            default -> true;
        };
    }

    static boolean allowsWidgetItem(Player player, WidgetItemClickEvent click, ClientInterfaceState state) {
        int widget = click.getWidgetId();
        int index = click.getIndex();
        ItemContainer container = liveContainer(player, widget);
        boolean bank = container != null && container == player.getBank();
        if (!state.owns(widget) || index < 0 || !bank && !state.matchesItem(widget, index, click.getItemId())) {
            return false;
        }
        var definition = WidgetDefinition.ALL.get(widget).orElse(null);
        if (definition == null || definition.getType() != WidgetDefinition.WidgetType.ITEM_GRID &&
                definition.getType() != WidgetDefinition.WidgetType.ITEM_LIST) {
            return false;
        }
        int option = switch (click) {
            case WidgetItemClickEvent.WidgetItemFirstClickEvent ignored -> 0;
            case WidgetItemClickEvent.WidgetItemSecondClickEvent ignored -> 1;
            case WidgetItemClickEvent.WidgetItemThirdClickEvent ignored -> 2;
            case WidgetItemClickEvent.WidgetItemFourthClickEvent ignored -> 3;
            case WidgetItemClickEvent.WidgetItemFifthClickEvent ignored -> 4;
            default -> -1;
        };
        var options = definition.getOptions();
        if (option < 0 || option >= options.size() || options.get(option).isBlank() ||
                "null".equalsIgnoreCase(options.get(option))) {
            return false;
        }
        if (bank) {
            // Bank stacks move up when an earlier click empties a slot, and the bank finds them again by their item.
            return index < container.capacity() && player.getBank().slotOf(index, click.getItemId()) != -1;
        }
        return container == null || index < container.capacity() && container.contains(index, click.getItemId());
    }

    private static boolean allowsArrangement(Player player, ArrangeItemEvent event, ClientInterfaceState state) {
        int widget = event.getWidgetId();
        if (!state.owns(widget)) return false;
        ItemContainer container = liveContainer(player, widget);
        if (container != null && container == player.getEquipment()) return false;
        var definition = WidgetDefinition.ALL.get(widget).orElse(null);
        if (definition == null || definition.getType() != WidgetDefinition.WidgetType.ITEM_GRID) return false;
        int capacity = container != null ? container.capacity() : definition.getSlotCapacity();
        if (container != null && container == player.getBank()) {
            return (event.getInsertionMode() == 0 || event.getInsertionMode() == 1) &&
                    isBankTarget(event.getFromIndex(), capacity) && isBankTarget(event.getToIndex(), capacity);
        }
        return (event.getInsertionMode() == 0 || event.getInsertionMode() == 1) &&
                event.getFromIndex() >= 0 && event.getFromIndex() < capacity &&
                event.getToIndex() >= 0 && event.getToIndex() < capacity;
    }

    /**
     * A bank drag names a slot, or a tab or the placeholder release as {@link Bank#TAB_TARGET} plus its number.
     */
    private static boolean isBankTarget(int index, int capacity) {
        return index >= 0 && index < capacity ||
                index >= Bank.TAB_TARGET && index <= Bank.TAB_TARGET + Bank.RELEASE_TARGET;
    }

    private static ItemContainer liveContainer(Player player, int widget) {
        var inventory = player.getInventory();
        if (widget == inventory.getPrimaryWidget() || widget == inventory.getSecondaryWidget().orElse(-1)) {
            return inventory;
        }
        var bank = player.getBank();
        if (widget == bank.getPrimaryWidget()) return bank;
        var equipment = player.getEquipment();
        return widget == equipment.getPrimaryWidget() ? equipment : null;
    }

    private static boolean allowsContinuation(Player player, ContinueDialogueEvent event, ClientInterfaceState state) {
        DialogueInterface page = player.getOverlays().getOverlay(DialogueInterface.class);
        if (page == null || !page.isOpen() || page.isContinueClicked() ||
                player.getOverlays().containsType(io.luna.game.model.mob.overlay.OverlayType.INPUT) ||
                !state.isDialogueComponent(event.getWidgetId())) {
            return false;
        }
        var queue = player.getDialogues();
        return (queue == null || queue.owns(page)) && WidgetDefinition.ALL.get(event.getWidgetId())
                .map(widget -> widget.getActionType() == 6).orElse(false);
    }

    /**
     * Validates the selected world entity and, for item interactions, the current inventory slot.
     * It is also called when an interaction is executed after walking or a deferred action.
     */
    public static boolean allowsInteraction(Player player, InteractableEvent interaction) {
        Entity target = interaction.target();
        if (player.getState() != EntityState.ACTIVE || !player.isAlive() || target == null || target == player || target.getState() != EntityState.ACTIVE ||
                target.getWorld() != player.getWorld()) {
            return false;
        }
        if (target instanceof Mob mob) {
            if (!mob.isAlive() || !player.getPosition().isViewable(mob.getPosition())
                    || !player.getLocalMobs().inLocalView(mob)) return false;
        } else if (target instanceof StationaryEntity stationary) {
            if (!stationary.isVisibleTo(player) && !isVisibleBridge(player, stationary)) return false;
        }
        if (interaction instanceof UseItemEvent item) {
            int index = item.getUsedItemIndex();
            return item.getUsedItemInterface() == player.getInventory().getPrimaryWidget()
                    && index >= 0 && index < player.getInventory().capacity()
                    && player.getInventory().contains(index, item.getUsedItemId());
        }
        return true;
    }

    /**
     * Checks the retained source of a service or spell at the time it is used.
     */
    public static boolean reaches(Player player, Entity target, InteractionPolicy policy) {
        return player.getState() == EntityState.ACTIVE && player.isAlive() && target != null && target.getState() == EntityState.ACTIVE
                && target.getWorld() == player.getWorld()
                && (!(target instanceof Mob mob) || mob.isAlive())
                && (!(target instanceof StationaryEntity stationary) || stationary.isVisibleTo(player)
                        || isVisibleBridge(player, stationary))
                && player.getWorld().getCollisionManager().reached(player, target, policy);
    }

    private static boolean isVisibleBridge(Player player, StationaryEntity stationary) {
        if (!(stationary instanceof GameObject object) ||
                !Position.HEIGHT_LEVELS.contains(player.getZ() + 1) || object.getPosition().getZ() != player.getZ() + 1) {
            return false;
        }
        return player.getWorld().getCollisionManager().isLoweredOnto(object, player.getZ()) &&
                player.isViewableFrom(object.getPosition().translate(0, 0, -1)) &&
                (object.isGlobal() || object.getView().isViewableFor(player));
    }
}
