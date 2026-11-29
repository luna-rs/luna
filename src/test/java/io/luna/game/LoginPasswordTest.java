package io.luna.game;

import game.content.bankPin.BankPinKt;
import io.luna.Luna;
import io.luna.game.model.EntityState;
import io.luna.game.model.Entity;
import io.luna.game.model.World;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.PlayerCredentials;
import io.luna.game.model.mob.PlayerRights;
import io.luna.game.model.mob.attr.AttributeMap;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.bot.PlayerAutomation;
import io.luna.game.persistence.PlayerData;
import io.luna.game.persistence.BankPinCredential;
import io.luna.net.client.LoginClient;
import io.luna.net.client.GameClient;
import io.luna.net.msg.login.LoginRequestMessage;
import io.luna.net.msg.login.LoginResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mindrot.jbcrypt.BCrypt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Exercises credential preparation across worker, game-thread and persistence completion boundaries.
 *
 * @author lare96
 */
final class LoginPasswordTest {
    private World world;
    private Player player;
    private GameSettings settings;
    private LoginService service;
    private ManualWorkers workers;
    private MockedStatic<Luna> luna;
    private MockedStatic<BankPinCredential> pins;
    private final HashMap<String, Player> online = new HashMap<>();
    private final ArrayDeque<Runnable> gameTasks = new ArrayDeque<>();
    private final List<CompletableFuture<Long>> saves = new ArrayList<>();
    private final List<String> savedHashes = new ArrayList<>();
    private final List<Thread> hashThreads = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        luna = mockStatic(Luna.class);
        settings = mock(GameSettings.class);
        var serverSettings = mock(io.luna.LunaSettings.class, RETURNS_DEEP_STUBS);
        when(serverSettings.game()).thenReturn(settings);
        when(settings.passwordStrength()).thenReturn(GameSettings.PasswordStrength.DEFAULT);
        luna.when(Luna::settings).thenReturn(serverSettings);
        world = mock(World.class, RETURNS_DEEP_STUBS);
        var pin = mock(BankPinCredential.class);
        when(pin.matches(anyLong(), eq("1234"), eq("active-test-pin-verifier"))).thenReturn(true);
        pins = mockStatic(BankPinCredential.class);
        pins.when(BankPinCredential::get).thenReturn(pin);
        when(world.getPlayerMap()).thenReturn(online);
        when(world.getPersistenceService().loadSavedPlayer(anyString())).thenReturn(null);
        when(world.getPersistenceService().savePasswordChange(any(PlayerData.class), anyString())).thenAnswer(call -> {
            savedHashes.add(call.getArgument(1));
            var future = new CompletableFuture<Long>();
            saves.add(future);
            return future;
        });
        var game = world.getContext().getGame();
        doAnswer(call -> {
            Runnable action = call.getArgument(0);
            var future = new CompletableFuture<Void>();
            gameTasks.add(() -> {
                try {
                    action.run();
                    future.complete(null);
                } catch (Throwable error) {
                    future.completeExceptionally(error);
                }
            });
            return future;
        }).when(game).sync(any(Runnable.class));
        workers = new ManualWorkers();
        service = service(password -> {
            hashThreads.add(Thread.currentThread());
            return BCrypt.hashpw(password, BCrypt.gensalt(4));
        });
        player = player(Player.class);
        online.put(player.getUsername(), player);
    }

    @AfterEach
    void tearDown() {
        try {
            if (workers != null) workers.shutdownNow();
        } finally {
            if (pins != null) pins.close();
            if (luna != null) luna.close();
        }
    }

    @Test
    void newAccountHashIsPreparedOffGameThreadBeforeRegistrationAndReusedBySnapshots() throws Exception {
        online.clear();
        when(player.getState()).thenReturn(EntityState.NEW);
        LoginClient client = loginClient();
        var request = request(client);
        assertTrue(service.addRequest(player.getUsername(), request));
        assertTrue(hashThreads.isEmpty());
        assertNull(player.getHashedPassword());

        workers.runFirst();
        assertEquals(1, hashThreads.size());
        assertNotSame(Thread.currentThread(), hashThreads.getFirst());
        assertNull(player.getHashedPassword());
        assertTrue(service.canFinishRequest(player.getUsername(), request));
        service.finishRequest(player.getUsername(), request);

        String hash = player.getHashedPassword();
        assertTrue(BCrypt.checkpw("initial", hash));
        var order = inOrder(player, world.getPlayers());
        order.verify(player).setHashedPassword(hash);
        order.verify(world.getPlayers()).add(player);
        order.verify(player).setState(EntityState.ACTIVE);
        for (int i = 0; i < 900; i++) {
            assertSame(hash, new PlayerData(player.getUsername()).save(player).password);
        }
        assertEquals(1, hashThreads.size());
    }

    @Test
    void preparedHashBelongsToTheFinalScriptCapableLoginEntity() throws Exception {
        online.clear();
        Player finalPlayer = player(Player.class);
        when(player.getState()).thenReturn(EntityState.NEW);
        LoginClient client = loginClient();
        var request = request(client);
        service.addRequest(player.getUsername(), request);
        workers.runFirst();
        try (var automation = mockStatic(PlayerAutomation.class)) {
            automation.when(() -> PlayerAutomation.prepareLoginPlayer(eq(player), any())).thenReturn(finalPlayer);
            service.finishRequest(player.getUsername(), request);
        }
        assertNull(player.getHashedPassword());
        assertTrue(BCrypt.checkpw("initial", finalPlayer.getHashedPassword()));
        verify(world.getPlayers()).add(finalPlayer);
    }

    @Test
    void returningAccountReusesItsStoredHash() throws Exception {
        online.clear();
        when(player.getState()).thenReturn(EntityState.NEW);
        PlayerData data = new PlayerData(player.getUsername());
        data.password = BCrypt.hashpw("initial", BCrypt.gensalt(4));
        data.rights = PlayerRights.PLAYER;
        when(world.getPersistenceService().loadSavedPlayer(player.getUsername())).thenReturn(data);
        var request = request(loginClient());
        service.addRequest(player.getUsername(), request);
        workers.runFirst();
        service.finishRequest(player.getUsername(), request);
        assertSame(data.password, player.getHashedPassword());
        assertTrue(hashThreads.isEmpty());
    }

    @Test
    void failedNewAccountHashDoesNotRegisterOrSaveThePlayer() throws Exception {
        online.clear();
        when(player.getState()).thenReturn(EntityState.NEW);
        service = service(password -> { throw new IllegalStateException("Hash worker failed"); });
        LoginClient client = loginClient();
        var request = request(client);
        service.addRequest(player.getUsername(), request);
        workers.runFirst();
        service.finishRequest(player.getUsername(), request);
        verify(client).disconnect();
        verify(world.getPlayers(), never()).add(any());
        verify(player, never()).save();
    }

    @Test
    void exhaustedSourceIsRejectedBeforePasswordVerification() throws Exception {
        var client = loginClient();
        var data = new PlayerData("ordinary");
        when(world.getPersistenceService().loadSavedPlayer(anyString())).thenReturn(data);
        when(client.getLoginResponse(data, "initial")).thenReturn(LoginResponse.INVALID_CREDENTIALS);

        for (int i = 0; i < LoginAttemptLimiter.MAX_SOURCE_FAILURES; i++) {
            var username = "account" + i;
            var request = request(client);
            assertTrue(service.addRequest(username, request));
            workers.runFirst();
            service.finishRequest(username, request);
        }
        clearInvocations(client);
        var rejected = request(client);
        assertTrue(service.addRequest("ordinary", rejected));
        workers.runFirst();
        service.finishRequest("ordinary", rejected);
        verify(client).sendLoginResponse(player, LoginResponse.LOGIN_ATTEMPTS_EXCEEDED);
        verify(client, never()).getLoginResponse(any(), anyString());
    }

    @Test
    void limitsOutstandingPasswordChangesUntilWorkFinishes() throws Exception {
        var accepted = change("accepted");
        assertTrue(accepted.cancel(false));
        var overLimit = change("another");
        var error = assertThrows(CompletionException.class, overLimit::join);
        assertInstanceOf(java.util.concurrent.RejectedExecutionException.class, error.getCause());

        workers.runFirst();
        runGameTasks();
        saves.getFirst().complete(System.currentTimeMillis());
        runGameTasks();
        assertEquals("accepted", player.getPassword());
        assertFalse(change("another").join());
    }

    @Test
    void changedPasswordIsInstalledOnGameThreadAndConfirmedOnlyAfterSaving() throws Exception {
        var result = change("changed");
        assertEquals("initial", player.getPassword());
        assertTrue(hashThreads.isEmpty());
        workers.runFirst();
        assertNotSame(Thread.currentThread(), hashThreads.getFirst());
        assertEquals("initial", player.getPassword());
        runGameTasks();
        assertEquals("initial", player.getPassword());
        assertEquals(0, player.getLastPasswordChangeAt());
        assertEquals(1, savedHashes.size());
        assertTrue(BCrypt.checkpw("changed", savedHashes.getFirst()));
        assertFalse(result.isDone());
        long committedAt = System.currentTimeMillis();
        saves.getFirst().complete(committedAt);
        assertFalse(result.isDone());
        runGameTasks();
        assertTrue(result.join());
        assertEquals("changed", player.getPassword());
        assertEquals(committedAt, player.getLastPasswordChangeAt());
    }

    @Test
    void changedPasswordUsesTheSameCanonicalFormAsOrdinaryLogin() throws Exception {
        var result = change("  UpperCase  ");
        workers.runFirst();
        runGameTasks();
        saves.getFirst().complete(System.currentTimeMillis());
        runGameTasks();
        assertTrue(result.join());
        assertEquals("uppercase", player.getPassword());
        var saved = new PlayerData(player.getUsername());
        saved.password = player.getHashedPassword();
        LoginClient client = mock(LoginClient.class);
        when(client.getLoginResponse(any(), any())).thenCallRealMethod();
        assertEquals(LoginResponse.NORMAL, client.getLoginResponse(saved,
                PlayerCredentials.normalizePassword("  UPPERcase  ")));
    }

    @Test
    void passwordCanonicalizationDoesNotDependOnServerLocale() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals("initial", PlayerCredentials.normalizePassword("  INITIAL  "));
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void bankUnlockIsNotAChangeGrantAndTheActivePinIsStillRequired() {
        BankPinKt.setBankPinEntered(player, true);
        assertNull(service.verifyPasswordChangePin(player, "0000"));
        assertFalse(service.changePassword(player, "changed", null).join());

        var grant = service.verifyPasswordChangePin(player, "1234");
        assertNotNull(grant);
        BankPinKt.setBankPin(player, "");
        BankPinKt.setBankPinPending(player, "pending-test-pin-verifier");
        BankPinKt.setBankPinPendingAt(player, System.currentTimeMillis() + 100_000);
        assertNull(service.verifyPasswordChangePin(player, "1234"));
        assertFalse(service.changePassword(player, "changed", grant).join());
        assertEquals(0, workers.tasks.size());
    }

    @Test
    void changeGrantIsOneUseAndCannotFollowAReplacementConnection() throws Exception {
        var first = service.verifyPasswordChangePin(player, "1234");
        assertThrows(CompletionException.class, () -> service.changePassword(player, "", first).join());
        assertFalse(service.changePassword(player, "valid", first).join());

        var second = service.verifyPasswordChangePin(player, "1234");
        var replacement = player(Player.class);
        online.put(player.getUsername(), replacement);
        assertFalse(service.changePassword(replacement, "valid", second).join());
        online.put(player.getUsername(), player);
        when(player.getClient()).thenReturn(mock(GameClient.class));
        assertFalse(service.changePassword(player, "valid", second).join());
        assertEquals(0, workers.tasks.size());
    }

    @Test
    void logoutDuringDurableWriteBlocksLoginUntilTheResultIsKnown() throws Exception {
        var result = change("changed");
        workers.runFirst();
        runGameTasks();
        online.clear();
        when(player.getState()).thenReturn(EntityState.INACTIVE);
        var client = loginClient();
        assertFalse(service.addRequest(player.getUsername(), request(client)));
        verify(client).sendLoginResponse(player, LoginResponse.ACCOUNT_ONLINE);

        saves.getFirst().complete(System.currentTimeMillis());
        runGameTasks();
        assertTrue(result.join());
        assertFalse(service.hasPendingPasswordChange(player.getUsername()));
        assertEquals("initial", player.getPassword());
    }

    @Test
    void aReloadedTimestampKeepsTheFullRollingCooldown() {
        long stamp = System.currentTimeMillis();
        player.setLastPasswordChangeAt(stamp);
        assertFalse(change("later").join());
        assertEquals(0, workers.tasks.size());
        long day = java.time.Duration.ofHours(24).toMillis();
        assertEquals(1, PlayerCredentials.passwordChangeWaitMillis(stamp, stamp + day - 1));
        assertEquals(0, PlayerCredentials.passwordChangeWaitMillis(stamp, stamp + day));
        assertEquals(0, PlayerCredentials.passwordChangeWaitMillis(0, stamp));
    }

    @Test
    void logoutWhileHashingDiscardsThePreparedPassword() throws Exception {
        var result = change("changed");
        online.clear();
        when(player.getState()).thenReturn(EntityState.INACTIVE);
        workers.runFirst();
        runGameTasks();
        assertFalse(result.join());
        assertEquals("initial", player.getPassword());
        verify(player, never()).save();
    }

    @Test
    void sameUsernameReplacementSessionCannotReceiveAnOldCompletion() throws Exception {
        var result = change("changed");
        Player replacement = player(Player.class);
        online.put(player.getUsername(), replacement);
        workers.runFirst();
        runGameTasks();
        assertFalse(result.join());
        assertEquals("initial", player.getPassword());
        assertEquals("initial", replacement.getPassword());
        verify(player, never()).save();
        verify(replacement, never()).save();
    }

    @Test
    void reactivatingTheSamePlayerObjectCannotApplyAnOlderSessionChange() throws Exception {
        var result = change("changed");
        online.clear();
        when(player.getState()).thenReturn(EntityState.INACTIVE);
        var overlays = Player.class.getDeclaredField("overlays");
        overlays.setAccessible(true);
        overlays.set(player, player.getOverlays());
        var plugins = Entity.class.getDeclaredField("plugins");
        plugins.setAccessible(true);
        plugins.set(player, player.getPlugins());
        setField(Player.class, "localMobs", player.getLocalMobs());
        setField(Player.class, "combat", player.getCombat());
        setField(Mob.class, "actions", player.getActions());
        setField(Mob.class, "navigator", player.getNavigator());
        var inactive = Player.class.getDeclaredMethod("onInactive");
        inactive.setAccessible(true);
        inactive.invoke(doCallRealMethod().when(player));
        inactive.invoke(player);
        when(player.getState()).thenReturn(EntityState.ACTIVE);
        online.put(player.getUsername(), player);
        workers.runFirst();
        runGameTasks();
        assertFalse(result.join());
        assertEquals("initial", player.getPassword());
        verify(player, never()).save();
    }

    @Test
    void pendingLogoutRejectsRequestsWithoutHashing() {
        when(player.getClient().isPendingLogout()).thenReturn(true);
        assertFalse(change("changed").join());
        assertEquals(0, workers.tasks.size());
        assertTrue(hashThreads.isEmpty());
    }

    @Test
    void pendingLogoutAfterWorkerCompletionPreventsCommit() throws Exception {
        var result = change("changed");
        workers.runFirst();
        when(world.getLogoutService().isSavePending(player.getUsername())).thenReturn(true);
        runGameTasks();
        assertFalse(result.join());
        assertEquals("initial", player.getPassword());
        verify(player, never()).save();
    }

    @Test
    void rawCredentialReplacementInvalidatesAnOlderPreparedChange() throws Exception {
        var result = change("changed");
        player.setPassword("administrator");
        player.setHashedPassword("prepared administrator hash");
        workers.runFirst();
        runGameTasks();
        assertFalse(result.join());
        assertEquals("administrator", player.getPassword());
        assertEquals("prepared administrator hash", player.getHashedPassword());
    }

    @Test
    void failedHashKeepsExistingCredentialsAndDoesNotSave() throws Exception {
        player.setHashedPassword("existing hash");
        service = service(password -> { throw new IllegalStateException("Hash worker failed"); });
        var result = change("changed");
        workers.runFirst();
        runGameTasks();
        assertThrows(CompletionException.class, result::join);
        assertEquals("initial", player.getPassword());
        assertEquals("existing hash", player.getHashedPassword());
        verify(player, never()).save();
    }

    @Test
    void failedSaveDoesNotReportSuccess() throws Exception {
        var result = change("changed");
        var originalHash = player.getHashedPassword();
        workers.runFirst();
        runGameTasks();
        saves.getFirst().completeExceptionally(new IllegalStateException("Save failed"));
        runGameTasks();
        assertThrows(CompletionException.class, result::join);
        assertEquals("initial", player.getPassword());
        assertEquals(originalHash, player.getHashedPassword());
        assertEquals(0, player.getLastPasswordChangeAt());
    }

    @Test
    void failedSaveAllowsAnotherAttemptWithAFreshGrant() throws Exception {
        var older = change("older");
        workers.runFirst();
        runGameTasks();
        saves.getFirst().completeExceptionally(new IllegalStateException("Older save failed"));
        runGameTasks();
        assertThrows(CompletionException.class, older::join);

        var latest = change("latest");
        workers.runFirst();
        runGameTasks();
        saves.getLast().complete(System.currentTimeMillis());
        runGameTasks();
        assertTrue(latest.join());
        assertEquals("latest", player.getPassword());
        assertTrue(BCrypt.checkpw("latest", player.getHashedPassword()));
    }

    @Test
    void invalidPasswordsAreRejectedBeforeAnyWorkerTask() {
        for (String password : new String[] {null, "", "   ", "x".repeat(21)}) {
            assertThrows(CompletionException.class, () -> change(password).join());
        }
        assertEquals(0, workers.tasks.size());
        assertTrue(hashThreads.isEmpty());
        assertEquals("initial", player.getPassword());
    }

    @Test
    void unpreparedRealAccountSnapshotFailsInsteadOfHashingOnGameThread() {
        assertThrows(IllegalStateException.class, () -> new PlayerData(player.getUsername()).save(player));
        assertNull(player.getHashedPassword());
        assertTrue(hashThreads.isEmpty());
    }

    @Test
    void disabledPasswordPolicyRetainsCheapPlaceholderSnapshots() {
        when(settings.passwordStrength()).thenReturn(GameSettings.PasswordStrength.NONE);
        assertEquals("password", new PlayerData(player.getUsername()).save(player).password);
        assertNull(player.getHashedPassword());
    }

    @Test
    void autonomousBotsRetainCheapPlaceholderSnapshots() throws Exception {
        Bot bot = (Bot) player(Bot.class);
        when(bot.isBot()).thenReturn(true);
        assertEquals("password", new PlayerData(bot.getUsername()).save(bot).password);
        assertNull(bot.getHashedPassword());
    }

    private LoginService service(Function<String, String> hasher) {
        return new LoginService(world, workers, hasher);
    }

    private CompletableFuture<Boolean> change(String password) {
        if (player.getHashedPassword() == null) {
            player.setHashedPassword(BCrypt.hashpw("initial", BCrypt.gensalt(4)));
        }
        return service.changePassword(player, password, service.verifyPasswordChangePin(player, "1234"));
    }

    private LoginClient loginClient() {
        LoginClient client = mock(LoginClient.class);
        when(client.getIpAddress()).thenReturn("198.51.100.1");
        when(client.getLoginResponse(nullable(PlayerData.class), eq("initial"))).thenReturn(LoginResponse.NORMAL);
        when(client.sendFinalLoginResponse(any(), nullable(PlayerData.class), any())).thenReturn(true);
        return client;
    }

    private LoginService.LoginRequest request(LoginClient client) {
        var message = new LoginRequestMessage(player.getUsername(), "initial", null, null, null);
        return new LoginService.LoginRequest(player, client, message);
    }

    private Player player(Class<? extends Player> type) throws Exception {
        Player target = mock(type, RETURNS_DEEP_STUBS);
        var credentials = Player.class.getDeclaredField("credentials");
        credentials.setAccessible(true);
        credentials.set(target, new PlayerCredentials("passwordtest", "initial"));
        when(target.getUsername()).thenCallRealMethod();
        when(target.getPassword()).thenCallRealMethod();
        when(target.getHashedPassword()).thenCallRealMethod();
        when(target.getLastPasswordChangeAt()).thenCallRealMethod();
        doCallRealMethod().when(target).setLastPasswordChangeAt(anyLong());
        when(target.beginPasswordChange()).thenCallRealMethod();
        when(target.isPasswordChangeCurrent(anyLong())).thenCallRealMethod();
        doCallRealMethod().when(target).setPassword(any());
        doCallRealMethod().when(target).setHashedPassword(any());
        doCallRealMethod().when(target).applyPasswordChange(anyLong(), any(), any());
        when(target.getState()).thenReturn(EntityState.ACTIVE);
        when(target.getDynamicMap()).thenReturn(null);
        when(target.getFriends()).thenReturn(java.util.Set.of());
        when(target.getIgnores()).thenReturn(java.util.Set.of());
        var attributes = new AttributeMap();
        when(target.getAttributes()).thenReturn(attributes);
        when(target.attributes()).thenReturn(attributes);
        BankPinKt.setBankPin(target, "active-test-pin-verifier");
        when(target.createSaveData()).thenAnswer(call -> new PlayerData(target.getUsername()).save(target));
        return target;
    }

    private void runGameTasks() {
        while (!gameTasks.isEmpty()) {
            gameTasks.remove().run();
        }
    }

    private void setField(Class<?> owner, String name, Object value) throws Exception {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    /**
     * Controls completion order while executing each hash on a real worker thread.
     *
     * @author lare96
     */
    private static final class ManualWorkers extends AbstractExecutorService {
        private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        private boolean shutdown;

        void runFirst() throws InterruptedException {
            run(tasks.removeFirst());
        }

        void runLast() throws InterruptedException {
            run(tasks.removeLast());
        }

        private void run(Runnable action) throws InterruptedException {
            var error = new AtomicReference<Throwable>();
            Thread worker = new Thread(() -> {
                try {
                    action.run();
                } catch (Throwable failure) {
                    error.set(failure);
                }
            }, "PasswordTestWorker");
            worker.start();
            worker.join(5000);
            assertFalse(worker.isAlive(), "Password worker did not finish");
            assertNull(error.get());
        }

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            List<Runnable> remaining = new ArrayList<>(tasks);
            tasks.clear();
            return remaining;
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown && tasks.isEmpty();
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return isTerminated();
        }

        @Override
        public void execute(Runnable command) {
            tasks.add(command);
        }
    }
}
