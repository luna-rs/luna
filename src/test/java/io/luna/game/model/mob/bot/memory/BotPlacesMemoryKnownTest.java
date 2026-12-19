package io.luna.game.model.mob.bot.memory;

import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.memory.BotPlacesMemory.Event;
import io.luna.game.model.mob.bot.memory.BotPlacesMemory.Known;
import io.luna.game.model.mob.bot.memory.BotPlacesMemory.Resource;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests reading back what a bot remembers of every place.
 *
 * @author cbartram
 */
final class BotPlacesMemoryKnownTest {

    private final AtomicLong online = new AtomicLong();

    private final AtomicLong realTime = new AtomicLong(1_000_000_000);

    private final BotPlacesMemory places =
            new BotMemory(online::get, realTime::get, () -> BotPersonality.DEFAULT).getPlaces();

    @Test
    void newBotKnowsNone() {
        assertEquals(List.of(), places.known());
    }

    @Test
    void bestRememberedPlaceComesFirst() {
        places.worked("DRAYNOR_MAIN", BotPlacesMemory.GETS_FAMILIAR);
        places.crowded("VARROCK_SW_MINE", Resource.ROCKS);
        places.remember("EDGEVILLE_MAIN", Event.FLED);

        assertEquals(List.of(
                new Known("VARROCK_SW_MINE", 0.0, 0.0, false, Map.of(Resource.ROCKS, 1.0)),
                new Known("DRAYNOR_MAIN", 0.5, 0.0, false, Map.of()),
                new Known("EDGEVILLE_MAIN", 0.0, 0.15, false, Map.of())), places.known());
    }

    @Test
    void placeWithTwoDeathsIsAvoided() {
        places.remember("EDGEVILLE_MAIN", Event.DIED);
        assertFalse(places.known().getFirst().avoided());

        places.remember("EDGEVILLE_MAIN", Event.DIED);

        Known place = places.known().getFirst();
        assertTrue(place.avoided());
        assertTrue(place.danger() >= BotPlacesMemory.AVOID_DANGER);
        assertEquals(places.dangerous("EDGEVILLE_MAIN"), place.avoided());
    }

    @Test
    void crowdingFadesByRealTimeAndTheRestByTimeOnline() {
        places.worked("DRAYNOR_MAIN", BotPlacesMemory.GETS_FAMILIAR);
        places.crowded("DRAYNOR_MAIN", Resource.TREES);

        realTime.addAndGet(BotPlacesMemory.CROWDING_HALF_LIFE);
        Known place = places.known().getFirst();
        assertEquals(Map.of(Resource.TREES, 0.5), place.crowding());
        assertEquals(0.5, place.familiarity());

        realTime.addAndGet(10 * BotPlacesMemory.CROWDING_HALF_LIFE);
        online.addAndGet(BotPlacesMemory.FAMILIARITY_HALF_LIFE);
        place = places.known().getFirst();
        assertEquals(Map.of(), place.crowding());
        assertTrue(place.familiarity() < 0.5 && place.familiarity() > 0.02);
        // What the bot would choose by is the same as what it tells.
        assertEquals(places.preference("DRAYNOR_MAIN"), 1.0 + place.familiarity(), 1e-9);
    }

    @Test
    void copyIsImmutableAndDoesNotFollowTheBot() {
        places.crowded("DRAYNOR_MAIN", Resource.TREES);
        var before = places.known();

        places.crowded("DRAYNOR_MAIN", Resource.ROCKS);

        assertEquals(Map.of(Resource.TREES, 1.0), before.getFirst().crowding());
        assertThrows(UnsupportedOperationException.class, before::clear);
        assertThrows(UnsupportedOperationException.class, () -> before.getFirst().crowding().clear());
    }
}
