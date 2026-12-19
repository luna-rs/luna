package io.luna.net.dashboard;

import com.google.common.base.Ticker;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import engine.bot.dashboard.BotDashboardSnapshots;
import engine.bot.dashboard.BotDetailFixture;
import io.luna.game.GameService;
import io.luna.game.model.World;
import io.luna.game.model.mob.MobList;
import io.luna.game.model.mob.Player;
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

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;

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

    final DashboardAuth auth = new DashboardAuth(TOKEN, new MemorySessions(clock), new SignInThrottle(new Ticker() {
        @Override
        public long read() {
            return Duration.between(Instant.EPOCH, now).toNanos();
        }
    }));

    final DashboardRouter router = new DashboardRouter(auth, new StaticFiles("/dashboard"));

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
     * What the game thread answers every request with, or {@code null} while it works.
     */
    Exception gameFailure;

    private long currentTick;

    private final TaskManager tasks = new TaskManager();

    private final Queue<Runnable> syncTasks = new ConcurrentLinkedQueue<>();

    @SuppressWarnings("unchecked")
    DashboardFixture() {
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
        snapshots = new BotDashboardSnapshots(world, game, true, clock);
        new BotRoutes(snapshots, auth).addTo(router);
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

    static DashboardSettings settings(String json) {
        return GsonUtils.GSON.fromJson(json, DashboardSettings.class);
    }
}
