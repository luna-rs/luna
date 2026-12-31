// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.restlessGhost

import api.predef.ext.playJingle
import api.predef.ext.scheduleOnce
import api.quest.QuestProgress
import engine.spawn.PersistentGroundItem
import game.content.questRewards.QuestRewards
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Tracks the Lumbridge ghost's story and awards the once-only quest reward.
 *
 * @author lare96
 */
object RestlessGhost {
    const val AERECK = 456
    const val GHOST = 457
    const val URHNEY = 458
    const val SKELETON = 459
    const val AMULET = 552
    const val SKULL = 553
    const val COFFIN_CLOSED = 2145
    const val COFFIN_OPEN = 2146
    const val JOURNAL_BUTTON = 7337

    const val NOT_STARTED = 0
    const val STARTED = 1
    const val SPOKE_TO_URHNEY = 2
    const val SPOKE_TO_GHOST = 3
    const val TOOK_SKULL = 4
    const val COMPLETE = 5

    val church = Position(3244, 3206)
    val hut = Position(3235, 3153)
    val coffin = Position(3249, 3192)
    val skull = Position(3120, 9567)
    private val ghostSpawn = Position(3249, 3194)
    private val skeletonSpawn = Position(3120, 9565)
    private const val TITLE = "The Restless Ghost"
    private const val PRAYER_XP = 1125.0
    private val progress = QuestProgress(PersistentVarp.RESTLESS_GHOST, COMPLETE, 1)

    fun stage(player: Player): Int = progress.stage(player)

    internal fun advance(player: Player, expected: Int) {
        if (player.isAlive && stage(player) == expected && progress.advance(player, expected + 1)) refresh(player)
    }

    fun isTowerSkull(item: GroundItem): Boolean = item is PersistentGroundItem && item.id == SKULL && item.position == skull

    internal fun canTakeSkull(player: Player): Boolean {
        if (QuestRewards.owns(player, SKULL)) {
            player.sendMessage("You already have the ghost's skull.")
            return false
        }
        if (stage(player) !in SPOKE_TO_GHOST..TOOK_SKULL) {
            player.sendMessage("That skull looks scary. I have no reason to take it.")
            return false
        }
        return player.isAlive
    }

    internal fun tookSkull(player: Player) {
        advance(player, SPOKE_TO_GHOST)
        val skeleton = Npc(player.context, SKELETON, skeletonSpawn)
        skeleton.respawnTicks = -1
        if (player.world.npcs.add(skeleton)) {
            skeleton.combat.attack(player)
            player.sendMessage("Out of nowhere a skeleton appears!")
            player.world.scheduleOnce(500) {
                if (skeleton.state == EntityState.ACTIVE) player.world.npcs.remove(skeleton)
            }
        }
    }

    fun findGhost(player: Player): Npc? =
        player.world.locator.findNpcs(ghostSpawn, 5) { it.id == GHOST && it.state == EntityState.ACTIVE }
            .firstOrNull()

    internal fun callGhost(player: Player) {
        if (stage(player) == COMPLETE || findGhost(player) != null) return
        val ghost = Npc(player.context, GHOST, ghostSpawn)
        ghost.respawnTicks = -1
        if (player.world.npcs.add(ghost)) {
            player.world.scheduleOnce(100) {
                if (ghost.state == EntityState.ACTIVE) player.world.npcs.remove(ghost)
            }
        }
    }

    internal fun finish(player: Player, slot: Int) {
        if (!player.isAlive || player.inventory[slot]?.id != SKULL || !progress.complete(player, TOOK_SKULL)) return
        player.inventory.remove(slot, Item(SKULL))
        player.skill(Skill.PRAYER).let { it.experience += PRAYER_XP }
        player.sendMessage("You put the skull in the coffin. The ghost vanishes.")
        player.sendMessage("You hear a faint voice on the wind... Thank you...")
        findGhost(player)?.let { player.world.npcs.remove(it) }
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nRestless Ghost Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 220, SKULL))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("1,125 Prayer XP", 12151)
                plr.sendText("A Ghostspeak Amulet", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest by speaking to @dre@Father Aereck@dbl@ in the|@dre@church@dbl@ next to @dre@Lumbridge Castle|")
                append("@dbl@I must be unafraid of a @dre@Level 13 Skeleton")
            } else if (stage == STARTED) {
                append("@str@Father Aereck asked me to help him deal with the Ghost in|@str@the graveyard next to the church.|")
                append("@dbl@I should find @dre@Father Urhney@dbl@ who is an expert on @dre@ghosts@dbl@.|@dbl@He lives in a @dre@shack@dbl@ in @dre@Lumbridge Swamp@dbl@.")
            } else if (stage == SPOKE_TO_URHNEY) {
                append("@str@Father Aereck asked me to help him deal with the Ghost in|@str@the graveyard next to the church.|")
                append("@str@I found Father Urhney in the swamp south of Lumbridge. He|@str@gave me an Amulet of Ghostspeak to talk to the ghost.|")
                append("@dbl@I should talk to the @dre@Ghost@dbl@ to find out why it is haunting the|@dre@graveyard crypt@dbl@.")
            } else if (stage == SPOKE_TO_GHOST) {
                append("@str@Father Aereck asked me to help him deal with the Ghost in|@str@the graveyard next to the church.|")
                append("@str@I found Father Urhney in the swamp south of Lumbridge. He|@str@gave me an Amulet of Ghostspeak to talk to the ghost.|")
                append("@str@I spoke to the Ghost and he told me he could not rest in|@str@peace because an evil wizard had stolen his skull.|")
                append("@dbl@I should go and search the @dre@Wizard's Tower South West of|@dre@Lumbridge@dbl@ for the @dre@Ghost's Skull@dbl@.")
            } else if (stage == TOOK_SKULL) {
                append("@str@Father Aereck asked me to help him deal with the Ghost in|@str@the graveyard next to the church.|")
                append("@str@I found Father Urhney in the swamp south of Lumbridge. He|@str@gave me an Amulet of Ghostspeak to talk to the ghost.|")
                append("@str@I spoke to the Ghost and he told me he could not rest in|@str@peace because an evil wizard had stolen his skull.|")
                append("@str@I found the Ghost's Skull in the basement of the Wizards'|@str@Tower. It was guarded by a skeleton, but I took it anyway.|")
                append("@dbl@I should take the @dre@Skull@dbl@ back to the @dre@Ghost@dbl@ so it can rest")
            } else {
                append("@str@Father Aereck asked me to help him deal with the Ghost in|@str@the graveyard next to the church.|")
                append("@str@I found Father Urhney in the swamp south of Lumbridge. He|@str@gave me an Amulet of Ghostspeak to talk to the ghost.|")
                append("@str@I spoke to the Ghost and he told me he could not rest in|@str@peace because an evil wizard had stolen his skull.|")
                append("@str@I found the Ghost's Skull in the basement of the Wizards'|@str@Tower. It was guarded by a skeleton, but I took it anyway.|")
                append("@str@I placed the Skull in the Ghost's coffin, and allowed it to rest|@str@in peace once more, with gratitude for my help.||")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
