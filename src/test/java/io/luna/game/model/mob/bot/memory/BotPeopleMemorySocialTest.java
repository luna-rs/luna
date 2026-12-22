package io.luna.game.model.mob.bot.memory;

import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Event;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests conversations, team work, making up and warnings in the memory of a bot.
 *
 * @author cbartram
 */
final class BotPeopleMemorySocialTest {

    private static final long HOUR = 3_600_000;

    private final AtomicLong online = new AtomicLong(HOUR);

    private final BotPeopleMemory people = memory();

    private BotPeopleMemory memory() {
        return new BotMemory(online::get, () -> 1_000_000L, () -> BotPersonality.DEFAULT).getPeople();
    }

    @Test
    void oneLongChatCountsOnce() {
        people.talked("amy");
        online.addAndGet(HOUR / 4);
        people.remember("amy", Event.HEARD_ABOUT);
        people.talked("amy");
        assertEquals(0.04, people.liking("amy"), 0.001);

        online.addAndGet(HOUR / 4);
        people.talked("amy");
        assertEquals(0.08, people.liking("amy"), 0.001);
    }

    @Test
    void severalMeetingsMakeAFriend() {
        for (int meeting = 0; meeting < 6; meeting++) {
            assertTrue(people.liking("amy") < BotPeopleMemory.FRIENDSHIP);
            people.talked("amy");
            online.addAndGet(HOUR);
        }
        assertTrue(people.liking("amy") >= BotPeopleMemory.FRIENDSHIP);
    }

    @Test
    void regularsAreLikedButAreNoFriendsByThatAlone() {
        for (int look = 0; look < 20; look++) {
            people.sawAround("amy");
        }
        assertEquals(0.10, people.liking("amy"), 0.001);
        assertEquals(Event.SEEN_AROUND, people.known().getFirst().last());
        assertFalse(people.dealtWellWith("amy", HOUR));

        people.remember("amy", Event.TRADED);
        online.addAndGet(HOUR);
        people.sawAround("amy");
        assertEquals(Event.TRADED, people.known().getFirst().last());
        assertEquals(HOUR, people.sinceLast("amy"));
    }

    @Test
    void goodDealingsSettleAGrudge() {
        people.remember("bob", Event.KILLED_ME);
        for (int trade = 0; trade < 4; trade++) {
            people.remember("bob", Event.TRADED);
        }
        assertEquals(0.05, people.grudge("bob"), 0.001);
        assertFalse(people.holdsGrudge("bob"));
    }

    @Test
    void warningFromAFriendMakesWary() {
        people.remember("amy", Event.TEAMED);
        people.remember("amy", Event.TEAMED);
        people.remember("amy", Event.TEAMED);

        assertTrue(people.hear("amy", "bob", 0.5));

        assertTrue(people.holdsGrudge("bob"));
        assertTrue(people.isHearsay("bob"));
        assertTrue(people.grudge("bob") <= BotPeopleMemory.HEARSAY_LIMIT);
        assertNull(people.worstOffender());
        assertFalse(people.hear("amy", "bob", 0.5));
    }

    @Test
    void strangersAreNotBelievedAndFriendsAreDefended() {
        assertFalse(people.hear("stranger", "bob", 0.5));
        for (int time = 0; time < 3; time++) {
            people.remember("amy", Event.TEAMED);
            people.remember("bob", Event.TEAMED);
        }
        assertFalse(people.hear("amy", "bob", 0.5));
        assertFalse(people.hear("amy", "amy", 0.5));
        assertEquals(0.0, people.grudge("bob"));
    }

    @Test
    void onlyWhatTheyDidThemselvesEndsHearsay() {
        for (int time = 0; time < 3; time++) {
            people.remember("amy", Event.TEAMED);
        }
        people.remember("bob", Event.CHASED_ME);
        assertTrue(people.hear("amy", "bob", 0.5));
        people.remember("bob", Event.PARTNERED);
        assertTrue(people.isHearsay("bob") && people.holdsGrudge("bob"));
        people.remember("bob", Event.KILLED_ME);
        assertFalse(people.isHearsay("bob"));
    }

    @Test
    void worstOffenderIsTheOneToWarnAbout() {
        people.remember("chaser", Event.CHASED_ME);
        assertNull(people.worstOffender());
        people.remember("killer", Event.KILLED_ME);
        people.remember("scammer", Event.SCAMMED_ME);
        assertEquals("scammer", people.worstOffender().name());
    }

    @Test
    void newEventsOutliveASave() {
        for (int time = 0; time < 3; time++) {
            people.remember("amy", Event.TEAMED);
        }
        people.hear("amy", "bob", 0.5);
        BotPeopleMemory loaded = memory();
        loaded.load(people.save());
        assertTrue(loaded.isHearsay("bob"));
        assertEquals(people.liking("amy"), loaded.liking("amy"), 0.001);
    }
}
