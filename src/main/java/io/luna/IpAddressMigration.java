package io.luna;

import io.luna.game.persistence.IpBanList;
import io.luna.util.logging.LoggingConfigurationFactory;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Converts legacy IP data for the world configured in the working directory.
 *
 * @author lare96
 */
public final class IpAddressMigration {

    private static final Path LOCK_FILE = Path.of("data", "net", "ip-address-migration.lock");

    private IpAddressMigration() {
    }

    /**
     * Runs the migration without starting the game world or binding a listener.
     */
    public static void main(String[] args) throws IOException {
        try (var lock = lockWorld()) {
            var world = new LunaContext().getWorld();
            try {
                world.getPersistenceService().recoverOnStartup();
                boolean production = !Luna.settings().game().betaMode();
                IpBanList.load(world, production).migrateLegacyAddresses(world);
                System.out.println("Legacy IP address migration complete.");
            } finally {
                if (world.getConnectionPool() != null) {
                    world.getConnectionPool().close();
                }
            }
        } finally {
            LoggingConfigurationFactory.shutdownLogging();
        }
    }

    /**
     * Prevents the task and a server in the same working directory from opening the same files concurrently.
     */
    static FileChannel lockWorld() throws IOException {
        var channel = FileChannel.open(LOCK_FILE, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (channel.tryLock() != null) {
                return channel;
            }
        } catch (OverlappingFileLockException ignored) {
            // Treat another caller in this JVM the same as a different process.
        } catch (IOException | RuntimeException failure) {
            try {
                channel.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
        channel.close();
        throw new IOException("Another Luna server or IP migration is using this world directory. Stop it first.");
    }
}
