package io.luna.net.dashboard;

import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.DefaultHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.QueryStringDecoder;
import io.netty.handler.timeout.ReadTimeoutHandler;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;

/**
 * One request to the dashboard and its answer. It copies what it needs from the request, so a route may answer later,
 * but always on the connection's event loop.
 *
 * @author cbartram
 */
final class DashboardExchange {

    private final ChannelHandlerContext ctx;

    private final HttpMethod method;

    private final String path;

    /**
     * The decoded query by name, or {@code null} if the address is not valid percent encoding.
     */
    private final Map<String, List<String>> query;

    private final HttpHeaders requestHeaders;

    private final String body;

    private final boolean keepAlive;

    /**
     * Lets the connection take its next request.
     */
    private final Runnable onAnswered;

    private final HttpHeaders responseHeaders = new DefaultHttpHeaders();

    private boolean answered;

    private DashboardSession session;

    /**
     * The path, matched against that of its route, or {@code null} if the route has no parameters.
     */
    private Matcher pathParameters;

    /**
     * @param ctx The connection.
     * @param request The request, which is not kept.
     * @param onAnswered Runs once the answer is written.
     */
    DashboardExchange(ChannelHandlerContext ctx, FullHttpRequest request, Runnable onAnswered) {
        this.ctx = ctx;
        this.onAnswered = onAnswered;
        method = request.method();
        QueryStringDecoder address = new QueryStringDecoder(request.uri());
        String decodedPath = null;
        Map<String, List<String>> decodedQuery = null;
        try {
            decodedQuery = address.parameters();
            decodedPath = address.path();
        } catch (IllegalArgumentException e) {
            // The path stays null, which tells the handler.
        }
        path = decodedPath;
        query = decodedQuery;
        requestHeaders = request.headers();
        body = request.content().toString(StandardCharsets.UTF_8);
        keepAlive = HttpUtil.isKeepAlive(request);
    }

    /**
     * @return The request's method.
     */
    HttpMethod method() {
        return method;
    }

    /**
     * @return The request's decoded path without the query, or {@code null} if the path or the query is not valid
     * percent encoding.
     */
    String path() {
        return path;
    }

    /**
     * @param name A parameter in the path of the request's route.
     * @return The part of the path in its place.
     */
    String pathParameter(String name) {
        return pathParameters.group(name);
    }

    /**
     * Sets the parameters in the path.
     *
     * @param path The request's path, matched by a pattern that has a group for each parameter.
     */
    void pathParameters(Matcher path) {
        pathParameters = path;
    }

    /**
     * @param name A parameter of the query, the part of the address after the question mark.
     * @return Its first value, or {@code null} if the request does not have it.
     */
    String queryParameter(String name) {
        List<String> values = query.get(name);
        return values == null ? null : values.getFirst();
    }

    /**
     * @return The request's body. Never log it, it can hold the token or a password.
     */
    String body() {
        return body;
    }

    /**
     * @return The value of a request header, or {@code null}. Never log it, it can hold the token or a session.
     */
    String header(CharSequence name) {
        return requestHeaders.get(name);
    }

    /**
     * @return The address the connection comes from, which is the proxy's when there is one.
     */
    String address() {
        return ctx.channel().remoteAddress() instanceof InetSocketAddress peer && peer.getAddress() != null
                ? peer.getAddress().getHostAddress() : String.valueOf(ctx.channel().remoteAddress());
    }

    /**
     * @return Whether the browser reached the dashboard over HTTPS, through a proxy that ends it.
     */
    boolean secure() {
        String origin = header(HttpHeaderNames.ORIGIN);
        return "https".equalsIgnoreCase(header("X-Forwarded-Proto")) || origin != null && origin.startsWith("https://");
    }

    /**
     * @return Who sent the request, or {@code null} on a route that answers anybody.
     */
    DashboardSession session() {
        return session;
    }

    /**
     * Sets who sent the request.
     */
    void session(DashboardSession session) {
        this.session = session;
    }

    /**
     * Adds a header to the answer.
     */
    void answerHeader(CharSequence name, Object value) {
        responseHeaders.add(name, value);
    }

    /**
     * Answers with a value as JSON.
     */
    void json(HttpResponseStatus status, Object value) {
        json(status, DashboardJson.encode(value));
    }

    /**
     * Answers with encoded JSON.
     */
    void json(HttpResponseStatus status, byte[] json) {
        responseHeaders.set(HttpHeaderNames.CACHE_CONTROL, HttpHeaderValues.NO_STORE);
        answer(status, "application/json", json);
    }

    /**
     * Answers with a message that says what went wrong.
     */
    void error(HttpResponseStatus status, String message) {
        json(status, Map.of("error", message));
    }

    /**
     * Answers with a static file. Browsers check for a newer one every time, so a server update shows at once.
     */
    void file(String contentType, byte[] content) {
        responseHeaders.set(HttpHeaderNames.CACHE_CONTROL, HttpHeaderValues.NO_CACHE);
        responseHeaders.set(HttpHeaderNames.CONTENT_SECURITY_POLICY, "default-src 'self'; frame-ancestors 'none'");
        answer(HttpResponseStatus.OK, contentType, content);
    }

    /**
     * Answers with a PNG whose name changes with its content, so browsers keep it and never ask again.
     */
    void image(byte[] png) {
        responseHeaders.set(HttpHeaderNames.CACHE_CONTROL, "private, max-age=31536000, immutable");
        answer(HttpResponseStatus.OK, "image/png", png);
    }

    /**
     * Answers with a stream of events that stays open. The connection takes no other request after it.
     */
    EventStream stream() {
        answered = true;
        var response = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        response.headers()
                .set(HttpHeaderNames.CONTENT_TYPE, "text/event-stream")
                .set(HttpHeaderNames.CACHE_CONTROL, HttpHeaderValues.NO_STORE)
                .set(HttpHeaderNames.TRANSFER_ENCODING, HttpHeaderValues.CHUNKED)
                // Tells nginx to pass each event on at once instead of filling a buffer first.
                .set("X-Accel-Buffering", "no");
        // The browser has nothing more to send, so silence no longer means that it is gone.
        ctx.pipeline().remove(ReadTimeoutHandler.class);
        ctx.write(response);
        return new EventStream(ctx.channel());
    }

    /**
     * @return Runs tasks on the connection's event loop, where the request must be answered.
     */
    Executor executor() {
        return ctx.executor();
    }

    /**
     * @return Whether an answer was written.
     */
    boolean answered() {
        return answered;
    }

    private void answer(HttpResponseStatus status, String contentType, byte[] content) {
        answered = true;
        var response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(content));
        response.headers().add(responseHeaders)
                .set(HttpHeaderNames.CONTENT_TYPE, contentType)
                .set(HttpHeaderNames.CONTENT_LENGTH, content.length)
                .set("X-Content-Type-Options", "nosniff")
                .set(HttpHeaderNames.CONNECTION, keepAlive ? HttpHeaderValues.KEEP_ALIVE : HttpHeaderValues.CLOSE);
        ChannelFuture written = ctx.writeAndFlush(response);
        if (!keepAlive) {
            written.addListener(ChannelFutureListener.CLOSE);
        }
        onAnswered.run();
    }
}
