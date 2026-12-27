package game.content.recruitmentDrive

import api.predef.*
import api.predef.ext.*
import io.luna.game.event.impl.*
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.Region
import io.luna.game.model.item.Item
import io.luna.game.model.map.DynamicMapController
import io.luna.game.model.map.builder.DynamicMapBuilder
import io.luna.game.model.map.builder.DynamicMapPalette
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatRestriction
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.`object`.GameObject
import java.util.function.Function

/**
 * Entrances, examiners and exits in region 9805 of the 377 map.
 *
 * @author lare96
 */
enum class Trial(val nameText: String, val examiner: Int, val start: Position, val desk: Position,
                 val portal: Int, val door: Int) {
    BRIDGE("Sir Spishyus", 2282, Position(2489, 4972), Position(2488, 4973), 7272, 7274),
    STATUES("Lady Table", 2283, Position(2459, 4979), Position(2458, 4981), 7288, 7302),
    DUEL("Sir Kuam Ferentse", 2284, Position(2456, 4964), Position(2457, 4966), 7315, 7317),
    PATIENCE("Sir Tinley", 2286, Position(2472, 4956), Position(2476, 4958), 7318, 7320),
    LOCK("Sir Ren Itchood", 2287, Position(2440, 4956), Position(2442, 4956), 7321, 7323),
    LAB("Miss Cheevers", 2288, Position(2468, 4940), Position(2469, 4941), 7324, 7326),
    RIDDLE("Ms. Hynn Terprett", 2289, Position(2451, 4936), Position(2450, 4939), 7352, 7354)
}

/**
 * Only the referral and the final report survive a trip to the training grounds.
 *
 * @author lare96
 */
class TrialSession(plr: Player) : DynamicMapController(plr) {
    companion object {
        fun begin(plr: Player) {
            if (plr.controllers.primary.javaClass != io.luna.game.model.mob.controller.PlayerController::class.java) return
            val palette = DynamicMapPalette()
            // The crossing is stored on plane one. The client projects the bridge onto the ground.
            for (plane in 0..1) palette.setRegion(3, plane, Region(9805), plane)
            val map = DynamicMapBuilder(ctx)
                .setPalette(palette.getChunk(6, 6, 0).chunk, palette)
                .setController(Function<Player, DynamicMapController> { TrialSession(it) })
                .build()
            map.create()
            if (!map.add(plr, map.getInstancePosition(Trial.BRIDGE.start))) map.delete()
        }

        val outside = Position(2996, 3375)
        fun current(p: Player) = p.controllers.primary as? TrialSession
    }

    private val rooms = Trial.entries.shuffled().take(5)
    var index = 0
        private set
    val room get() = rooms[index]
    var passed = false
        private set
    var started = false
        private set
    private var ticks = 0
    private var elapsed = 0
    private var origin: Position? = null
    private var examiner: Npc? = null
    var opponent: Npc? = null
        private set
    val question = Riddles.questions.random()
    val poem = Riddles.poems.random()
    val lock = CharArray(4) { 'A' }
    var missing = 0
        private set
    var restored = false
        private set
    val crossing = Crossing()
    val lab = Laboratory()
    private var leaving = false

    fun tile(position: Position): Position = player.dynamicMap.getInstancePosition(position)

    override fun enter(player: Player) = prepare()

    private fun prepare() {
        started = false
        passed = false
        ticks = 0
        clearSupplies()
        player.move(tile(room.start))
        val npc = Npc(ctx, room.examiner, tile(room.desk))
        npc.respawnTicks = -1
        examiner = npc
        world.npcs.add(npc)
        player.sendMessage("Trial ${index + 1} of 5. Speak to ${room.nameText}. Use the portal to withdraw.")
    }

    override fun process() {
        if (leaving) return
        if (++elapsed >= 1800) return fail("Your time in the training grounds has expired.")
        if (!started || passed) return
        ticks++
        when (room) {
            Trial.PATIENCE -> when {
                player.position != origin -> fail("Sir Tinley saw you move.")
                ticks >= 15 -> pass()
            }
            Trial.STATUES -> if (ticks == 10) {
                display(0)
                restored = true
                player.sendMessage("Lady Table replaces the missing statue. Touch the newcomer.")
            }
            Trial.DUEL -> if (ticks >= 400) fail("Sir Leye has outlasted you.")
            else -> Unit
        }
    }

    fun talk(target: Npc) {
        if (leaving || target !== examiner || !player.position.isWithinDistance(target.position, 8)) return
        if (passed) return player.sendMessage("You've passed. Use the door.")
        if (!started) {
            started = true
            origin = player.position
        }
        when (room) {
            Trial.BRIDGE -> player.sendMessage("Take one load across at a time. Never leave the fox with the chicken or the chicken with grain.")
            Trial.STATUES -> if (missing == 0) {
                missing = (1..12).random()
                display(missing shl 3)
                player.sendMessage("Memorise the eleven statues. In six seconds a twelfth will appear.")
            }
            Trial.DUEL -> if (opponent == null) {
                player.sendMessage("Sir Leye can be slain by no man. Defeat him with your bare hands!")
                val knight = SirLeye(player, tile(Position(2460, 4963)))
                opponent = knight
                world.npcs.add(knight)
                knight.combat.attack(player)
            }
            Trial.PATIENCE -> player.sendMessage("Sir Tinley gives you one clue. Patience. Stand perfectly still.")
            Trial.LOCK -> player.newDialogue().npc(target.id, *poem.toTypedArray()).open()
            Trial.LAB -> {
                if (!player.inventory.contains(5586) && !player.inventory.contains(5587) && lab.door == 0)
                    player.inventory.add(Item(5586))
                player.sendMessage("Find a way through the stone wall, then copy the chained key. Search the shelves and crates.")
            }
            Trial.RIDDLE -> Riddles.ask(this)
        }
    }

    override fun move() {
        super.move()
        if (!leaving && room == Trial.PATIENCE && started && !passed && player.position != origin)
            fail("Sir Tinley saw you move.")
    }

    override fun teleport(action: game.skill.magic.teleportSpells.TeleportAction) = false

    override fun combat(victim: Mob) = victim === opponent && !leaving && !passed

    override fun event(event: ControllableEvent): Boolean {
        if (leaving) return false
        if (event is DropItemEvent && room == Trial.BRIDGE && event.itemId in 5607..5609) {
            crossing.putDown(this, event.itemId)
            return false
        }
        if (event is DropItemEvent || event is EquipItemEvent || event is GroundItemClickEvent) return false
        return super.event(event)
    }

    fun display(bits: Int) {
        val manager = player.varpManager
        val key = PersistentVarp.RECRUITMENT_DRIVE
        manager.setAndSendValue(key, (manager.getValue(key) and (4095 shl 3).inv()) or bits)
    }

    fun pass() {
        if (passed || leaving || current(player) !== this || !started) return
        passed = true
        player.sendMessage("Well done! Open the exit door to continue.")
    }

    fun fail(message: String) {
        if (leaving || current(player) !== this) return
        leaving = true
        player.sendMessage(message)
        player.dynamicMap.remove(player)
    }

    fun click(obj: GameObject) {
        if (leaving || !player.dynamicMap.contains(obj.position)) return
        val at = if (world.collisionManager.isLoweredOnto(obj, player.z)) {
            obj.position.translate(0, 0, -1)
        } else obj.position
        if (!player.position.isWithinDistance(at, 4)) return
        val id = obj.id
        when {
            id == room.portal -> fail("You withdraw. Sir Tiffy can arrange a new attempt.")
            id == room.door && room == Trial.LAB && (!passed || !player.position.isWithinDistance(tile(Position(2478, 4940)), 1)) ->
                player.sendMessage("You need to get through the slab and unlock the door with a key.")
            id == room.door && passed -> next()
            !started -> player.sendMessage("Speak to ${room.nameText} first.")
            id == room.door && room == Trial.LOCK -> Riddles.open(this)
            id == room.door -> player.sendMessage("You must pass this test first.")
            passed -> player.sendMessage("Go through the door.")
            room == Trial.BRIDGE -> crossing.click(this, id)
            room == Trial.STATUES && id in 7290..7301 && restored -> {
                if (id == Riddles.statues[missing - 1]) pass() else fail("That statue was already here.")
            }
            room == Trial.LAB -> lab.search(this, obj)
        }
    }

    private fun next() {
        if (!player.isAlive || !passed || leaving) return
        player.overlays.closeWindows()
        clearNpcs()
        if (index == rooms.lastIndex) {
            RecruitmentDrive.passed(player)
            leaving = true
            player.dynamicMap.remove(player)
        } else {
            index++
            prepare()
        }
    }

    private fun clearNpcs() {
        for (npc in listOfNotNull(examiner, opponent)) {
            if (npc.state == EntityState.ACTIVE && npc.isAlive) world.npcs.remove(npc)
        }
        examiner = null
        opponent = null
    }

    private fun clearSupplies() {
        // Remove only room props. A voucher belongs to its recipient.
        for (id in 5577..5610) {
            if (id != RecruitmentDrive.VOUCHER && id in player.inventory)
                player.inventory.remove(Item(id, player.inventory.computeAmountForId(id)))
        }
        display(0)
        player.varpManager.setAndSendValue(PersistentVarp.RECRUITMENT_ROOM, 0)
        player.varpManager.setAndSendValue(PersistentVarp.RECRUITMENT_LAB, 0)
    }

    override fun exit(player: Player): Position {
        leaving = true
        clearNpcs()
        clearSupplies()
        val map = player.dynamicMap
        world.scheduleOnce(1) { map.delete() }
        return if (map.contains(player.position)) outside else player.position
    }

    override fun beforeLogout() {
        if (!leaving) player.dynamicMap?.remove(player)
    }

    override fun recovery(player: Player) = outside
}

/**
 * Sir Leye fights only his challenger, once per instance.
 *
 * @author lare96
 */
class SirLeye(val challenger: Player, position: Position) : Npc(challenger.context, 2285, position), CombatRestriction {
    init { respawnTicks = -1 }

    override fun canFight(opponent: Mob) = opponent === challenger &&
        TrialSession.current(challenger)?.opponent === this && isAlive

    override fun getAggressionProfile(): io.luna.game.model.mob.NpcAggressionProfile? = null
}
