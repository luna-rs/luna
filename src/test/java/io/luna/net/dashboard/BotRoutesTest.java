package io.luna.net.dashboard;

import api.bot.script.InventoryProductionFixtures;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import engine.bot.dashboard.BossKiller;
import engine.bot.dashboard.BossStanding;
import engine.bot.dashboard.BotDashboardSnapshots;
import engine.bot.dashboard.BotFleetRow;
import engine.bot.dashboard.BotFleetSnapshot;
import engine.bot.dashboard.BotNewsEntry;
import engine.bot.dashboard.BotNewsKind;
import engine.bot.dashboard.DashboardPosition;
import engine.bot.dashboard.FleetAim;
import engine.bot.dashboard.ServerLoad;
import engine.bot.dashboard.ServerSnapshot;
import io.luna.net.dashboard.DashboardFixture.Answer;
import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.HttpContent;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseDecoder;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.handler.timeout.ReadTimeoutHandler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static io.luna.net.dashboard.DashboardFixture.TOKEN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the routes that show the bots, once and live.
 *
 * @author cbartram
 */
final class BotRoutesTest {

    private static final int FLEET_TICKS = BotDashboardSnapshots.FLEET_TICKS;

    @BeforeAll
    static void fixtures() {
        InventoryProductionFixtures.INSTANCE.initializeCombat();
    }

    private final DashboardFixture dashboard = new DashboardFixture();

    /**
     * An event as a browser sees it.
     */
    private record Event(String name, JsonObject data) {
    }

    /**
     * An open stream as a browser sees it.
     */
    private final class Stream {

        private final DashboardFixture.Connection connection = dashboard.connect();

        private final EmbeddedChannel server = connection.server;

        private final EmbeddedChannel browser = new EmbeddedChannel(new HttpResponseDecoder());

        private HttpResponse response;

        private boolean ended;

        private Stream(String path, String... headers) {
            server.freezeTime();
            server.writeInbound(connection.request(HttpMethod.GET, path, "", headers));
        }

        /**
         * Everything the server sent since the last call, split at the empty lines between messages.
         */
        private List<String> read() {
            server.runPendingTasks();
            for (ByteBuf part; (part = server.readOutbound()) != null; ) {
                browser.writeInbound(part);
            }
            var text = new StringBuilder();
            for (Object part; (part = browser.readInbound()) != null; ) {
                if (part instanceof HttpResponse head) {
                    response = head;
                }
                if (part instanceof HttpContent content) {
                    text.append(content.content().toString(StandardCharsets.UTF_8));
                    ended |= content instanceof LastHttpContent;
                    content.release();
                }
            }
            return text.isEmpty() ? List.of() : List.of(text.toString().split("\n\n"));
        }

        /**
         * The events since the last call.
         */
        private List<Event> events() {
            List<Event> events = new ArrayList<>();
            for (String message : read()) {
                if (message.startsWith("event: ")) {
                    String[] lines = message.split("\n");
                    events.add(new Event(lines[0].substring("event: ".length()),
                            JsonParser.parseString(lines[1].substring("data: ".length())).getAsJsonObject()));
                }
            }
            return events;
        }

        /**
         * The names of the events since the last call.
         */
        private List<String> names() {
            return events().stream().map(Event::name).toList();
        }

        /**
         * The world ticks of the fleet events since the last call.
         */
        private List<Long> ticks() {
            return events().stream().filter(event -> event.name.equals("fleet"))
                    .map(event -> event.data.get("tick").getAsLong()).toList();
        }

        private void pass(int seconds) {
            server.advanceTimeBy(seconds, TimeUnit.SECONDS);
            server.runScheduledPendingTasks();
        }
    }

    private Stream open() {
        return open("/api/stream");
    }

    private Stream open(String path) {
        return new Stream(path, "Authorization", "Bearer " + TOKEN);
    }

    /**
     * Sends a request, lets the game thread work and returns the answer.
     */
    private Answer ask(String path) {
        var browser = dashboard.connect();
        Answer early = browser.get(path, "Authorization", "Bearer " + TOKEN);
        if (early != null) {
            return early;
        }
        dashboard.tick();
        browser.server.runPendingTasks();
        return browser.answer();
    }

    private void ticks(int count) {
        for (int i = 0; i < count; i++) {
            dashboard.tick();
        }
    }

    @Test
    void routesNeedASignIn() {
        assertEquals(401, dashboard.connect().get("/api/bots").status());
        assertEquals(401, dashboard.connect().get("/api/stream").status());
        assertEquals(401, dashboard.connect().get("/api/bots/worker").status());
        assertEquals(401, dashboard.connect().get("/api/stream?watch=worker").status());
        ticks(FLEET_TICKS);
        assertEquals(0, dashboard.builds);
        assertEquals(Map.of(), dashboard.botBuilds);
    }

    @Test
    void fleetIsCompactCamelCaseJson() {
        var bots = ImmutableList.of(
                new BotFleetRow("worker", 3, 30, "NO_LIFE", "TRADING", "MarketScript", "FALADOR",
                        "FALADOR_PARK_MARKETPLACE", new DashboardPosition(2998, 3382, 1), false, 12,
                        new FleetAim("Mining", 12, 15), 5400L, 28_900),
                new BotFleetRow("idle <3", 126, 2277, "PKER", null, null, null, null,
                        new DashboardPosition(3222, 3219, 0), true, null, null, null, 0));
        var load = new ServerLoad(dashboard.now, 15, 4, true, 6144, 3012, 4608, List.of(0.52, 0.49),
                List.of(5021, 5048), Arrays.asList(null, 51), Arrays.asList(null, 81));
        var server = new ServerSnapshot(Instant.ofEpochMilli(1797609860000L), 2, 487, 500, 1349, 13.0, 1.5, load);
        var fleet = new BotFleetSnapshot(77, dashboard.now, server, bots, ImmutableMap.of("TRADING", 1),
                ImmutableMap.of("FALADOR", 1), ImmutableMap.of("MarketScript", 1), ImmutableList.of(),
                ImmutableList.of(new BossStanding("Giant Mole", 4, 1, ImmutableList.of(new BossKiller("worker", 4)))),
                ImmutableList.of());
        assertEquals("{\"tick\":77,\"time\":" + dashboard.now.toEpochMilli()
                + ",\"server\":{\"onlineSince\":1797609860000,\"players\":2,\"bots\":487,\"botTarget\":500,"
                + "\"botAccounts\":1349,\"botExperience\":13.0,\"playerExperience\":1.5,"
                + "\"load\":{\"time\":" + dashboard.now.toEpochMilli() + ",\"seconds\":15,\"cores\":4,"
                + "\"container\":true,\"memoryLimit\":6144,\"heap\":3012,\"heapLimit\":4608,"
                + "\"cpu\":[0.52,0.49],\"memory\":[5021,5048],\"tick\":[null,51],\"slowestTick\":[null,81]}},"
                + "\"bots\":["
                + "{\"username\":\"worker\",\"combatLevel\":3,\"totalLevel\":30,\"personality\":\"NO_LIFE\","
                + "\"activity\":\"TRADING\",\"script\":\"MarketScript\",\"zone\":\"FALADOR\","
                + "\"subZone\":\"FALADOR_PARK_MARKETPLACE\",\"position\":{\"x\":2998,\"y\":3382,\"plane\":1},"
                + "\"automation\":false,\"minutes\":12,"
                + "\"aim\":{\"skill\":\"Mining\",\"level\":12,\"target\":15},\"hourlyExperience\":5400,"
                + "\"wealth\":28900},"
                + "{\"username\":\"idle <3\",\"combatLevel\":126,\"totalLevel\":2277,\"personality\":\"PKER\","
                + "\"position\":{\"x\":3222,\"y\":3219,\"plane\":0},\"automation\":true,\"wealth\":0}],"
                + "\"activities\":{\"TRADING\":1},\"zones\":{\"FALADOR\":1},\"scripts\":{\"MarketScript\":1},"
                + "\"news\":[],\"bosses\":[{\"name\":\"Giant Mole\",\"kills\":4,\"bots\":1,"
                + "\"best\":[{\"bot\":\"worker\",\"kills\":4}]}],\"bossGroups\":[]}",
                new String(DashboardJson.encode(fleet), StandardCharsets.UTF_8));
    }

    @Test
    void newsOnlyHasTheFieldsOfItsKind() {
        var drop = new BotNewsEntry(1797612000001L, dashboard.now, BotNewsKind.DROP, "worker", null, null, null, null,
                null, null, 4151, "Abyssal whip", 1, null, null);
        var level = new BotNewsEntry(1797612000002L, dashboard.now, BotNewsKind.LEVEL, "worker", "Mining", 15, 2, null,
                null, null, null, null, null, null, null);
        var boss = new BotNewsEntry(1797612000003L, dashboard.now, BotNewsKind.BOSS, "worker", null, null, null, null,
                null, null, null, null, null, "Giant Mole", 4L);
        long time = dashboard.now.toEpochMilli();
        assertEquals("[{\"number\":1797612000001,\"time\":" + time + ",\"kind\":\"DROP\",\"bot\":\"worker\","
                + "\"item\":4151,\"name\":\"Abyssal whip\",\"amount\":1},"
                + "{\"number\":1797612000002,\"time\":" + time + ",\"kind\":\"LEVEL\",\"bot\":\"worker\","
                + "\"skill\":\"Mining\",\"level\":15,\"gained\":2},"
                + "{\"number\":1797612000003,\"time\":" + time + ",\"kind\":\"BOSS\",\"bot\":\"worker\","
                + "\"boss\":\"Giant Mole\",\"kills\":4}]",
                new String(DashboardJson.encode(List.of(drop, level, boss)), StandardCharsets.UTF_8));
    }

    @Test
    void everyFleetHasNews() {
        Stream stream = open();
        ticks(FLEET_TICKS);
        assertTrue(stream.events().getLast().data().get("news").isJsonArray());
        assertTrue(ask("/api/bots").json().get("news").isJsonArray());
    }

    @Test
    void fleetIsBuiltForTheRequestWhileNobodyStreams() {
        String cookie = dashboard.signIn();
        var browser = dashboard.connect();
        for (int visit = 1; visit <= 2; visit++) {
            ticks(10);
            assertNull(browser.get("/api/bots", "Cookie", cookie), "Answered without the game thread.");
            assertEquals(visit - 1, dashboard.builds);

            dashboard.tick();
            browser.server.runPendingTasks();

            Answer answer = browser.answer();
            assertEquals(200, answer.status());
            assertEquals("application/json", answer.headers().get("Content-Type"));
            assertEquals("no-store", answer.headers().get("Cache-Control"));
            assertEquals(dashboard.now.toEpochMilli(), answer.json().get("time").getAsLong());
            assertEquals(visit, dashboard.builds);
        }
    }

    @Test
    void fleetAnswersAtOnceWhileSomebodyStreams() {
        Stream stream = open();
        ticks(FLEET_TICKS);
        int builds = dashboard.builds;

        Answer answer = dashboard.connect().get("/api/bots", "Authorization", "Bearer " + TOKEN);

        assertEquals(200, answer.status());
        assertEquals(stream.ticks().getLast(), answer.json().get("tick").getAsLong());
        assertEquals(builds, dashboard.builds);
    }

    @Test
    void onlyAnUnexpectedFailureIsLogged() {
        List<String> errors = new ArrayList<>();
        var appender = new AbstractAppender("errors", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                errors.add(event.getMessage().getFormattedMessage());
            }
        };
        appender.start();
        var logger = (Logger) LogManager.getLogger(BotRoutes.class);
        logger.addAppender(appender);
        try {
            dashboard.gameFailure = new RejectedExecutionException("Game-thread work is closed for shutdown.");
            assertEquals(503, dashboard.connect().get("/api/bots", "Authorization", "Bearer " + TOKEN).status());
            assertEquals(List.of(), errors);

            dashboard.gameFailure = new IllegalStateException("broken");
            assertEquals(503, dashboard.connect().get("/api/bots", "Authorization", "Bearer " + TOKEN).status());
            assertEquals(1, errors.size());
        } finally {
            logger.removeAppender(appender);
        }
    }

    @Test
    void streamSendsEachNewSnapshotOnce() {
        Stream stream = open();
        assertEquals(List.of("retry: 3000"), stream.read());
        assertEquals(200, stream.response.status().code());
        assertEquals("text/event-stream", stream.response.headers().get("Content-Type"));
        assertEquals("no-store", stream.response.headers().get("Cache-Control"));
        assertEquals("no", stream.response.headers().get("X-Accel-Buffering"));

        List<Long> received = new ArrayList<>();
        for (int i = 0; i < FLEET_TICKS * 4; i++) {
            dashboard.tick();
            received.addAll(stream.ticks());
        }

        assertEquals(received.stream().sorted().distinct().toList(), received);
        assertTrue(received.size() >= 4, received.toString());
        assertTrue(received.getFirst() <= 1, "The first event waited: " + received);
        assertFalse(stream.ended);
    }

    @Test
    void buildingStopsWhenTheLastStreamCloses() {
        Stream first = open();
        Stream second = open();
        ticks(FLEET_TICKS);
        first.server.close();
        int builds = dashboard.builds;
        ticks(FLEET_TICKS);
        assertEquals(builds + 1, dashboard.builds);
        assertFalse(second.ticks().isEmpty());

        second.server.close();
        ticks(FLEET_TICKS * 5);

        assertEquals(builds + 1, dashboard.builds);
    }

    @Test
    void tooManyStreamsAreRefusedUntilOneCloses() {
        List<Stream> streams = new ArrayList<>();
        for (int i = 0; i < BotRoutes.MAXIMUM_STREAMS; i++) {
            streams.add(open());
        }
        var late = dashboard.connect();
        assertEquals(503, late.get("/api/stream", "Authorization", "Bearer " + TOKEN).status());
        assertEquals(503, late.get("/api/stream", "Authorization", "Bearer " + TOKEN).status());

        streams.getFirst().server.close();

        Stream next = open();
        next.read();
        assertEquals(200, next.response.status().code());
    }

    @Test
    void slowBrowserSkipsSnapshots() {
        Stream stream = open();
        ticks(FLEET_TICKS);
        stream.read();

        stream.server.unsafe().outboundBuffer().setUserDefinedWritability(1, false);
        ticks(FLEET_TICKS * 3);
        stream.pass(BotRoutes.HEARTBEAT_SECONDS);
        assertEquals(List.of(), stream.read());

        stream.server.unsafe().outboundBuffer().setUserDefinedWritability(1, true);
        ticks(FLEET_TICKS);
        assertEquals(1, stream.ticks().size());
    }

    @Test
    void quietStreamSendsHeartbeatsAndStaysOpen() {
        Stream stream = open();
        stream.read();
        assertNull(stream.server.pipeline().get(ReadTimeoutHandler.class), "A stream is always silent.");
        for (int i = 0; i < 10; i++) {
            stream.pass(BotRoutes.HEARTBEAT_SECONDS);
            assertEquals(List.of(": heartbeat"), stream.read());
        }
        assertTrue(stream.server.isOpen());
    }

    @Test
    void streamEndsWithItsSession() {
        String cookie = dashboard.signIn();
        Stream signedOut = new Stream("/api/stream", "Cookie", cookie);
        ticks(FLEET_TICKS);
        assertFalse(signedOut.ticks().isEmpty());

        dashboard.connect().post("/api/logout", "", "Cookie", cookie);
        ticks(FLEET_TICKS);

        assertTrue(signedOut.ticks().isEmpty());
        assertTrue(signedOut.ended);
        assertFalse(signedOut.server.isOpen());

        Stream expired = new Stream("/api/stream", "Cookie", dashboard.signIn());
        expired.read();
        dashboard.now = dashboard.now.plus(MemorySessions.LIFETIME);
        expired.pass(BotRoutes.HEARTBEAT_SECONDS);
        assertEquals(List.of(), expired.read());
        assertTrue(expired.ended);
        assertFalse(expired.server.isOpen());
    }

    @Test
    void botIsBuiltForTheRequestWhileNobodyWatches() {
        dashboard.bringOnline("brad nomad");
        var browser = dashboard.connect();
        for (int visit = 1; visit <= 2; visit++) {
            ticks(10);
            assertNull(browser.get("/api/bots/brad%20nomad", "Authorization", "Bearer " + TOKEN),
                    "Answered without the game thread.");
            assertEquals(visit - 1, dashboard.botBuilds.getOrDefault("brad nomad", 0));

            dashboard.tick();
            browser.server.runPendingTasks();

            Answer answer = browser.answer();
            assertEquals(200, answer.status());
            assertEquals("no-store", answer.headers().get("Cache-Control"));
            assertEquals("brad nomad", answer.json().getAsJsonObject("bot").get("username").getAsString());
            assertEquals(dashboard.now.toEpochMilli(), answer.json().get("time").getAsLong());
            assertEquals(Map.of("brad nomad", visit), dashboard.botBuilds);
        }
        assertEquals(0, dashboard.builds, "The fleet was built for a single bot.");
    }

    @Test
    void unknownOrOfflineBotGives404() {
        dashboard.bringOnline("worker");
        assertEquals(200, ask("/api/bots/worker").status());
        dashboard.takeOffline("worker");

        for (String path : List.of("/api/bots/worker", "/api/bots/nobody", "/api/bots/%7Busername%7D")) {
            Answer answer = ask(path);
            assertEquals(404, answer.status(), path);
            assertEquals("There is no bot of that name.", answer.json().get("error").getAsString());
        }
        assertEquals(404, ask("/api/bots/").status());
        assertEquals(404, ask("/api/bots/worker/items").status());
    }

    @Test
    void routesOfTheOtherPagesNeedASignInAndAnswer() {
        Map<String, String> parts = Map.of("/api/population", "bots", "/api/social", "ties",
                "/api/boss-readiness", "trips", "/api/history?hours=168", "steps", "/api/bot-health", "scripts",
                "/api/economy?hours=24", "spread", "/api/economy/items?hours=168", "items");
        parts.forEach((path, part) -> {
            assertEquals(401, dashboard.connect().get(path).status(), path);
            Answer answer = ask(path);
            assertEquals(200, answer.status(), path);
            assertTrue(answer.json().has(part), path);
        });
        assertEquals(336, ask("/api/history?hours=168").json().get("places").getAsInt());
        assertEquals(288, ask("/api/history?hours=nonsense").json().get("places").getAsInt());
    }

    @Test
    void itemWithoutAKnownPriceGives404() {
        assertEquals(401, dashboard.connect().get("/api/economy/items/453").status());
        for (String id : List.of("453", "-1", "coal", "99999999999")) {
            Answer answer = ask("/api/economy/items/" + id);
            assertEquals(404, answer.status(), id);
            assertEquals("No price of such an item is known.", answer.json().get("error").getAsString());
        }
    }

    @Test
    void botRouteOnlyReads() {
        for (HttpMethod method : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE)) {
            Answer answer =
                    dashboard.connect().send(method, "/api/bots/worker", "", "Authorization", "Bearer " + TOKEN);
            assertEquals(405, answer.status());
            assertEquals("GET", answer.headers().get("Allow"));
        }
    }

    @Test
    void botThatCannotBeReadGives503() {
        dashboard.gameFailure = new RejectedExecutionException("Game-thread work is closed for shutdown.");
        assertEquals(503, ask("/api/bots/worker").status());
    }

    @Test
    void watchedBotComesWithTheFleet() {
        dashboard.bringOnline("brad nomad");
        Stream stream = open("/api/stream?watch=brad%20nomad");
        List<Event> received = new ArrayList<>();
        for (int i = 0; i < FLEET_TICKS * 4; i++) {
            dashboard.tick();
            received.addAll(stream.events());
        }

        List<Event> bots = received.stream().filter(event -> event.name.equals("bot")).toList();
        assertTrue(bots.size() >= 4, received.toString());
        assertEquals("bot", received.getFirst().name, "A slow browser has room for the bot before the fleet.");
        assertEquals("brad nomad", bots.getLast().data.getAsJsonObject("bot").get("username").getAsString());
        assertEquals(List.of("tick", "time", "bot", "items", "stats", "doing", "wants", "goals", "mind", "recent"),
                List.copyOf(bots.getLast().data.keySet()));
        List<Long> ticks = bots.stream().map(event -> event.data.get("tick").getAsLong()).toList();
        assertTrue(ticks.getFirst() <= 1, "The first event waited: " + ticks);
        assertEquals(FLEET_TICKS, ticks.getLast() - ticks.get(ticks.size() - 2));
        assertTrue(received.stream().filter(event -> event.name.equals("fleet")).count() >= 4, received.toString());
    }

    @Test
    void onlyTheRouteHasTheLinesOfTheMemory() {
        dashboard.bringOnline("worker");
        Stream stream = open("/api/stream?watch=worker");
        ticks(FLEET_TICKS * 2);

        var streamed = stream.events().stream().filter(event -> event.name.equals("bot")).toList().getLast().data;
        var answer = ask("/api/bots/worker").json();

        assertFalse(streamed.getAsJsonObject("mind").has("memory"));
        assertTrue(streamed.getAsJsonObject("mind").has("diary"));
        assertFalse(answer.getAsJsonObject("mind").getAsJsonArray("memory").isEmpty());
    }

    @Test
    void streamsOfOneBotShareEachBuild() {
        dashboard.bringOnline("worker");
        dashboard.bringOnline("idle");
        Stream first = open("/api/stream?watch=worker");
        ticks(FLEET_TICKS * 2);
        int alone = dashboard.botBuilds.get("worker");
        ticks(FLEET_TICKS * 5);
        assertEquals(alone + 5, dashboard.botBuilds.get("worker"));
        first.read();

        Stream second = open("/api/stream?watch=worker");
        assertEquals(200, ask("/api/bots/worker").status());
        ticks(FLEET_TICKS * 5 - 1);

        assertEquals(Map.of("worker", alone + 10), dashboard.botBuilds);
        List<Event> seen = first.events().stream().filter(event -> event.name.equals("bot")).toList();
        List<Event> alsoSeen = second.events().stream().filter(event -> event.name.equals("bot")).toList();
        assertEquals(5, seen.size());
        assertEquals(seen, alsoSeen.subList(alsoSeen.size() - 5, alsoSeen.size()));
    }

    @Test
    void botIsNotBuiltAfterItsLastStreamCloses() {
        dashboard.bringOnline("worker");
        Stream first = open("/api/stream?watch=worker");
        Stream second = open("/api/stream?watch=worker");
        Stream fleet = open();
        ticks(FLEET_TICKS);
        first.server.close();
        int builds = dashboard.botBuilds.get("worker");
        ticks(FLEET_TICKS);
        assertEquals(builds + 1, dashboard.botBuilds.get("worker"));

        second.server.close();
        fleet.read();
        ticks(FLEET_TICKS * 5);

        assertEquals(builds + 1, dashboard.botBuilds.get("worker"));
        assertEquals(5, fleet.ticks().size());
    }

    @Test
    void streamTellsWhenTheBotLeavesAndComesBack() {
        Stream stream = open("/api/stream?watch=worker");
        dashboard.tick();
        List<Event> missing = stream.events();
        assertEquals(new Event("offline", JsonParser.parseString("{\"username\": \"worker\"}").getAsJsonObject()),
                missing.getFirst());

        dashboard.bringOnline("worker");
        ticks(FLEET_TICKS);
        assertEquals(List.of("bot", "fleet"), stream.names());

        dashboard.takeOffline("worker");
        ticks(FLEET_TICKS * 2);
        assertEquals(List.of("offline", "fleet", "offline", "fleet"), stream.names());

        dashboard.bringOnline("worker");
        ticks(FLEET_TICKS);
        assertEquals(List.of("bot", "fleet"), stream.names());
    }

    @Test
    void watchingStreamEndsOnceWithItsSession() {
        dashboard.bringOnline("worker");
        String cookie = dashboard.signIn();
        Stream stream = new Stream("/api/stream?watch=worker", "Cookie", cookie);
        ticks(FLEET_TICKS);
        assertFalse(stream.events().isEmpty());
        int builds = dashboard.botBuilds.get("worker");

        dashboard.connect().post("/api/logout", "", "Cookie", cookie);
        ticks(FLEET_TICKS * 3);

        assertEquals(List.of(), stream.read());
        assertTrue(stream.ended);
        assertFalse(stream.server.isOpen());
        ticks(FLEET_TICKS * 3);
        assertTrue(dashboard.botBuilds.get("worker") <= builds + 3, "The bot is still built.");
    }

    @Test
    void malformedWatchIsRefused() {
        assertEquals(400, ask("/api/stream?watch=%zz").status());
    }

    @Test
    void streamTakesNoOtherRequest() {
        Stream stream = open();
        stream.server.writeInbound(stream.connection.request(HttpMethod.GET, "/api/health", ""));
        assertFalse(stream.server.isOpen());
    }
}
