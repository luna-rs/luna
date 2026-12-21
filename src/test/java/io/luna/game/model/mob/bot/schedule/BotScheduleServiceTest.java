package io.luna.game.model.mob.bot.schedule;

import io.luna.Luna;
import io.luna.game.model.World;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

/**
 * Tests {@link BotScheduleService}.
 *
 * @author cbartram
 */
final class BotScheduleServiceTest {

    private static final int CONFIGURED = Luna.settings().bots().baseOnlineCount();

    private final BotScheduleService service = new BotScheduleService(mock(World.class));

    @Test
    void populationTargetFollowsTheMultiplier() {
        assertEquals(CONFIGURED, service.getPopulationTarget());

        service.setOnlineMultiplier(0.5);
        assertEquals(CONFIGURED / 2, service.getPopulationTarget());
    }

    @Test
    void staffReplaceThePopulationTarget() {
        service.setOnlineMultiplier(0.5);
        service.setOnlineTarget(20);
        assertEquals(20, service.getPopulationTarget());

        service.setOnlineTarget(0);
        assertEquals(0, service.getPopulationTarget());

        service.setOnlineTarget(-1);
        assertEquals(CONFIGURED / 2, service.getPopulationTarget());
    }
}
