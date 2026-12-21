package io.luna.game.model.mob.bot.io;

import java.util.function.BooleanSupplier;

import com.google.common.collect.ImmutableList;
import io.luna.game.model.item.GroundItem;
import io.luna.game.model.EntityState;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.block.PlayerAppearance;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.dialogue.DialogueInterface;
import io.luna.game.model.mob.dialogue.DialogueQueue;
import io.luna.game.model.mob.dialogue.DialogueUtils;
import io.luna.game.model.mob.dialogue.OptionDialogue;
import io.luna.game.model.mob.overlay.AbstractOverlaySet;
import io.luna.game.model.mob.overlay.OverlayType;
import io.luna.game.model.mob.overlay.StandardInterface;
import io.luna.game.model.object.GameObject;
import io.luna.net.codec.ByteMessage;
import io.luna.net.codec.ByteOrder;
import io.luna.net.codec.MessageType;
import io.luna.net.codec.ValueType;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.in.ButtonClickMessageReader;
import io.luna.net.msg.in.ArrangeItemMessageReader;
import io.luna.net.msg.in.ChatMessageReader;
import io.luna.net.msg.in.CloseInterfaceMessageReader;
import io.luna.net.msg.in.CommandMessageReader;
import io.luna.net.msg.in.ContinueDialogueMessageReader;
import io.luna.net.msg.in.DesignPlayerMessageReader;
import io.luna.net.msg.in.GroundItemClickMessageReader;
import io.luna.net.msg.in.ItemOnGroundItemMessageReader;
import io.luna.net.msg.in.ItemClickMessageReader;
import io.luna.net.msg.in.ItemOnItemMessageReader;
import io.luna.net.msg.in.ItemOnNpcMessageReader;
import io.luna.net.msg.in.ItemOnObjectMessageReader;
import io.luna.net.msg.in.ItemOnPlayerMessageReader;
import io.luna.net.msg.in.MagicOnItemMessageReader;
import io.luna.net.msg.in.MagicOnObjectMessageReader;
import io.luna.net.msg.in.MagicOnGroundItemMessageReader;
import io.luna.net.msg.in.MagicOnNpcMessageReader;
import io.luna.net.msg.in.MagicOnPlayerMessageReader;
import io.luna.net.msg.in.NpcClickMessageReader;
import io.luna.net.msg.in.NumberInputMessageReader;
import io.luna.net.msg.in.ObjectClickMessageReader;
import io.luna.net.msg.in.PlayerClickMessageReader;
import io.luna.net.msg.in.WidgetItemClickMessageReader;
import io.luna.util.StringUtils;

/**
 * Handles all outgoing packets that a {@link Bot} can send to the game server.
 * <p>
 * This handler acts as the primary bridge between bot scripts and the packet layer, simulating the behavior of a real
 * RuneScape client. All bot actions such as chatting, interacting with NPCs, clicking objects, and using items are
 * executed through this class.
 * <p>
 * Every method in this class builds a fully-formed {@link GameMessage} identical to what an authentic client would
 * send. These messages are then queued for transmission through {@link BotClient#queueSimulated(GameMessage)}.
 *
 * @author lare96
 */
public final class BotOutputMessageHandler {

    /**
     * An enum representing chat color.
     */
    public enum ChatColor {
        YELLOW(0),

        RED(1),

        GREEN(2),

        CYAN(3),

        PURPLE(4),

        WHITE(5),

        FLASH_1(6),

        FLASH_2(7),

        FLASH_3(8),

        GLOW_1(9),

        GLOW_2(10),

        GLOW_3(11);

        /**
         * All the chat colors.
         */
        public static final ImmutableList<ChatColor> ALL = ImmutableList.copyOf(values());

        /**
         * The client identifier.
         */
        private final int id;

        /**
         * Creates a new {@link ChatColor}.
         *
         * @param id The client identifier.
         */
        ChatColor(int id) {
            this.id = id;
        }

        /**
         * @return The client identifier.
         */
        public int getId() {
            return id;
        }
    }

    /**
     * An enum representing chat effects.
     */
    public enum ChatEffect {
        NONE(0),
        WAVE(1),
        WAVE_2(2),
        SHAKE(3),
        SCROLL(4),
        SLIDE(5);

        /**
         * All the chat effects.
         */
        public static final ImmutableList<ChatEffect> ALL = ImmutableList.copyOf(values());

        /**
         * The client identifier.
         */
        private final int id;

        /**
         * Creates a new {@link ChatEffect}.
         *
         * @param id The client identifier.
         */
        ChatEffect(int id) {
            this.id = id;
        }

        /**
         * @return The client identifier.
         */
        public int getId() {
            return id;
        }
    }

    /**
     * The bot.
     */
    private final Bot bot;

    /**
     * The bot client.
     */
    private final BotClient client;

    /**
     * Creates a new {@link BotOutputMessageHandler}.
     *
     * @param client The bot client.
     */
    public BotOutputMessageHandler(BotClient client) {
        this.client = client;
        bot = client.getBot();
    }

    /**
     * Sends the {@link MagicOnItemMessageReader} packet.
     *
     * @param spellId The spell widget identifier.
     * @param targetInventoryIndex The inventory slot containing the target item.
     * @param targetId The target item identifier.
     * @return {@code true} if the packet was queued successfully.
     */
    public boolean useSpellOnItem(int spellId, int targetInventoryIndex, int targetId) {
        if (!bot.getInventory().contains(targetInventoryIndex, targetId)) {
            bot.log("Cannot cast spell on item: target item is not at the expected inventory index.");
            return false;
        }

        ByteMessage msg = ByteMessage.raw();
        msg.putShort(spellId);
        msg.putShort(3214, ValueType.ADD);
        msg.putShort(targetInventoryIndex, ValueType.ADD);
        msg.putShort(targetId, ValueType.ADD);

        client.queueSimulated(new GameMessage(36, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Queues the normal {@link MagicOnObjectMessageReader} packet for a visible object.
     * <p>
     * Uses opcode 210 and the spell/id/x/y encoding declared by Luna's incoming message table and reader.
     * The normal interaction event handles approach and gameplay validation. Queuing does not confirm that
     * a spell completed; callers must check the spell's outcome, costs, and retry limits separately.
     *
     * @param spellId The spell widget identifier.
     * @param targetObject The visible object to cast on, or {@code null} when no target is available.
     * @return {@code true} if queued, otherwise {@code false} for a missing or invisible object.
     */
    public boolean useSpellOnObject(int spellId, GameObject targetObject) {
        if (targetObject == null || !targetObject.isVisibleTo(bot)) {
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(spellId);
        msg.putShort(targetObject.getId(), ByteOrder.LITTLE);
        msg.putShort(targetObject.getPosition().getX(), ValueType.ADD);
        msg.putShort(targetObject.getPosition().getY(), ByteOrder.LITTLE);
        client.queueSimulated(new GameMessage(210, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Queues the native {@link MagicOnGroundItemMessageReader} packet for visible, active ground loot.
     * Costs, line of sight and delayed collection belong to the spell action; queuing confirms no pickup.
     *
     * @param spellId The spell widget identifier.
     * @param targetItem The ground item to cast on.
     * @return Whether a packet was queued for a current visible target on the bot's plane.
     */
    public boolean useSpellOnGroundItem(int spellId, GroundItem targetItem) {
        if (targetItem == null || targetItem.getState() != io.luna.game.model.EntityState.ACTIVE ||
                !targetItem.isVisibleTo(bot) || !targetItem.getPosition().isViewable(bot.getPosition())) {
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(targetItem.getId(), ByteOrder.LITTLE);
        msg.putShort(targetItem.getPosition().getY());
        msg.putShort(spellId, ByteOrder.LITTLE);
        msg.putShort(targetItem.getPosition().getX(), ByteOrder.LITTLE, ValueType.ADD);
        client.queueSimulated(new GameMessage(83, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Queues the native magic-on-player packet for a live visible player. Native spell handlers retain consent,
     * rune costs, levels and combat legality; this method confirms only that the input was queued.
     *
     * @param spellId The spell widget identifier.
     * @param target The player receiving the spell request.
     * @return Whether a packet was queued.
     */
    public boolean useSpellOnPlayer(int spellId, Player target) {
        if (target == null || target == bot || !target.isAlive() ||
                target.getState() != io.luna.game.model.EntityState.ACTIVE || !target.isViewableFrom(bot)) {
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(target.getIndex());
        msg.putShort(spellId, ByteOrder.LITTLE);
        client.queueSimulated(new GameMessage(31, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Queues a {@link MagicOnNpcMessageReader} request for an active, visible NPC.
     *
     * @param spellId The spell widget identifier.
     * @param target The NPC to cast on.
     * @return Whether the input was queued.
     */
    public boolean useSpellOnNpc(int spellId, Npc target) {
        if (target == null || !target.isAlive() || target.getState() != EntityState.ACTIVE || !target.isViewableFrom(bot)) {
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(spellId, ValueType.ADD);
        msg.putShort(target.getIndex(), ByteOrder.LITTLE);
        client.queueSimulated(new GameMessage(104, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends the {@link CloseInterfaceMessageReader} packet to close any active interface.
     *
     * @return {@code true} if successfully queued.
     */
    public boolean sendCloseInterface() {
        ByteMessage msg = ByteMessage.raw();
        client.queueSimulated(new GameMessage(110, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Queues the {@link CloseInterfaceMessageReader} packet for the current opening of {@code window} only. The packet
     * is handled in a later input phase, and if {@code window} has been closed, replaced or reopened by then, or an
     * input box covers it, the packet is dropped before any handler sees it, so it never closes what took its place.
     *
     * @param window The open window to close.
     * @return {@code true} if queued, {@code false} if {@code window} isn't the open window or an input box covers it.
     */
    public boolean sendCloseInterface(StandardInterface window) {
        if (!isOpenWindow(window)) {
            return false;
        }
        long opening = window.getOpenCount();
        ByteMessage msg = ByteMessage.raw();
        client.queueSimulated(new GameMessage(110, MessageType.FIXED, msg,
                () -> isOpenWindow(window) && window.getOpenCount() == opening));
        return true;
    }

    private boolean isOpenWindow(StandardInterface window) {
        AbstractOverlaySet overlays = bot.getOverlays();
        return window != null && window.isOpen() && overlays.getOverlay(OverlayType.WIDGET_STANDARD) == window &&
                !overlays.containsType(OverlayType.INPUT);
    }

    /**
     * Sends the {@link DesignPlayerMessageReader} packet with randomized appearance data.
     *
     * @return {@code true} if successfully queued.
     */
    public boolean sendCharacterDesignSelection() {
        return sendCharacterDesignSelection(PlayerAppearance.random());
    }

    /**
     * Sends the {@link DesignPlayerMessageReader} packet with the specified appearance values.
     *
     * @param appearance The 13-element appearance array.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean sendCharacterDesignSelection(int[] appearance) {
        if (appearance == null || appearance.length != 13) {
            bot.log("Invalid appearance data.");
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        int index = 0;
        msg.put(appearance[index++]);
        for (int i = 0; i < 7; i++) {
            msg.put(appearance[index++]);
        }
        for (int i = 0; i < 5; i++) {
            msg.put(appearance[index++]);
        }
        client.queueSimulated(new GameMessage(163, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends one of the {@link PlayerClickMessageReader} packets.
     *
     * @param option The interaction option (1–5).
     * @param targetPlayer The target {@link Player}.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean sendPlayerInteraction(int option, Player targetPlayer) {
        if (targetPlayer == null) {
            bot.log("Cannot send player interaction: null target.");
            return false;
        }
        if (option < 1 || option > 5) {
            bot.log("Invalid player interaction option: " + option);
            return false;
        }

        int index = targetPlayer.getIndex();
        ByteMessage msg = ByteMessage.raw();
        int opcode = -1;

        switch (option) {
            case 1:
                msg.putShort(index, ByteOrder.LITTLE, ValueType.ADD);
                opcode = 245;
                break;
            case 2:
                msg.putShort(index, ValueType.ADD);
                opcode = 233;
                break;
            case 3:
                msg.putShort(index, ByteOrder.LITTLE);
                opcode = 194;
                break;
            case 4:
                msg.putShort(index, ByteOrder.LITTLE);
                opcode = 116;
                break;
            case 5:
                msg.putShort(index, ValueType.ADD);
                opcode = 45;
                break;
            default:
                bot.log("Unhandled player interaction option: " + option);
                return false;
        }

        client.queueSimulated(new GameMessage(opcode, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends one of the {@link GroundItemClickMessageReader} packets.
     *
     * @param option The interaction option, between 1-2.
     * @param targetItem The target item.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean sendGroundItemInteraction(int option, GroundItem targetItem) {
        if (targetItem == null) {
            bot.log("Cannot interact with null ground item.");
            return false;
        }
        if (option < 1 || option > 2) {
            bot.log("Invalid ground item interaction option: " + option);
            return false;
        }

        int x = targetItem.getPosition().getX();
        int y = targetItem.getPosition().getY();
        int id = targetItem.getId();

        ByteMessage msg = ByteMessage.raw();
        int opcode = -1;

        switch (option) {
            case 1:
                msg.putShort(id, ByteOrder.LITTLE, ValueType.ADD);
                msg.putShort(x, ByteOrder.LITTLE, ValueType.ADD);
                msg.putShort(y, ValueType.ADD);
                opcode = 71;
                break;
            case 2:
                msg.putShort(id, ValueType.ADD);
                msg.putShort(y, ByteOrder.LITTLE);
                msg.putShort(x);
                opcode = 54;
                break;
            default:
                bot.log("Unhandled ground item option: " + option);
                return false;
        }

        client.queueSimulated(GameMessage.simulatedGroundItemClick(opcode, msg, targetItem));
        return true;
    }

    /**
     * Sends the {@link ContinueDialogueMessageReader} packet for the open dialogue page.
     *
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean sendContinueDialogue() {
        return queueDialogueClick(bot.getOverlays().getOverlay(DialogueInterface.class), 226, 0);
    }

    /**
     * Queues a dialogue click that only counts for the current opening of {@code page}. The packet is handled in a
     * later input phase, and if another page, another queue or a reopening of the same page has taken its place by
     * then, the packet is dropped before any handler sees it.
     *
     * @param page The dialogue page the click is for.
     * @param opcode The packet opcode.
     * @param value The packet's widget value.
     * @return {@code true} if queued, {@code false} if the page isn't open or an input box covers it.
     */
    private boolean queueDialogueClick(DialogueInterface page, int opcode, int value) {
        if (page == null || !page.isOpen() || bot.getOverlays().containsType(OverlayType.INPUT)) {
            return false;
        }
        long opening = page.getOpenSequence();
        DialogueQueue queue = bot.getDialogues();
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(value);
        client.queueSimulated(new GameMessage(opcode, MessageType.FIXED, msg,
                () -> page.isOpen() && page.getOpenSequence() == opening &&
                        bot.getOverlays().getOverlay(DialogueInterface.class) == page &&
                        bot.getDialogues() == queue));
        return true;
    }

    /**
     * Sends one of the {@link ItemClickMessageReader} packets.
     *
     * @param option The option (1-5).
     * @param index The index on the widget.
     * @param itemId The item id.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean sendInventoryItemClick(int option, int index, int itemId) {
        return sendItemAction(option, index, 3214, itemId);
    }

    /**
     * Sends an item's own action from an inventory-style grid, including puzzle pieces.
     * Widget-defined container actions use {@link #sendItemWidgetClick(int, int, int, int)} instead.
     */
    public boolean sendItemAction(int option, int index, int widgetId, int itemId) {
        return sendItemAction(option, index, widgetId, itemId, null);
    }

    /**
     * Queues a PK equip click that can expire before the server dispatches it.
     */
    public boolean sendPkEquipClick(int index, int itemId, BooleanSupplier guard) {
        return sendItemAction(2, index, 3214, itemId, guard);
    }

    private boolean sendItemAction(int option, int index, int widgetId, int itemId, BooleanSupplier guard) {
        if (option < 1 || option > 5) {
            bot.log("Invalid inventory item click option: " + option);
            return false;
        }

        ByteMessage msg = ByteMessage.raw();
        int opcode = -1;

        switch (option) {
            case 1:
                msg.putShort(widgetId, ValueType.ADD);
                msg.putShort(index, ByteOrder.LITTLE);
                msg.putShort(itemId, ByteOrder.LITTLE);
                opcode = 203;
                break;
            case 2:
                msg.putShort(widgetId, ByteOrder.LITTLE);
                msg.putShort(itemId, ByteOrder.LITTLE);
                msg.putShort(index, ValueType.ADD);
                opcode = 24;
                break;
            case 3:
                msg.putShort(index, ByteOrder.LITTLE, ValueType.ADD);
                msg.putShort(itemId, ByteOrder.LITTLE, ValueType.ADD);
                msg.putShort(widgetId, ByteOrder.LITTLE);
                opcode = 161;
                break;
            case 4:
                msg.putShort(index, ByteOrder.LITTLE);
                msg.putShort(itemId, ValueType.ADD);
                msg.putShort(widgetId);
                opcode = 228;
                break;
            case 5:
                msg.putShort(index, ByteOrder.LITTLE);
                msg.putShort(itemId, ByteOrder.LITTLE, ValueType.ADD);
                msg.putShort(widgetId, ByteOrder.LITTLE, ValueType.ADD);
                opcode = 4;
                break;
            default:
                bot.log("Unhandled inventory item option: " + option);
                return false;
        }

        client.queueSimulated(new GameMessage(opcode, MessageType.FIXED, msg, guard));
        return true;
    }

    /**
     * Sends one of the {@link WidgetItemClickMessageReader} packets.
     *
     * @param option The option (1-5).
     * @param widgetIndex The index on the widget.
     * @param widgetId The widget id.
     * @param itemId The item id.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean sendItemWidgetClick(int option, int widgetIndex, int widgetId, int itemId) {
        return sendItemWidgetClick(option, widgetIndex, widgetId, itemId, null);
    }

    /**
     * Queues a PK unequip click that can expire before the server dispatches it.
     */
    public boolean sendPkUnequipClick(int index, int itemId, BooleanSupplier guard) {
        return sendItemWidgetClick(1, index, 1688, itemId, guard);
    }

    private boolean sendItemWidgetClick(int option, int widgetIndex, int widgetId, int itemId, BooleanSupplier guard) {
        if (option < 1 || option > 5) {
            bot.log("Invalid widget item click option: " + option);
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        int opcode = -1;
        switch (option) {
            case 1:
                msg.putShort(itemId, ValueType.ADD);
                msg.putShort(widgetId);
                msg.putShort(widgetIndex);
                opcode = 3;
                break;
            case 2:
                msg.putShort(widgetIndex, ValueType.ADD);
                msg.putShort(itemId, ByteOrder.LITTLE);
                msg.putShort(widgetId, ByteOrder.LITTLE);
                opcode = 177;
                break;
            case 3:
                msg.putShort(itemId, ByteOrder.LITTLE);
                msg.putShort(widgetIndex, ByteOrder.LITTLE, ValueType.ADD);
                msg.putShort(widgetId);
                opcode = 91;
                break;
            case 4:
                msg.putShort(widgetId, ByteOrder.LITTLE, ValueType.ADD);
                msg.putShort(widgetIndex, ByteOrder.LITTLE);
                msg.putShort(itemId);
                opcode = 231;
                break;
            case 5:
                msg.putShort(widgetIndex, ByteOrder.LITTLE, ValueType.ADD);
                msg.putShort(itemId, ByteOrder.LITTLE, ValueType.ADD);
                msg.putShort(widgetId, ByteOrder.LITTLE);
                opcode = 158;
                break;
        }
        client.queueSimulated(new GameMessage(opcode, MessageType.FIXED, msg, guard));
        return true;
    }

    /**
     * Sends the {@link CommandMessageReader} packet. No colons are required.
     *
     * @param commandWithArgs The command to send, as you would type it.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean sendCommand(String commandWithArgs) {
        if (commandWithArgs == null || commandWithArgs.isBlank()) {
            bot.log("Cannot send empty command.");
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        msg.putString(commandWithArgs.replace("::", ""));
        client.queueSimulated(new GameMessage(56, MessageType.VAR, msg));
        return true;
    }

    /**
     * Sends one of the {@link NpcClickMessageReader} packets.
     *
     * @param option The interaction option, between 1-5.
     * @param localNpc The target npc.
     * @return {@code true} if successfully sent.
     */
    public boolean sendNpcInteraction(int option, Npc localNpc) {
        if (localNpc == null) {
            bot.log("Cannot interact with null NPC.");
            return false;
        }
        if (option < 1 || option > 5) {
            bot.log("Invalid NPC interaction option: " + option);
            return false;
        }

        int index = localNpc.getIndex();
        ByteMessage msg = ByteMessage.raw();
        int opcode = -1;

        switch (option) {
            case 1:
                msg.putShort(index, ByteOrder.LITTLE);
                opcode = 112;
                break;
            case 2:
                msg.putShort(index, ByteOrder.LITTLE, ValueType.ADD);
                opcode = 13;
                break;
            case 3:
                msg.putShort(index, ValueType.ADD);
                opcode = 67;
                break;
            case 4:
                msg.putShort(index, ByteOrder.LITTLE);
                opcode = 42;
                break;
            case 5:
                msg.putShort(index, ByteOrder.LITTLE);
                opcode = 8;
                break;
        }

        client.queueSimulated(new GameMessage(opcode, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends one of the {@link ObjectClickMessageReader} packets.
     *
     * @param option The interaction option, between 1-5.
     * @param localObject The target npc.
     * @return {@code true} if successfully sent.
     */
    public boolean sendObjectInteraction(int option, GameObject localObject) {
        if (localObject == null) {
            bot.log("Cannot interact with null object.");
            return false;
        }
        if (option < 1 || option > 5) {
            bot.log("Invalid object interaction option: " + option);
            return false;
        }
        int x = localObject.getPosition().getX();
        int y = localObject.getPosition().getY();
        int id = localObject.getId();

        ByteMessage msg = ByteMessage.raw();
        int opcode = -1;
        switch (option) {
            case 1:
                msg.putShort(x, ValueType.ADD);
                msg.putShort(y, ByteOrder.LITTLE);
                msg.putShort(id, ByteOrder.LITTLE);
                opcode = 181;
                break;
            case 2:
                msg.putShort(id);
                msg.putShort(x);
                msg.putShort(y, ValueType.ADD);
                opcode = 241;
                break;
            case 3:
                msg.putShort(y, ValueType.ADD);
                msg.putShort(id, ByteOrder.LITTLE);
                msg.putShort(x, ByteOrder.LITTLE, ValueType.ADD);
                opcode = 50;
                break;
            case 4:
                msg.putShort(x);
                msg.putShort(y, ByteOrder.LITTLE);
                msg.putShort(id);
                opcode = 136;
                break;
            case 5:
                msg.putShort(id, ByteOrder.LITTLE);
                msg.putShort(y, ByteOrder.LITTLE);
                msg.putShort(x);
                opcode = 55;
                break;
        }
        client.queueSimulated(new GameMessage(opcode, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends the {@link ChatMessageReader} packet.
     *
     * @param text The message text.
     * @param color The chat {@link ChatColor}.
     * @param effect The chat {@link ChatEffect}.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean chat(String text, ChatColor color, ChatEffect effect) {
        if (text == null || text.isBlank()) {
            bot.log("Cannot send empty chat message.");
            return false;
        }

        ByteMessage textMsg = ByteMessage.raw();
        try {
            StringUtils.packText(text, textMsg);
            ByteMessage msg = ByteMessage.raw();
            msg.put(color.getId(), ValueType.NEGATE);
            msg.put(effect.getId(), ValueType.ADD);
            msg.putBytes(textMsg);
            client.queueSimulated(new GameMessage(49, MessageType.VAR, msg));
            return true;
        } catch (Exception e) {
            bot.log("Failed to send chat: " + e.getMessage());
            return false;
        } finally {
            textMsg.releaseAll();
        }
    }

    /**
     * Sends the {@link ChatMessageReader} packet with default color and no effect.
     *
     * @param text The message text.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean chat(String text) {
        return chat(text, ChatColor.YELLOW, ChatEffect.NONE);
    }

    /**
     * Sends the {@link ButtonClickMessageReader} packet. A dialogue option button is sent only while its menu is open,
     * and only counts for that opening of the menu.
     *
     * @param buttonId The button identifier.
     * @return {@code true} if successfully queued.
     */
    public boolean clickButton(int buttonId) {
        // Option buttons follow the menu's root and title widgets.
        for (int count = 2; count <= 5; count++) {
            int root = DialogueUtils.optionDialogue(count);
            if (buttonId >= root + 2 && buttonId < root + 2 + count) {
                OptionDialogue menu = bot.getOverlays().getOverlay(OptionDialogue.class);
                return menu != null && menu.getId() == root && queueDialogueClick(menu, 79, buttonId);
            }
        }
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(buttonId);
        client.queueSimulated(new GameMessage(79, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends a swap-mode {@link ArrangeItemMessageReader} packet for a client item-grid drag.
     *
     * @param widgetId The item grid identifier.
     * @param fromIndex The source slot.
     * @param toIndex The destination slot.
     * @return Whether the packet was queued.
     */
    public boolean sendArrangeItem(int widgetId, int fromIndex, int toIndex) {
        if (widgetId <= 0 || widgetId > Short.MAX_VALUE || fromIndex < 0 || fromIndex > Short.MAX_VALUE ||
                toIndex < 0 || toIndex > Short.MAX_VALUE || fromIndex == toIndex) {
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(toIndex, ByteOrder.LITTLE, ValueType.ADD);
        msg.put(0, ValueType.ADD);
        msg.putShort(widgetId, ValueType.ADD);
        msg.putShort(fromIndex, ByteOrder.LITTLE);
        client.queueSimulated(new GameMessage(123, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends the {@link ButtonClickMessageReader} packet for the logout button.
     *
     * @return {@code true} if successfully queued.
     */
    public boolean clickLogout() {
        return clickButton(2458);
    }

    /**
     * Sends the {@link NumberInputMessageReader} packet.
     *
     * @param amount The amount.
     * @return {@code true} if successfully queued.
     */
    public boolean enterAmount(int amount) {
        ByteMessage msg = ByteMessage.raw();
        msg.putInt(amount);
        client.queueSimulated(new GameMessage(75, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends the {@link ItemOnItemMessageReader} packet.
     *
     * @param targetInventoryIndex The inventory index to use the item with.
     * @param usedInventoryIndex The inventory index to use the item with.
     * @param targetId The target item id.
     * @param usedId The used item id.
     * @return {@code true} if successfully sent.
     */
    public boolean useItemOnItem(int targetInventoryIndex, int usedInventoryIndex, int targetId, int usedId) {
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(targetId);
        msg.putShort(usedInventoryIndex, ByteOrder.LITTLE);
        msg.putShort(usedId, ByteOrder.LITTLE);
        msg.putShort(3214, ByteOrder.LITTLE, ValueType.ADD);
        msg.putShort(targetInventoryIndex, ValueType.ADD);
        msg.putShort(3214, ValueType.ADD);
        client.queueSimulated(new GameMessage(1, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends the {@link ItemOnNpcMessageReader} packet.
     *
     * @param usedInventoryIndex The used item slot.
     * @param usedId The used item identifier.
     * @param targetNpc The target {@link Npc}.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean useItemOnNpc(int usedInventoryIndex, int usedId, Npc targetNpc) {
        if (targetNpc == null) {
            bot.log("Cannot use item on null NPC.");
            return false;
        }

        ByteMessage msg = ByteMessage.raw();
        msg.putShort(targetNpc.getIndex());
        msg.putShort(usedId, ByteOrder.LITTLE);
        msg.putShort(3214, ByteOrder.LITTLE, ValueType.ADD);
        msg.putShort(usedInventoryIndex);
        client.queueSimulated(new GameMessage(57, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends the {@link ItemOnPlayerMessageReader} packet.
     *
     * @param usedInventoryIndex The used item slot.
     * @param usedId The used item identifier.
     * @param targetPlayer The target {@link Player}.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean useItemOnPlayer(int usedInventoryIndex, int usedId, Player targetPlayer) {
        if (targetPlayer == null) {
            bot.log("Cannot use item on null player.");
            return false;
        }

        ByteMessage msg = ByteMessage.raw();
        msg.putShort(usedId, ByteOrder.LITTLE);
        msg.putShort(usedInventoryIndex, ByteOrder.LITTLE, ValueType.ADD);
        msg.putShort(3214);
        msg.putShort(targetPlayer.getIndex(), ValueType.ADD);
        client.queueSimulated(new GameMessage(143, MessageType.FIXED, msg));
        return true;
    }

    /**
     * Sends the {@link ItemOnObjectMessageReader} packet.
     *
     * @param usedInventoryIndex The used item slot.
     * @param usedId The used item identifier.
     * @param targetObject The object to use the item with.
     * @return {@code true} if successfully queued, otherwise {@code false}.
     */
    public boolean useItemOnObject(int usedInventoryIndex, int usedId, GameObject targetObject) {
        if (targetObject == null) {
            bot.log("Cannot use item on null object.");
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(targetObject.getId(), ByteOrder.LITTLE);
        msg.putShort(3214, ByteOrder.LITTLE);
        msg.putShort(usedId, ByteOrder.LITTLE);
        msg.putShort(targetObject.getPosition().getY(), ByteOrder.LITTLE);
        msg.putShort(usedInventoryIndex);
        msg.putShort(targetObject.getPosition().getX(), ByteOrder.LITTLE, ValueType.ADD);
        client.queueSimulated(new GameMessage(152, MessageType.FIXED, msg));
        return true;
    }

    /** Queues the native {@link ItemOnGroundItemMessageReader} input for a visible ground item. */
    public boolean useItemOnGroundItem(int usedInventoryIndex, int usedId, GroundItem target) {
        if (target == null || !target.isVisibleTo(bot) || !target.getPosition().isViewable(bot.getPosition())) {
            return false;
        }
        ByteMessage msg = ByteMessage.raw();
        msg.putShort(usedInventoryIndex, ByteOrder.LITTLE, ValueType.ADD);
        msg.putShort(usedId, ValueType.ADD);
        msg.putShort(target.getPosition().getY(), ByteOrder.LITTLE, ValueType.ADD);
        msg.putShort(target.getPosition().getX(), ByteOrder.LITTLE, ValueType.ADD);
        msg.putShort(3214, ByteOrder.LITTLE);
        msg.putShort(target.getId(), ByteOrder.LITTLE);
        client.queueSimulated(new GameMessage(211, MessageType.FIXED, msg));
        return true;
    }
}
