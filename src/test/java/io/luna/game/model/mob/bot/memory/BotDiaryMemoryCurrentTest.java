package io.luna.game.model.mob.bot.memory;

import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.memory.BotDiaryMemory.Current;
import io.luna.game.model.mob.bot.memory.BotDiaryMemory.Standing;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests reading the session a bot is in from its diary.
 *
 * @author cbartram
 */
final class BotDiaryMemoryCurrentTest {

    private static final Standing STANDING = new Standing(1_000, 50, 10_000);

    private final AtomicLong online = new AtomicLong(5_000);

    private final BotDiaryMemory diary =
            new BotMemory(online::get, () -> 1_000_000L, () -> BotPersonality.DEFAULT).getDiary();

    @Test
    void emptyBetweenSessions() {
        assertEquals(Optional.empty(), diary.current());

        diary.begin("SKILLING", STANDING);
        diary.end(STANDING);

        assertEquals(Optional.empty(), diary.current());
    }

    @Test
    void openSessionTellsItsActivityAndTimeOnline() {
        diary.begin("SKILLING", STANDING);
        online.addAndGet(90_000);

        assertEquals(Optional.of(new Current("SKILLING", BotDiaryMemory.NO_SKILL, 5_000, 90_000)), diary.current());
    }

    @Test
    void openSessionTellsItsSkillOnceNamed() {
        diary.begin("SKILLING", STANDING);
        var before = diary.current().orElseThrow();
        diary.training(8);

        assertEquals(BotDiaryMemory.NO_SKILL, before.skill());
        assertEquals(8, diary.current().orElseThrow().skill());
    }

    @Test
    void openSessionSurvivesALogout() {
        diary.begin("SKILLING", STANDING);
        online.addAndGet(60_000);
        var restored = new BotMemory(online::get, () -> 2_000_000L, () -> BotPersonality.DEFAULT).getDiary();
        restored.load(diary.save());

        assertEquals(diary.current(), restored.current());
    }
}
