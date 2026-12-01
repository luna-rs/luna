package io.luna;

import io.luna.game.model.Direction;
import io.luna.game.model.EntityType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

/**
 * Boots a disposable Luna world and samples the game loop cadence from a repeating world task.
 *
 * @author lare96
 */
public final class NetworkBotServer {
    public static void main(String[] args) throws Exception {
        if (!Files.isRegularFile(Path.of(".network-bot-fixture"))) {
            throw new IllegalStateException("Start through run.py in a fresh fixture.");
        }
        var game = Luna.settings().game();
        var ws = game.webSocket();
        if (!game.betaMode() || !game.bindAddress().equals("127.0.0.1") || game.port() < 49152 ||
                !ws.enabled() || !ws.bindAddress().equals("127.0.0.1") || ws.port() < 49152) {
            throw new IllegalStateException("Expected a disposable development world on two loopback ports.");
        }
        generateKeys();
        var context = new LunaContext();
        context.getServer().init();
        context.getGame().sync(() -> validateWalkingTiles(context)).join();
        NetworkBotMetrics.startResourceSampling();
        NetworkBotMetrics.enabled = true;
        System.out.println("NETWORK_BOT_READY");
        while (!Files.exists(Path.of(".network-bot-stop"))) Thread.sleep(250);
        System.exit(0);
    }

    private static void validateWalkingTiles(LunaContext context) {
        var spawn = Luna.settings().game().startingPosition();
        var collision = context.getWorld().getCollisionManager();
        // New players can spawn one tile north or east of the configured coordinate.
        for (int x = 0; x <= 1; x++) {
            for (int y = 0; y <= 1; y++) {
                var tile = spawn.translate(x, y);
                if (!collision.traversable(tile, EntityType.PLAYER, Direction.EAST) ||
                        !collision.traversable(tile.translate(1, 0), EntityType.PLAYER, Direction.WEST)) {
                    throw new IllegalStateException("Blocked walking fixture at " + tile);
                }
            }
        }
    }

    private static void generateKeys() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        var pair = generator.generateKeyPair();
        var publicKey = (RSAPublicKey) pair.getPublic();
        var privateKey = (RSAPrivateKey) pair.getPrivate();
        Path directory = Files.createDirectories(Path.of("data/net/rsa"));
        Files.writeString(directory.resolve("rsapub.json"),
                keyJson(publicKey.getModulus(), publicKey.getPublicExponent()), StandardOpenOption.CREATE_NEW);
        Files.writeString(directory.resolve("rsapriv.json"),
                keyJson(privateKey.getModulus(), privateKey.getPrivateExponent()), StandardOpenOption.CREATE_NEW);
    }

    private static String keyJson(java.math.BigInteger modulus, java.math.BigInteger exponent) {
        return "{\"modulus\":\"" + modulus + "\",\"exponent\":\"" + exponent + "\"}";
    }
}
