package io.luna.game.model.mob.movement;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks the run energy rates against the Old School RuneScape formulas of January 2025.
 *
 * @author cbartram
 */
class RunEnergyRateTest {

    @ParameterizedTest
    @CsvSource({
            // weight, Agility, percent a tick, running ticks a full bar lasts
            "0, 1, 0.59, 170", "0, 99, 0.40, 250", "64, 1, 1.26, 80", "64, 99, 0.85, 118",
            "-5, 1, 0.59, 170", "200, 99, 0.85, 118",
            // the weight is not rounded before Agility counts: 93.5 * 0.67 is 62.645
            "32, 99, 0.62, 162",
            // exactly 59 units, which must not become 58
            "0, 5, 0.59, 170"
    })
    void drainFollowsWeightAndAgility(double weight, int agility, double percent, int ticks) {
        double rate = WalkingQueue.drainRate(weight, agility);
        assertEquals(percent, rate, 1e-9);
        assertEquals(ticks, (int) Math.ceil(100 / rate - 1e-9));
    }

    @ParameterizedTest
    @CsvSource({"1, 0.15", "9, 0.15", "10, 0.16", "99, 0.24"})
    void restoreGrowsEveryTenLevels(int agility, double percent) {
        assertEquals(percent, WalkingQueue.restoreRate(agility), 1e-9);
    }
}
