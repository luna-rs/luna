package io.luna.net.dashboard;

import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.timeout.ReadTimeoutHandler;
import io.netty.handler.timeout.WriteTimeoutHandler;

/**
 * Sets up HTTP on each dashboard connection.
 *
 * @author cbartram
 */
final class DashboardChannelInitializer extends ChannelInitializer<Channel> {

    /**
     * The largest request body in bytes. Only signing in sends one.
     */
    static final int MAXIMUM_BODY_LENGTH = 8192;

    /**
     * How long a connection may stay silent before it is closed.
     */
    private static final int READ_TIMEOUT_SECONDS = 60;

    /**
     * How long a browser may take to accept a piece of an answer before its connection is closed.
     */
    private static final int WRITE_TIMEOUT_SECONDS = 30;

    private final DashboardRouter router;

    /**
     * @param router Answers the requests of every connection.
     */
    DashboardChannelInitializer(DashboardRouter router) {
        this.router = router;
    }

    @Override
    protected void initChannel(Channel channel) {
        channel.pipeline()
                .addLast(new ReadTimeoutHandler(READ_TIMEOUT_SECONDS))
                .addLast(new WriteTimeoutHandler(WRITE_TIMEOUT_SECONDS))
                .addLast(new HttpServerCodec())
                .addLast(new HttpObjectAggregator(MAXIMUM_BODY_LENGTH))
                .addLast(new DashboardHttpHandler(router));
    }
}
