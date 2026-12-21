package io.luna.net.dashboard;

import com.google.common.base.Ticker;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import engine.bot.dashboard.BotDashboardSnapshots;
import engine.bot.dashboard.BotDetailFixture;
import engine.bot.dashboard.BotIndex;
import engine.bot.dashboard.BotInsights;
import engine.bot.dashboard.BotNews;
import io.luna.game.GameService;
import io.luna.game.GameSettings.PasswordStrength;
import io.luna.game.model.World;
import io.luna.game.model.mob.MobList;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.PlayerRights;
import io.luna.game.model.mob.bot.BotRepository;
import io.luna.game.persistence.PersistenceService;
import io.luna.game.persistence.PlayerData;
import io.luna.game.task.Task;
import io.luna.game.task.TaskManager;
import io.luna.util.GsonUtils;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpVersion;
import org.mindrot.jbcrypt.BCrypt;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

import static engine.bot.dashboard.ServerFixtureKt.QUIET_SERVER;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A dashboard without a socket, whose time only moves when a test moves it, over a world whose game thread only runs in
 * {@link #tick}. The world is empty until a test logs in a bot, and its bots are only found by name.
 *
 * @author cbartram
 */
final class DashboardFixture {

    static final String TOKEN = "0123456789abcdef0123456789abcdef";

    /**
     * An answer as a browser sees it.
     */
    record Answer(int status, HttpHeaders headers, String body) {

        JsonObject json() {
            return JsonParser.parseString(body).getAsJsonObject();
        }

        /**
         * The {@code name=value} part of the session cookie, as the browser sends it back.
         */
        String cookie() {
            return headers.get(HttpHeaderNames.SET_COOKIE).split(";")[0];
        }
    }

    /**
     * One browser connection that sends and receives real HTTP bytes.
     */
    final class Connection {

        final EmbeddedChannel server;

        private final EmbeddedChannel browser =
                new EmbeddedChannel(new HttpClientCodec(), new HttpObjectAggregator(1 << 20));

        private Connection(String address) {
            server = new EmbeddedChannel(new DashboardChannelInitializer(router)) {
                @Override
                protected SocketAddress remoteAddress0() {
                    return isActive() ? new InetSocketAddress(address, 50000) : null;
                }
            };
        }

        Answer get(String path, String... headers) {
            return send(HttpMethod.GET, path, "", headers);
        }

        Answer post(String path, String body, String... headers) {
            return send(HttpMethod.POST, path, body, headers);
        }

        /**
         * @param headers Names and values in turn.
         * @return The answer, or {@code null} if there is none yet.
         */
        Answer send(HttpMethod method, String path, String body, String... headers) {
            server.writeInbound(request(method, path, body, headers));
            return answer();
        }

        ByteBuf request(HttpMethod method, String path, String body, String... headers) {
            var request = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, method, path,
                    Unpooled.copiedBuffer(body, StandardCharsets.UTF_8));
            request.headers().set(HttpHeaderNames.CONTENT_LENGTH, request.content().readableBytes());
            for (int i = 0; i < headers.length; i += 2) {
                request.headers().add(headers[i], headers[i + 1]);
            }
            browser.writeOutbound(request);
            ByteBuf bytes = Unpooled.buffer();
            for (ByteBuf part; (part = browser.readOutbound()) != null; part.release()) {
                bytes.writeBytes(part);
            }
            return bytes;
        }

        Answer answer() {
            for (ByteBuf part; (part = server.readOutbound()) != null; ) {
                browser.writeInbound(part);
            }
            FullHttpResponse response = browser.readInbound();
            if (response == null) {
                return null;
            }
            try {
                return new Answer(response.status().code(), response.headers(),
                        response.content().toString(StandardCharsets.UTF_8));
            } finally {
                response.release();
            }
        }
    }

    volatile Instant now = Instant.parse("2026-12-18T12:00:00Z");

    final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    /**
     * The saved accounts by canonical name.
     */
    final Map<String, PlayerData> saves = new HashMap<>();

    /**
     * The names of the accounts whose save was read, with one entry for each time.
     */
    final Queue<String> savesRead = new ConcurrentLinkedQueue<>();

    /**
     * The names that belong to bots.
     */
    final Set<String> botNames = new HashSet<>();

    /**
     * What every save is read with, or {@code null} while they can be read.
     */
    RuntimeException saveFailure;

    /**
     * Runs the account checks, at once until a test replaces it.
     */
    Executor accountWorker = Runnable::run;

    final AdminAccounts accounts;

    final DashboardAuth auth;

    final DashboardRouter router;

    /**
     * How many fleet snapshots were built.
     */
    volatile int builds;

    /**
     * How often each name was looked up, which happens once for every snapshot of one bot.
     */
    final Map<String, Integer> botBuilds = new HashMap<>();

    private final Map<String, Player> online = new HashMap<>();

    final BotDashboardSnapshots snapshots;

    /**
     * Works on the thread that asks. It does not follow the bots, so nothing is written.
     */
    final BotInsights insights;

    /**
     * What the game thread answers every request with, or {@code null} while it works.
     */
    Exception gameFailure;

    private long currentTick;

    private final TaskManager tasks = new TaskManager();

    private final Queue<Runnable> syncTasks = new ConcurrentLinkedQueue<>();

    /**
     * A dashboard that takes the token and accounts.
     */
    DashboardFixture() {
        this("{\"enabled\": true, \"token\": \"" + TOKEN + "\"}", PasswordStrength.LOW);
    }

    @SuppressWarnings("unchecked")
    DashboardFixture(String settings, PasswordStrength passwordStrength) {
        accounts = new AdminAccounts(username -> {
            savesRead.add(username);
            if (saveFailure != null) {
                throw saveFailure;
            }
            return saves.get(username);
        }, botNames::contains, passwordStrength);
        auth = new DashboardAuth(settings(settings), accounts, new MemorySessions(clock), new Ticker() {
            @Override
            public long read() {
                return Duration.between(Instant.EPOCH, now).toNanos();
            }
        }, task -> accountWorker.execute(task));
        router = new DashboardRouter(auth, new StaticFiles("/dashboard"));
        MobList<Player> players = mock(MobList.class);
        when(players.iterator()).thenAnswer(call -> {
            builds++;
            return Collections.emptyIterator();
        });
        World world = mock(World.class);
        when(world.getPlayers()).thenReturn(players);
        when(world.getCurrentTick()).thenAnswer(call -> currentTick);
        when(world.getPlayer(any(String.class))).thenAnswer(call -> {
            String username = call.getArgument(0);
            botBuilds.merge(username, 1, Integer::sum);
            return Optional.ofNullable(online.get(username));
        });
        BotRepository bots = mock(BotRepository.class);
        when(bots.getSavedNames()).thenReturn(botNames);
        when(world.getBots()).thenReturn(bots);
        PersistenceService persistence = mock(PersistenceService.class);
        when(persistence.loadSavedPlayer(any(String.class))).thenAnswer(call -> saves.get((String) call.getArgument(0)));
        when(world.getPersistenceService()).thenReturn(persistence);
        doAnswer(call -> {
            tasks.schedule(call.getArgument(0));
            return null;
        }).when(world).schedule(any(Task.class));
        GameService game = mock(GameService.class);
        when(game.sync(any(Supplier.class))).thenAnswer(call -> {
            if (gameFailure != null) {
                return CompletableFuture.failedFuture(gameFailure);
            }
            var result = new CompletableFuture<Object>();
            Supplier<Object> work = call.getArgument(0);
            syncTasks.add(() -> {
                try {
                    result.complete(work.get());
                } catch (Exception e) {
                    result.completeExceptionally(e);
                }
            });
            return result;
        });
        snapshots = new BotDashboardSnapshots(world, game, () -> QUIET_SERVER, true, clock);
        insights = new BotInsights(world, game, () -> QUIET_SERVER, Path.of("build", "no-history"), clock, new BotIndex(),
                new BotNews(clock), MoreExecutors.newDirectExecutorService());
        new BotRoutes(snapshots, insights, auth).addTo(router);
        new InsightRoutes(insights).addTo(router);
        snapshots.start();
    }

    /**
     * Runs one tick. The thread that calls it is the game thread.
     */
    void tick() {
        now = now.plusMillis(600);
        for (Runnable task; (task = syncTasks.poll()) != null; ) {
            task.run();
        }
        currentTick++;
        tasks.runTaskIteration();
    }

    /**
     * Brings a bot online. {@code InventoryProductionFixtures.initializeCombat()} has to run before the first one.
     *
     * @return What the bot is made of.
     */
    BotDetailFixture bringOnline(String username) {
        var bot = new BotDetailFixture(username);
        online.put(username, bot.getBot());
        return bot;
    }

    void takeOffline(String username) {
        online.remove(username);
    }

    Connection connect() {
        return connect("10.0.0.1");
    }

    Connection connect(String address) {
        return new Connection(address);
    }

    /**
     * Signs in and returns the session cookie.
     */
    String signIn() {
        return connect().post("/api/login", login(TOKEN)).cookie();
    }

    static String login(String token) {
        var body = new JsonObject();
        body.addProperty("token", token);
        return body.toString();
    }

    static String login(String username, String password) {
        var body = new JsonObject();
        body.addProperty("username", username);
        body.addProperty("password", password);
        return body.toString();
    }

    /**
     * Saves an account that nothing keeps from signing in but its rights.
     *
     * @param username The canonical name.
     * @param password The password in lower case, as the game hashes it.
     * @return The save.
     */
    PlayerData save(String username, String password, PlayerRights rights) {
        var save = new PlayerData(username);
        save.password = BCrypt.hashpw(password, BCrypt.gensalt(PasswordStrength.LOW.getRounds()));
        save.rights = rights;
        saves.put(username, save);
        return save;
    }

    static DashboardSettings settings(String json) {
        return GsonUtils.GSON.fromJson(json, DashboardSettings.class);
    }
}
