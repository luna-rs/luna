package io.luna.net.dashboard;

import engine.bot.dashboard.ServerMonitor;
import io.luna.game.GameSettings.PasswordStrength;
import io.luna.game.TickTimes;
import io.luna.game.cache.Cache;
import io.luna.game.model.World;
import io.luna.game.model.mob.PlayerRights;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.BindException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.luna.net.dashboard.DashboardFixture.TOKEN;
import static io.luna.net.dashboard.DashboardFixture.login;
import static io.luna.net.dashboard.DashboardFixture.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;

/**
 * Tests the dashboard's listener on a real socket.
 *
 * @author cbartram
 */
final class DashboardServerTest {

    private final DashboardFixture dashboard = new DashboardFixture();

    /**
     * Starts a listener that nothing is asked of which needs the cache.
     */
    private DashboardServer start(int port, AdminAccounts accounts) {
        var settings = settings("{\"enabled\": true, \"port\": " + port + ", \"token\": \"" + TOKEN + "\"}");
        return DashboardServer.start(settings, accounts, dashboard.snapshots, dashboard.insights,
                new ServerMonitor(mock(World.class), new TickTimes()), new Cache());
    }

    /**
     * Counts the event loop threads, which end shortly after their loops report that they have.
     */
    private static long threads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("DashboardHttp")).count();
    }

    private static void awaitNoThreads() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (threads() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(0, threads());
    }

    @Test
    void answersUntilClosed() throws Exception {
        InetSocketAddress address;
        try (DashboardServer server = start(0, dashboard.accounts);
             HttpClient client = HttpClient.newHttpClient()) {
            address = server.address();
            assertTrue(address.getAddress().isLoopbackAddress());
            var health = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + address.getPort() + "/api/health"));
            var answer = client.send(health.build(), BodyHandlers.ofString());
            assertEquals(200, answer.statusCode());
            assertEquals("{\"ok\":true}", answer.body());
            server.close();
        }
        assertThrows(ConnectException.class, () -> new Socket(address.getAddress(), address.getPort()).close());
        awaitNoThreads();
    }

    @Test
    void accountsAreCheckedOffTheEventLoops() throws Exception {
        dashboard.save("admin", "secret", PlayerRights.ADMINISTRATOR);
        var reader = new AtomicReference<String>();
        var accounts = new AdminAccounts(username -> {
            reader.set(Thread.currentThread().getName());
            return dashboard.saves.get(username);
        }, username -> false, PasswordStrength.LOW);
        try (DashboardServer server = start(0, accounts);
             HttpClient client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.address().getPort() + "/api/login"))
                    .timeout(Duration.ofSeconds(10)).POST(BodyPublishers.ofString(login("admin", "secret"))).build();
            var answer = client.send(request, BodyHandlers.ofString());
            assertEquals(200, answer.statusCode());
            assertTrue(answer.body().contains("\"username\":\"admin\""), answer.body());
            assertTrue(reader.get().startsWith("DashboardHttpSignIn"), reader.get());
        }
        awaitNoThreads();
    }

    @Test
    void stuckGameThreadGives503() throws Exception {
        ScheduledExecutorService gameThread = Executors.newSingleThreadScheduledExecutor();
        try (DashboardServer server = start(0, dashboard.accounts);
             HttpClient client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.address().getPort() + "/api/bots"))
                    .header("Authorization", "Bearer " + TOKEN).timeout(Duration.ofSeconds(10)).build();
            assertEquals(503, client.send(request, BodyHandlers.ofString()).statusCode());

            gameThread.scheduleAtFixedRate(dashboard::tick, 0, 10, TimeUnit.MILLISECONDS);
            assertEquals(200, client.send(request, BodyHandlers.ofString()).statusCode());
        } finally {
            gameThread.shutdownNow();
        }
        awaitNoThreads();
    }

    @Test
    void streamStopsTheBuildingWhenTheBrowserLeaves() throws Exception {
        ScheduledExecutorService gameThread = Executors.newSingleThreadScheduledExecutor();
        gameThread.scheduleAtFixedRate(dashboard::tick, 0, 10, TimeUnit.MILLISECONDS);
        try (DashboardServer server = start(0, dashboard.accounts);
             Socket browser = new Socket(server.address().getAddress(), server.address().getPort())) {
            browser.setSoTimeout(5000);
            browser.getOutputStream().write(("GET /api/stream HTTP/1.1\r\nHost: luna\r\nAuthorization: Bearer " + TOKEN
                    + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            var lines = new BufferedReader(new InputStreamReader(browser.getInputStream(), StandardCharsets.UTF_8));
            awaitLine(lines, "retry: ");
            for (int i = 0; i < 3; i++) {
                awaitLine(lines, "data: {");
            }

            browser.close();

            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            int before;
            do {
                before = dashboard.builds;
                Thread.sleep(200);
            } while (dashboard.builds > before && System.nanoTime() < deadline);
            assertEquals(before, dashboard.builds);
        } finally {
            gameThread.shutdownNow();
        }
        awaitNoThreads();
    }

    private static void awaitLine(BufferedReader lines, String start) throws IOException {
        for (String line; (line = lines.readLine()) != null; ) {
            if (line.startsWith(start)) {
                return;
            }
        }
        fail("The stream ended before a line that starts with " + start);
    }

    @Test
    void takenPortLeavesNothingRunning() throws IOException, InterruptedException {
        try (ServerSocket taken = new ServerSocket()) {
            taken.bind(new InetSocketAddress("127.0.0.1", 0));
            Throwable failure = assertThrows(Throwable.class,
                    () -> start(taken.getLocalPort(), dashboard.accounts));
            assertInstanceOf(BindException.class, failure);
        }
        awaitNoThreads();
    }
}
