// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.legendsQuest

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.scheduleOnce
import game.content.legendsQuest.LegendsQuest as Quest
import game.obj.entrances.Entrances
import game.player.Sound
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.path.route.LineOfSight

/**
 * Gujuo's native bull roarer summons, public assistance and quest dialogue.
 *
 * @author lare96
 */
object Gujuo {
    const val NPC = 928
    const val RESCUE = "I will release Ungadulu."
    const val SACRED_WATER = "How can I extinguish the flames?"
    const val BRAVERY = "Could you help me find the source?"
    const val BLESS = "Yes, I'd like to bless my gold bowl."
    const val GUIDE = "I'm lost, can you show me the way out?"
    const val ACCEPT_GUIDE = "Yes please..."
    private var Player.lastRoar by Attr.long()
    private var Player.visitor by Attr.nullableObj(Npc::class)

    fun visitor(player: Player): Npc? = player.visitor?.takeIf {
        it.state == EntityState.ACTIVE && player.position.isWithinDistance(it.position, 14)
    }

    fun swing(player: Player) {
        val tick = player.world.currentTick
        if (player.lastRoar != 0L && tick - player.lastRoar < 8) return
        player.lastRoar = tick
        player.animation(Animation(908))
        player.graphic(Graphic(81, 0, 0))
        player.playSound(Sound.BULLROARER)
        player.sendMessage("You swing the bull roarer above your head.")
        player.world.scheduleOnce(1) {
            if (!player.isAlive || player.state != EntityState.ACTIVE) return@scheduleOnce
            if (!KharaziSurvey.inJungle(player)) {
                player.sendMessage("Nothing much seems to happen.")
                return@scheduleOnce
            }
            if (visitor(player) != null) return@scheduleOnce
            dismiss(player)
            val origin = player.position
            val world = player.world
            val spots = Direction.values().filter { it != Direction.NONE }.map { origin.translate(2, it) }
            val spawn = spots.firstOrNull {
                !world.collisionManager.isBlocked(it, false) && LineOfSight.hasLineOfWalk(
                    world.collisionManager.view(false), origin.z, origin.x, origin.y, it.x, it.y, 1, 1, 1, 1, 0)
            } ?: return@scheduleOnce player.sendMessage("A native cannot reach you from here.")
            val npc = Npc(player.context, NPC, spawn)
            npc.respawnTicks = -1
            if (!world.npcs.add(npc)) return@scheduleOnce
            player.visitor = npc
            Quest.advance(player, Quest.RECEIVED_BULLROARER, Quest.SWUNG_BULLROARER)
            player.sendMessage("A tall native approaches you from the trees.")
            world.scheduleOnce(500) {
                if (player.visitor === npc) dismiss(player)
            }
        }
    }

    fun dismiss(player: Player) {
        val npc = player.visitor ?: return
        player.visitor = null
        if (npc.state == EntityState.ACTIVE) player.world.npcs.remove(npc)
    }

    fun talk(player: Player, npc: Npc) {
        if (visitor(player) !== npc) return
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.RECEIVED_BULLROARER, Quest.SWUNG_BULLROARER -> dialogue
                .npc(NPC, "Greetings, Bwana. My people are scattered since an evil spirit corrupted our totem.",
                    "Only the sacred Yommi tree can replace it. Ungadulu has the seeds, but he is held in a cave.")
                .options(RESCUE, {
                    it.newDialogue().npc(NPC, "Search the three rocks near the cliffs in the north-west.",
                        "Free Ungadulu and he can give you the sacred seeds.")
                        .then { p -> Quest.advance(p, Quest.SWUNG_BULLROARER, Quest.AGREED_TO_RESCUE) }.open()
                }, GUIDE, ::guide)
            Quest.SPOKE_TO_UNGADULU -> dialogue.npc(NPC, "How goes your effort to release Ungadulu?")
                .options(SACRED_WATER, {
                    it.newDialogue().npc(NPC, "Use sacred water from our pool. Only a blessed bowl of gold keeps it pure.",
                        "Make the bowl from two gold bars and bring it to me to bless.")
                        .then { p ->
                            Quest.advance(p, Quest.SPOKE_TO_UNGADULU, Quest.LEARNED_ABOUT_WATER)
                            if (!Quest.owns(p, LegendsWater.SKETCH)) Quest.give(p, LegendsWater.SKETCH)
                        }.open()
                }, GUIDE, ::guide)
            Quest.FOUND_DRY_POOL -> dialogue.npc(NPC, "The spring begins deep beneath the shaman caves.")
                .options(BRAVERY, {
                    it.newDialogue().npc(NPC, "Mix snake weed and ardrigal in a vial of water.",
                        "The potion will give you the courage to climb into the darkness.")
                        .then { p -> Quest.advance(p, Quest.FOUND_DRY_POOL, Quest.LEARNED_ABOUT_SOURCE) }.open()
                }, GUIDE, ::guide)
            Quest.REPLACED_TOTEM, Quest.RECEIVED_GILDED_TOTEM -> {
                if (Quest.owns(player, Quest.GILDED_TOTEM)) {
                    services(player)
                    return
                }
                dialogue.npc(NPC, "My people thank you for driving out the demon, Bwana.",
                    "Take this gilded totem as a token of our friendship.")
                    .then {
                        if (Quest.owns(it, Quest.GILDED_TOTEM) || !Quest.give(it, Quest.GILDED_TOTEM)) {
                            services(it)
                        } else {
                            Quest.advance(it, Quest.REPLACED_TOTEM, Quest.RECEIVED_GILDED_TOTEM)
                            for (id in listOf(YommiTree.SEEDS, YommiTree.GERMINATED)) {
                                val carried = it.inventory.computeAmountForId(id)
                                val banked = it.bank.computeAmountForId(id)
                                if (carried > 0) it.inventory.remove(Item(id, carried))
                                if (banked > 0) it.bank.remove(Item(id, banked))
                            }
                        }
                    }
            }
            else -> {
                services(player)
                return
            }
        }
        dialogue.open()
    }

    private fun services(player: Player) {
        val bowl = LegendsWater.unblessed.keys.firstOrNull { Quest.has(player, it) }
        val dialogue = player.newDialogue().npc(NPC, "Greetings, Bwana. What brings you to the jungle?")
        if (bowl != null) dialogue.options(BLESS, { LegendsWater.bless(it, bowl) }, GUIDE, ::guide)
        else dialogue.options(GUIDE, ::guide, "Goodbye.", {})
        dialogue.open()
    }

    fun offerBlessing(player: Player, npc: Npc, bowl: Int) {
        if (visitor(player) !== npc) return
        player.newDialogue().npc(NPC, "Would you like me to help you bless this golden bowl?")
            .options(BLESS, { LegendsWater.bless(it, bowl) }, "No thanks, I'll wait.", {}).open()
    }

    private fun guide(player: Player) {
        player.newDialogue().npc(NPC, "Would you like me to take you to the edge of the jungle?")
            .options(ACCEPT_GUIDE, {
                if (KharaziSurvey.inJungle(it)) {
                    dismiss(it)
                    Entrances.travel(it, Position(2865, 2941), "Gujuo takes you to the edge of the jungle.")
                }
            }, "No thanks.", {}).open()
    }
}
