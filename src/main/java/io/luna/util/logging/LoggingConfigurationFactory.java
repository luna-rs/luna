package io.luna.util.logging;

import io.luna.Luna;
import io.luna.util.logging.LoggingSettings.FileOutputType;
import io.luna.util.logging.LoggingSettings.OutputType;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Filter.Result;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.ConsoleAppender.Target;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.ConfigurationFactory;
import org.apache.logging.log4j.core.config.ConfigurationSource;
import org.apache.logging.log4j.core.config.Order;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilder;
import org.apache.logging.log4j.core.config.builder.api.FilterComponentBuilder;
import org.apache.logging.log4j.core.config.builder.api.LayoutComponentBuilder;
import org.apache.logging.log4j.core.config.builder.impl.BuiltConfiguration;
import org.apache.logging.log4j.core.config.plugins.Plugin;

import java.net.URI;
import java.util.EnumSet;
import java.util.concurrent.TimeUnit;

/**
 * The log4j2 {@link ConfigurationFactory} that will dynamically build logging configurations according to the {@link LoggingSettings}.
 *
 * @author lare96
 */
@Plugin(name = "LoggingConfigurationFactory", category = ConfigurationFactory.CONFIGURATION_FACTORY_PROPERTY)
@Order(Integer.MAX_VALUE)
public final class LoggingConfigurationFactory extends ConfigurationFactory {

    /**
     * Drains the bounded queues before Log4j closes their destinations.
     */
    public static synchronized void shutdownLogging() {
        if (LogManager.getContext(false) instanceof LoggerContext context && !context.isStopped()) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            var appenders = context.getConfiguration().getAppenders();
            var routine = appenders.get("routine");
            boolean drained = true;
            for (var appender : appenders.values()) {
                if (appender != routine && appender instanceof QueuedLogAppender queued) {
                    drained &= queued.stop(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                }
            }
            if (routine instanceof QueuedLogAppender queued) {
                drained &= queued.stop(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            }
            if (drained) {
                context.stop();
            }
            // A timed-out writer may still own a destination's I/O lock. Let JVM exit close it.
        }
    }

    @Override
    public Configuration getConfiguration(LoggerContext loggerContext, ConfigurationSource source) {
        return createConfiguration(newConfigurationBuilder());
    }

    @Override
    public Configuration getConfiguration(LoggerContext loggerContext, String name, URI configLocation) {
        ConfigurationBuilder<BuiltConfiguration> builder = newConfigurationBuilder();
        return createConfiguration(builder);
    }

    @Override
    protected String[] getSupportedTypes() {
        return new String[] { "*" };
    }

    /**
     * Dynamically builds a {@link Configuration} instance.
     *
     * @param builder The main builder.
     * @return The configuration instance.
     */
    private Configuration createConfiguration(ConfigurationBuilder<BuiltConfiguration> builder) {
        // Set name and StatusLogger logging level.
        builder.setConfigurationName("LoggingConfigurationFactory");
        builder.setStatusLevel(Level.WARN);

        // Add custom logging levels.
        for (var type : FileOutputType.values()) {
            builder.add(builder.newCustomLevel(type.name(), 700));
        }

        // Build console appenders.
        var logging = Luna.settings().logging();
        var outputType = logging.outputType();
        if (outputType == OutputType.OUT) {
            builder.add(builder.newAppender("console", "Console").addAttribute("target", Target.SYSTEM_OUT)
                    .addAttribute("direct", true).add(getPatternLayout(builder)).add(getLevelRangeFilter(builder, "FATAL", "TRACE")));
        } else if (outputType == OutputType.ERR) {
            builder.add(builder.newAppender("console", "Console").addAttribute("target", Target.SYSTEM_ERR)
                    .addAttribute("direct", true).add(getPatternLayout(builder)).add(getLevelRangeFilter(builder, "FATAL", "TRACE")));
        } else if (outputType == OutputType.MIXED) {
            builder.add(builder.newAppender("sout", "Console").addAttribute("target", Target.SYSTEM_OUT)
                    .addAttribute("direct", true).add(getPatternLayout(builder)).add(getLevelRangeFilter(builder, "INFO", "TRACE")));
            builder.add(builder.newAppender("serr", "Console").addAttribute("target", Target.SYSTEM_ERR)
                    .addAttribute("direct", true).add(getPatternLayout(builder)).add(getLevelRangeFilter(builder, "FATAL", "WARN")));
        }

        // Build file appenders.
        var newFileLogs = EnumSet.noneOf(FileOutputType.class);
        var activeFileLogs = logging.activeFileLogs();
        boolean botCommunication = logging.botCommunicationEnabled(Luna.settings().game().betaMode());
        for (var type : FileOutputType.values()) {
            if (type == FileOutputType.CONSOLE_OUT && outputType == OutputType.ERR) {
                continue;
            }
            if (type == FileOutputType.CONSOLE_ERR && outputType == OutputType.OUT) {
                continue;
            }
            boolean enabled = type == FileOutputType.BOT_COMMUNICATION ? botCommunication : activeFileLogs.contains(type);
            if (enabled) {
                var fileName = type.getFileName();
                String filePath = "./data/logs/" + fileName;
                boolean rolling = switch (type) {
                    case CONSOLE_OUT, CONSOLE_ERR, CHAT, BOT_COMMUNICATION, PRIVATE_MESSAGE, ITEM_ACQUISITION -> true;
                    default -> false;
                };
                var fileAppender = builder.newAppender(fileName, rolling ? "RollingRandomAccessFile" : "RandomAccessFile")
                        .addAttribute("fileName", filePath + ".txt")
                        .addAttribute("ignoreExceptions", false);
                if (rolling) {
                    var strategy = builder.newComponent("DefaultRolloverStrategy");
                    if (type == FileOutputType.CHAT || type == FileOutputType.PRIVATE_MESSAGE) {
                        strategy.addAttribute("fileIndex", "nomax");
                    } else {
                        strategy.addAttribute("max", 8);
                    }
                    fileAppender.addAttribute("filePattern", filePath + ".%i.txt.gz")
                            .addComponent(builder.newComponent("SizeBasedTriggeringPolicy")
                                    .addAttribute("size", "64 MB"))
                            .addComponent(strategy);
                }
                if (outputType == OutputType.MIXED) {
                    if (type == FileOutputType.CONSOLE_OUT) {
                        fileAppender.add(getLevelRangeFilter(builder, "INFO", "TRACE"));
                    } else if (type == FileOutputType.CONSOLE_ERR) {
                        fileAppender.add(getLevelRangeFilter(builder, "FATAL", "WARN"));
                    }
                }
                if (type == FileOutputType.CONSOLE_OUT || type == FileOutputType.CONSOLE_ERR) {
                    fileAppender.add(getPatternLayout(builder));
                } else {
                    fileAppender.add(builder.newLayout("PatternLayout")
                            .addAttribute("pattern","[%d{EEEE | dd, MMM yyyy | h:mm:ss a}] %msg%n"));
                }
                builder.add(fileAppender);
                newFileLogs.add(type);
            }
        }

        // Create and configure root logger.
        String configuredRoot = System.getenv("LUNA_LOG_ROOT_LEVEL");
        Level rootLevel = configuredRoot == null ? null : Level.getLevel(configuredRoot);
        var rootLogger = builder.newRootLogger(rootLevel == null ? Luna.settings().logging().rootLevel() : rootLevel.name());
        var routine = builder.newAppender("routine", "LunaQueue");
        boolean hasRoutineDestination = outputType == OutputType.OUT || outputType == OutputType.ERR
                || outputType == OutputType.MIXED || newFileLogs.contains(FileOutputType.CONSOLE_OUT)
                || newFileLogs.contains(FileOutputType.CONSOLE_ERR);
        if (outputType == OutputType.OUT || outputType == OutputType.ERR) {
            routine.addComponent(builder.newAppenderRef("console"));
        } else if (outputType == OutputType.MIXED) {
            routine.addComponent(builder.newAppenderRef("sout"));
            routine.addComponent(builder.newAppenderRef("serr"));
        }
        if (newFileLogs.contains(FileOutputType.CONSOLE_OUT)) {
            routine.addComponent(builder.newAppenderRef(FileOutputType.CONSOLE_OUT.getFileName()));
            newFileLogs.remove(FileOutputType.CONSOLE_OUT);
        }
        if (newFileLogs.contains(FileOutputType.CONSOLE_ERR)) {
            routine.addComponent(builder.newAppenderRef(FileOutputType.CONSOLE_ERR.getFileName()));
            newFileLogs.remove(FileOutputType.CONSOLE_ERR);
        }
        if (hasRoutineDestination) {
            builder.add(routine);
            rootLogger.add(builder.newAppenderRef("routine"));
        }
        builder.add(rootLogger);

        if (!newFileLogs.contains(FileOutputType.BOT_COMMUNICATION)) {
            builder.add(builder.newLogger(FileOutputType.BOT_COMMUNICATION.getLoggerName(), Level.OFF)
                    .addAttribute("additivity", false));
        }

        // Create and configure file loggers.
        for (var type : newFileLogs) {
            var logger = builder.newLogger(type.getLoggerName(), type.name());
            if (type == FileOutputType.BOT_COMMUNICATION) {
                logger.addAttribute("additivity", false);
            }
            String queueName = type.getFileName() + "_queue";
            builder.add(builder.newAppender(queueName, "LunaQueue")
                    .addAttribute("audit", type == FileOutputType.ITEM_ACQUISITION)
                    .addComponent(builder.newAppenderRef(type.getFileName())));
            logger.add(builder.newAppenderRef(queueName));
            builder.add(logger);
        }
        return builder.build();
    }

    /**
     * Returns the pattern layout defined by {@link LoggingSettings}.
     *
     * @param builder The builder.
     * @return The pattern layout.
     */
    private LayoutComponentBuilder getPatternLayout(ConfigurationBuilder<BuiltConfiguration> builder) {
        var pattern = "";
        var formatType = Luna.settings().logging().formatType();
        switch (formatType) {
            case BASIC:
                pattern = "[%d{dd MMM yyyy, h:mm:ss a}] [%level] %msg%n";
                break;
            case VERBOSE:
                pattern = "%d{[dd MMM yyyy HH:mm:ss]} [%logger{36}] [%t]%n%level: %msg%n";
                break;
        }
        if (pattern.isEmpty()) {
            throw new IllegalStateException("No pattern layout for " + formatType + "!");
        }
        return builder.newLayout("PatternLayout").addAttribute("pattern", pattern);
    }

    /**
     * Returns the filter for an appender with {@code minLevel} and {@code maxLevel}.
     *
     * @param builder The builder.
     * @param minLevel The minimum logging level.
     * @param maxLevel The maximum logging level.
     * @return The filter.
     */
    private FilterComponentBuilder getLevelRangeFilter(ConfigurationBuilder<BuiltConfiguration> builder,
                                                       String minLevel, String maxLevel) {
        return builder.newFilter("LevelRangeFilter", Result.ACCEPT, Result.DENY).
                addAttribute("minLevel", minLevel).
                addAttribute("maxLevel", maxLevel);
    }
}
