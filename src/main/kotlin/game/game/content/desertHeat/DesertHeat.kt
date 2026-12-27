package game.content.desertHeat

import api.attr.Attr
import api.predef.rand
import com.google.common.collect.ImmutableSet
import game.content.magicCarpets.CarpetRide
import game.player.Sound
import io.luna.game.model.Locatable
import io.luna.game.model.area.Area
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.controller.PlayerAreaListener

/**
 * Kharidian thirst follows Lost City's desert_heat.rs2 (f54873eb). Safe camps and towns skip the
 * current pulse without restarting the countdown on every boundary crossing.
 *
 * @author lare96
 */
object DesertHeat : PlayerAreaListener() {
    private var Player.thirstTicks by Attr.int()
    private val drink = Animation(829)

    // Combine Lost City's camp boundaries with 2009scape's DesertZone exemptions.
    private val shelters = listOf(
        Area.of(3147, 3019, 3185, 3059), // Bedabin Camp
        Area.of(3186, 3019, 3186, 3048),
        Area.of(3274, 3011, 3306, 3043), // Desert Mining Camp
        Area.of(3152, 2961, 3191, 2999), // Bandit Camp
        Area.of(3326, 2942, 3371, 3006), // Pollnivneach
        Area.of(3398, 2914, 3450, 2941), // Nardah
        Area.of(3410, 2883, 3450, 2941),
        Area.of(3217, 2881, 3248, 2914), // Ancient pyramid
        Area.of(3264, 2752, 3323, 2810)  // Sophanem
    )

    override fun computeLocatables(): ImmutableSet<Locatable> = ImmutableSet.of(
        Area.of(3136, 2752, 3199, 3071), // Western desert below Tutorial Island
        Area.of(3200, 2752, 3263, 3135),
        Area.of(3264, 2752, 3327, 3115), // Shantay Pass courtyard starts at 3116
        Area.of(3328, 2752, 3519, 3135)  // Eastern desert including Uzer
    )

    override fun enter(plr: Player) {
        plr.thirstTicks = interval(plr.equipment)
    }

    override fun exit(plr: Player) {
        plr.thirstTicks = 0
        plr.sendMessage("Desert effect is now over.")
    }

    override fun process(plr: Player) {
        if (!plr.isAlive || --plr.thirstTicks > 0) return
        plr.thirstTicks = interval(plr.equipment)
        if (shelters.any { it.contains(plr.position) } || plr.actions.first(CarpetRide::class.java) != null) return

        evaporate(plr, 1937, 1935, "jug")
        evaporate(plr, 1921, 1923, "bowl")
        evaporate(plr, 1929, 1925, "bucket")

        // Use the least full skin first. Each dose is two item IDs from the next.
        for (skin in Waterskins.EMPTY - 2 downTo Waterskins.FULL step 2) {
            if (plr.inventory.replace(skin, skin + 2)) {
                plr.sendMessage("You take a drink of water.")
                plr.animation(drink)
                plr.playSound(Sound.LIQUID)
                return
            }
        }
        if (plr.inventory.contains(Waterskins.EMPTY)) {
            plr.sendMessage("Perhaps you should fill up one of your empty waterskins.")
        } else {
            plr.sendMessage("You should get a waterskin for any travelling in the desert.")
        }
        plr.sendMessage("You start dying of thirst while you're in the desert.")
        plr.damage(rand(1, 10))
    }

    private fun evaporate(plr: Player, full: Int, empty: Int, vessel: String) {
        if (plr.inventory.replace(full, empty)) {
            plr.sendMessage("The water in your $vessel evaporates in the desert heat.")
        }
    }

    /**
     * Recheck clothing on entry and after each pulse. Luna lacks Lost City's item categories,
     * so match the 377 armour groups by ID to keep ordinary clothing neutral.
     */
    internal fun interval(gear: Equipment): Int {
        var ticks = 150
        if (gear.computeIdForIndex(Equipment.HEAD) in helmets) ticks -= 10
        when (gear.computeIdForIndex(Equipment.CHEST)) {
            1833 -> ticks += 10
            in bodies -> ticks -= 40
        }
        when (gear.computeIdForIndex(Equipment.LEGS)) {
            1835 -> ticks += 20
            in legs -> ticks -= 30
        }
        if (gear.computeIdForIndex(Equipment.BOOTS) == 1837) ticks += 10
        if (gear.computeIdForIndex(Equipment.SHIELD) in shields) ticks -= 10
        if (gear.computeIdForIndex(Equipment.HANDS) in gloves) ticks -= 10
        return ticks
    }

    private val helmets = setOf(74, 1137, 1139, 1141, 1143, 1145, 1147, 1149, 1151, 1153, 1155, 1157,
                                1159, 1161, 1163, 1165, 1167, 1169, 2581, 2587, 2595, 2605, 2613, 2619,
                                2627, 2657, 2665, 2673, 4071, 4506, 4511, 4513, 4515)
    private val bodies = setOf(75, 1101, 1103, 1105, 1107, 1109, 1111, 1113, 1115, 1117, 1119, 1121,
                               1123, 1125, 1127, 1129, 1131, 1133, 1135, 2405, 2499, 2501, 2503, 2583,
                               2591, 2599, 2607, 2615, 2623, 2653, 2661, 2669, 3140, 4069, 4504, 4509)
    private val legs = setOf(1067, 1069, 1071, 1073, 1075, 1077, 1079, 1081, 1083, 1085, 1087, 1089,
                             1091, 1093, 1095, 1097, 1099, 2493, 2495, 2497, 2585, 2593, 2601, 2609,
                             2617, 2625, 2655, 2663, 2671, 4070, 4505, 4510)
    private val shields = setOf(1171, 1173, 1175, 1177, 1179, 1181, 1183, 1185, 1187, 1189, 1191, 1193,
                                1195, 1197, 1199, 1201, 1540, 2589, 2597, 2603, 2611, 2621, 2629, 2659,
                                2667, 2675, 2890, 3122, 4072, 4224, 4225, 4226, 4227, 4228, 4229, 4230,
                                4231, 4232, 4233, 4234, 4507, 4512, 6524, 7332, 7334, 7336, 7338, 7340,
                                7342, 7344, 7346, 7348, 7350, 7352, 7354, 7356, 7358, 7360)
    private val gloves = setOf(1059, 7462)
}
