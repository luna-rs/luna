package io.luna.net.msg.in;

import io.luna.game.event.impl.GroundItemClickEvent;
import io.luna.game.event.impl.GroundItemClickEvent.GroundItemSecondClickEvent;
import io.luna.game.event.impl.GroundItemClickEvent.PickupItemEvent;
import io.luna.game.model.EntityState;
import io.luna.game.model.Position;
import io.luna.game.model.item.GroundItem;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.bot.Bot;
import io.luna.net.codec.ByteOrder;
import io.luna.net.codec.ValueType;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.GameMessageReader;

/**
 * A {@link GameMessageReader} implementation that intercepts data sent on ground item clicks.
 *
 * @author lare96
 */
public final class GroundItemClickMessageReader extends GameMessageReader<GroundItemClickEvent> {

    @Override
    public GroundItemClickEvent decode(Player player, GameMessage msg) {
        int opcode = msg.getOpcode();
        int itemId;
        int itemX;
        int itemY;
        switch (opcode) {
            case 54:
                itemId = msg.getPayload().getShort(false, ValueType.ADD);
                itemY = msg.getPayload().getShort(false, ByteOrder.LITTLE);
                itemX = msg.getPayload().getShort(false);
                return new GroundItemSecondClickEvent(player, findItem(player, msg, itemId, itemX, itemY));
            case 71:
                itemId = msg.getPayload().getShort(false, ByteOrder.LITTLE, ValueType.ADD);
                itemX = msg.getPayload().getShort(false, ByteOrder.LITTLE, ValueType.ADD);
                itemY = msg.getPayload().getShort(false, ValueType.ADD);
                return new PickupItemEvent(player, findItem(player, msg, itemId, itemX, itemY));
        }
        throw new IllegalStateException("Invalid opcode [" + opcode + "]");
    }

    @Override
    public boolean validate(Player player, GroundItemClickEvent event) {
        return event.getGroundItem() != null;
    }

    /**
     * Resolves the simulated client's exact pile, or the first available match for an ordinary click.
     *
     * @return The ground item found, {@code null} if nothing was found.
     */
    private GroundItem findItem(Player player, GameMessage message, int id, int x, int y) {
        Position itemPosition = new Position(x, y, player.getPosition().getZ());
        GroundItem target = message.getGroundItemTarget();
        if (target != null && player instanceof Bot) {
            return target.getState() == EntityState.ACTIVE && target.getId() == id
                    && target.getWorld() == player.getWorld() && target.getPosition().equals(itemPosition)
                    && target.isVisibleTo(player) ? target : null;
        }
        return player.getWorld().getItems().findAll(itemPosition).
                filter(item -> item.getId() == id &&
                        item.isVisibleTo(player)).findFirst().orElse(null);
    }
}
