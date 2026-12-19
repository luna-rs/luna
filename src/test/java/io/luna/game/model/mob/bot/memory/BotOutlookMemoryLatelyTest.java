package io.luna.game.model.mob.bot.memory;

import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.memory.BotOutlookMemory.Event;
import io.luna.game.model.mob.bot.memory.BotOutlookMemory.Recent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests reading back the notable events of a bot's outlook.
 *
 * @author cbartram
 */
final class BotOutlookMemoryLatelyTest {

    private static final long START = 1_000_000_000;

    private final AtomicLong realTime = new AtomicLong(START);

    private final BotOutlookMemory outlook =
            new BotMemory(() -> 0L, realTime::get, () -> BotPersonality.DEFAULT).getOutlook();

    @Test
    void newBotHasNone() {
        assertEquals(List.of(), outlook.lately());
    }

    @Test
    void notableEventsAreListedOldestFirst() {
        outlook.felt(Event.KILLED_BY_PLAYER);
        realTime.addAndGet(5_000);
        // Passes without being kept by name.
        outlook.felt(Event.NARROW_ESCAPE);
        outlook.felt(Event.RARE_DROP);

        assertEquals(List.of(new Recent(Event.KILLED_BY_PLAYER, START), new Recent(Event.RARE_DROP, START + 5_000)),
                outlook.lately());
    }

    @Test
    void eventsAreForgottenAsInTheDescription() {
        outlook.felt(Event.SCAMMED);

        realTime.set(START + BotOutlookMemory.KEPT);
        assertEquals(1, outlook.lately().size());
        assertTrue(outlook.describe().stream().anyMatch(line -> line.startsWith("Lately: scammed")));

        realTime.incrementAndGet();
        assertEquals(List.of(), outlook.lately());
        assertTrue(outlook.describe().stream().noneMatch(line -> line.startsWith("Lately: ")));
    }

    @Test
    void copyIsImmutableAndDoesNotFollowTheBot() {
        outlook.felt(Event.SCAMMED);
        var before = outlook.lately();

        outlook.felt(Event.LURED);

        assertEquals(1, before.size());
        assertThrows(UnsupportedOperationException.class, before::clear);
    }
}
