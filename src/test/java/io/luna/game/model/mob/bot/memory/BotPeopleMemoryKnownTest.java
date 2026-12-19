package io.luna.game.model.mob.bot.memory;

import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Event;
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Known;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests reading back how a bot feels about everyone it knows.
 *
 * @author cbartram
 */
final class BotPeopleMemoryKnownTest {

    private static final long HOUR = 3_600_000;

    private final AtomicLong online = new AtomicLong(HOUR);

    private final BotPeopleMemory people =
            new BotMemory(online::get, () -> 1_000_000L, () -> BotPersonality.DEFAULT).getPeople();

    @Test
    void newBotKnowsNobody() {
        assertEquals(List.of(), people.known());
    }

    @Test
    void strongestFeelingComesFirstEitherWay() {
        people.remember("trader", Event.TRADED);
        people.remember("killer", Event.KILLED_ME);
        people.remember("scammer", Event.SCAMMED_ME);
        people.remember("chaser", Event.CHASED_ME);

        var known = people.known();

        assertEquals(List.of("scammer", "killer", "chaser", "trader"), known.stream().map(Known::name).toList());
        assertEquals(new Known("scammer", 0.0, 0.5, true, 0.0, Event.SCAMMED_ME, 0), known.get(0));
        assertEquals(new Known("killer", 0.25, 0.25, false, 0.0, Event.KILLED_ME, 0), known.get(1));
        assertEquals(new Known("trader", 0.55, 0.0, false, 0.05, Event.TRADED, 0), known.get(3));
    }

    @Test
    void feelingsFadeAsTheyDoForOthersWhoAsk() {
        people.remember("killer", Event.KILLED_ME);
        online.addAndGet(100 * HOUR);

        Known killer = people.known().getFirst();

        assertEquals(people.grudge("killer"), killer.grudge());
        assertEquals(people.feeling("killer"), killer.feeling());
        assertTrue(killer.grudge() < 0.25 && killer.grudge() > 0.02);
        assertEquals(100 * HOUR, killer.sinceLast());
        assertEquals(people.sinceLast("killer"), killer.sinceLast());
    }

    @Test
    void whatIsForgottenIsZero() {
        people.remember("chaser", Event.CHASED_ME);
        people.remember("scammer", Event.SCAMMED_ME);
        online.addAndGet(20_000 * HOUR);

        for (Known person : people.known()) {
            assertEquals(0.0, person.grudge());
            assertFalse(person.deep());
            assertEquals(0.5, person.feeling(), 0.02);
        }
    }

    @Test
    void personWithoutALastEventSaysSo() {
        people.rememberPkDeathMessage("victim");

        assertEquals(List.of(new Known("victim", 0.5, 0.0, false, 0.0, null, -1)), people.known());
    }

    @Test
    void copyIsImmutableAndDoesNotFollowTheBot() {
        people.remember("killer", Event.KILLED_ME);
        var before = people.known();

        people.remember("other", Event.KILLED_ME);

        assertEquals(1, before.size());
        assertThrows(UnsupportedOperationException.class, before::clear);
    }
}
