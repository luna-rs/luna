package io.luna.net.dashboard;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonParser;
import engine.bot.dashboard.BotDashboardSnapshots;
import engine.bot.dashboard.BotFleetRow;
import engine.bot.dashboard.BotFleetSnapshot;
import engine.bot.dashboard.DashboardPosition;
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
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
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

    private final DashboardFixture dashboard = new DashboardFixture();

    /**
     * An open stream as a browser sees it.
     */
    private final class Stream {

        private final DashboardFixture.Connection connection = dashboard.connect();

        private final EmbeddedChannel server = connection.server;

        private final EmbeddedChannel browser = new EmbeddedChannel(new HttpResponseDecoder());

        private HttpResponse response;

        private boolean ended;

        private Stream(String... headers) {
            server.freezeTime();
            server.writeInbound(connection.request(HttpMethod.GET, "/api/stream", "", headers));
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
         * The world ticks of the fleet events since the last call.
         */
        private List<Long> ticks() {
            List<Long> ticks = new ArrayList<>();
            for (String message : read()) {
                if (message.startsWith("event: fleet\ndata: ")) {
                    String data = message.substring("event: fleet\ndata: ".length());
                    ticks.add(JsonParser.parseString(data).getAsJsonObject().get("tick").getAsLong());
                }
            }
            return ticks;
        }

        private void pass(int seconds) {
            server.advanceTimeBy(seconds, TimeUnit.SECONDS);
            server.runScheduledPendingTasks();
        }
    }

    private Stream open() {
        return new Stream("Authorization", "Bearer " + TOKEN);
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
        ticks(FLEET_TICKS);
        assertEquals(0, dashboard.builds);
    }

    @Test
    void fleetIsCompactCamelCaseJson() {
        var bots = ImmutableList.of(
                new BotFleetRow("worker", 3, 30, "NO_LIFE", "TRADING", "MarketScript", "FALADOR",
                        "FALADOR_PARK_MARKETPLACE", new DashboardPosition(2998, 3382, 1), false),
                new BotFleetRow("idle <3", 126, 2277, "PKER", null, null, null, null,
                        new DashboardPosition(3222, 3219, 0), true));
        var fleet = new BotFleetSnapshot(77, dashboard.now, bots, ImmutableMap.of("TRADING", 1),
                ImmutableMap.of("FALADOR", 1), ImmutableMap.of("MarketScript", 1));
        assertEquals("{\"tick\":77,\"time\":" + dashboard.now.toEpochMilli() + ",\"bots\":["
                + "{\"username\":\"worker\",\"combatLevel\":3,\"totalLevel\":30,\"personality\":\"NO_LIFE\","
                + "\"activity\":\"TRADING\",\"script\":\"MarketScript\",\"zone\":\"FALADOR\","
                + "\"subZone\":\"FALADOR_PARK_MARKETPLACE\",\"position\":{\"x\":2998,\"y\":3382,\"plane\":1},"
                + "\"automation\":false},"
                + "{\"username\":\"idle <3\",\"combatLevel\":126,\"totalLevel\":2277,\"personality\":\"PKER\","
                + "\"position\":{\"x\":3222,\"y\":3219,\"plane\":0},\"automation\":true}],"
                + "\"activities\":{\"TRADING\":1},\"zones\":{\"FALADOR\":1},\"scripts\":{\"MarketScript\":1}}",
                new String(DashboardJson.encode(fleet), StandardCharsets.UTF_8));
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
        Stream signedOut = new Stream("Cookie", cookie);
        ticks(FLEET_TICKS);
        assertFalse(signedOut.ticks().isEmpty());

        dashboard.connect().post("/api/logout", "", "Cookie", cookie);
        ticks(FLEET_TICKS);

        assertTrue(signedOut.ticks().isEmpty());
        assertTrue(signedOut.ended);
        assertFalse(signedOut.server.isOpen());

        Stream expired = new Stream("Cookie", dashboard.signIn());
        expired.read();
        dashboard.now = dashboard.now.plus(MemorySessions.LIFETIME);
        expired.pass(BotRoutes.HEARTBEAT_SECONDS);
        assertEquals(List.of(), expired.read());
        assertTrue(expired.ended);
        assertFalse(expired.server.isOpen());
    }

    @Test
    void streamTakesNoOtherRequest() {
        Stream stream = open();
        stream.server.writeInbound(stream.connection.request(HttpMethod.GET, "/api/health", ""));
        assertFalse(stream.server.isOpen());
    }
}
