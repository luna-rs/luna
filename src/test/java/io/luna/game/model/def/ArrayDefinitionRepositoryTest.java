package io.luna.game.model.def;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that an {@link ArrayDefinitionRepository} holds more definitions than it was made for.
 *
 * @author cbartram
 */
final class ArrayDefinitionRepositoryTest {

    private record Entry(int id) implements Definition {
    }

    @Test
    void growsToExactlyFitItsDefinitions() {
        ArrayDefinitionRepository<Entry> repository = new ArrayDefinitionRepository<>(2);
        List<Entry> entries = IntStream.range(0, 5).mapToObj(Entry::new).toList();
        repository.storeAndLock(entries);

        assertEquals(5, repository.getSize());
        assertEquals(entries.get(4), repository.retrieve(4));
        int visited = 0;
        for (Entry entry : repository) {
            assertEquals(visited++, entry.id());
        }
        assertEquals(5, visited);
    }

    @Test
    void refusesSecondDefinitionPastTheOriginalEnd() {
        ArrayDefinitionRepository<Entry> repository = new ArrayDefinitionRepository<>(1);

        assertTrue(repository.put(3, new Entry(3)));
        assertFalse(repository.put(3, new Entry(3)));
        assertThrows(ArrayIndexOutOfBoundsException.class, () -> repository.get(4));
    }
}
