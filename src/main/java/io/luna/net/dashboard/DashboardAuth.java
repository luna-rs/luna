package io.luna.net.dashboard;

import com.google.common.base.Ticker;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Signs admins in to the dashboard and recognises them afterwards.
 * <p>
 * A browser sends the name and password of an admin's game account, or the token, once and then holds a session cookie,
 * because {@code EventSource} cannot send an {@code Authorization} header. A script sends the token with every request as
 * {@code Authorization: Bearer <token>}. Passwords, tokens, cookies and request bodies are never logged.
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
    private record Me(SignInMethod signedInWith, String username, Instant expires) {
    }

    /**
     * What {@code GET /api/login} answers: the ways to sign in that are turned on.
     */
    private record Methods(boolean account, boolean token) {
    }

    /**
     * What became of a name and password.
     *
     * @param secondsLeft How many seconds their sender has to wait, or zero if they were checked.
     * @param admitted Whether they are an admin's.
     */
    private record AccountCheck(long secondsLeft, boolean admitted) {
    }

    /**
     * The token, or {@code null} if it signs nobody in.
     */
    private final byte[] token;

    private final AdminAccounts accounts;

    private final DashboardSessions sessions;

    /**
     * Slows down guessing from one address, whether of the token or of passwords.
     */
    private final SignInThrottle addresses;

    /**
     * Slows down guessing the password of one account, from however many addresses.
     */
    private final SignInThrottle usernames;

    /**
     * Checks one account at a time, so that nobody gets in more guesses by sending them all at once.
     */
    private final Executor accountWorker;

    /**
     * @param settings The dashboard's validated settings.
     * @param accounts Decides which game accounts may sign in.
     * @param sessions Holds the sessions that signing in starts.
     * @param ticker Tells how long somebody who guessed wrong has waited.
     * @param accountWorker Runs the account checks, which block, on a single thread that is not an event loop. It may
     * reject a check when too many are waiting.
     */
    DashboardAuth(DashboardSettings settings, AdminAccounts accounts, DashboardSessions sessions, Ticker ticker,
                  Executor accountWorker) {
        token = settings.tokenLogin() ? settings.token().getBytes(StandardCharsets.UTF_8) : null;
        this.accounts = accounts;
        this.sessions = sessions;
        addresses = new SignInThrottle(ticker);
        usernames = new SignInThrottle(ticker);
        this.accountWorker = accountWorker;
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
            exchange.session(new DashboardSession(null, SignInMethod.BEARER, null, null));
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
     * Says which ways to sign in are turned on, so that the page only offers those.
     */
    void methods(DashboardExchange exchange) {
        exchange.json(HttpResponseStatus.OK, new Methods(accounts.enabled(), token != null));
    }

    /**
     * Starts a session for a request whose body is {@code {"token": "<token>"}} or
     * {@code {"username": "<name>", "password": "<password>"}}.
     */
    void login(DashboardExchange exchange) {
        String enteredToken = DashboardJson.text(exchange.body(), "token");
        String username = DashboardJson.text(exchange.body(), "username");
        String password = DashboardJson.text(exchange.body(), "password");
        if (enteredToken != null) {
            if (checkToken(exchange, enteredToken)) {
                logger.info("{} signed in to the dashboard with the token.", exchange.address());
                startSession(exchange, SignInMethod.TOKEN, null);
            }
        } else if (username != null && password != null) {
            loginWithAccount(exchange, username, password);
        } else {
            exchange.error(HttpResponseStatus.BAD_REQUEST,
                    "Send a JSON object with a username and a password, or with a token.");
        }
    }

    /**
     * Starts a session if a name and password are those of an admin's account. The answer comes later, and is the same
     * for everybody who is refused, so that it does not tell which accounts exist or what rights they have.
     */
    private void loginWithAccount(DashboardExchange exchange, String username, String password) {
        if (!accounts.enabled()) {
            refuse(exchange, "Signing in with an account is turned off.");
            return;
        }
        String address = exchange.address();
        Optional<String> name = AdminAccounts.canonicalName(username);
        CompletableFuture<AccountCheck> check;
        try {
            check = CompletableFuture.supplyAsync(() -> checkAccount(address, name, password), accountWorker);
        } catch (RejectedExecutionException e) {
            exchange.error(HttpResponseStatus.SERVICE_UNAVAILABLE, "Too many people are signing in. Try again.");
            return;
        }
        check.whenCompleteAsync((result, failure) -> {
            if (failure != null) {
                logger.error("An account could not be checked for the dashboard.", failure);
                exchange.error(HttpResponseStatus.SERVICE_UNAVAILABLE, "The account could not be checked. Try again.");
            } else if (result.secondsLeft > 0) {
                makeWait(exchange, result.secondsLeft);
            } else if (!result.admitted) {
                logger.warn("{} failed to sign in to the dashboard with an account.", address);
                refuse(exchange, "Invalid credentials.");
            } else {
                logger.info("{} signed in to the dashboard as {}.", address, name.orElseThrow());
                startSession(exchange, SignInMethod.ACCOUNT, name.orElseThrow());
            }
        }, exchange.executor());
    }

    /**
     * Checks a name and password, unless their sender has to wait. Runs on the account worker.
     */
    private AccountCheck checkAccount(String address, Optional<String> name, String password) {
        long wait = Math.max(addresses.secondsLeft(address), name.map(usernames::secondsLeft).orElse(0L));
        if (wait > 0) {
            return new AccountCheck(wait, false);
        }
        boolean admitted = name.isPresent() && accounts.admits(name.get(), password);
        if (admitted) {
            addresses.succeeded(address);
            usernames.succeeded(name.get());
        } else {
            addresses.failed(address);
            name.ifPresent(usernames::failed);
        }
        return new AccountCheck(0, admitted);
    }

    /**
     * Starts a session, gives the browser its cookie and answers with who is signed in.
     */
    private void startSession(DashboardExchange exchange, SignInMethod method, String username) {
        DashboardSession session = sessions.create(method, username);
        setCookie(exchange, session.id(), MemorySessions.LIFETIME.toSeconds());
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
     * Says who sent a signed in request.
     */
    void me(DashboardExchange exchange) {
        DashboardSession session = exchange.session();
        exchange.json(HttpResponseStatus.OK, new Me(session.method(), session.username(), session.expires()));
    }

    /**
     * Compares a token in constant time, unless its sender has to wait. Answers the request when the token fails.
     */
    private boolean checkToken(DashboardExchange exchange, String entered) {
        if (token == null) {
            refuse(exchange, "Signing in with the token is turned off.");
            return false;
        }
        long wait = addresses.secondsLeft(exchange.address());
        if (wait > 0) {
            makeWait(exchange, wait);
            return false;
        }
        if (!MessageDigest.isEqual(token, entered.getBytes(StandardCharsets.UTF_8))) {
            addresses.failed(exchange.address());
            logger.warn("{} sent a wrong dashboard token.", exchange.address());
            refuse(exchange, "Wrong token.");
            return false;
        }
        addresses.succeeded(exchange.address());
        return true;
    }

    private static void makeWait(DashboardExchange exchange, long seconds) {
        exchange.answerHeader(HttpHeaderNames.RETRY_AFTER, seconds);
        exchange.error(HttpResponseStatus.TOO_MANY_REQUESTS,
                "Too many failed sign ins. Try again in " + seconds + "s.");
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
