package io.luna.game.model.mob.bot.io;

import io.luna.game.model.mob.bot.Bot;
import io.luna.net.client.GameClient;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.GameMessageRepository;
import io.luna.net.msg.GameMessageWriter;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Queue;

/**
 * A specialized {@link GameClient} implementation that simulates network communication for {@link Bot}
 * instances. Bot networking is entirely artificial and handled in-memory, making all I/O operations instantaneous.
 * <p>
 * The {@link BotClient} architecture mirrors a real client session:
 * <ul>
 *     <li>{@link #queue(GameMessageWriter)} simulates sending server messages to the bot.</li>
 *     <li>{@link #flush()} delivers all queued server messages to the bot’s {@link BotInputMessageHandler}.</li>
 *     <li>{@link #queueSimulated(GameMessage)} simulates incoming packets from the bot to the server.</li>
 * </ul>
 *
 * @author lare96
 */
public final class BotClient extends GameClient {

    /**
     * Handles incoming (server -> bot) messages.
     */
    private final BotInputMessageHandler input;

    /**
     * Handles outgoing (bot -> server) messages.
     */
    private final BotOutputMessageHandler output;

    /**
     * All pending messages awaiting delivery to the bot, finalized when {@link #flush()} is called.
     */
    private final Queue<PendingObservation> pendingWriteMessages = new ArrayDeque<>(0);

    private record PendingObservation(BotMessage<?> message, BotInputMessageHandler.Observation observation) {
    }

    /**
     * The bot.
     */
    private final Bot bot;

    /**
     * Creates a new {@link BotClient}.
     *
     * @param bot The bot.
     * @param repository The message repository.
     */
    public BotClient(Bot bot, GameMessageRepository repository) {
        super(BotChannel.CHANNEL, repository, bot);
        this.bot = bot;
        input = new BotInputMessageHandler(bot);
        output = new BotOutputMessageHandler(this);
    }

    /**
     * Should never be called, since bots don't receive packets through Netty.
     */
    @Override
    public void onMessageReceived(GameMessage msg) {
        throw new IllegalStateException("Unexpected: " + bot.getUsername() + " calling onMessageReceived.");
    }

    /**
     * Simulates a server -> client send.
     */
    @Override
    public void queue(GameMessageWriter msg) {
        BotInputMessageHandler.Observation observation = input.observation(msg.getClass());
        if (observation == null) {
            return;
        }
        synchronized (pendingWriteMessages) {
            if (input.observation(msg.getClass()) != observation) {
                return;
            }
            if (pendingWriteMessages.size() == BotInputMessageHandler.MAX_PENDING_MESSAGES) {
                pendingWriteMessages.poll();
            }
            pendingWriteMessages.add(new PendingObservation(new BotMessage<>(msg, Instant.now()), observation));
        }
    }

    /**
     * Transfers queued messages from the server to the bot’s input buffer.
     */
    @Override
    public void flush() {
        synchronized (pendingWriteMessages) {
            PendingObservation pending;
            while ((pending = pendingWriteMessages.poll()) != null) {
                if (input.observation(pending.message().getMessage().getClass()) == pending.observation()) {
                    input.add(pending.message());
                }
            }
        }
    }

    /**
     * Queues a {@link GameMessage} to be simulated as an incoming packet from the bot to the server. This mimics
     * client-originated packets.
     *
     * @param msg The message to simulate.
     */
    public void queueSimulated(GameMessage msg) {
        if (bot.isConnectedPlayer() && !bot.isAutomationActive()) {
            msg.getPayload().releaseAll();
            return;
        }
        queueSimulatedReadMessage(msg);
    }

    /**
     * @return {@code true} if a simulated click or other input has been queued but not yet handled.
     */
    public boolean hasPendingSimulatedInput() {
        return hasPendingReadMessages();
    }

    /**
     * Discards pending synthetic input and observations when human control resumes. Game-thread only.
     */
    public void clearAutomationMessages() {
        clearSimulatedReadMessages();
        synchronized (pendingWriteMessages) {
            pendingWriteMessages.clear();
            input.clear();
        }
    }

    /**
     * @return The bot instance.
     */
    public Bot getBot() {
        return bot;
    }

    /**
     * @return Handles incoming (server -> bot) messages.
     */
    public BotInputMessageHandler getInput() {
        return input;
    }

    /**
     * @return Handles outgoing (bot -> server) messages.
     */
    public BotOutputMessageHandler getOutput() {
        return output;
    }
}
