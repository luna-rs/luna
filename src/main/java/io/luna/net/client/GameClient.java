package io.luna.net.client;

import io.luna.game.LogoutService;
import io.luna.game.LogoutService.LogoutRequest;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.bot.PlayerAutomation;
import io.luna.game.model.mob.bot.io.BotClient;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.GameMessageReader;
import io.luna.net.msg.GameMessageRepository;
import io.luna.net.msg.GameMessageWriter;
import io.netty.channel.Channel;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Represents an active, post-login client connection responsible for encoding, decoding,
 * and queuing game messages between the server and a logged-in player.
 * <p>
 * Each {@link GameClient} instance is bound to a single {@link Player} and operates on a
 * dedicated {@link Channel} after successful login. Incoming messages are decoded and queued
 * into {@link #pendingReadMessages}, while outgoing messages are encoded and stored in
 * {@link #pendingWriteMessages} until the next flush cycle.
 * </p>
 *
 * <p>
 * This class provides thread-safe message queuing and controlled flushing at the end of each
 * game tick. It also integrates with the {@link LogoutService} to ensure a clean player logout
 * sequence when the client disconnects.
 * </p>
 *
 * @author lare96
 */
public class GameClient extends Client<GameMessage> {

    /**
     * The maximum number of incoming messages that can be processed in a single game cycle.
     */
    private static final int MAX_READ_MESSAGES = 100;

    /**
     * Allows queued client input to survive a short delay on the game thread.
     */
    static final int MAX_PENDING_READ_MESSAGES = 1024;
    static final int MAX_PENDING_READ_BYTES = 256 * 1024;

    /**
     * The logger.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * A queue of decoded messages awaiting processing.
     */
    final PendingReadMessages pendingReadMessages = new PendingReadMessages();

    /**
     * A queue of outgoing messages held back until the game encoder is installed on the channel. Only used while
     * {@link #holdingOutgoing} is {@code true}.
     */
    private final Queue<GameMessage> heldMessages = new ConcurrentLinkedQueue<>();

    /**
     * If outgoing messages are being held in {@link #heldMessages} instead of written to the channel. Set during the
     * final login handshake, when the channel pipeline can't yet encode {@link GameMessage} types.
     */
    private volatile boolean holdingOutgoing;

    /**
     * The message repository that maps opcodes to their corresponding {@link GameMessageReader}.
     */
    protected final GameMessageRepository repository;

    /**
     * Indicates whether this client is currently pending logout.
     * <p>
     * This flag ensures logout requests are submitted only once per player.
     * </p>
     */
    private final AtomicBoolean pendingLogout = new AtomicBoolean();

    /**
     * The player instance.
     */
    private final Player player;

    /** The client interfaces and item grids exposed by this connection. */
    private final ClientInterfaceState interfaceState = new ClientInterfaceState();

    public ClientInterfaceState getInterfaceState() {
        return interfaceState;
    }

    /**
     * If the next logout should be forced (will logout while in combat, etc).
     */
    private volatile boolean forcedLogout;

    /**
     * The game initiated the disconnect, so this connection cannot be resumed.
     */
    private volatile boolean intentionalDisconnect;

    /**
     * The old logout deadline, retained until the replacement login handshake succeeds.
     */
    private volatile Instant reconnectDeadline;

    /**
     * Creates a new {@link GameClient} bound to the given network channel and player.
     *
     * @param channel The Netty channel for this connection.
     * @param repository The message repository used to decode incoming packets.
     * @param player The player instance associated with this client.
     */
    public GameClient(Channel channel, GameMessageRepository repository, Player player) {
        super(channel);
        this.repository = repository;
        this.player = player;
    }

    @Override
    public void onInactive() {
        releasePendingMessages();
        sendLogoutRequest();
    }

    @Override
    public void onMessageReceived(GameMessage msg) {
        if (!pendingReadMessages.offer(msg)) {
            msg.getPayload().releaseAll();
            channel.close();
        }
    }

    /**
     * Queues trusted game-thread input from a simulated client.
     *
     * @param msg The synthetic game message.
     */
    protected final void queueSimulatedReadMessage(GameMessage msg) {
        pendingReadMessages.add(msg);
    }

    /**
     * @return {@code true} if queued input is still waiting for the next input phase.
     */
    protected final boolean hasPendingReadMessages() {
        return !pendingReadMessages.isEmpty();
    }

    /**
     * Discards queued synthetic game messages while keeping the simulated client open.
     */
    protected final void clearSimulatedReadMessages() {
        pendingReadMessages.clear();
    }

    /**
     * Processes all queued decoded messages up to {@link #MAX_READ_MESSAGES} per tick.
     * <p>
     * For each message, retrieves the associated {@link GameMessageReader} from the
     * {@link #repository}, and delegates message handling to the appropriate plugin or system
     * listener. Any unrecognized opcodes are logged as warnings.
     * </p>
     *
     * <p>
     * Each message is released after processing to return its underlying buffer to Netty’s
     * reference pool.
     * </p>
     */
    public void handleDecodedMessages() {
        if (reconnectDeadline != null) {
            return;
        }
        boolean simulated = this instanceof BotClient;
        int processed = 0;
        GameMessage msg;
        while (processed++ < MAX_READ_MESSAGES && (msg = pendingReadMessages.poll()) != null) {
            try {
                GameMessageReader<?> reader = repository.get(msg.getOpcode());
                if (reader == null) {
                    logger.warn("No assigned reader for opcode {}, size {}", msg.getOpcode(), msg.getSize());
                    continue;
                }
                if (!simulated &&
                        player instanceof Bot controller && controller.isAutomationActive() &&
                        PlayerAutomation.interrupts(reader)) {
                    controller.stopAutomation();
                }
                if (simulated) {
                    reader.submitSimulatedMessage(player, msg);
                } else {
                    reader.submitMessage(player, msg);
                }
            } catch (Exception e) {
                logger.error("Error reading packet {}.", msg.getOpcode(), e);
            } finally {
                msg.getPayload().releaseAll();
            }
        }
        try {
            player.getWalking().processClickRoute();
        } catch (Exception e) {
            logger.error("{} failed in applying a deferred walking click.", player, e);
            player.disconnect();
        }
    }

    /**
     * Queues an outgoing message for transmission to the client.
     * <p>
     * The message is built using the specified {@link GameMessageWriter} and written to the channel asynchronously.
     * Messages are not flushed immediately but will be sent collectively when {@link #flush()} is called at the end of
     * the cycle.
     *
     * @param writer The writer responsible for building the message to send.
     */
    public void queue(GameMessageWriter writer) {
        GameMessage msg = writer.toGameMessage(player);
        if (msg == null) {
            return;
        }
        writer.recordInterfaceState(player, interfaceState);
        if (holdingOutgoing) {
            heldMessages.add(msg);
            return;
        }
        write(msg);
    }

    /**
     * Writes a built message to the channel on its event loop, releasing the payload if it can't be sent.
     *
     * @param msg The message to write.
     */
    private void write(GameMessage msg) {
        if (!channel.isActive()) {
            msg.getPayload().releaseAll();
            return;
        }
        try {
            channel.eventLoop().execute(() -> {
                if (channel.isActive()) {
                    channel.write(msg).addListener(future -> {
                        // Netty won't release our payload if the write fails (e.g. no encoder for the message).
                        if (!future.isSuccess() && msg.getPayload().refCnt() > 0) {
                            msg.getPayload().releaseAll();
                        }
                    });
                } else if (msg.getPayload().refCnt() > 0) {
                    msg.getPayload().releaseAll();
                }
            });
        } catch (RejectedExecutionException stopped) {
            msg.getPayload().releaseAll();
            throw stopped;
        }
    }

    /**
     * Starts holding outgoing messages instead of writing them. Used during the final login handshake, since messages
     * queued before the game encoder is installed can't be encoded. Must be paired with {@link #releaseHeldMessages()}.
     */
    public void holdOutgoingMessages() {
        holdingOutgoing = true;
    }

    /**
     * Stops holding outgoing messages and writes everything that was held, in order. Should be called once the game
     * encoder has been installed on the channel.
     */
    public void releaseHeldMessages() {
        holdingOutgoing = false;
        GameMessage msg;
        while ((msg = heldMessages.poll()) != null) {
            write(msg);
        }
    }

    /**
     * Releases all pending inbound messages without processing them.
     * <p>
     * This is typically used when the channel closes before pending messages can be processed, ensuring that retained
     * buffers do not cause memory leaks.
     */
    public void releasePendingMessages() {
        if (this instanceof BotClient) {
            pendingReadMessages.clear();
        } else {
            pendingReadMessages.close();
        }
        GameMessage msg;
        while ((msg = heldMessages.poll()) != null) {
            if (msg.getPayload().refCnt() > 0) {
                msg.getPayload().releaseAll();
            }
        }
    }

    /**
     * Flushes all queued messages to the client immediately.
     * <p>
     * This method should be called sparingly, as it triggers a full I/O flush on the underlying Netty channel.
     * Normally invoked once per game cycle.
     * </p>
     * <p>
     * If the channel is inactive, all pending messages are released instead.
     * </p>
     */
    public void flush() {
        if (channel.isActive()) {
            channel.eventLoop().submit(channel::flush);
        }
    }

    /**
     * Sends a logout request for this player to the {@link LogoutService}.
     * <p>
     * The request is submitted only once, even if multiple disconnects or errors occur.
     * </p>
     */
    public void sendLogoutRequest() {
        if (player.getClient() == this && pendingLogout.compareAndSet(false, true)) {
            LogoutService logoutService = player.getWorld().getLogoutService();
            GameClient detached = !player.isBot() && isDetachedForReconnect() ? this : null;
            logoutService.submit(player.getUsername(), new LogoutRequest(player, detached, reconnectDeadline));
        }
    }

    /**
     * Marks an explicit or server-initiated disconnect.
     */
    public void disallowReconnect() {
        intentionalDisconnect = true;
    }

    /**
     * @return Whether this transport ended without an explicit or forced logout.
     */
    public boolean isDetachedForReconnect() {
        return !channel.isActive() && !intentionalDisconnect && !forcedLogout;
    }

    /**
     * Carries the previous transport's logout deadline while this handshake is in flight.
     *
     * @param deadline The original logout deadline.
     */
    public void retainReconnectDeadline(Instant deadline) {
        reconnectDeadline = deadline;
    }

    /**
     * Completes the reconnect handshake. A subsequent disconnect starts its own logout window.
     */
    public void completeReconnectHandshake() {
        reconnectDeadline = null;
    }

    /**
     * @return {@code true} if logout has been requested, otherwise {@code false}.
     */
    public boolean isPendingLogout() {
        return pendingLogout.get();
    }

    /**
     * @return The username associated with this game connection.
     */
    public String getUsername() {
        return player.getUsername();
    }

    /**
     * @return If the next logout should be forced (will logout while in combat, etc).
     */
    public boolean isForcedLogout() {
        return forcedLogout;
    }

    /**
     * Sets if the next logout should be forced.
     *
     * @param forcedLogout The new value.
     */
    public void setForcedLogout(boolean forcedLogout) {
        this.forcedLogout = forcedLogout;
    }

    /**
     * @return The game message repository.
     */
    public GameMessageRepository getRepository() {
        return repository;
    }

    /**
     * Owns the inbound buffer backlog and its byte count across the network and game threads.
     *
     * @author lare96
     */
    static final class PendingReadMessages {
        private final Queue<GameMessage> messages = new ArrayDeque<>();
        private long bytes;
        private boolean closed;

        synchronized boolean offer(GameMessage msg) {
            if (closed) {
                return false;
            }
            if (messages.size() >= MAX_PENDING_READ_MESSAGES || bytes + msg.getSize() > MAX_PENDING_READ_BYTES) {
                close();
                return false;
            }
            add(msg);
            return true;
        }

        synchronized void add(GameMessage msg) {
            messages.add(msg);
            bytes += msg.getSize();
        }

        synchronized GameMessage poll() {
            GameMessage msg = messages.poll();
            if (msg != null) {
                bytes -= msg.getSize();
            }
            return msg;
        }

        synchronized boolean isEmpty() {
            return messages.isEmpty();
        }

        synchronized void clear() {
            GameMessage msg;
            while ((msg = poll()) != null) {
                msg.getPayload().releaseAll();
            }
        }

        synchronized void close() {
            closed = true;
            clear();
        }
    }
}
