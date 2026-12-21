package io.luna.net.client;

import io.luna.game.event.impl.ArrangeItemEvent;
import io.luna.game.event.impl.ButtonClickEvent;
import io.luna.game.event.impl.ContinueDialogueEvent;
import io.luna.game.event.impl.NumberInputEvent;
import io.luna.game.event.impl.PlayerClickEvent.PlayerFourthClickEvent;
import io.luna.game.model.EntityState;
import io.luna.game.model.Position;
import io.luna.game.model.World;
import io.luna.game.model.mob.block.LocalMobRepository;
import io.luna.game.event.impl.WidgetItemClickEvent.WidgetItemFirstClickEvent;
import io.luna.game.event.impl.WidgetItemClickEvent.WidgetItemSecondClickEvent;
import io.luna.game.model.def.WidgetDefinition;
import io.luna.game.model.def.WidgetDefinition.WidgetType;
import io.luna.game.model.item.Bank;
import io.luna.game.model.item.Equipment;
import io.luna.game.model.item.Inventory;
import io.luna.game.model.item.Item;
import io.luna.game.model.item.ItemContainer;
import io.luna.game.model.item.ItemContainer.StackPolicy;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.dialogue.DialogueInterface;
import io.luna.game.model.mob.overlay.AbstractOverlaySet;
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex;
import io.luna.game.model.mob.overlay.NumberInput;
import io.luna.game.model.mob.overlay.OverlayType;
import io.luna.game.model.mob.overlay.StandardInterface;
import io.luna.net.codec.ByteMessage;
import io.luna.net.codec.MessageType;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.GameMessageReader;
import io.luna.net.msg.out.CloseWindowsMessageWriter;
import io.luna.net.msg.out.DialogueInterfaceMessageWriter;
import io.luna.net.msg.out.InterfaceMessageWriter;
import io.luna.net.msg.out.NumberInputMessageWriter;
import io.luna.net.msg.out.WidgetItemsMessageWriter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

final class ClientPacketValidationTest {

    private static final int ROOT = 15276;
    private static final int BUTTON = 15277;
    private static final int GRID = 15278;
    private static final int PAGE = 15279;
    private static final int CONTINUE = 15280;
    private static final int OTHER = 15281;

    @BeforeAll
    static void definitions() {
        store(ROOT, WidgetType.CONTAINER, 0, 0, new Integer[]{BUTTON, GRID}, new String[0]);
        store(BUTTON, WidgetType.TEXT, 1, 0, new Integer[0], new String[0]);
        store(GRID, WidgetType.ITEM_GRID, 0, 2, new Integer[0], new String[]{"Withdraw", ""});
        store(PAGE, WidgetType.CONTAINER, 0, 0, new Integer[]{CONTINUE, OTHER}, new String[0]);
        store(CONTINUE, WidgetType.TEXT, 6, 0, new Integer[0], new String[0]);
        store(OTHER, WidgetType.TEXT, 1, 0, new Integer[0], new String[0]);
    }

    private static void store(int id, WidgetType type, int action, int slots, Integer[] children, String[] options) {
        WidgetDefinition.ALL.storeDefinition(new WidgetDefinition(id, -1, type, new int[0][], children,
                false, options, "", "", -1, -1, action, slots));
    }

    private static Player player() {
        Player player = mock(Player.class);
        Inventory inventory = mock(Inventory.class);
        Bank bank = mock(Bank.class);
        Equipment equipment = mock(Equipment.class);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getBank()).thenReturn(bank);
        when(player.getEquipment()).thenReturn(equipment);
        when(inventory.getPrimaryWidget()).thenReturn(3214);
        when(inventory.getSecondaryWidget()).thenReturn(OptionalInt.empty());
        when(bank.getPrimaryWidget()).thenReturn(5382);
        when(equipment.getPrimaryWidget()).thenReturn(1688);
        when(player.getOverlays()).thenReturn(mock(AbstractOverlaySet.class));
        return player;
    }

    @Test
    void onlyControlsExposedByServerCanDispatch() {
        Player player = player();
        ClientInterfaceState state = new ClientInterfaceState();
        var button = new ButtonClickEvent(player, BUTTON);
        assertFalse(ClientPacketValidator.allows(player, button, state));
        new InterfaceMessageWriter(ROOT).recordInterfaceState(player, state);
        assertTrue(ClientPacketValidator.allows(player, button, state));
        state.setHidden(BUTTON, true);
        assertFalse(ClientPacketValidator.allows(player, button, state));
        state.setHidden(BUTTON, false);
        assertTrue(ClientPacketValidator.allows(player, button, state));
        assertFalse(ClientPacketValidator.allows(player, new ButtonClickEvent(player, OTHER), state));
        new CloseWindowsMessageWriter().recordInterfaceState(player, state);
        assertFalse(ClientPacketValidator.allows(player, button, state));
        state.setTab(TabIndex.SETTINGS, ROOT);
        assertTrue(ClientPacketValidator.allows(player, button, state));
        state.openWindow(PAGE, PAGE, false);
        assertFalse(ClientPacketValidator.allows(player, button, state));
        state.closeWindows();
        assertTrue(ClientPacketValidator.allows(player, button, state));
        state.setTab(TabIndex.SETTINGS, -1);
        assertFalse(ClientPacketValidator.allows(player, button, state));
    }

    @Test
    void realReaderRejectsUnauthorizedButtonBeforeDispatch() {
        Player player = mock(Player.class, RETURNS_DEEP_STUBS);
        ClientInterfaceState state = new ClientInterfaceState();
        when(player.getClient().getInterfaceState()).thenReturn(state);
        when(player.getControllers().checkEvent(any())).thenReturn(true);
        GameMessageReader<ButtonClickEvent> reader = new GameMessageReader<>() {
            @Override
            public ButtonClickEvent decode(Player sender, GameMessage packet) {
                return new ButtonClickEvent(sender, packet.getPayload().getShort(false));
            }
        };
        ByteMessage closed = ByteMessage.raw();
        closed.putShort(BUTTON);
        try {
            reader.submitMessage(player, new GameMessage(79, MessageType.FIXED, closed));
            verify(player.getPlugins(), never()).post(any(ButtonClickEvent.class));
            verify(player, never()).disconnect();
        } finally {
            closed.releaseAll();
        }
        state.openWindow(ROOT, -1, false);
        ByteMessage opened = ByteMessage.raw();
        opened.putShort(BUTTON);
        try {
            reader.submitMessage(player, new GameMessage(79, MessageType.FIXED, opened));
            verify(player.getPlugins()).post(any(ButtonClickEvent.class));
            verify(player, never()).disconnect();
        } finally {
            opened.releaseAll();
        }
    }

    @Test
    void itemAndDragActionsRequireCorrectSlotOptionAndOpenGrid() {
        Player player = player();
        ClientInterfaceState state = new ClientInterfaceState();
        Item item = mock(Item.class);
        when(item.getId()).thenReturn(995);
        new WidgetItemsMessageWriter(GRID, new Item[]{item, null}).recordInterfaceState(player, state);
        var click = new WidgetItemFirstClickEvent(player, 0, GRID, 995);
        assertFalse(ClientPacketValidator.allows(player, click, state));
        state.openWindow(ROOT, -1, false);
        assertTrue(ClientPacketValidator.allows(player, click, state));
        assertFalse(ClientPacketValidator.allows(player, new WidgetItemFirstClickEvent(player, 0, GRID, 996), state));
        assertFalse(ClientPacketValidator.allows(player, new WidgetItemFirstClickEvent(player, 1, GRID, 995), state));
        assertFalse(ClientPacketValidator.allows(player, new WidgetItemSecondClickEvent(player, 0, GRID, 995), state));
        assertTrue(ClientPacketValidator.allows(player, new ArrangeItemEvent(player, 0, 1, GRID, 0), state));
        assertFalse(ClientPacketValidator.allows(player, new ArrangeItemEvent(player, 0, 2, GRID, 0), state));
        state.clearItems(GRID);
        assertFalse(ClientPacketValidator.allows(player, click, state));
        state.closeWindows();
        assertFalse(ClientPacketValidator.allows(player, new ArrangeItemEvent(player, 0, 1, GRID, 0), state));
    }

    @Test
    void promptIsBoundToItsWindowAndOriginalItemSelection() {
        Player player = player();
        ClientInterfaceState state = new ClientInterfaceState();
        var overlay = mock(StandardInterface.class);
        var prompt = mock(NumberInput.class);
        when(player.getOverlays().getOverlay(OverlayType.WIDGET_STANDARD)).thenReturn(overlay);
        when(player.getOverlays().getOverlay(OverlayType.INPUT)).thenReturn(prompt);
        Item item = mock(Item.class);
        when(item.getId()).thenReturn(995);
        state.openWindow(ROOT, -1, false);
        state.setItems(GRID, java.util.List.of(item));
        var number = new NumberInputEvent(player, 5);
        assertFalse(ClientPacketValidator.allows(player, number, state));
        state.beginEvent(new WidgetItemFirstClickEvent(player, 0, GRID, 995));
        new NumberInputMessageWriter().recordInterfaceState(player, state);
        state.endEvent(null);
        assertTrue(ClientPacketValidator.allows(player, number, state));
        assertFalse(ClientPacketValidator.allows(player, new NumberInputEvent(player, -1), state));
        state.clearItems(GRID);
        assertFalse(ClientPacketValidator.allows(player, number, state));
        state.setItems(GRID, java.util.List.of(item));
        when(player.getOverlays().getOverlay(OverlayType.WIDGET_STANDARD)).thenReturn(mock(StandardInterface.class));
        assertFalse(ClientPacketValidator.allows(player, number, state));
    }

    @Test
    void onlyActualContinueControlOfCurrentDialogueIsAccepted() {
        Player player = player();
        ClientInterfaceState state = new ClientInterfaceState();
        var page = mock(DialogueInterface.class);
        when(page.isOpen()).thenReturn(true);
        when(player.getOverlays().getOverlay(DialogueInterface.class)).thenReturn(page);
        var request = new ContinueDialogueEvent(player, CONTINUE);
        assertFalse(ClientPacketValidator.allows(player, request, state));
        new DialogueInterfaceMessageWriter(PAGE).recordInterfaceState(player, state);
        assertTrue(ClientPacketValidator.allows(player, request, state));
        assertFalse(ClientPacketValidator.allows(player, new ContinueDialogueEvent(player, OTHER), state));
        when(player.getOverlays().containsType(OverlayType.INPUT)).thenReturn(true);
        assertFalse(ClientPacketValidator.allows(player, request, state));
        when(player.getOverlays().containsType(OverlayType.INPUT)).thenReturn(false);
        when(page.isContinueClicked()).thenReturn(true);
        assertFalse(ClientPacketValidator.allows(player, request, state));
    }

    @Test
    void playerTargetsMustBeActiveOnTheSamePlaneAndInTheActualLocalView() {
        Player source = mock(Player.class);
        Player target = mock(Player.class);
        World world = mock(World.class);
        LocalMobRepository local = mock(LocalMobRepository.class);
        when(source.getWorld()).thenReturn(world);
        when(target.getWorld()).thenReturn(world);
        when(source.getState()).thenReturn(EntityState.ACTIVE);
        when(source.isAlive()).thenReturn(true);
        when(source.getLocalMobs()).thenReturn(local);
        when(source.getPosition()).thenReturn(new Position(3200, 3200));
        when(target.getState()).thenReturn(EntityState.ACTIVE);
        when(target.isAlive()).thenReturn(true);
        when(target.getPosition()).thenReturn(new Position(3201, 3200));
        var interaction = new PlayerFourthClickEvent(source, target);
        assertFalse(ClientPacketValidator.allowsInteraction(source, interaction));
        when(local.inLocalView(target)).thenReturn(true);
        assertTrue(ClientPacketValidator.allowsInteraction(source, interaction));
        when(target.getPosition()).thenReturn(new Position(3201, 3200, 1));
        assertFalse(ClientPacketValidator.allowsInteraction(source, interaction));
        when(target.getPosition()).thenReturn(new Position(3201, 3200));
        when(target.getState()).thenReturn(EntityState.INACTIVE);
        assertFalse(ClientPacketValidator.allowsInteraction(source, interaction));
    }

    @Test
    void invalidInsertionDoesNotPartiallyMutateContainer() {
        ItemContainer container = new ItemContainer(3, StackPolicy.ALWAYS, GRID);
        Item first = new Item(995, 1);
        Item second = new Item(996, 1);
        container.set(0, first);
        container.set(1, second);
        assertThrows(IllegalArgumentException.class, () -> container.insert(0, 3));
        assertSame(first, container.get(0));
        assertSame(second, container.get(1));
        assertNull(container.get(2));
        assertFalse(container.contains(3, 995));
        assertFalse(container.contains(-1, 995));
    }
}
