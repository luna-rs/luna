package io.luna.game;

import com.google.common.base.Stopwatch;
import com.google.common.base.Supplier;
import game.content.bankPin.BankPin;
import game.content.bankPin.BankPinKt;
import game.content.bankPin.PinState;
import io.luna.game.LoginService.LoginRequest;
import io.luna.game.GameSettings.PasswordStrength;
import io.luna.game.LogoutService.ReconnectTarget;
import io.luna.game.model.EntityState;
import io.luna.game.model.World;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.PlayerCredentials;
import io.luna.game.model.mob.PlayerRights;
import io.luna.game.model.mob.bot.PlayerAutomation;
import io.luna.Luna;
import io.luna.net.LunaChannelFilter;
import io.luna.game.persistence.BankPinCredential;
import io.luna.game.persistence.PlayerData;
import io.luna.net.client.GameClient;
import io.luna.net.client.LoginClient;
import io.luna.net.msg.login.LoginRequestMessage;
import io.luna.net.msg.login.LoginResponse;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.mindrot.jbcrypt.BCrypt;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;

import static com.google.common.util.concurrent.Uninterruptibles.awaitTerminationUninterruptibly;
import static engine.trade.TradeInventoryKt.snapshotForPersistence;
import static org.apache.logging.log4j.util.Unbox.box;

/**
 * Persistence-backed login worker service.
 * <p>
 * {@link LoginService} receives login requests from the networking layer, dispatches blocking persistence work onto
 * {@link #workers}, and then finalizes successful logins on the game thread via
 * {@link AuthenticationService#finishRequests()}.
 * <p>
 * <strong>Threading:</strong> worker threads perform the load + password verification decision; final world mutation
 * occurs during {@link #finishRequest(String, LoginRequest)} (game thread).
 *
 * @author lare96
 */
public final class LoginService extends AuthenticationService<LoginRequest> {

    /**
     * Async logger.
     */
    private static final Logger logger = LogManager.getLogger();

    static final int MAX_PENDING_LOGINS = REQUESTS_THRESHOLD * 4;
    static final int MAX_PENDING_PASSWORD_CHANGES = 16;
    private static final long PASSWORD_CHANGE_GRANT_LIFETIME = Duration.ofMinutes(2).toNanos();

    /**
     * One short-lived password prompt earned by a fresh Bank PIN verification on this session.
     *
     * @author lare96
     */
    public static final class PasswordChangeGrant {
        private final Player player;
        private final GameClient client;
        private final String pinVerifier;
        private final long grantedAt = System.nanoTime();
        private boolean consumed;

        private PasswordChangeGrant(Player player, String pinVerifier) {
            this.player = player;
            client = player.getClient();
            this.pinVerifier = pinVerifier;
        }

        private boolean consume(Player player) {
            if (consumed || this.player != player || this.client != player.getClient()) {
                return false;
            }
            consumed = true;
            return System.nanoTime() - grantedAt < PASSWORD_CHANGE_GRANT_LIFETIME &&
                    BankPin.INSTANCE.state(player) == PinState.ACTIVE &&
                    BankPinKt.getBankPinLockedUntil(player) <= System.currentTimeMillis() &&
                    pinVerifier.equals(BankPinKt.getBankPin(player));
        }
    }

    /**
     * Container for a single login attempt.
     * <p>
     * Holds request context (player/client/message) plus the loaded persistence result. The {@link #loadedData} field
     * is set by the worker thread and read later during finalization.
     */
    public static final class LoginRequest {

        /**
         * Player instance being logged in.
         */
        private final Player player;

        /**
         * Login client that will receive login responses.
         */
        private final LoginClient client;

        /**
         * Raw login request message (credentials / seeds / protocol fields).
         */
        private final LoginRequestMessage message;

        /**
         * Loaded persistence data (written by worker thread, read by game thread).
         */
        private volatile PlayerData loadedData;

        /**
         * Prepared password hash handed from the worker to the final player before world registration.
         */
        private volatile String passwordHash;

        /**
         * Existing session whose current password was verified by the worker.
         */
        private volatile ReconnectTarget reconnectTarget;

        /**
         * Creates a new {@link LoginRequest}.
         *
         * @param player The player.
         * @param client The player's client.
         * @param message The login request message.
         */
        public LoginRequest(Player player, LoginClient client, LoginRequestMessage message) {
            this.player = player;
            this.client = client;
            this.message = message;
        }
    }

    /**
     * Map of async load results keyed by username.
     * <p>
     * Values complete with {@code true} when the login should proceed to final response, or {@code false} when a
     * response was already sent and the login should not proceed.
     */
    private final Map<String, CompletableFuture<Boolean>> loadMap = new ConcurrentHashMap<>();

    private final LoginAttemptLimiter loginAttempts = new LoginAttemptLimiter();

    /**
     * In-flight password changes sharing the authentication executor, indexed by account.
     */
    private final Set<String> pendingPasswordChanges = new HashSet<>();

    /**
     * Password preparation performed only by authentication workers.
     */
    private final Function<String, String> passwordHasher;

    /**
     * Creates a new {@link LoginService}.
     *
     * @param world The world.
     */
    public LoginService(World world) {
        super(world);
        passwordHasher = LoginService::hashPassword;
    }

    /**
     * Creates a login service with explicit worker and password preparation dependencies.
     *
     * @param world The world.
     * @param workers The workers owned by this service.
     * @param passwordHasher The function used to prepare new passwords.
     */
    LoginService(World world, ExecutorService workers, Function<String, String> passwordHasher) {
        super(world, workers);
        this.passwordHasher = passwordHasher;
    }

    @Override
    boolean addRequest(String username, LoginRequest request) {
        boolean online = world.getPlayerMap().containsKey(username);
        boolean reconnect = request.message.isReconnecting() && online;
        if (!reconnect && world.isFull()) {
            // Too many players online.
            request.client.sendLoginResponse(request.player, LoginResponse.WORLD_FULL);
            return false;
        }
        if (world.getBots().exists(username)) {
            // Regular player trying to log in as a bot.
            request.client.sendLoginResponse(request.player, LoginResponse.COULD_NOT_COMPLETE_LOGIN);
            return false;
        }
        if ((!reconnect && (online || world.getLogoutService().isSavePending(username))) ||
                hasPendingPasswordChange(username)) {
            // Account already online, or a save in progress.
            request.client.sendLoginResponse(request.player, LoginResponse.ACCOUNT_ONLINE);
            return false;
        }

        LoginResponse rejection;
        synchronized (loadMap) {
            if (workers.isShutdown()) {
                rejection = LoginResponse.LOGIN_SERVER_OFFLINE;
            } else if (loadMap.size() >= MAX_PENDING_LOGINS) {
                rejection = LoginResponse.LOGIN_ATTEMPTS_EXCEEDED;
            } else {
                try {
                    loadMap.computeIfAbsent(username,
                            key -> reconnect ? verifyReconnectAsync(username, request) :
                                    CompletableFuture.supplyAsync(startWorker(username, request), workers));
                    return true;
                } catch (RejectedExecutionException unavailable) {
                    rejection = LoginResponse.LOGIN_SERVER_OFFLINE;
                }
            }
        }
        request.client.sendLoginResponse(request.player, rejection);
        return false;
    }

    @Override
    boolean canFinishRequest(String username, LoginRequest request) {
        CompletableFuture<Boolean> result = loadMap.get(username);
        return result != null && result.isDone();
    }

    @Override
    void finishRequest(String username, LoginRequest request) {
        var client = request.client;
        Player player;
        try {
            Boolean result = loadMap.remove(username).join();
            if (Boolean.FALSE.equals(result)) {
                // Load failed or response already sent; do not proceed.
                return;
            }

            if (request.reconnectTarget != null) {
                if (hasPendingPasswordChange(username)) {
                    client.sendLoginResponse(request.player, LoginResponse.ACCOUNT_ONLINE);
                } else if (client.sendReconnectResponse(request.reconnectTarget, request.message)) {
                    loginAttempts.recordSuccess(username);
                    logger.info("{} has reconnected.", username);
                }
                return;
            }

            PlayerRights rights = PlayerRights.forLogin(request.player.getUsername(),
                    request.loadedData == null ? null : request.loadedData.rights,
                    Luna.settings().game().betaMode(), LunaChannelFilter.WHITELIST.contains(client.getIpAddress()));
            player = PlayerAutomation.prepareLoginPlayer(request.player, rights);
        } catch (RuntimeException | Error failure) {
            // No game client or world registration has been published by this attempt yet.
            pending.remove(username, request);
            try {
                client.disconnect();
            } catch (RuntimeException | Error cleanupFailure) {
                if (cleanupFailure != failure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }

        // If final response succeeds, register player and set ACTIVE.
        if (client.sendFinalLoginResponse(player, request.loadedData, request.message)) {
            player.setHashedPassword(request.passwordHash);
            world.getPlayers().add(player);
            player.setState(EntityState.ACTIVE);
            logger.info("{} has logged in.", username);
        }
    }

    @Override
    protected void shutDown() {
        synchronized (loadMap) {
            workers.shutdownNow();
        }
        awaitTerminationUninterruptibly(workers);
        logger.fatal("The login service has been shutdown.");
    }

    /**
     * Checks for a password change still hashing or being written for this account.
     *
     * @param username The canonical account name.
     * @return Whether another change or a fresh login must wait.
     */
    public boolean hasPendingPasswordChange(String username) {
        synchronized (pendingPasswordChanges) {
            return pendingPasswordChanges.contains(username);
        }
    }

    /**
     * Verifies the active Bank PIN for one password prompt. Call on the game thread.
     *
     * @param player The session making the request.
     * @param pin The digits entered on the password-change keypad.
     * @return A grant on success, or {@code null} if verification fails.
     */
    public PasswordChangeGrant verifyPasswordChangePin(Player player, String pin) {
        if (!isCurrentSession(player, player.getUsername()) || player.isBot() ||
                BankPin.INSTANCE.state(player) != PinState.ACTIVE ||
                BankPinKt.getBankPinLockedUntil(player) > System.currentTimeMillis()) {
            return null;
        }
        String verifier = BankPinKt.getBankPin(player);
        return BankPinCredential.get().matches(player.getUsernameHash(), pin, verifier)
                ? new PasswordChangeGrant(player, verifier) : null;
    }

    /**
     * Consumes a fresh PIN grant, hashes on the authentication worker and persists before changing live credentials.
     * Call on the game thread.
     *
     * @param player The active player requesting the change.
     * @param password The new plaintext password, between one and twenty characters.
     * @param grant The one-use PIN verification for the player's password prompt.
     * @return Whether this request was durably saved.
     */
    public CompletableFuture<Boolean> changePassword(Player player, String password, PasswordChangeGrant grant) {
        String username = player.getUsername();
        if (!isCurrentSession(player, username) || grant == null || !grant.consume(player)) {
            return CompletableFuture.completedFuture(false);
        }
        String normalizedPassword = password == null ? null : PlayerCredentials.normalizePassword(password);
        if (normalizedPassword == null || normalizedPassword.isEmpty() || normalizedPassword.length() > 20) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Password length must be 1-20 characters."));
        }
        if (PlayerCredentials.passwordChangeWaitMillis(player.getLastPasswordChangeAt(), System.currentTimeMillis()) > 0) {
            return CompletableFuture.completedFuture(false);
        }
        synchronized (pendingPasswordChanges) {
            if (pendingPasswordChanges.size() >= MAX_PENDING_PASSWORD_CHANGES ||
                    !pendingPasswordChanges.add(username)) {
                return CompletableFuture.failedFuture(new RejectedExecutionException("Too many pending password changes."));
            }
        }

        var target = new WeakReference<>(player);
        var result = new CompletableFuture<Boolean>();
        var completed = result.whenComplete((ignored, error) -> {
            synchronized (pendingPasswordChanges) {
                pendingPasswordChanges.remove(username);
            }
        });
        try {
            synchronized (loadMap) {
                if (workers.isShutdown()) {
                    throw new RejectedExecutionException("The authentication service is unavailable.");
                }
                long revision = player.beginPasswordChange();
                CompletableFuture.supplyAsync(() -> passwordHasher.apply(normalizedPassword), workers).
                        whenComplete((hash, error) -> onGameThread(() ->
                                finishPasswordChange(target, username, revision, normalizedPassword, hash, error, result), result));
            }
        } catch (RuntimeException error) {
            result.completeExceptionally(error);
        }
        return completed.copy();
    }

    /**
     * Writes the new hash and cooldown before publishing either to the live account.
     */
    private void finishPasswordChange(WeakReference<Player> target, String username, long revision, String password,
                                      String hash, Throwable error, CompletableFuture<Boolean> result) {
        Player player = target.get();
        if (!isCurrentSession(player, username) || !player.isPasswordChangeCurrent(revision)) {
            result.complete(false);
        } else if (error != null) {
            logger.error("Issue preparing {}'s password change.", username, error);
            result.completeExceptionally(error);
        } else {
            world.getPersistenceService().savePasswordChange(snapshotForPersistence(player), hash).
                    whenComplete((changedAt, saveError) -> onGameThread(() -> {
                        if (saveError != null) {
                            logger.error("Issue saving {}'s password change.", username, saveError);
                            result.completeExceptionally(saveError);
                            return;
                        }
                        Player current = target.get();
                        if (isCurrentSession(current, username) && current.isPasswordChangeCurrent(revision)) {
                            current.applyPasswordChange(revision, password, hash);
                            current.setLastPasswordChangeAt(changedAt);
                        }
                        result.complete(true);
                    }, result));
        }
    }

    /**
     * Checks identity as well as username so completion cannot change a replacement login.
     */
    private boolean isCurrentSession(Player player, String username) {
        return player != null && player.getState() == EntityState.ACTIVE &&
                world.getPlayerMap().get(username) == player && !player.getClient().isPendingLogout() &&
                !world.getLogoutService().isSavePending(username);
    }

    /**
     * Completes failed scheduling or game-thread continuations instead of abandoning the requesting future.
     */
    private void onGameThread(Runnable action, CompletableFuture<?> result) {
        try {
            world.getContext().getGame().sync(action).whenComplete((ignored, error) -> {
                if (error != null) {
                    result.completeExceptionally(error);
                }
            });
        } catch (RuntimeException error) {
            result.completeExceptionally(error);
        } catch (Error error) {
            result.completeExceptionally(error);
            throw error;
        }
    }

    /**
     * Prepares the configured stored credential for a new account or changed password.
     */
    private static String hashPassword(String password) {
        PasswordStrength strength = Luna.settings().game().passwordStrength();
        return strength == PasswordStrength.NONE ? "password" :
                BCrypt.hashpw(password, BCrypt.gensalt(strength.getRounds()));
    }

    /**
     * Snapshots the detached player on the game thread and verifies their current password on a login worker.
     *
     * @param username The canonical account name.
     * @param request The reconnect login attempt.
     * @return Whether this request can try to attach the existing session on the game thread.
     */
    private CompletableFuture<Boolean> verifyReconnectAsync(String username, LoginRequest request) {
        return world.getContext().getGame()
                .sync(() -> world.getLogoutService().findReconnectTarget(username))
                .thenApplyAsync(target -> verifyReconnect(username, request, target), workers)
                .exceptionally(failure -> {
                    logger.error("Issue verifying {}'s reconnect request!", username, failure);
                    request.client.disconnect();
                    return false;
                });
    }

    private boolean verifyReconnect(String username, LoginRequest request, ReconnectTarget target) {
        LoginClient client = request.client;
        if (!client.getChannel().isActive()) {
            return false;
        }
        if (target == null) {
            client.sendLoginResponse(request.player, LoginResponse.ACCOUNT_ONLINE);
            return false;
        }
        String source = Objects.toString(client.getIpAddress(), "unknown");
        if (!loginAttempts.allow(source, username)) {
            client.sendLoginResponse(request.player, LoginResponse.LOGIN_ATTEMPTS_EXCEEDED);
            return false;
        }
        String password = request.message.getPassword();
        byte[] runtimePassword = target.runtimePassword();
        boolean verified = runtimePassword != null
                ? MessageDigest.isEqual(runtimePassword, password.getBytes(StandardCharsets.UTF_8))
                : target.passwordHash() != null && BCrypt.checkpw(password, target.passwordHash());
        if (!verified) {
            loginAttempts.recordFailure(source, username);
            client.sendLoginResponse(request.player, LoginResponse.INVALID_CREDENTIALS);
            return false;
        }
        request.reconnectTarget = target;
        return true;
    }

    /**
     * Builds a worker task that loads persistence data and determines the login response.
     * <p>
     * The worker:
     * <ol>
     *   <li>loads {@link PlayerData} using the configured serializer</li>
     *   <li>computes a {@link LoginResponse} using password verification</li>
     *   <li>either stores {@link LoginRequest#loadedData} and returns {@code true}, or sends a login response and
     *   returns {@code false}</li>
     * </ol>
     *
     * @param username Player username.
     * @param request Request context.
     * @return Worker task that returns {@code true} when login should proceed to finalization.
     */
    private Supplier<Boolean> startWorker(String username, LoginRequest request) {
        return () -> {
            var client = request.client;
            try {
                var player = request.player;
                var timer = Stopwatch.createStarted();
                String source = Objects.toString(client.getIpAddress(), "unknown");
                if (!loginAttempts.allow(source, username)) {
                    client.sendLoginResponse(player, LoginResponse.LOGIN_ATTEMPTS_EXCEEDED);
                    return false;
                }

                var loadedData = world.getPersistenceService().loadSavedPlayer(username);
                var response = client.getLoginResponse(loadedData, player.getPassword());

                if (response == LoginResponse.NORMAL) {
                    if (loadedData == null) {
                        loginAttempts.recordSourceAttempt(source);
                    } else {
                        if (loadedData.lastIpHash != null) {
                            client.getChannelFilter().verifyIpHash(loadedData.lastIpHash);
                        }
                        loginAttempts.recordSuccess(username);
                    }
                    request.loadedData = loadedData;
                    request.passwordHash = loadedData == null ? passwordHasher.apply(request.message.getPassword()) :
                            loadedData.password;
                    logger.debug("Finished loading {}'s data (took {}ms).", username, box(timer.elapsed().toMillis()));
                    return true;
                } else {
                    // Load/verification wasn't successful, disconnect with login response.
                    if (response == LoginResponse.INVALID_CREDENTIALS) {
                        loginAttempts.recordFailure(source, username);
                    }
                    client.sendLoginResponse(player, response);
                    return false;
                }
            } catch (Exception e) {
                logger.error("Issue servicing {}'s login request!", username, e);
                client.disconnect();
            }
            return false;
        };
    }
}
