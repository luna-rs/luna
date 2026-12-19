package io.luna.net.dashboard;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.util.concurrent.Future;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * An open answer that pushes Server Sent Events to a browser's {@code EventSource}.
 * <p>
 * Use it on the connection's event loop, except for {@link #execute}. Nothing is queued for a browser that has not
 * taken what it was sent before: the event is skipped, since a newer one follows.
 *
 * @author cbartram
 */
final class EventStream {

    /**
     * How long the browser waits before it opens a lost stream again.
     */
    private static final int RETRY_MILLIS = 3000;

    private final Channel channel;

    /**
     * Whether {@link #end} was called, after which nothing is sent even if the connection is still closing.
     */
    private boolean ended;

    /**
     * @param channel A connection that has sent the headers of a chunked answer.
     */
    EventStream(Channel channel) {
        this.channel = channel;
        write(bytes("retry: " + RETRY_MILLIS + "\n\n"));
    }

    /**
     * Sends an event.
     *
     * @param name The event's name.
     * @param json The event's data, on a single line.
     * @return Whether it was sent, rather than skipped.
     */
    boolean send(String name, byte[] json) {
        if (!isReady()) {
            return false;
        }
        write(bytes("event: " + name + "\ndata: "), json, bytes("\n\n"));
        return true;
    }

    /**
     * Sends a comment at a fixed interval until the stream closes, which shows proxies that the stream is alive and
     * finds out when the browser is gone.
     *
     * @param beforeEach Runs before each comment. It may end the stream.
     */
    void heartbeat(int seconds, Runnable beforeEach) {
        Future<?> heartbeat = channel.eventLoop().scheduleWithFixedDelay(() -> {
            beforeEach.run();
            if (isReady()) {
                write(bytes(": heartbeat\n\n"));
            }
        }, seconds, seconds, TimeUnit.SECONDS);
        onClose(() -> heartbeat.cancel(false));
    }

    /**
     * Runs a task once the stream closes, or now if it has. The browser, the server or a timeout may close it.
     */
    void onClose(Runnable task) {
        channel.closeFuture().addListener(closed -> task.run());
    }

    /**
     * Runs a task on the stream's event loop. Safe to call from any thread.
     */
    void execute(Runnable task) {
        channel.eventLoop().execute(task);
    }

    /**
     * Ends the stream. Calling it again has no effect.
     */
    void end() {
        if (!ended) {
            ended = true;
            channel.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT).addListener(ChannelFutureListener.CLOSE);
        }
    }

    private boolean isReady() {
        return !ended && channel.isWritable();
    }

    private void write(byte[]... parts) {
        channel.writeAndFlush(new DefaultHttpContent(Unpooled.wrappedBuffer(parts)));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
