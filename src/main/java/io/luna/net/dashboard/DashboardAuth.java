package io.luna.net.dashboard;

import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.cookie.Cookie;
import io.netty.handler.codec.http.cookie.CookieHeaderNames.SameSite;
import io.netty.handler.codec.http.cookie.DefaultCookie;
import io.netty.handler.codec.http.cookie.ServerCookieDecoder;
import io.netty.handler.codec.http.cookie.ServerCookieEncoder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Signs admins in to the dashboard and recognises them afterwards.
 * <p>
 * A browser sends the token once and then holds a session cookie, because {@code EventSource} cannot send an
 * {@code Authorization} header. A script sends the token with every request as {@code Authorization: Bearer <token>}.
 * Tokens, cookies and request bodies are never logged.
 *
 * @author cbartram
 */
final class DashboardAuth {

    private static final Logger logger = LogManager.getLogger();

    /**
     * The name of the cookie that holds the session id.
     */
    static final String COOKIE = "luna_dashboard";

    /**
     * What comes before the token in an {@code Authorization} header.
     */
    private static final String BEARER = "Bearer ";

    /**
     * What {@code /api/me} answers.
     */
    private record Me(SignInMethod signedInWith, Instant expires) {
    }

    private final byte[] token;

    private final DashboardSessions sessions;

    private final SignInThrottle throttle;

    /**
     * @param token The dashboard's token.
     * @param sessions Holds the sessions that signing in starts.
     * @param throttle Slows down guessing.
     */
    DashboardAuth(String token, DashboardSessions sessions, SignInThrottle throttle) {
        this.token = token.getBytes(StandardCharsets.UTF_8);
        this.sessions = sessions;
        this.throttle = throttle;
    }

    /**
     * Lets a request through if it is signed in, and answers it otherwise.
     *
     * @return Whether the request is signed in.
     */
    boolean admit(DashboardExchange exchange) {
        String bearer = bearer(exchange);
        if (bearer != null) {
            if (!checkToken(exchange, bearer)) {
                return false;
            }
            exchange.session(new DashboardSession(null, SignInMethod.BEARER, null));
            return true;
        }
        Optional<DashboardSession> session = session(exchange);
        if (session.isEmpty()) {
            refuse(exchange, "Sign in first.");
            return false;
        }
        exchange.session(session.get());
        return true;
    }

    /**
     * @return Whether somebody who was let in still would be. A request that carried the token itself always is.
     */
    boolean isSignedIn(DashboardSession session) {
        return session.id() == null || sessions.find(session.id()).isPresent();
    }

    /**
     * Starts a session for a request whose body is {@code {"token": "<token>"}}.
     */
    void login(DashboardExchange exchange) {
        String entered = DashboardJson.text(exchange.body(), "token");
        if (entered == null) {
            exchange.error(HttpResponseStatus.BAD_REQUEST, "Send a JSON object with a token.");
            return;
        }
        if (!checkToken(exchange, entered)) {
            return;
        }
        DashboardSession session = sessions.create(SignInMethod.TOKEN);
        setCookie(exchange, session.id(), MemorySessions.LIFETIME.toSeconds());
        logger.info("{} signed in to the dashboard with the token.", exchange.address());
        exchange.session(session);
        me(exchange);
    }

    /**
     * Ends the request's session, if it has one.
     */
    void logout(DashboardExchange exchange) {
        session(exchange).ifPresent(session -> sessions.end(session.id()));
        setCookie(exchange, "", 0);
        exchange.json(HttpResponseStatus.OK, Map.of("ok", true));
    }

    /**
     * Says how a signed in request signed in.
     */
    void me(DashboardExchange exchange) {
        DashboardSession session = exchange.session();
        exchange.json(HttpResponseStatus.OK, new Me(session.method(), session.expires()));
    }

    /**
     * Compares a token in constant time, unless its sender has to wait. Answers the request when the token fails.
     */
    private boolean checkToken(DashboardExchange exchange, String entered) {
        long wait = throttle.secondsLeft(exchange.address());
        if (wait > 0) {
            exchange.answerHeader(HttpHeaderNames.RETRY_AFTER, wait);
            exchange.error(HttpResponseStatus.TOO_MANY_REQUESTS, "Too many wrong tokens. Try again in " + wait + "s.");
            return false;
        }
        if (!MessageDigest.isEqual(token, entered.getBytes(StandardCharsets.UTF_8))) {
            throttle.failed(exchange.address());
            logger.warn("{} sent a wrong dashboard token.", exchange.address());
            refuse(exchange, "Wrong token.");
            return false;
        }
        throttle.succeeded(exchange.address());
        return true;
    }

    private static void refuse(DashboardExchange exchange, String message) {
        exchange.answerHeader(HttpHeaderNames.WWW_AUTHENTICATE, "Bearer");
        exchange.error(HttpResponseStatus.UNAUTHORIZED, message);
    }

    /**
     * @return The token in the {@code Authorization} header, or {@code null} if there is none.
     */
    private static String bearer(DashboardExchange exchange) {
        String header = exchange.header(HttpHeaderNames.AUTHORIZATION);
        return header != null && header.regionMatches(true, 0, BEARER, 0, BEARER.length())
                ? header.substring(BEARER.length()).strip() : null;
    }

    private Optional<DashboardSession> session(DashboardExchange exchange) {
        String header = exchange.header(HttpHeaderNames.COOKIE);
        List<Cookie> cookies = header == null ? List.of() : ServerCookieDecoder.STRICT.decodeAll(header);
        return cookies.stream().filter(cookie -> cookie.name().equals(COOKIE))
                .flatMap(cookie -> sessions.find(cookie.value()).stream()).findFirst();
    }

    private static void setCookie(DashboardExchange exchange, String value, long maxAgeSeconds) {
        DefaultCookie cookie = new DefaultCookie(COOKIE, value);
        cookie.setPath("/");
        cookie.setHttpOnly(true);
        cookie.setSameSite(SameSite.Strict);
        cookie.setSecure(exchange.secure());
        cookie.setMaxAge(maxAgeSeconds);
        exchange.answerHeader(HttpHeaderNames.SET_COOKIE, ServerCookieEncoder.STRICT.encode(cookie));
    }
}
