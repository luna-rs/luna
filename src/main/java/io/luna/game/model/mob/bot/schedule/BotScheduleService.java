package io.luna.game.model.mob.bot.schedule;

import api.bot.BotTypes;
import api.bot.script.BotScript;
import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.AbstractScheduledService;
import com.google.common.util.concurrent.AtomicDouble;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.reflect.TypeToken;
import game.bot.scripts.LogoutBotScript;
import game.bot.scripts.combat.CombatBotScript;
import io.luna.Luna;
import io.luna.game.model.World;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.PlayerCredentials;
import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.bot.BotLogManager.BotStreamType;
import io.luna.game.model.mob.bot.BotSettings;
import io.luna.game.model.mob.bot.brain.BotActivity;
import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.brain.BotPreference;
import io.luna.game.model.mob.bot.memory.BotHoursMemory;
import io.luna.game.model.mob.bot.memory.BotHoursMemory.Hours;
import io.luna.util.GsonUtils;
import io.luna.util.RandomUtils;
import io.luna.util.StringUtils;
import io.luna.util.markov.MarkovChain;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Periodically manages the simulated online population for Luna bots.
 * <p>
 * This service keeps the world near the configured bot population by handling three related jobs:
 * <ul>
 *     <li>Scheduling logged-in bots to eventually log out.</li>
 *     <li>Scheduling logged-out bots to eventually return.</li>
 *     <li>Creating fresh bots for remaining openings or when a pass gives a new account priority.</li>
 * </ul>
 * <p>
 * Login requests are persisted to disk so bots that logged out before shutdown can still be brought back after a
 * restart. Logout requests are kept in memory because they only matter while the bot is currently online.
 *
 * @author lare96
 */
public final class BotScheduleService extends AbstractScheduledService {

    /**
     * The logger for bot schedule activity.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * Maps username tags to preference modifiers applied when a bot's username contains the corresponding tag.
     * <p>
     * These tags provide lightweight hints about a bot's intended skills or activities based on its generated username.
     */
    private static final ImmutableMap<String, Consumer<BotPreference.Builder>> USERNAME_TAGS = ImmutableMap.of(
            // Mining-related usernames prefer training Mining.
            "miner", preferences -> preferences.addSkill(Skill.MINING),

            // PK-related usernames strongly prefer player killing.
            "pker", preferences -> preferences.setActivity(BotActivity.PKING, 0.90),
            "pking", preferences -> preferences.setActivity(BotActivity.PKING, 0.90),

            // Magic-related usernames prefer training Magic.
            "wizard", preferences -> preferences.addSkill(Skill.MAGIC),

            // Fishing-related usernames prefer training Fishing.
            "fish", preferences -> preferences.addSkill(Skill.FISHING),

            // Woodcutting-related usernames prefer training Woodcutting.
            "yew", preferences -> preferences.addSkill(Skill.WOODCUTTING),

            // Farming-related usernames prefer training Farming.
            "farm", preferences -> preferences.addSkill(Skill.FARMING)
    );

    private static final int MAX_LOGINS_PER_PASS = 120;
    private static final int MAX_NEW_LOGINS_PER_PASS = 15;
    private static final int LOGIN_BATCH_SIZE = 3;

    /**
     * Delay before retrying a failed saved-bot login so other eligible bots can use the openings.
     */
    private static final Duration LOGIN_RETRY_DELAY = Duration.ofMinutes(5);

    /**
     * After a full day of eligibility a saved bot goes ahead of the play-hours preference.
     */
    private static final Duration LOGIN_PREFERENCE_LIMIT = Duration.ofDays(1);

    /**
     * Saved bots without an offline timer are eligible immediately.
     */
    private static final LoginRequest IMMEDIATE_LOGIN = new LoginRequest(Instant.MIN);

    /**
     * The path used to persist pending bot login requests across server restarts.
     */
    private static final Path LOGIN_REQUESTS_PATH = Paths.get("data", "game", "bots", "login_requests.json");

    /**
     * Tracks whether pending login requests should be saved at the end of the current scheduler pass.
     */
    private final AtomicBoolean saveRequested = new AtomicBoolean();

    private static final Path LIFECYCLE_SETTINGS_PATH = Paths.get("data", "game", "bots", "lifecycle.jsonc");
    private static final Path LOGIN_REQUESTS_BACKUP = LOGIN_REQUESTS_PATH.resolveSibling("login_requests.json.bak");
    private final Object scheduleWriteLock = new Object();
    private volatile BotLifecycle lifecycle = new BotLifecycle(null, Clock.systemUTC(), new Random());

    /**
     * The world this scheduler logs bots into and out of.
     */
    private final World world;

    /**
     * The bot settings used to calculate target population, login time, logout time, and new-bot personality odds.
     */
    private final BotSettings settings;

    /**
     * In-memory logout requests mapped by username hash.
     */
    private final Map<Long, Instant> logoutRequests = new ConcurrentHashMap<>();

    /**
     * Persistent login requests mapped by username.
     */
    private final Map<String, LoginRequest> loginRequests = new ConcurrentHashMap<>();

    /**
     * Scheduler-thread retry deadlines for failed login attempts, independent of the persisted offline timers.
     */
    private final Map<String, Instant> loginRetries = new ConcurrentHashMap<>();

    /**
     * A multiplier applied to the calculated login goal.
     * <p>
     * This allows other systems to dynamically reduce or increase the desired bot population without changing the
     * configured base online count.
     */
    private final AtomicDouble onlineMultiplier = new AtomicDouble(1.0);

    /**
     * Base names held while a scheduled or event bot is being checked or logged in.
     */
    private final Set<String> reservedBaseNames = ConcurrentHashMap.newKeySet();

    /**
     * A bot's earliest return, preferred return and usual play hours. The earlier time lets the bot fill an
     * opening when nobody is available during their usual hours.
     *
     * @author lare96
     */
    record LoginRequest(Instant readyAt, Instant preferredAt, Hours hours) {

        LoginRequest(Instant readyAt) {
            this(readyAt, readyAt, null);
        }

        int priority(Instant now, Instant overdueAt, long localTime) {
            if (!readyAt.isAfter(overdueAt)) {
                return 0;
            }
            if (preferredAt.isAfter(now)) {
                return 3;
            }
            return hours != null && hours.covers(localTime) ? 1 : 2;
        }

        JsonElement save() {
            return hours == null ? new JsonPrimitive(readyAt.toEpochMilli()) : GsonUtils.toJsonTree(this);
        }

        static LoginRequest read(JsonElement data) {
            if (data.isJsonPrimitive() && data.getAsJsonPrimitive().isNumber()) {
                return new LoginRequest(Instant.ofEpochMilli(data.getAsLong()));
            }
            if (!data.isJsonObject()) {
                return null;
            }
            LoginRequest request = GsonUtils.getAsType(data, LoginRequest.class);
            if (request.readyAt == null || request.preferredAt == null) {
                return null;
            }
            return request;
        }
    }

    /**
     * Loads the shared username model on the first naming request, including when bot rotation is disabled.
     *
     * @author lare96
     */
    private static final class UsernameModel {
        private static final BotUsernameGenerator GENERATOR = new BotUsernameGenerator(new MarkovChain.Builder<Character>()
                .setName("username")
                .setOrder(12)
                .train("username", new TypeToken<>() {
                }).build());
    }

    /**
     * Creates a new bot schedule service for [world].
     *
     * @param world The world this scheduler will manage bots for.
     */
    public BotScheduleService(World world) {
        this.world = world;
        settings = Luna.settings().bots();
    }

    @Override
    protected void startUp() throws Exception {
        // Stop the scheduler if user does not want auto-logged in bots.
        if (Luna.settings().bots().baseOnlineCount() < 1) {
            logger.warn("Bot schedule service was stopped because \"base_online_count\" in \"luna.jsonc\" is < 1.");
            stopAsync();
            return;
        }

        BotLifecycleSettings lifecycleSettings = BotLifecycleSettings.read(LIFECYCLE_SETTINGS_PATH);
        if (!Files.exists(LOGIN_REQUESTS_PATH) && !Files.exists(LOGIN_REQUESTS_BACKUP)) {
            lifecycle = new BotLifecycle(lifecycleSettings, Clock.systemUTC(), new Random());
        } else {
            try {
                loadSchedule(LOGIN_REQUESTS_PATH, lifecycleSettings);
            } catch (IOException | RuntimeException error) {
                logger.error("Could not load the bot schedule. Trying its recovery snapshot.", error);
                try {
                    loadSchedule(LOGIN_REQUESTS_BACKUP, lifecycleSettings);
                    saveRequested.set(true);
                    flushSchedule();
                } catch (IOException | RuntimeException recoveryError) {
                    recoveryError.addSuppressed(error);
                    throw recoveryError;
                }
            }
        }

        logger.info("Bot scheduler is now running!");
    }

    private void loadSchedule(Path path, BotLifecycleSettings lifecycleSettings) throws IOException {
        JsonObject root = GsonUtils.readAsType(path, JsonObject.class);
        if (root == null) throw new IOException("Missing bot schedule at " + path);

        JsonObject requests = root;
        BotLifecycle loaded = new BotLifecycle(lifecycleSettings, Clock.systemUTC(), new Random());
        boolean versioned = root.has("schemaVersion");
        if (versioned) {
            if (root.get("schemaVersion").getAsInt() != 2) throw new IOException("Unsupported bot schedule version.");
            requests = root.getAsJsonObject("requests");
            if (requests == null || !root.has("lifecycle")) throw new IOException("Incomplete bot schedule.");
            BotLifecycle.Snapshot snapshot = GsonUtils.getAsType(root.get("lifecycle"), BotLifecycle.Snapshot.class);
            loaded.restore(snapshot, this::ordinarySaved);
        }
        Map<String, LoginRequest> restored = new HashMap<>();
        for (var entry : requests.entrySet()) {
            LoginRequest request = LoginRequest.read(entry.getValue());
            var name = PlayerCredentials.canonicalUsername(entry.getKey());
            if (request == null || name.isEmpty()) {
                if (versioned) throw new IOException("Invalid bot login request for " + entry.getKey());
                continue;
            }
            if (ordinarySaved(name.get())) restored.put(name.get(), request);
        }
        loginRequests.clear();
        loginRequests.putAll(restored);
        lifecycle = loaded;
    }

    private boolean ordinarySaved(String username) {
        return world.getBots().getSavedNames().contains(username);
    }

    private int ordinarySavedCount() {
        return world.getBots().getSavedNames().size();
    }

    private void flushSchedule() throws IOException {
        synchronized (scheduleWriteLock) {
            if (!saveRequested.getAndSet(false)) return;
            try {
                JsonObject requests = new JsonObject();
                loginRequests.forEach((name, request) -> requests.add(name, request.save()));
                JsonObject root = new JsonObject();
                root.addProperty("schemaVersion", 2);
                root.add("requests", requests);
                root.add("lifecycle", GsonUtils.toJsonTree(lifecycle.snapshot()));
                String json = GsonUtils.GSON.toJson(root);
                atomicWrite(LOGIN_REQUESTS_PATH, json);
                atomicWrite(LOGIN_REQUESTS_BACKUP, json);
            } catch (IOException | RuntimeException error) {
                saveRequested.set(true);
                throw error;
            }
        }
    }

    private static void atomicWrite(Path path, String json) throws IOException {
        Path temp = Files.createTempFile(path.getParent(), path.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temp, json);
            try (FileChannel file = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                file.force(true);
            }
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Flushes pending lifecycle and normal schedule changes after the game's final logout processing.
     */
    public void flushForShutdown() {
        try {
            flushSchedule();
        } catch (IOException error) {
            throw new UncheckedIOException("Could not persist the bot schedule during shutdown.", error);
        }
    }

    @Override
    protected void shutDown() {
        flushForShutdown();
    }

    private boolean tryFlushSchedule() {
        try {
            flushSchedule();
            return true;
        } catch (IOException error) {
            logger.error("Could not save the bot schedule. Will retry before admitting more bots.", error);
            return false;
        }
    }

    @Override
    protected void runOneIteration() throws Exception {
        if (lifecycle.advance(Instant.now(), this::ordinarySaved)) saveRequested.set(true);
        // A successful retirement review or dormancy return must be recorded before admission.
        if (!tryFlushSchedule()) return;
        handleLoginRequests();
        handleLogoutRequests();

        tryFlushSchedule();
    }

    @Override
    protected Scheduler scheduler() {
        return new CustomScheduler() {
            @Override
            protected Schedule getNextSchedule() {
                return new Schedule(Duration.ofSeconds(getLoginGoal() > 0 ? 10 : 60));
            }
        };
    }

    /**
     * Clears the offline timer after a bot successfully joins and schedules its next logout.
     *
     * @param bot The bot that joined the world.
     */
    public void onBotLogin(Bot bot) {
        lifecycle.login(bot);
        if (loginRequests.remove(bot.getUsername()) != null) {
            saveRequested.set(true);
        }
        addLogoutRequest(bot.getUsernameHash(), BotHours.logout(bot, calculateNextLogout(bot.getPersonality())));
    }

    /**
     * Schedules an online bot to log out after a specific amount of time.
     *
     * @param usernameHash The base-37 username hash of the bot.
     * @param instant How long the bot should stay online.
     */
    public void addLogoutRequest(long usernameHash, Instant instant) {
        logoutRequests.putIfAbsent(usernameHash, instant);
    }

    /**
     * Moves the pending logout of an online bot. Does nothing if the bot has none.
     *
     * @param usernameHash The base-37 username hash of the bot.
     * @param shift Gives the new logout time from the current one.
     */
    public void moveLogoutRequest(long usernameHash, UnaryOperator<Instant> shift) {
        logoutRequests.computeIfPresent(usernameHash, (key, logoutAt) -> shift.apply(logoutAt));
    }

    /**
     * Schedules a bot that is logging out to return, giving it preference during its usual hours.
     *
     * @param bot The bot that is logging out.
     */
    public void addLoginRequest(Bot bot) {
        if (lifecycle.logout(bot, ordinarySavedCount())) saveRequested.set(true);
        Instant drawn = calculateNextLogin(bot.getPersonality());
        Instant preferred = BotHours.preferredLogin(bot, drawn);
        Hours hours = bot.isTemporary() || BotHours.dials().pull() <= 0.0 ? null : bot.getMemory().getHours().hours();
        LoginRequest request = new LoginRequest(drawn, preferred, hours);
        // If the scheduler already noticed the bot going offline, replace its guess with the bot's real hours.
        loginRequests.compute(bot.getUsername(),
                (name, pending) -> pending == null || (pending.hours() == null && hours != null) ? request : pending);
        saveRequested.set(true);
    }

    /**
     * Schedules a bot username to log back in after a personality-adjusted amount of time.
     *
     * @param username The username to log back in.
     * @param personality The personality used to calculate how long the bot should stay offline.
     */
    public void addLoginRequest(String username, BotPersonality personality) {
        loginRequests.putIfAbsent(username, new LoginRequest(calculateNextLogin(personality)));
        saveRequested.set(true);
    }

    /**
     * Requests a scheduled logout, tagging it only if the client actually accepted a new logout request.
     * Administrative and shutdown logouts retain their original path.
     *
     * @param bot The bot whose ordinary session is ending.
     * @param force Whether the existing scheduler has decided to force the logout.
     */
    public void scheduledLogout(Bot bot, boolean force) {
        boolean pending = bot.getClient().isPendingLogout();
        if (force) bot.forceLogout();
        else bot.logout(false);
        if (!pending && bot.getClient().isPendingLogout()) {
            lifecycle.scheduledLogout(bot);
        } else if (!pending && !bot.getClient().isPendingLogout()) {
            addLogoutRequest(bot.getUsernameHash(), Instant.now().plus(1, ChronoUnit.MINUTES));
        }
    }

    /**
     * Returns the private lifecycle diagnostics for a saved ordinary account without loading it.
     *
     * @param username The canonical username to inspect.
     * @return The inspection snapshot, or null if the account is outside the lifecycle.
     */
    public JsonObject lifecycleInspection(String username) {
        if (!ordinarySaved(username)) return null;
        BotLifecycle.Inspection inspection = lifecycle.inspect(username);
        JsonObject result = GsonUtils.toJsonTree(inspection).getAsJsonObject();
        result.addProperty("state", inspection.entry() == null ? "ACTIVE" : inspection.entry().state().name());
        result.addProperty("online", world.getBots().isOnline(username));
        var request = loginRequests.get(username);
        if (request != null) {
            result.addProperty("normalReadyAt", request.readyAt().toString());
            result.addProperty("preferredAt", request.preferredAt().toString());
        }
        Instant now = Instant.now();
        result.addProperty("eligible", lifecycle.active(username) &&
                (request == null || !request.readyAt().isAfter(now)) &&
                !loginRetries.getOrDefault(username, Instant.MIN).isAfter(now) && canAttemptLogin(username));
        return result;
    }

    /**
     * Returns aggregate lifecycle statistics suitable for the public Beta population report.
     *
     * @return Counts and transition totals, without per-account details.
     */
    public JsonObject lifecyclePopulation() {
        return GsonUtils.toJsonTree(lifecycle.statistics(ordinarySavedCount(), world.getBots().getOnlineCount(),
                effectiveOnlineTarget())).getAsJsonObject();
    }

    /**
     * Adjusts the current online-ratio multiplier.
     * <p>
     * The ratio is clamped to zero or higher so population pressure can be disabled but never becomes negative.
     *
     * @param amount The amount to add to the current ratio.
     */
    public void adjustOnlineRatio(double amount) {
        onlineMultiplier.updateAndGet(oldValue -> Math.max(0.0, oldValue + amount));
    }

    /**
     * Sets the current online-ratio multiplier.
     * <p>
     * The ratio is clamped to zero or higher so population pressure can be disabled but never becomes negative.
     *
     * @param multiplier The new online-ratio multiplier.
     */
    public void setOnlineMultiplier(double multiplier) {
        onlineMultiplier.set(Math.max(0.0, multiplier));
    }

    /**
     * Builds and logs in a bot with the given username and personality.
     *
     * @param username The username assigned to the bot.
     * @param personality The personality assigned to the bot.
     * @param preferences The preferences assigned to the bot.
     * @return Whether the bot joined the world.
     */
    private CompletableFuture<Boolean> login(String username, BotPersonality personality, BotPreference preferences) {
        try {
            Bot.Builder builder = new Bot.Builder(world.getContext())
                    .setUsername(username);
            if (personality != null) {
                builder.setPersonality(personality);
            }
            if (preferences != null) {
                builder.setPreferences(preferences);
            }

            Bot bot = builder.build();
            if (Luna.settings().game().betaMode()) {
                bot.getLogManager().setStreamType(BotStreamType.FILE);
            }
            return bot.login().handle((data, error) -> {
                if (error != null) {
                    logger.error("Could not log in bot {}.", username, error);
                    return false;
                }
                return world.getBots().get(username) == bot;
            });
        } catch (RuntimeException e) {
            logger.error("Could not log in bot {}.", username, e);
            return CompletableFuture.completedFuture(false);
        }
    }

    /**
     * Checks that no bot or player uses {@code username}, online or saved. Callers run off the game thread.
     *
     * @param username The generated username.
     * @return {@code true} if a new bot may take the username.
     */
    private boolean isUsernameFree(String username) {
        if (world.getBots().exists(username) || world.getPlayer(username).isPresent() ||
                world.getLoginService().hasRequest(username) || world.getLogoutService().isSavePending(username)) {
            return false;
        }
        try {
            return world.getPersistenceService().loadSavedPlayer(username) == null;
        } catch (Exception e) {
            // A save that can't be read still belongs to someone.
            return false;
        }
    }

    /**
     * Reserves available names on the persistence worker and passes them to the event login on the game thread.
     * Reservations remain held until roster admission completes or is cancelled.
     *
     * @param count The number of names to reserve.
     * @param start The event start callback.
     * @param <T> The result of starting the event.
     * @return A future for the game-thread callback's result.
     */
    public <T> CompletableFuture<T> withEventUsernames(int count, Function<List<String>, CompletableFuture<T>> start) {
        List<String> names = new ArrayList<>(count);
        return world.getPersistenceService().execute(() -> {
            for (int index = 0; index < count; index++) {
                names.add(reserveUsername().orElseThrow(() ->
                        new IllegalStateException("Could not find enough available names for the event.")));
            }
        }).thenCompose(ignored -> world.getContext().getGame().sync(() -> start.apply(List.copyOf(names))))
                .thenCompose(Function.identity())
                .whenComplete((ignored, error) -> names.forEach(this::releaseUsername))
                .copy();
    }

    private Optional<String> reserveUsername() {
        return UsernameModel.GENERATOR.generate(name -> {
            String base = BotUsernameGenerator.baseKey(name);
            if (!reservedBaseNames.add(base)) {
                return false;
            }
            boolean available = false;
            try {
                available = !world.getBots().hasBaseName(base) && isUsernameFree(name);
                return available;
            } finally {
                if (!available) {
                    reservedBaseNames.remove(base);
                }
            }
        });
    }

    private void releaseUsername(String username) {
        reservedBaseNames.remove(BotUsernameGenerator.baseKey(username));
    }

    /**
     * Returns bots that can log in. Give overdue bots priority, then prefer bots in their usual hours and fill
     * remaining openings with other eligible bots. Within each group the longest-waiting bots go first.
     *
     * @param now The cutoff for completed offline timers.
     * @return A snapshot of the eligible login requests.
     */
    List<Entry<String, LoginRequest>> getEligibleLogins(Instant now) {
        loginRetries.values().removeIf(retryAt -> !retryAt.isAfter(now));
        Map<String, LoginRequest> candidates = new HashMap<>(loginRequests);
        for (String username : world.getBots().getSavedNames()) {
            candidates.putIfAbsent(username, IMMEDIATE_LOGIN);
        }
        boolean preferHours = BotHours.dials().pull() > 0.0;
        long localTime = preferHours ? BotHoursMemory.local(now.toEpochMilli(), ZoneId.systemDefault()) : 0;
        Instant overdueAt = now.minus(LOGIN_PREFERENCE_LIMIT);
        return candidates.entrySet().stream()
                .filter(entry -> ordinarySaved(entry.getKey()))
                .filter(entry -> lifecycle.active(entry.getKey()))
                .filter(entry -> !entry.getValue().readyAt().isAfter(now))
                .filter(entry -> !loginRetries.containsKey(entry.getKey()) && canAttemptLogin(entry.getKey()))
                .sorted(Comparator.<Entry<String, LoginRequest>>comparingInt(
                                entry -> preferHours ? entry.getValue().priority(now, overdueAt, localTime) : 0)
                        .thenComparing(entry -> entry.getValue().readyAt())
                        .thenComparing(Entry.comparingByKey()))
                .toList();
    }

    /**
     * Checks whether an account is outside the world and free of pending logout work.
     *
     * @param username The account to check.
     * @return Whether a login attempt can proceed.
     */
    private boolean canAttemptLogin(String username) {
        return !world.getBots().isOnline(username) && !world.getPlayerMap().containsKey(username) &&
                !world.getLogoutService().isSavePending(username);
    }

    /**
     * Fills openings from eligible saved bots in the queue's order, with a chance to log in one new bot first.
     */
    private void handleLoginRequests() {
        int loginGoal = getLoginGoal();
        Instant now = Instant.now();
        var eligibleLogins = loginGoal > 0 ? getEligibleLogins(now) : List.<Entry<String, LoginRequest>>of();
        {
            var activated = lifecycle.reserve(now, world.getBots().getOnlineCount(), effectiveOnlineTarget(), loginGoal,
                    !eligibleLogins.isEmpty(), username -> ordinarySaved(username) &&
                            !loginRetries.containsKey(username) && canAttemptLogin(username));
            if (!activated.isEmpty()) {
                saveRequested.set(true);
                if (!tryFlushSchedule()) return;
                eligibleLogins = getEligibleLogins(now);
            }
        }
        if (loginGoal < 1) return;

        double newAccountLoginChance = settings.newAccountLoginChance();
        if (!eligibleLogins.isEmpty() && newAccountLoginChance > 0.0 &&
                RandomUtils.roll(newAccountLoginChance) && createNewBot().join() && --loginGoal == 0) {
            return;
        }
        Map<String, CompletableFuture<Boolean>> batch = new LinkedHashMap<>();
        for (var request : eligibleLogins) {
            String username = request.getKey();
            // A concurrent logout can replace the offline timer after the snapshot was taken.
            if (!canAttemptLogin(username) || (!lifecycle.active(username)) ||
                    !request.getValue().equals(loginRequests.getOrDefault(username, IMMEDIATE_LOGIN))) {
                continue;
            }
            batch.put(username, login(username, null, null));
            if (--loginGoal == 0 || batch.size() == LOGIN_BATCH_SIZE) {
                finishSavedLogins(batch);
            }
            if (loginGoal == 0) {
                return;
            }
        }
        finishSavedLogins(batch);
        if (newAccountLoginChance > 0.0) {
            createNewBots(Math.min(loginGoal, getLoginGoal()));
        }
    }

    private void finishSavedLogins(Map<String, CompletableFuture<Boolean>> batch) {
        batch.forEach((username, result) -> {
            if (!result.join()) {
                loginRetries.put(username, Instant.now().plus(LOGIN_RETRY_DELAY));
            }
        });
        batch.clear();
    }

    /**
     * Generates fresh bots to fill the remaining openings after eligible saved bots have been tried.
     *
     * @param loginGoal The number of remaining openings.
     */
    private void createNewBots(int loginGoal) {
        int remaining = Math.min(loginGoal, MAX_NEW_LOGINS_PER_PASS);
        while (remaining > 0) {
            int count = Math.min(LOGIN_BATCH_SIZE, remaining);
            var batch = new CompletableFuture<?>[count];
            for (int index = 0; index < count; index++) {
                batch[index] = createNewBot();
            }
            CompletableFuture.allOf(batch).join();
            remaining -= count;
        }
    }

    /**
     * Generates a new bot and attempts to log it in.
     *
     * @return Whether the new bot successfully logged in.
     */
    private CompletableFuture<Boolean> createNewBot() {
        BotPersonality.Builder personalityBuilder = new BotPersonality.Builder(
                world.getBotManager().getPersonalityManager()).randomizeSmart();

        // Small chance of either an unusually low or high intelligence.
        double intelligence = personalityBuilder.getIntelligence();
        if (RandomUtils.roll(settings.highIntelligenceChance()) && intelligence < 0.85) {
            personalityBuilder.setIntelligence(ThreadLocalRandom.current().nextDouble(0.85, 1.0));
        } else if (RandomUtils.roll(settings.lowIntelligenceChance()) && intelligence > 0.15) {
            personalityBuilder.setIntelligence(ThreadLocalRandom.current().nextDouble(0.0, 0.15));
        }

        // Generate a username and attempt to log the bot in.
        Optional<String> generatedUsername = reserveUsername();
        if (generatedUsername.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        String username = generatedUsername.get();

        try {
            BotPersonality personality = personalityBuilder.build();
            BotPreference.Builder preferences = new BotPreference.Builder(
                    world.getBotManager().getPersonalityManager(), personality).randomizeSmart();
            String baseName = BotUsernameGenerator.baseName(username);
            for (var entry : USERNAME_TAGS.entrySet()) {
                String tag = entry.getKey();
                if (baseName.contains(tag)) {
                    entry.getValue().accept(preferences);
                }
            }
            return login(username, personality, preferences.build())
                    .whenComplete((result, error) -> releaseUsername(username));
        } catch (RuntimeException e) {
            releaseUsername(username);
            logger.error("Could not create bot {}.", username, e);
            return CompletableFuture.completedFuture(false);
        }
    }

    /**
     * Handles all pending logout work for the current scheduler pass.
     * <p>
     * If the bot is already offline, it is moved into the login request table. If the bot is still online and its logout
     * time has passed, a logout script is pushed or updated according to its current script state.
     */
    private void handleLogoutRequests() {
        logoutRequests.entrySet().removeIf(entry -> {
            long usernameHash = entry.getKey();

            // Bot is already logged out, add a best-guess login request if needed.
            if (world.getPlayer(usernameHash).isEmpty()) {
                addLoginRequest(StringUtils.decodeFromBase37(usernameHash), BotPersonality.DEFAULT);
                return true;
            }

            // Claim the due request before dispatch so the game-thread callback can reschedule it.
            Instant logoutAt = entry.getValue();
            if (Instant.now().isAfter(logoutAt) && logoutRequests.remove(usernameHash, logoutAt)) {
                world.getPlayer(entry.getKey())
                        .filter(plr -> api.bot.BotTypes.isRealBot(plr))
                        .ifPresent(value -> world.getContext().getGame().sync(() -> {
                            Bot bot = value.asBot();
                            BotScript script = bot.getScriptStack().current();

                            if (bot.isRuneRunning()) {
                                // Retry after the rune-running job has had time to finish.
                                addLogoutRequest(usernameHash, Instant.now().plus(1, ChronoUnit.MINUTES));
                            } else if (script instanceof LogoutBotScript logout) {
                                if (logout.getScheduled()) scheduledLogout(bot, true);
                                else bot.forceLogout();
                            } else if (script instanceof CombatBotScript) {
                                // We're in combat. Push a logout script to run after combat completes.
                                bot.getScriptStack().softPushHead(new LogoutBotScript(bot, true));
                            } else if (bot.getControllers().checkLogout()) {
                                // Otherwise, push a logout script that runs instantly.
                                bot.getScriptStack().pushHead(new LogoutBotScript(bot, true));
                            } else if (script != null) {
                                // We can't log out right now, but have an active script. Push a logout script to the tail.
                                bot.getScriptStack().pushTail(new LogoutBotScript(bot, true));
                            } else {
                                // We can't log out right now, and have no active script. Try again in 10 minutes.
                                logoutRequests.putIfAbsent(usernameHash, Instant.now().plus(10, ChronoUnit.MINUTES));
                            }
                        }));
            }
            return false;
        });
    }

    /**
     * Calculates how many bots should be logged in during the current scheduler pass.
     * <p>
     * The target is based on the configured base online count, the current online bot count, and the current
     * {@code onlineRatio} multiplier.
     *
     * @return The number of bots this pass should attempt to log in.
     */
    private int configuredOnlineTarget() {
        return (int) (Luna.settings().bots().baseOnlineCount() * onlineMultiplier.get());
    }

    private int effectiveOnlineTarget() {
        int freeSlots = Math.max(0, world.getPlayers().capacity() - 1 - world.getPlayerMap().size());
        return Math.min(configuredOnlineTarget(), world.getBots().getOnlineCount() + freeSlots);
    }

    private int getLoginGoal() {
        int baseCount = configuredOnlineTarget();
        if (baseCount < 1) {
            // Automatic bot logins are disabled when no baseline population is configured.
            return 0;
        }

        int onlineCount = world.getBots().getOnlineCount();
        if (onlineCount >= baseCount) {
            // We already have enough bots online to satisfy the base count.
            return 0;
        }

        // Player list capacity includes the reserved index zero. Count online players from the thread-safe map.
        int remaining = world.getPlayers().capacity() - 1 - world.getPlayerMap().size();
        return Math.max(0, Math.min(remaining, Math.min(baseCount - onlineCount, MAX_LOGINS_PER_PASS)));
    }

    /**
     * Calculates the next time the bot should attempt to log out.
     * <p>
     * Social bots stay online longer, while antisocial bots log out sooner.
     *
     * @param personality The personality used to adjust the logout time.
     * @return The next logout time.
     */
    private Instant calculateNextLogout(BotPersonality personality) {
        int baseHours = calculateBaseHours(settings.baseLoginHours());
        int boostHours = calculateBoostHours(baseHours, personality);
        int totalHours = (int) clamp(
                personality.isSocial() ? baseHours + boostHours : baseHours - boostHours,
                settings.minimumLoginHours(),
                settings.maximumLoginHours()
        );
        return Instant.now().plus(30, ChronoUnit.MINUTES).plus(totalHours, ChronoUnit.HOURS);
    }

    /**
     * Calculates the next time the bot should attempt to log in.
     * <p>
     * Most breaks stay near the configured base duration, with uncommon one-to-two-day breaks and rare longer
     * absences at the default settings. Sociability only shortens the sampled break, by at most twenty percent.
     *
     * @param personality The personality used to adjust the login time.
     * @return The next login time.
     */
    private Instant calculateNextLogin(BotPersonality personality) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double baseHours = Math.max(1, settings.baseLogoutHours());
        double roll = random.nextDouble();
        double hours;
        if (roll < 0.90) {
            hours = random.nextDouble(baseHours * 0.5, baseHours * 1.5);
        } else if (roll < 0.98) {
            hours = random.nextDouble(baseHours * 2.0, baseHours * 4.0);
        } else if (roll < 0.999) {
            hours = random.nextDouble(baseHours * 4.0, baseHours * 8.0);
        } else {
            hours = random.nextDouble(baseHours * 8.0, baseHours * 14.0);
        }

        double social = personality.getSocial();
        double shortening = Double.isFinite(social) ? 0.20 * clamp(social, 0.0, 1.0) : 0.0;
        double totalHours = clamp(
                hours * (1.0 - shortening),
                settings.minimumLogoutHours(),
                settings.maximumLogoutHours()
        );
        return Instant.now().plus(Math.round(totalHours * 60.0), ChronoUnit.MINUTES);
    }

    /**
     * Calculates how many hours should be added to or removed from a base online duration.
     * <p>
     * The boost is based on the side of the social spectrum represented by the bot's personality. Social bots use their
     * social score directly, while antisocial bots use the inverse social score.
     *
     * @param baseHours The randomized base hour count.
     * @param personality The personality used to calculate the boost.
     * @return The hour boost to apply to the base duration.
     */
    private int calculateBoostHours(int baseHours, BotPersonality personality) {
        double social = personality.getSocial();
        double socialBoost = clamp(personality.isSocial() ? social : 1.0 - social, 0.0, 1.0);

        if (socialBoost > 0.0) {
            socialBoost = ThreadLocalRandom.current().nextDouble(socialBoost / 2, socialBoost * 2);
        } else {
            socialBoost = 0.0;
        }

        socialBoost = clamp(socialBoost, 0.0, 1.0);
        return (int) Math.floor(baseHours * socialBoost);
    }

    /**
     * Randomizes a configured base hour count.
     * <p>
     * The configured value is clamped to at least four hours, then randomized from half to double that value.
     *
     * @param baseHours The configured base hour count.
     * @return The randomized base hour count.
     */
    private int calculateBaseHours(int baseHours) {
        int base = Math.max(baseHours, 4);
        return RandomUtils.inclusive(base / 2, base * 2);
    }

    /**
     * Clamps {@code value} between {@code min} and {@code max}.
     *
     * @param value The value to clamp.
     * @param min The minimum allowed value.
     * @param max The maximum allowed value.
     * @return The clamped value.
     */
    private double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
