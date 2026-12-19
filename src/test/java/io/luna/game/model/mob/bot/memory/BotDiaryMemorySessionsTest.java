package io.luna.game.model.mob.bot.memory;

import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.memory.BotDiaryMemory.Finished;
import io.luna.game.model.mob.bot.memory.BotDiaryMemory.Standing;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests reading back the finished sessions of a bot's diary.
 *
 * @author cbartram
 */
final class BotDiaryMemorySessionsTest {

    private static final long MINUTE = 60_000;

    private final AtomicLong online = new AtomicLong();

    private final AtomicLong realTime = new AtomicLong(1_000_000_000);

    private final BotDiaryMemory diary =
            new BotMemory(online::get, realTime::get, () -> BotPersonality.DEFAULT).getDiary();

    /**
     * Lets the bot play, which also takes real time.
     */
    private void play(long minutes) {
        online.addAndGet(minutes * MINUTE);
        realTime.addAndGet(minutes * MINUTE);
    }

    @Test
    void newBotHasNone() {
        assertEquals(List.of(), diary.sessions());
    }

    @Test
    void openSessionIsLeftOut() {
        diary.begin("SOCIALIZING", new Standing(0, 0, 0));
        play(10);

        assertEquals(List.of(), diary.sessions());
    }

    @Test
    void sessionsTellWhatTheyChangedOldestFirst() {
        diary.begin("TRAINING_SKILLS", new Standing(1_000, 50, 10_000));
        diary.training(Skill.MINING);
        play(42);
        long firstEnded = realTime.get();
        diary.end(new Standing(6_200, 52, 11_200));
        realTime.addAndGet(500 * MINUTE);
        diary.begin("PKING", new Standing(6_200, 52, 11_200));
        play(5);
        diary.killed();
        diary.died();
        diary.died();
        diary.end(new Standing(6_200, 52, 1_200));

        var sessions = diary.sessions();

        assertEquals(2, sessions.size());
        Finished first = sessions.get(0);
        assertEquals(new Finished("TRAINING_SKILLS", Skill.MINING, firstEnded, 42, 5_200, 2, 1_200, 0, 0,
                first.went()), first);
        assertTrue(first.went() > 0.0);
        Finished second = sessions.get(1);
        assertEquals(new Finished("PKING", BotDiaryMemory.NO_SKILL, realTime.get(), 5, 0, 0, -10_000, 1, 2,
                second.went()), second);
        assertTrue(second.went() < 0.0);
    }

    @Test
    void oldestSessionsMakeRoom() {
        for (int i = 0; i < 40; i++) {
            diary.begin("ERRAND_" + i, new Standing(0, 0, 0));
            play(2);
            diary.end(new Standing(0, 0, 0));
        }

        var sessions = diary.sessions();

        assertEquals(diary.capacity(), sessions.size());
        assertEquals("ERRAND_39", sessions.getLast().activity());
        assertEquals("ERRAND_" + (40 - diary.capacity()), sessions.getFirst().activity());
    }

    @Test
    void copyIsImmutableAndDoesNotFollowTheBot() {
        diary.begin("SOCIALIZING", new Standing(0, 0, 0));
        play(2);
        diary.end(new Standing(0, 0, 0));
        var before = diary.sessions();

        diary.clear();

        assertEquals(1, before.size());
        assertThrows(UnsupportedOperationException.class, before::clear);
        assertEquals(List.of(), diary.sessions());
    }
}
