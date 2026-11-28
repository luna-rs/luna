package game.content.fremennikTrials

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.schedule
import api.predef.ext.scheduleOnce
import engine.obj.LadderDestination
import engine.obj.SpecialLadder
import game.content.fremennikTrials.FremennikTrials.Trial
import io.luna.game.action.DeathInterruptible
import io.luna.game.action.impl.LockedAction
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.EntityType
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.combat.CombatRestriction
import io.luna.game.model.mob.combat.damage.CombatDamage
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * Thorvald's unarmed encounter, with an opponent owned by the challenger and two ways to earn his vote.
 *
 * @author lare96
 */
object WarriorTrial {
    const val THORVALD = 1289
    const val DOWN = 4187
    const val UP = 4188
    const val BLADE = 3757
    const val OFFER = "Ask about the Warrior's trial"
    const val ACCEPT = "Yes, I'll fight in the battleground."
    const val FIRST_FORM = 1290
    const val LAST_FORM = 1293
    val upperLadder = Position(2667, 3694)
    val lowerLadder = Position(2672, 10099, 2)
    val arena = Position(2671, 10098, 2)
    private val surface = SpecialLadder.THORVALD_BATTLEGROUND_UP.destination
    private val honourLanding = Position(2667, 3692, 1)
    private val forbiddenSlots = setOf(Equipment.HEAD, Equipment.CAPE, Equipment.WEAPON, Equipment.CHEST,
        Equipment.SHIELD, Equipment.LEGS, Equipment.HANDS, Equipment.AMMUNITION)
    private val forbiddenSupplies = setOf(52, 53, 1777, 1511, 1513, 1515, 1517, 1519, 1521, 6, 8, 10, 12,
        554, 555, 556, 557, 558, 559, 560, 561, 562, 563, 564, 565, 566, 9075, 4694, 4695, 4696, 4697, 4698, 4699)
    private var Player.attempt by Attr.nullableObj(Attempt::class)
    private var Player.koscheiVictory by Attr.boolean().persist("fremennik_koschei_victory")

    fun stage(player: Player): Int = FremennikTrials.trialStage(player, Trial.THORVALD)

    fun won(player: Player): Boolean = player.koscheiVictory

    fun inArena(player: Player): Boolean = player.z == arena.z && player.position.region == arena.region

    fun hasAttempt(player: Player): Boolean = inArena(player) && player.attempt != null

    fun restricted(item: Item): Boolean = item.equipDef?.index in forbiddenSlots || item.id in forbiddenSupplies ||
        item.itemDef.name.startsWith("Unstrung ") || item.itemDef.name.startsWith("Clue scroll") ||
        item.itemDef.name.startsWith("Casket (")

    fun talk(player: Player) {
        val merchant = MerchantTrial.option(player, THORVALD)
        if (FremennikTrials.active(player) && merchant != null) {
            player.newDialogue().npc(THORVALD, "What brings you to Rellekka, outerlander?")
                .options(listOf(DialogueOption(OFFER, ::offer), merchant)).open()
        } else {
            offer(player)
        }
    }

    private fun offer(player: Player) {
        val dialogue = player.newDialogue()
        when {
            FremennikTrials.hasVote(player, Trial.THORVALD) -> dialogue.npc(THORVALD, "You have my vote, warrior.")
            !FremennikTrials.active(player) -> dialogue.npc(THORVALD, "Our warriors train in the battleground below.")
            stage(player) == 0 -> dialogue.npc(THORVALD, "Face Koschei the Deathless without weapons or armour.",
                "Defeat his first three forms, then fight the fourth to the death.")
                .options(ACCEPT, {
                    FremennikTrials.advanceTrial(it, Trial.THORVALD, 0, 1)
                    it.overlays.closeWindows()
                }, "No, thank you.", { it.overlays.closeWindows() })
            else -> dialogue.npc(THORVALD, "Climb down when you are ready to face Koschei.",
                "You may return by the ladder if you decide to withdraw.")
        }
        dialogue.open()
    }

    fun entered(player: Player) {
        if (!FremennikTrials.active(player) || stage(player) != 1) return
        if (player.inventory.filterNotNull().any(::restricted) || player.equipment.filterNotNull().any(::restricted)) {
            player.sendMessage("Koschei will only challenge you when you leave your armour and weapons outside.")
            return
        }
        val attempt = Attempt(player)
        player.attempt = attempt
        player.sendMessage("Explore the battleground and find your foe.")
        player.world.scheduleOnce((20..70).random()) { attempt.spawn(FIRST_FORM) }
    }

    fun exited(player: Player) {
        player.attempt?.clear()
    }

    /**
     * Owns the native forms of one fight and cancels the encounter when the challenger leaves.
     *
     * @author lare96
     */
    internal class Attempt(val player: Player) {
        private var opponent: Koschei? = null
        private var settled = false

        private fun present(): Boolean =
            player.attempt === this && player.state == EntityState.ACTIVE && player.isAlive && inArena(player)

        fun canFight(): Boolean = !settled && present() && stage(player) == 1 &&
            player.inventory.filterNotNull().none(::restricted) && player.equipment.filterNotNull().none(::restricted)

        fun spawn(id: Int) {
            if (!canFight()) {
                clear()
                return
            }
            val position = Direction.NESW.map { player.position.translate(1, it) }
                .firstOrNull { LadderDestination.canLand(it) && player.world.collisionManager.traversable(
                    player.position, EntityType.PLAYER, Direction.between(player.position, it)) }
                ?: return clear()
            val knight = Koschei(this, id, position)
            if (!player.world.npcs.add(knight)) return clear()
            opponent = knight
            knight.speak("Prepare for battle, outerlander!")
            knight.combat.attack(player)
            player.world.schedule(1) { task ->
                if (opponent !== knight || settled) task.cancel()
                else if (!canFight()) {
                    clear()
                    task.cancel()
                }
            }
        }

        fun clear() {
            opponent?.let { if (it.state == EntityState.ACTIVE) player.world.npcs.remove(it) }
            opponent = null
            if (player.attempt === this) player.attempt = null
        }

        fun killed(knight: Koschei, attacker: Mob?) {
            if (opponent !== knight || attacker != null && attacker !== player || knight.isAlive || !canFight()) return
            opponent = null
            if (knight.id == LAST_FORM) {
                settled = true
                if (FremennikTrials.advanceTrial(player, Trial.THORVALD, 1, Trial.THORVALD.passed)) {
                    player.koscheiVictory = true
                    player.sendMessage("Koschei concedes. Brundt will award your blade at the council.")
                }
                clear()
                return
            }
            if (knight.id == LAST_FORM - 1) {
                player.skill(Skill.PRAYER).level = 0
                player.combat.prayers.deactivateAll()
                player.sendMessage("Koschei drains your Prayer. This time he will hold nothing back.")
            } else {
                player.sendMessage("Koschei returns in a stronger form.")
            }
            player.world.scheduleOnce(6) { spawn(knight.id + 1) }
        }

        fun honour(knight: Koschei, damage: CombatDamage?): CombatDamage? {
            if (damage == null || opponent !== knight || !canFight() || damage.amount.orElse(0) < player.health) return damage
            if (player.isLocked) return damage.cappedAt(player.health - 1)
            settled = true
            player.combat.reset()
            player.submitAction(object : LockedAction(player), DeathInterruptible {
                override fun onLock() {
                    mob.walking.clear()
                    mob.animation(Animation(1331))
                }

                override fun run(): Boolean {
                    if (!present()) return true
                    if (executions < 4) return false
                    if (FremennikTrials.advanceTrial(mob, Trial.THORVALD, 1, Trial.THORVALD.passed)) {
                        mob.move(if (LadderDestination.canLand(honourLanding)) honourLanding else surface)
                        mob.health = mob.skill(Skill.HITPOINTS).staticLevel
                        val prayer = mob.skill(Skill.PRAYER)
                        prayer.level = prayer.staticLevel
                        mob.newDialogue().npc(THORVALD, "You fought to your last breath, outerlander.",
                            "That is the bravery I wanted to see. You have my vote.").open()
                    }
                    return true
                }

                override fun onUnlock() {
                    clear()
                }
            })
            return damage.cappedAt(0)
        }
    }

    /**
     * Only the challenger can fight these four forms.
     *
     * @author lare96
     */
    internal class Koschei(val trial: Attempt, id: Int, position: Position) :
        Npc(trial.player.context, id, position), CombatRestriction {
        init {
            respawnTicks = -1
            combat.retreatPolicy = RetreatPolicy.NONE
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun canFight(opponent: Mob): Boolean = opponent === trial.player && isAlive && trial.canFight()
    }
}
