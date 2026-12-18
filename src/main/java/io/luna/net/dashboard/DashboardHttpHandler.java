package io.luna.net.dashboard;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.timeout.TimeoutException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;

/**
 * Takes the requests of one dashboard connection, one at a time.
 *
 * @author cbartram
 */
final class DashboardHttpHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

    private static final Logger logger = LogManager.getLogger();

    private final DashboardRouter router;

    /**
     * Whether a request is waiting for its answer.
     */
    private boolean answering;

    /**
     * @param router Answers the requests.
     */
    DashboardHttpHandler(DashboardRouter router) {
        this.router = router;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
        if (answering) {
            // Answers could go out in the wrong order. Browsers wait for an answer before they reuse a connection.
            ctx.close();
            return;
        }
        answering = true;
        DashboardExchange exchange = new DashboardExchange(ctx, request, () -> answering = false);
        if (!request.decoderResult().isSuccess() || exchange.path() == null) {
            exchange.error(HttpResponseStatus.BAD_REQUEST, "Bad request.");
            return;
        }
        try {
            router.handle(exchange);
        } catch (RuntimeException e) {
            logger.error("The dashboard could not answer a request.", e);
            if (!exchange.answered()) {
                exchange.error(HttpResponseStatus.INTERNAL_SERVER_ERROR, "Something went wrong.");
            }
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        // A browser that went away or stalled is normal. The message is left out, it could quote the request.
        if (!(cause instanceof IOException) && !(cause instanceof TimeoutException)) {
            logger.warn("Closing a dashboard connection after {}.", cause.getClass().getName());
        }
        ctx.close();
    }
}
