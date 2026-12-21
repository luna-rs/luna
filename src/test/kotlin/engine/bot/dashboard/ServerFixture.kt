package engine.bot.dashboard

import java.time.Instant

/**
 * A server that has just started and measured nothing yet, for tests that are about its bots.
 *
 * @author cbartram
 */
@JvmField
val QUIET_SERVER = ServerSnapshot(
    onlineSince = Instant.parse("2026-12-18T11:00:00Z"),
    players = 0,
    bots = 0,
    botTarget = 0,
    botAccounts = 0,
    botExperience = 1.0,
    playerExperience = 1.0,
    load = ServerLoad(null, 15, 4, false, 1024, 256, 1024, emptyList(), emptyList(), emptyList(), emptyList()))
