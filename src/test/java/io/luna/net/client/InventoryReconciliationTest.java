package io.luna.net.client;

import io.luna.game.event.impl.ArrangeItemEvent;
import io.luna.game.model.def.WidgetDefinition;
import io.luna.game.model.def.WidgetDefinition.WidgetType;
import io.luna.game.model.item.Inventory;
import io.luna.game.model.item.Item;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex;
import io.luna.net.codec.*;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.in.ArrangeItemMessageReader;
import io.luna.net.msg.out.WidgetItemsMessageWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.mockito.ArgumentCaptor;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

final class InventoryReconciliationTest {
    private static final int BOW=861;
    @BeforeAll static void definitions() {
        for(int id:new int[]{3214,5064,7423,5382}) {
            if (WidgetDefinition.ALL.get(id).isEmpty()) WidgetDefinition.ALL.storeDefinition(new WidgetDefinition(id,-1,WidgetType.ITEM_GRID,new int[0][],new Integer[0],false,new String[0],"","",-1,-1,0,28));
        }
        if (WidgetDefinition.ALL.get(3213).isEmpty()) WidgetDefinition.ALL.storeDefinition(new WidgetDefinition(3213,-1,WidgetType.CONTAINER,new int[0][],new Integer[]{3214},false,new String[0],"","",-1,-1,0,0));
    }
    static final class Fixture {
        final Player player=mock(Player.class,RETURNS_DEEP_STUBS);
        final Inventory inventory=new Inventory(player);
        final ClientInterfaceState state=new ClientInterfaceState();
        Fixture(boolean authorized,int widget) {
            inventory.setListeners();
            when(player.getInventory()).thenReturn(inventory);
            when(player.getClient().getInterfaceState()).thenReturn(state);
            when(player.getControllers().checkEvent(any())).thenReturn(true);
            if(authorized) state.setTab(TabIndex.INVENTORY,widget==3214?3213:widget);
            if(widget==5064 || widget==7423) inventory.setSecondaryWidget(widget);
        }
        void send(int from,int to,int widget,boolean simulated) {
            var bytes=ByteMessage.raw();
            bytes.putShort(to,ByteOrder.LITTLE,ValueType.ADD); bytes.put(0,ValueType.ADD); bytes.putShort(widget,ValueType.ADD); bytes.putShort(from,ByteOrder.LITTLE);
            try {
                var reader=new ArrangeItemMessageReader(); var msg=new GameMessage(123,MessageType.FIXED,bytes);
                if(simulated) reader.submitSimulatedMessage(player,msg); else reader.submitMessage(player,msg);
            } finally {bytes.releaseAll();}
        }
        List<WidgetItemsMessageWriter> snapshots(int count) {
            var capture=ArgumentCaptor.forClass(WidgetItemsMessageWriter.class);
            verify(player,times(count)).queue(capture.capture());
            verify(player,never()).disconnect();
            return capture.getAllValues();
        }
        void assertSnapshot(WidgetItemsMessageWriter writer,int widget,int expectedBowSlot) {
            var message=writer.toGameMessage(player); assertNotNull(message); assertEquals(206,message.getOpcode());
            var payload=message.getPayload();
            try {
                assertEquals(widget,payload.getShort(false)); assertEquals(28,payload.getShort(false));
                for(int slot=0;slot<28;slot++) {
                    int item=payload.getShort(false,ByteOrder.LITTLE,ValueType.ADD)-1;
                    int quantity=payload.get(false,ValueType.NEGATE);
                    assertEquals(slot==expectedBowSlot?BOW:-1,item,"slot "+slot);
                    assertEquals(slot==expectedBowSlot?1:0,quantity,"quantity "+slot);
                }
            } finally { payload.releaseAll(); }
        }
    }
    @Test void actionLockedArrangeRepairsPredictionWithoutDispatch() {
        var f=new Fixture(true,3214); f.inventory.set(24,new Item(BOW));
        when(f.player.isActionLocked()).thenReturn(true);
        f.send(24,25,3214,false);
        verify(f.player.getPlugins(),never()).post(any(ArrangeItemEvent.class));
        var writer=f.snapshots(1).getFirst();
        f.assertSnapshot(writer,3214,24);
    }
    @Test void unauthorizedWidgetAndInvalidSlotStillRestoreOwnInventory() {
        var f=new Fixture(false,3214); f.inventory.set(24,new Item(BOW));
        f.send(24,25,3214,false);
        verify(f.player.getPlugins(),never()).post(any(ArrangeItemEvent.class));
        f.assertSnapshot(f.snapshots(1).getFirst(),3214,24);
        var invalid=new Fixture(true,3214); invalid.inventory.set(24,new Item(BOW)); invalid.send(24,28,3214,false);
        verify(invalid.player.getPlugins(),never()).post(any(ArrangeItemEvent.class));
        invalid.assertSnapshot(invalid.snapshots(1).getFirst(),3214,24);
    }
    @Test void acceptedArrangeRepairsAllSlotsAfterMutation() {
        var f=new Fixture(true,3214); f.inventory.set(24,new Item(BOW));
        var plugins=f.player.getPlugins();
        doAnswer(call->{var event=(ArrangeItemEvent)call.getArgument(0); f.inventory.swap(event.getFromIndex(),event.getToIndex()); return null;}).when(plugins).post(any(ArrangeItemEvent.class));
        f.send(24,25,3214,false);
        verify(f.player.getPlugins()).post(any(ArrangeItemEvent.class));
        f.assertSnapshot(f.snapshots(1).getFirst(),3214,25);
    }
    @Test void acceptedNoopAndSecondaryInventoryStillSendAuthoritativeImage() {
        var f=new Fixture(true,5064); f.inventory.set(24,new Item(BOW));
        var plugins=f.player.getPlugins();
        doAnswer(call->{var event=(ArrangeItemEvent)call.getArgument(0); f.inventory.swap(event.getFromIndex(),event.getToIndex()); return null;}).when(plugins).post(any(ArrangeItemEvent.class));
        f.send(25,26,5064,false);
        var snapshots=f.snapshots(2);
        f.assertSnapshot(snapshots.get(0),3214,24); f.assertSnapshot(snapshots.get(1),5064,24);
    }
    @Test void unrelatedBankAndSimulatedMessagesDoNotRefreshInventory() {
        var bank=new Fixture(false,5382); bank.send(1,2,5382,false); bank.snapshots(0);
        var bot=new Fixture(true,3214); bot.send(1,2,3214,true); bot.snapshots(0);
    }
}





