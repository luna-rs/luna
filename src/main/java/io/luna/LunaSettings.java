package io.luna;

import game.content.quests.QuestSettings;
import game.content.seasonalEvents.SeasonalEventSettings;
import game.skill.SkillsSettings;
import io.luna.game.GameSettings;
import io.luna.game.model.item.economy.WorldEconomySettings;
import io.luna.game.model.mob.bot.BotSettings;
import io.luna.net.dashboard.DashboardSettings;
import io.luna.util.SqlConnectionPool.DatabaseSettings;
import io.luna.util.logging.LoggingSettings;

/**
 * Root settings model parsed from {@code ./data/luna.json}.
 * <p>
 * This class is a simple configuration aggregate and is treated as immutable after load. Instances are created via
 * Gson deserialization.
 *
 * @author lare96
 */
public final class LunaSettings {

    /**
     * Game-server settings (port, leak detection, runtime values, etc.).
     */
    private final GameSettings game;

    /**
     * Database settings used by the SQL connection pool (if enabled).
     */
    private final DatabaseSettings database;

    /**
     * Logging settings that configure Log4j behavior/output.
     */
    private final LoggingSettings logging;

    /**
     * Skill-related tuning/parameters.
     */
    private final SkillsSettings skills;

    /**
     * Quest gate settings.
     */
    private final QuestSettings quests;

    /**
     * Seasonal event related tuning/parameters.
     */
    private final SeasonalEventSettings events;

    /**
     * Bot scheduling and creation related behaviour.
     */
    private final BotSettings bots;

    /**
     * The world item economy.
     */
    private final WorldEconomySettings economy;

    /**
     * The bot dashboard's listener and sign in.
     */
    private final DashboardSettings dashboard;

    /**
     * Returns game-server settings.
     */
    public GameSettings game() {
        return game;
    }

    /**
     * Returns database settings.
     */
    public DatabaseSettings database() {
        return database;
    }

    /**
     * Returns logging settings.
     */
    public LoggingSettings logging() {
        return logging;
    }

    /**
     * Returns skill settings.
     */
    public SkillsSettings skills() {
        return skills;
    }

    /**
     * Returns quest gate settings.
     */
    public QuestSettings quests() {
        return quests;
    }

    /**
     * Returns seasonal event settings.
     */
    public SeasonalEventSettings events() {
        return events;
    }

    /**
     * Returns bot settings.
     */
    public BotSettings bots() {
        return bots;
    }

    /**
     * The world item economy.
     */
    public WorldEconomySettings economy() {
        return economy;
    }

    /**
     * Returns the bot dashboard settings, which are the disabled defaults when the file has no such section.
     */
    public DashboardSettings dashboard() {
        return dashboard == null ? new DashboardSettings() : dashboard;
    }

    /**
     * Private constructor used by Gson. Not invoked directly.
     */
    private LunaSettings(GameSettings game, DatabaseSettings database, LoggingSettings logging, SkillsSettings skills,
                         QuestSettings quests, SeasonalEventSettings events, BotSettings bots,
                         WorldEconomySettings economy, DashboardSettings dashboard) {
        this.game = game;
        this.database = database;
        this.logging = logging;
        this.skills = skills;
        this.quests = quests;
        this.events = events;
        this.bots = bots;
        this.economy = economy;
        this.dashboard = dashboard;
    }
}
