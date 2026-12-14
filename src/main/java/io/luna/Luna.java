package io.luna;

import io.netty.util.internal.logging.InternalLoggerFactory;
import io.netty.util.internal.logging.JdkLoggerFactory;
import io.luna.util.logging.LoggingConfigurationFactory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Paths;

/**
 * Application entrypoint and global bootstrap for the Luna RSPS runtime.
 * <p>
 * This class is responsible for:
 * <ul>
 *   <li>Loading global configuration from {@code ./data/luna.jsonc}, with overrides from {@code LUNA_*} environment
 *   variables (see {@link LunaSettingsLoader})</li>
 *   <li>Setting up logging / Netty logging integration</li>
 *   <li>Creating a {@link LunaContext} and starting {@link LunaServer}</li>
 * </ul>
 * {@link #settings()} is a globally accessible configuration handle and is initialized once in the static initializer.
 * If configuration cannot be loaded, the process fails fast with an {@link ExceptionInInitializerError}.
 *
 * @author lare96
 */
public final class Luna {

    /**
     * The asynchronous logger. Initialized after Log4j system properties are configured.
     */
    private static final Logger logger;

    /**
     * Global settings loaded from {@code ./data/luna.jsonc} and the environment.
     */
    private static final LunaSettings settings;

    /**
     * Private constructor to prevent instantiation.
     */
    private Luna() {
    }

    static {
        try {
            Thread.currentThread().setName("InitializationThread");

            // Load settings first so logging/bootstrap can reference them if needed.
            LunaSettingsLoader.Result loaded = LunaSettingsLoader.load(Paths.get("data", "luna.jsonc"), System.getenv());
            settings = loaded.settings();

            // Route Netty's internal logger through the JDK logger (commonly bridged by the hosting environment).
            InternalLoggerFactory.setDefaultFactory(JdkLoggerFactory.INSTANCE);

            // Configure Log4j2 before obtaining the logger instance.
            System.setProperty("log4j2.configurationFactory", "io.luna.util.logging.LoggingConfigurationFactory");
            System.setProperty("log4j.skipJansi", "true");
            // LunaServer's shutdown hook stops Log4j after saving; Log4j's own hook would stop logging too early.
            System.setProperty("log4j2.shutdownHookEnabled", "false");

            logger = LogManager.getLogger();
            if (!loaded.applied().isEmpty()) {
                logger.info("Settings overridden by environment variables: {}.", String.join(", ", loaded.applied()));
            }
            for (String name : loaded.unmatched()) {
                logger.warn("Environment variable {} does not match any setting and was ignored.", name);
            }

        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * Program entrypoint. Creates the runtime {@link LunaContext} and starts the server.
     */
    public static void main(String[] args) {
        try {
            var context = new LunaContext();
            context.getServer().init();
        } catch (Exception e) {
            logger.fatal("Luna could not be started.", e);
            LoggingConfigurationFactory.shutdownLogging();
            System.exit(1);
        }
    }

    /**
     * Returns global settings loaded during bootstrap.
     *
     * @return The global settings singleton.
     */
    public static LunaSettings settings() {
        return settings;
    }
}
