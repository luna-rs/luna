package io.luna.game.model.mob.bot.memory;

import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.memory.BotSupplyMemory.Plan;
import io.luna.game.model.mob.bot.memory.BotSupplyMemory.Stock;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests reading back the supplies a bot keeps for its skills.
 *
 * @author cbartram
 */
final class BotSupplyMemoryPlansTest {

    private static final int FEATHER = 314;
    private static final int COAL = 453;

    private final AtomicLong realTime = new AtomicLong(1_000_000);

    private final BotSupplyMemory supplies =
            new BotMemory(() -> 0L, realTime::get, () -> BotPersonality.DEFAULT).getSupplies();

    @Test
    void newBotHasNone() {
        assertEquals(List.of(), supplies.plans());
    }

    @Test
    void plansAreOrderedBySkill() {
        supplies.remember(Skill.SMITHING, 30, 35, Map.of(COAL, new Stock(10, 40)), 5_000);
        supplies.remember(Skill.FISHING, 20, 0, Map.of(FEATHER, new Stock(50, 500)), 9_000);

        assertEquals(List.of(
                new Plan(Skill.FISHING, 20, 0, 1_009_000, Map.of(FEATHER, new Stock(50, 500))),
                new Plan(Skill.SMITHING, 30, 35, 1_005_000, Map.of(COAL, new Stock(10, 40)))), supplies.plans());
    }

    @Test
    void expiredPlanIsLeftOutWithoutBeingRemoved() {
        supplies.remember(Skill.SMITHING, 30, 35, Map.of(COAL, new Stock(10, 40)), 5_000);

        realTime.set(1_005_000);
        assertEquals(List.of(), supplies.plans());

        realTime.set(1_004_999);
        assertEquals(1, supplies.plans().size());
    }

    @Test
    void copyDoesNotFollowTheBot() {
        supplies.remember(Skill.SMITHING, 30, 35, Map.of(COAL, new Stock(10, 40)), 5_000);
        List<Plan> before = supplies.plans();

        supplies.forget(Skill.SMITHING);

        assertEquals(1, before.size());
        assertThrows(UnsupportedOperationException.class, before::clear);
    }
}
