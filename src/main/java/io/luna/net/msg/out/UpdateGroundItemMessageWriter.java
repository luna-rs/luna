package io.luna.net.msg.out;

import io.luna.game.model.chunk.ChunkUpdatableMessage;
import io.luna.game.model.mob.Player;
import io.luna.net.codec.ByteMessage;
import io.luna.net.msg.GameMessageWriter;
import io.netty.buffer.ByteBuf;

/**
 * A {@link GameMessageWriter} implementation that updates an item's amount.
 *
 * @author lare96
 */
public final class UpdateGroundItemMessageWriter extends GameMessageWriter implements ChunkUpdatableMessage {

    /**
     * The offset.
     */
    private final int offset;

    /**
     * The id.
     */
    private final int id;

    /**
     * The previous amount.
     */
    private final int previousAmount;

    /**
     * The new amount.
     */
    private final int newAmount;

    /**
     * Creates a new {@link UpdateGroundItemMessageWriter}.
     *
     * @param offset The offset.
     * @param id The id.
     * @param previousAmount The previous amount.
     * @param newAmount The new amount.
     */
    public UpdateGroundItemMessageWriter(int offset, int id, int previousAmount, int newAmount) {
        this.offset = offset;
        this.id = id;
        this.previousAmount = previousAmount;
        this.newAmount = newAmount;
    }

    /**
     * Returns the updated display packet for players who load the chunk later.
     */
    public AddGroundItemMessageWriter displayMessage() {
        return new AddGroundItemMessageWriter(id, newAmount, offset);
    }

    @Override
    public ByteMessage write(Player player, ByteBuf buffer) {
        ByteMessage msg = ByteMessage.message(121, buffer);
        msg.put(offset);
        msg.putShort(id);
        msg.putShort(Math.min(previousAmount, 0xffff));
        msg.putShort(Math.min(newAmount, 0xffff));
        return msg;
    }
}
