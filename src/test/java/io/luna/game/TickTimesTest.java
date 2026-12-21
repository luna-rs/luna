package io.luna.game;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests {@link TickTimes}.
 *
 * @author cbartram
 */
final class TickTimesTest {

    private final TickTimes times = new TickTimes();

    @Test
    void ticksAreSummedUp() {
        times.add(30);
        times.add(60);

        var taken = times.take();

        assertEquals(2, taken.getCount());
        assertEquals(45, taken.getAverage());
        assertEquals(60, taken.getMax());
    }

    @Test
    void takenTicksAreGone() {
        times.add(30);
        var before = times.take();
        times.add(10);

        assertEquals(10, times.take().getMax());
        assertEquals(0, times.take().getCount());
        assertEquals(1, before.getCount());
    }
}
