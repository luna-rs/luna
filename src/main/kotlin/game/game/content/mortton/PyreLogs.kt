package game.content.mortton

/**
 * The revision 377 pyre log, its wood, and the Firemaking requirements and rewards.
 *
 * @author lare96
 */
enum class PyreLogs(val wood: Int, val item: Int, val loadedObject: Int, val readyObject: Int,
                    val level: Int, val doses: Int, val mixXp: Double, val burnXp: Double,
                    val prayerBonus: Double, val heat: Int, val lightLow: Int, val lightHigh: Int) {
    NORMAL(1511, 3438, 4094, 4100, 5, 2, 20.0, 50.0, 0.0, 0, 64, 512),
    OAK(1521, 3440, 4095, 4101, 20, 2, 20.0, 70.0, 8.0, 0, 57, 506),
    WILLOW(1519, 3442, 4096, 4102, 35, 3, 40.0, 100.0, 8.5, 1, 50, 500),
    // Hardwood lighting rolls follow the level-based progression of the original pyre logs.
    TEAK(6333, 6211, 9006, 9008, 40, 3, 40.0, 120.0, 8.7, 1, 48, 498),
    MAPLE(1517, 3444, 4097, 4103, 50, 3, 40.0, 175.0, 9.0, 1, 44, 494),
    MAHOGANY(6332, 6213, 9007, 9009, 55, 3, 40.0, 210.0, 9.3, 1, 42, 492),
    YEW(1515, 3446, 4098, 4104, 65, 4, 60.0, 255.0, 9.5, 2, 38, 488),
    MAGIC(1513, 3448, 4099, 4105, 80, 4, 60.0, 404.5, 10.0, 3, 34, 482)
}
