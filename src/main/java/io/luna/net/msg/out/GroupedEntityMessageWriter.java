package io.luna.net.msg.out;

import com.google.common.collect.Lists;
import io.luna.game.model.Position;
import io.luna.game.model.chunk.ChunkRepository;
import io.luna.game.model.chunk.ChunkUpdatableMessage;
import io.luna.game.model.mob.Player;
import io.luna.net.codec.ByteMessage;
import io.luna.net.codec.MessageType;
import io.luna.net.codec.ValueType;
import io.luna.net.msg.GameMessageWriter;
import io.netty.buffer.ByteBuf;

import java.util.Collection;
import java.util.List;

import static com.google.common.base.Preconditions.checkState;

/**
 * A {@link GameMessageWriter} implementation that adds collection of stationary entities to a chunk.
 *
 * @author lare96
 */
public final class GroupedEntityMessageWriter extends GameMessageWriter {

    /**
     * Conservative bound on a revision 377 chunk subpacket, including its opcode byte.
     */
    private static final int MAX_SUBPACKET_BYTES = 32;

    /**
     * Leaves space for the two placement coordinates in a variable-short frame.
     */
    private static final int MAX_SUBPACKETS = (0xffff - 2) / MAX_SUBPACKET_BYTES;

    /**
     * The base position.
     */
    private final Position basePosition;

    /**
     * The placement position.
     */
    private final Position placementPosition;

    /**
     * The messages to write.
     */
    private final Collection<ChunkUpdatableMessage> messages;

    /**
     * Creates a new {@link GroupedEntityMessageWriter}.
     *
     * @param basePosition The base position.
     * @param placementChunkRepository The placement position.
     * @param messages The messages to write.
     */
    private GroupedEntityMessageWriter(Position basePosition, ChunkRepository placementChunkRepository, Collection<ChunkUpdatableMessage> messages) {
        this.basePosition = basePosition;
        this.placementPosition = placementChunkRepository.getChunk().getAbsPosition();
        this.messages = messages;
    }

    /**
     * Splits ordered chunk updates into frames that fit the revision 377 length field.
     */
    public static List<GroupedEntityMessageWriter> batches(Position basePosition, ChunkRepository chunk,
                                                          List<ChunkUpdatableMessage> messages) {
        return Lists.partition(messages, MAX_SUBPACKETS).stream()
                .map(batch -> new GroupedEntityMessageWriter(basePosition, chunk, batch))
                .toList();
    }

    @Override
    public ByteMessage write(Player player, ByteBuf buffer) {
        ByteMessage mainMsg = ByteMessage.message(183, MessageType.VAR_SHORT, buffer);
        mainMsg.put(placementPosition.getLocalX(basePosition));
        mainMsg.put(placementPosition.getLocalY(basePosition), ValueType.ADD);
        for (ChunkUpdatableMessage updatableMessage : messages) {
            GameMessageWriter subMsg = (GameMessageWriter) updatableMessage;
            ByteBuf pooledBuf = ByteMessage.pooledBuffer();
            try {
                ByteMessage buf = subMsg.write(player, pooledBuf);
                checkState(buf.getBuffer().readableBytes() < MAX_SUBPACKET_BYTES,
                        "Chunk subpacket exceeds the grouped frame size bound.");
                mainMsg.put(buf.getOpcode());
                mainMsg.putBytes(buf);
            } finally {
                pooledBuf.release(pooledBuf.refCnt());
            }
        }
        return mainMsg;
    }
}
