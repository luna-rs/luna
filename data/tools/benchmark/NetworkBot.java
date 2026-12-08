import com.google.gson.JsonParser;
import io.luna.net.codec.IsaacCipher;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Plays as a disposable revision 377 account over a loopback TCP or WebSocket connection.
 *
 * @author lare96
 */
public final class NetworkBot {
    private static final String HOST = "127.0.0.1";
    private static final String ORIGIN = "http://127.0.0.1";
    private static final int TIMEOUT_SECONDS = 8;
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);
    private static final int MAX_PLAY_SECONDS = 24 * 60 * 60 + 300;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int[] STEP_X = {1, 0, -1, 0};
    private static final int[] STEP_Y = {0, 1, 0, -1};

    private final String name;
    private final String transport;
    private final int port;

    private NetworkBot(String name, String transport, int port) {
        this.name = name;
        this.transport = transport;
        this.port = port;
    }

    public static void main(String[] args) throws Exception {
        int tcpPort = Integer.parseInt(args[0]);
        int webSocketPort = Integer.parseInt(args[1]);
        int count = Integer.parseInt(args[2]);
        int seconds = Integer.parseInt(args[3]);
        String mode = args[4];
        int firstAccount = args.length > 5 ? Integer.parseInt(args[5]) : 0;
        boolean stall = args.length > 6 && args[6].equals("stall");
        Path stopSignal = args.length > 7 ? Path.of(args[7]) : null;
        boolean provision = seconds == 0 && count == 1 && mode.equals("tcp");
        if (tcpPort < 49152 || webSocketPort < 49152 || tcpPort == webSocketPort ||
                count < 1 || count > 500 || !provision && (seconds < 6 || seconds > MAX_PLAY_SECONDS) ||
                firstAccount < 0 || firstAccount + count > 500 ||
                !java.util.Set.of("tcp", "websocket", "mixed").contains(mode)) {
            throw new IllegalArgumentException("Expected distinct isolated ports, 1–500 clients and a bounded duration.");
        }
        var key = JsonParser.parseString(Files.readString(Path.of("data/net/rsa/rsapub.json"))).getAsJsonObject();
        BigInteger modulus = key.get("modulus").getAsBigInteger();
        BigInteger exponent = key.get("exponent").getAsBigInteger();
        String password = Files.readString(Path.of(".network-bot-account")).strip();
        var settings = JsonParser.parseString(Files.readString(Path.of("data/luna.jsonc"))).getAsJsonObject();
        var spawn = settings.getAsJsonObject("game").getAsJsonObject("starting_position");
        int spawnX = spawn.get("x").getAsInt();
        int spawnY = spawn.get("y").getAsInt();
        Path layout = Path.of(".network-bot-routes.json");
        int[][] routes = Files.isRegularFile(layout)
                ? new com.google.gson.Gson().fromJson(Files.readString(layout), int[][].class) : null;
        var ready = new CountDownLatch(count);
        var jobs = new ArrayList<Future<Boolean>>();

        System.out.println("client,transport,event,elapsed_ms,detail,epoch_ms");
        try (var executor = Executors.newVirtualThreadPerTaskExecutor();
             var http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                     .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS)).build()) {
            for (int index = 0; index < count; index++) {
                boolean ws = mode.equals("websocket") || mode.equals("mixed") && index % 2 == 1;
                int account = firstAccount + index;
                var bot = new NetworkBot("network" + account, ws ? "websocket" : "tcp",
                        ws ? webSocketPort : tcpPort);
                int ordinal = index;
                int[] route = routes == null ? null : routes[account];
                jobs.add(executor.submit(() -> bot.run(http, modulus, exponent, password, ready, ordinal,
                        seconds, spawnX, spawnY, route, provision, stall, stopSignal)));
                Thread.sleep(90);
            }
            int successes = 0;
            for (var job : jobs) {
                if (job.get()) successes++;
            }
            if (successes != count) throw new IOException("Completed " + successes + " of " + count + " sessions");
        }
    }

    private boolean run(HttpClient http, BigInteger modulus, BigInteger exponent, String password,
                        CountDownLatch ready, int ordinal, int seconds, int spawnX, int spawnY, int[] route,
                        boolean provision, boolean stall, Path stopSignal) {
        long connectStarted = System.nanoTime();
        boolean playing = false;
        try (Wire wire = transport.equals("tcp") ? new TcpWire(port) : new WebSocketWire(http, port)) {
            wire.send(new byte[]{14, 0});
            wire.input().readLong();
            requireSuccess(wire.input().readUnsignedByte(), 0, "challenge");
            long serverSeed = wire.input().readLong();
            int[] seed = {RANDOM.nextInt(), RANDOM.nextInt(), (int) (serverSeed >>> 32), (int) serverSeed};
            wire.send(loginPacket(seed, modulus, exponent, password));
            requireSuccess(wire.input().readUnsignedByte(), 2, "login");
            wire.input().readUnsignedShort();
            record("login", connectStarted, "");

            var reader = new ResponseDecoder(seed);
            var writer = new IsaacCipher(seed);
            byte[] bytes = new byte[8192];
            while (!reader.positionKnown()) {
                if (System.nanoTime() - connectStarted > 20 * SECOND) throw new IOException("No initial player position");
                receive(wire, reader, bytes);
            }
            wire.send(new byte[]{(byte) (6 + writer.nextInt())});
            if (provision) return true;
            ready.countDown();
            playing = true;
            while (!ready.await(2, TimeUnit.SECONDS)) {
                if (System.nanoTime() - connectStarted > 120 * SECOND) throw new IOException("Login cohort timed out");
                wire.send(new byte[]{(byte) (248 + writer.nextInt())});
            }
            boolean capacityRoute = route != null;
            if (route == null) route = new int[]{spawnX, reader.y(), spawnX + 1, reader.y()};
            play(wire, reader, writer, bytes, ordinal, seconds, route, spawnX, spawnY, stopSignal, capacityRoute);
            if (stall) waitForPeerClose(wire, bytes);
            return true;
        } catch (Exception failure) {
            if (!playing) ready.countDown();
            record("error", connectStarted, failure.toString());
            return false;
        }
    }

    private void waitForPeerClose(Wire wire, byte[] buffer) throws IOException {
        long started = System.nanoTime();
        record("stall", started, "");
        while (System.nanoTime() - started < 40 * SECOND) {
            try {
                if (wire.input().read(buffer) >= 0) continue;
            } catch (PeerClosed closed) {
                // Some WebSocket stacks surface a dropped TCP connection as an exception.
            }
            record("peer_closed", started, "");
            return;
        }
        throw new IOException("Peer left an idle connection open");
    }

    /**
     * Indicates the WebSocket ended while the client was receiving.
     *
     * @author lare96
     */
    private static final class PeerClosed extends IOException {
        private PeerClosed(Throwable cause) { super("WebSocket disconnected", cause); }
    }

    private byte[] loginPacket(int[] seed, BigInteger modulus, BigInteger exponent, String password) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var clear = new DataOutputStream(buffer)) {
            clear.writeByte(10);
            for (int value : seed) clear.writeInt(value);
            clear.writeInt(RANDOM.nextInt());
            clear.write((name + "\n").getBytes(StandardCharsets.US_ASCII));
            clear.write((password + "\n").getBytes(StandardCharsets.US_ASCII));
        }
        byte[] encrypted = new BigInteger(1, buffer.toByteArray()).modPow(exponent, modulus).toByteArray();
        var login = ByteBuffer.allocate(encrypted.length + 43);
        login.put((byte) 16).put((byte) (encrypted.length + 41)).put((byte) 255).putShort((short) 377).put((byte) 0);
        for (int index = 0; index < 9; index++) login.putInt(0);
        return login.put((byte) encrypted.length).put(encrypted).array();
    }

    private void play(Wire wire, ResponseDecoder reader, IsaacCipher writer, byte[] bytes, int ordinal, int seconds,
                      int[] route, int spawnX, int spawnY, Path stopSignal, boolean capacityRoute)
            throws Exception {
        route = routeAtPosition(reader, route, spawnX, spawnY, capacityRoute);
        int targetX = reader.x();
        int targetY = reader.y();
        boolean atFirstTile = targetX == route[0] && targetY == route[1];
        long lastPlacement = reader.placementSequence();
        long started = System.nanoTime();
        long end = started + seconds * SECOND;
        long nextWalk = started + (ordinal % 17) * SECOND / 17;
        long nextKeepalive = started;
        long nextStopCheck = started;
        long walkSent = 0;
        int confirmedWalks = 0;
        int nextDirection = ordinal % STEP_X.length;
        while (System.nanoTime() < end || walkSent != 0) {
            long now = System.nanoTime();
            if (stopSignal != null && now >= nextStopCheck) {
                if (Files.isRegularFile(stopSignal)) end = now;
                nextStopCheck = now + 2 * SECOND;
            }
            if (now >= nextKeepalive) {
                wire.send(new byte[]{(byte) (248 + writer.nextInt())});
                nextKeepalive = now + 2 * SECOND;
            }
            if (walkSent == 0 && now >= nextWalk && now < end - SECOND / 2) {
                // Spread clicks across the tick instead of sending every click just after a world update.
                Thread.sleep(RANDOM.nextInt(500));
                int target = atFirstTile ? 2 : 0;
                targetX = route[target];
                targetY = route[target + 1];
                atFirstTile = !atFirstTile;
                walkSent = System.nanoTime();
                wire.send(new byte[]{(byte) (28 + writer.nextInt()), 5,
                        (byte) (targetX + 128), (byte) (targetX >>> 8), 0,
                        (byte) (targetY + 128), (byte) (targetY >>> 8)});
                nextWalk = walkSent + 2 * SECOND + RANDOM.nextLong(SECOND);
            }
            receive(wire, reader, bytes);
            if (reader.placementSequence() != lastPlacement) {
                int[] nextRoute = routeAtPosition(reader, route, spawnX, spawnY, capacityRoute);
                if (nextRoute != route) {
                    route = nextRoute;
                    walkSent = 0;
                    atFirstTile = reader.x() == route[0] && reader.y() == route[1];
                }
                lastPlacement = reader.placementSequence();
            }
            if (walkSent != 0 && reader.x() == targetX && reader.y() == targetY
                    && reader.lastMovementNanos() >= walkSent) {
                record("walk", walkSent, "");
                walkSent = 0;
                confirmedWalks++;
            }
            if (walkSent != 0 && System.nanoTime() - walkSent > 5 * SECOND) {
                String detail = "Expected " + targetX + "/" + targetY + " at " + reader.x() + "/" + reader.y();
                if (!capacityRoute) throw new IOException("Walk not confirmed. " + detail);
                record("blocked_step", walkSent, detail);
                route = adjacentRoute(reader.x(), reader.y(), nextDirection);
                nextDirection = (nextDirection + 1) % STEP_X.length;
                atFirstTile = true;
                walkSent = 0;
                nextWalk = System.nanoTime() + SECOND;
            }
        }
        if (confirmedWalks == 0 && !capacityRoute) throw new IOException("No walking updates confirmed");
        record("completed", started, Integer.toString(confirmedWalks));
    }

    private int[] routeAtPosition(ResponseDecoder reader, int[] route, int spawnX, int spawnY,
                                  boolean capacityRoute) throws IOException {
        int x = reader.x();
        int y = reader.y();
        if ((x == route[0] && y == route[1]) || (x == route[2] && y == route[3])) return route;
        if (x >= spawnX && x <= spawnX + 1 && y >= spawnY && y <= spawnY + 1) {
            record("respawn_route", System.nanoTime(), x + "/" + y);
            return new int[]{spawnX, y, spawnX + 1, y};
        }
        if (capacityRoute) {
            record("relocated", System.nanoTime(), x + "/" + y);
            return adjacentRoute(x, y, 0);
        }
        throw new IOException("Placement outside walking route at " + x + "/" + y);
    }

    private static int[] adjacentRoute(int x, int y, int direction) {
        return new int[]{x, y, x + STEP_X[direction], y + STEP_Y[direction]};
    }

    private static void receive(Wire wire, ResponseDecoder decoder, byte[] bytes) throws IOException {
        int count = wire.input().read(bytes);
        if (count < 0) throw new IOException("Server closed the session");
        decoder.accept(ByteBuffer.wrap(bytes, 0, count));
    }

    private static void requireSuccess(int actual, int expected, String phase) throws IOException {
        if (actual != expected) throw new IOException(phase + " response " + actual);
    }

    private void record(String event, long started, String detail) {
        System.out.printf(Locale.ROOT, "%s,%s,%s,%.3f,%s,%d%n", name, transport, event,
                (System.nanoTime() - started) / 1_000_000.0, detail.replace(',', ';').replace('\n', ' '),
                System.currentTimeMillis());
    }

    private interface Wire extends AutoCloseable {
        DataInputStream input();
        void send(byte[] data) throws Exception;
        @Override void close() throws IOException;
    }

    private static final class TcpWire implements Wire {
        private final Socket socket = new Socket();
        private final DataInputStream input;

        private TcpWire(int port) throws IOException {
            try {
                socket.connect(new InetSocketAddress(HOST, port), TIMEOUT_SECONDS * 1000);
                socket.setSoTimeout(TIMEOUT_SECONDS * 1000);
                socket.setTcpNoDelay(true);
                input = new DataInputStream(socket.getInputStream());
            } catch (IOException error) {
                socket.close();
                throw error;
            }
        }

        @Override public DataInputStream input() { return input; }
        @Override public void send(byte[] data) throws IOException { socket.getOutputStream().write(data); }
        @Override public void close() throws IOException { socket.close(); }
    }

    private static final class WebSocketWire implements Wire {
        private final WebSocket socket;
        private final DataInputStream input;

        private WebSocketWire(HttpClient http, int port) throws Exception {
            var stream = new WebSocketInput();
            socket = http.newWebSocketBuilder().header("Origin", ORIGIN)
                    .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                    .buildAsync(URI.create("ws://" + HOST + ":" + port + "/game"), stream)
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            input = new DataInputStream(stream);
        }

        @Override public DataInputStream input() { return input; }
        @Override public void send(byte[] data) throws Exception {
            socket.sendBinary(ByteBuffer.wrap(data), true).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        @Override public void close() { socket.abort(); }
    }

    private static final class WebSocketInput extends InputStream implements WebSocket.Listener {
        private static final ByteBuffer END = ByteBuffer.allocate(0);
        private final ArrayBlockingQueue<ByteBuffer> received = new ArrayBlockingQueue<>(2);
        private ByteBuffer current = ByteBuffer.allocate(0);
        private volatile WebSocket socket;
        private volatile Throwable failure;

        @Override
        public void onOpen(WebSocket socket) {
            this.socket = socket;
        }

        @Override
        public java.util.concurrent.CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            var copy = ByteBuffer.allocate(data.remaining()).put(data).flip();
            received.add(copy);
            return null;
        }

        @Override
        public java.util.concurrent.CompletionStage<?> onPing(WebSocket socket, ByteBuffer data) {
            socket.request(1);
            return null;
        }

        @Override
        public java.util.concurrent.CompletionStage<?> onPong(WebSocket socket, ByteBuffer data) {
            socket.request(1);
            return null;
        }

        @Override
        public java.util.concurrent.CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
            received.offer(END);
            return null;
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            failure = error;
            received.offer(END);
        }

        @Override
        public int read() throws IOException {
            if (!awaitBytes()) return -1;
            return current.get() & 255;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (!awaitBytes()) return -1;
            int count = Math.min(length, current.remaining());
            current.get(bytes, offset, count);
            return count;
        }

        private boolean awaitBytes() throws IOException {
            while (!current.hasRemaining()) {
                if (current == END) {
                    if (failure != null) throw new PeerClosed(failure);
                    return false;
                }
                try {
                    socket.request(1);
                    current = received.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted while reading WebSocket", error);
                }
                if (current == null) throw new IOException("Timed out reading WebSocket");
            }
            return true;
        }
    }
}
