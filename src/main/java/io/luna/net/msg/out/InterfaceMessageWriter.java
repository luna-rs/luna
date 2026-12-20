package io.luna.net.msg.out;

import io.luna.game.model.mob.Player;
import io.luna.net.client.ClientInterfaceState;
import io.luna.game.model.mob.overlay.StandardInterface;
import io.luna.net.codec.ByteMessage;
import io.luna.net.codec.ByteOrder;
import io.luna.net.codec.ValueType;
import io.luna.net.msg.GameMessageWriter;
import io.netty.buffer.ByteBuf;

/**
 * A {@link GameMessageWriter} implementation that opens an interface.  Use {@link StandardInterface} instead of
 * using this packet directly.
 *
 * @author lare96
 */
public final class InterfaceMessageWriter extends GameMessageWriter {

    /**
     * The interface identifier.
     */
    private final int id;

    /**
     * Creates a new {@link InterfaceMessageWriter}.
     *
     * @param id The interface identifier.
     */
    public InterfaceMessageWriter(int id) {
        this.id = id;
    }

    @Override
    public void recordInterfaceState(Player player, ClientInterfaceState state) {
        state.openWindow(id, -1, false);
    }

    @Override
    public ByteMessage write(Player player, ByteBuf buffer) {
        ByteMessage msg = ByteMessage.message(159, buffer);
        msg.putShort(id, ByteOrder.LITTLE, ValueType.ADD);
        return msg;
    }
}
