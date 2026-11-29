package io.luna.net.client;

import io.luna.game.model.mob.Player;
import io.luna.net.codec.ByteMessage;
import io.luna.net.codec.MessageType;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.GameMessageRepository;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Covers decoded input admission and buffer ownership without sending network traffic.
 *
 * @author lare96
 */
final class GameClientInputLimitsTest {
    @Test
    void exceedingPacketLimitClosesAndReleasesInboundQueue() {
        var channel = new EmbeddedChannel();
        var client = client(channel);
        var accepted = new ArrayList<GameMessage>();
        for (int i = 0; i < GameClient.MAX_PENDING_READ_MESSAGES; i++) {
            var msg = message(255);
            client.onMessageReceived(msg);
            accepted.add(msg);
        }
        assertTrue(channel.isActive());
        var rejected = message(1);
        client.onMessageReceived(rejected);

        assertFalse(channel.isActive());
        assertNull(client.pendingReadMessages.poll());
        assertEquals(0, rejected.getPayload().refCnt());
        for (var msg : accepted) {
            assertEquals(0, msg.getPayload().refCnt());
        }
        var late = message(1);
        client.onMessageReceived(late);
        assertEquals(0, late.getPayload().refCnt());
        channel.finishAndReleaseAll();
    }

    @Test
    void pollingReclaimsByteBudgetAndDisconnectReleasesRemainingInput() {
        var channel = new EmbeddedChannel();
        var client = client(channel);
        var msg = message(GameClient.MAX_PENDING_READ_BYTES - 1);
        client.onMessageReceived(msg);
        assertSame(msg, client.pendingReadMessages.poll());
        msg.getPayload().releaseAll();
        var next = message(GameClient.MAX_PENDING_READ_BYTES);
        client.onMessageReceived(next);
        assertTrue(channel.isActive());

        var overflow = message(1);
        client.onMessageReceived(overflow);
        assertFalse(channel.isActive());
        assertEquals(0, next.getPayload().refCnt());
        assertEquals(0, overflow.getPayload().refCnt());
        channel.finishAndReleaseAll();
    }

    @Test
    void explicitCleanupClosesAdmissionAndReleasesOnlyOwnedQueuedMessages() {
        var channel = new EmbeddedChannel();
        var client = client(channel);
        var inFlight = message(1);
        var pending = message(1);
        client.onMessageReceived(inFlight);
        client.onMessageReceived(pending);
        assertSame(inFlight, client.pendingReadMessages.poll());
        client.releasePendingMessages();
        client.releasePendingMessages();
        assertEquals(0, pending.getPayload().refCnt());
        assertEquals(1, inFlight.getPayload().refCnt());
        inFlight.getPayload().releaseAll();
        channel.finishAndReleaseAll();
    }

    private static GameClient client(EmbeddedChannel channel) {
        Client.setIpAddress(channel, "192.0.2.10");
        return new GameClient(channel, mock(GameMessageRepository.class), mock(Player.class));
    }

    private static GameMessage message(int bytes) {
        return new GameMessage(0, MessageType.VAR_SHORT, ByteMessage.wrap(Unpooled.buffer(bytes).writeZero(bytes)));
    }
}
