package io.luna.net.msg.in;

import game.content.monkeyMadness.HangarPuzzle;
import game.content.treasureTrails.TrailPuzzle;
import game.item.degradable.jewellery.TeleportJewellery;
import io.luna.game.event.impl.ItemClickEvent;
import io.luna.game.event.impl.ItemClickEvent.ItemFifthClickEvent;
import io.luna.game.event.impl.ItemClickEvent.ItemFirstClickEvent;
import io.luna.game.event.impl.ItemClickEvent.ItemFourthClickEvent;
import io.luna.game.event.impl.ItemClickEvent.ItemThirdClickEvent;
import io.luna.game.model.def.ItemDefinition;
import io.luna.game.model.item.Equipment;
import io.luna.game.model.mob.Player;
import io.luna.net.codec.ByteMessage;
import io.luna.net.codec.ByteOrder;
import io.luna.net.codec.ValueType;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.GameMessageReader;

/**
 * A {@link GameMessageReader} implementation that intercepts data sent on item clicks.
 *
 * @author lare96
 */
public final class ItemClickMessageReader extends GameMessageReader<ItemClickEvent> {

    @Override
    public ItemClickEvent decode(Player player, GameMessage msg) {
        int opcode = msg.getOpcode();
        ByteMessage payload = msg.getPayload();

        int id;
        int index;
        int interfaceId;
        switch (opcode) {
            case 203:
                interfaceId = payload.getShort(true, ValueType.ADD);
                index = payload.getShort(false, ByteOrder.LITTLE);
                id = payload.getShort(true, ByteOrder.LITTLE);
                return new ItemFirstClickEvent(player, id, index, interfaceId);
            case 161:
                index = payload.getShort(false, ByteOrder.LITTLE, ValueType.ADD);
                id = payload.getShort(false, ByteOrder.LITTLE, ValueType.ADD);
                interfaceId = payload.getShort(false, ByteOrder.LITTLE);
                return new ItemThirdClickEvent(player, id, index, interfaceId);
            case 228:
                index = payload.getShort(true, ByteOrder.LITTLE);
                id = payload.getShort(false, ValueType.ADD);
                interfaceId = payload.getShort(true);
                return new ItemFourthClickEvent(player, id, index, interfaceId);
            case 4:
                index = payload.getShort(false, ByteOrder.LITTLE);
                id = payload.getShort(false, ByteOrder.LITTLE, ValueType.ADD);
                interfaceId = payload.getShort(false, ByteOrder.LITTLE, ValueType.ADD);
                return new ItemFifthClickEvent(player, id, index, interfaceId);
        }
        throw new IllegalStateException("invalid opcode");
    }

    @Override
    public boolean validate(Player player, ItemClickEvent event) {
        if (!ItemDefinition.isIdValid(event.getId()) ||
                event.getIndex() < 0 ||
                event.getInterfaceId() <= 0) {
            return false;
        }

        if (event.getInterfaceId() == 3214) {
            return player.getInventory().contains(event.getIndex(), event.getId());
        }
        if (event.getInterfaceId() == player.getEquipment().getPrimaryWidget()) {
            int slot = event.getIndex();
            if (!(event instanceof ItemFourthClickEvent) || (slot != Equipment.RING && slot != Equipment.AMULET) ||
                    !player.getEquipment().contains(slot, event.getId())) {
                return false;
            }
            for (TeleportJewellery jewellery : TeleportJewellery.values()) {
                if (jewellery.charges(event.getId()) > 0) {
                    return true;
                }
            }
            return false;
        }
        if (event instanceof ItemFifthClickEvent && event.getInterfaceId() == 6980) {
            return TrailPuzzle.INSTANCE.validClick(player, event.getIndex(), event.getId());
        }
        if (event instanceof ItemFifthClickEvent && event.getInterfaceId() == HangarPuzzle.GRID) {
            return HangarPuzzle.INSTANCE.validClick(player, event.getIndex(), event.getId());
        }
        return false;
    }

    @Override
    public void handle(Player player, ItemClickEvent event){
        if (event.getInterfaceId() != 6980 && event.getInterfaceId() != HangarPuzzle.GRID) {
            player.getOverlays().closeWindows();
        }
    }
}
