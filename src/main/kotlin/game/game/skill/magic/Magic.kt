package game.skill.magic

import api.attr.Attr
import api.predef.*
import com.google.common.collect.HashMultiset
import game.player.Sound
import game.skill.magic.teleportSpells.TeleportAction
import game.skill.magic.teleportSpells.TeleportSequence
import game.skill.magic.teleportSpells.TeleportStyle
import io.luna.Luna
import io.luna.game.model.LocalSound
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.collision.CollisionFlag
import io.luna.game.model.def.CombatSpellDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerRights
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.path.route.LineOfSight
import io.luna.util.StringUtils

/**
 * Contains utility logic for the Magic skill.
 *
 * @author lare96
 */
object Magic {

    /**
     * The animation played when a regular teleport lands. The cast animation holds its last frame until it is
     * replaced.
     */
    private val LANDING_ANIMATION = Animation.CANCEL

    /**
     * The cooldown shared by alchemy, superheating, enchanting, bone conversion and orb charging, so only one of
     * them runs at a time.
     */
    val Player.castDelay by Attr.timeSource()

    /**
     * Checks whether the player can use a spell from the specified book.
     */
    fun hasSpellbook(plr: Player, spellbook: Spellbook, notify: Boolean): Boolean {
        val active = plr.spellbook == spellbook
        if (!active && notify) plr.sendMessage("That spell is not in your current spellbook.")
        return active
    }

    /**
     * Checks whether [plr] meets the requirements needed to cast a spell.
     *
     * If the player satisfies all requirements, this returns the list of items that should be removed when the spell
     * is cast. This includes rune costs and any direct item costs defined by the spell.
     *
     * Returning `null` means the spell cannot be cast.
     *
     * Returning an empty list means the spell can be cast without removing any items, such as when beta mode is
     * enabled or the player has administrator rights.
     *
     * The requirements themselves are worked out by [spellCost]; this adds the free casting and tells the player which
     * requirement they don't meet.
     *
     * Requirement handling includes:
     * - Magic level validation
     * - Item requirements
     * - Equipment requirements
     * - Staff rune substitution
     * - Combination rune substitution
     * - Standard rune consumption
     *
     * @param plr The player attempting to cast the spell.
     * @param level The minimum Magic level required.
     * @param requirements The spell requirements to validate.
     * @param spellbook The required book, if the cast originates from a spellbook.
     * @return The items to remove if casting is allowed, or `null` if the player does not meet the requirements.
     */
    fun checkRequirements(plr: Player,
                          level: Int,
                          requirements: List<SpellRequirement>,
                          autocast: Boolean = false,
                          spellbook: Spellbook? = null): List<Item>? {
        if (spellbook != null && !hasSpellbook(plr, spellbook, !autocast)) return null
        if (!plr.isBot && (Luna.settings().game().betaMode() || plr.rights >= PlayerRights.ADMINISTRATOR)) {
            return emptyList()
        }
        return when (val cost = spellCost(plr, level, requirements)) {
            is SpellCost.Castable -> cost.items
            SpellCost.LowLevel -> {
                plr.sendMessage("Your Magic level is not high enough for this spell.")
                null
            }

            is SpellCost.MissingItem -> {
                val pluralName = StringUtils.addPlural(itemName(cost.id))
                plr.sendMessage("You do not have enough $pluralName to cast this spell.")
                null
            }

            is SpellCost.MissingEquipment -> {
                val articleName = addArticle(itemName(cost.id))
                plr.sendMessage("You need $articleName equipped to cast this spell.")
                null
            }

            is SpellCost.MissingRune -> {
                val runeName = if (autocast) "rune" else itemName(cost.rune.id)
                plr.sendMessage("You do not have enough ${runeName}s to cast this spell.")
                null
            }
        }
    }

    /**
     * Works out what casting a spell would take from [plr], or why they can't cast it, without telling them anything and
     * without the free casting of beta mode and administrators. [checkRequirements] is this, with those.
     *
     * The requirements are checked in order: the Magic level, then the items and equipment in the order the spell lists
     * them, then the runes. A staff stands in for the runes it represents, then combination runes for what is left, then
     * regular runes.
     *
     * @param plr The player.
     * @param level The minimum Magic level required.
     * @param requirements The spell requirements.
     * @return What casting takes, or the first requirement that isn't met.
     */
    fun spellCost(plr: Player, level: Int, requirements: List<SpellRequirement>): SpellCost =
        spellCost(plr.magic.level, plr.inventory, { plr.equipment.contains(it) }, plr.equipment.weapon?.id, level,
                  requirements)

    /**
     * Works out what casting a spell would take from some items, or why it can't be cast, by the same rules as the
     * [spellCost] of a player, but without a player. This is how a bot works out what a spell would take if the runes in
     * its bank were in its inventory.
     *
     * The items stand in for the inventory: an item requirement is met by their summed amount, and combination runes and
     * regular runes are taken from them in order, so the items that come first are used first.
     *
     * @param magicLevel The Magic level of the caster.
     * @param items The items to cast with, such as an inventory, or an inventory followed by a bank.
     * @param equipped Determines if an item, by id, is equipped.
     * @param weaponId The id of the equipped weapon, which may be a staff, or `null` if there is none.
     * @param level The minimum Magic level required.
     * @param requirements The spell requirements.
     * @return What casting takes, or the first requirement that isn't met.
     */
    fun spellCost(magicLevel: Int,
                  items: Iterable<Item?>,
                  equipped: (Int) -> Boolean,
                  weaponId: Int?,
                  level: Int,
                  requirements: List<SpellRequirement>): SpellCost {
        if (magicLevel < level) {
            return SpellCost.LowLevel
        }

        // Loop through requirements.
        val runesNeeded = HashMultiset.create<Rune>()
        val removeItems = ArrayList<Item>(4)
        for (req in requirements) {
            if (req is RuneRequirement) { // Store runes required.
                runesNeeded.add(req.rune, req.amount)
            } else if (req is ItemRequirement) { // Determine if we have the correct items.
                val amount = items.sumOf { if (it?.id == req.id) it.amount.toLong() else 0L }
                if (amount < req.amount) {
                    return SpellCost.MissingItem(req.id)
                }
                removeItems += Item(req.id, req.amount)
            } else if (req is EquipmentRequirement) {
                if (!equipped(req.id)) {
                    return SpellCost.MissingEquipment(req.id)
                }
            }
        }

        // Determine which runes need to be removed. First check for staves.
        if (weaponId != null && runesNeeded.isNotEmpty()) {
            val equippedStaff = Staff.ID_TO_STAFF[weaponId]
            if (equippedStaff != null) {
                for (rune in equippedStaff.represents) {
                    // Staves make it so we require 0 runes.
                    runesNeeded.setCount(rune, 0)
                }
            }
        }

        // Then check for combination runes.
        for (item in items) {
            if (runesNeeded.isEmpty()) {
                break
            }
            if (item == null) {
                continue
            }
            val combinationRune = CombinationRune.ID_TO_RUNE[item.id]
            if (combinationRune != null) {
                var countNeeded = 0
                for (rune in combinationRune.represents) {
                    val count = runesNeeded.remove(rune, item.amount)
                    countNeeded = countNeeded.coerceAtLeast(count.coerceAtMost(item.amount))
                }
                if (countNeeded > 0) {
                    removeItems += Item(combinationRune.id, countNeeded)
                }
            }
        }

        // Then check for regular runes.
        for (item in items) {
            if (runesNeeded.isEmpty()) {
                break
            }
            if (item == null) {
                continue
            }
            // Remove base runes if needed.
            val rune = Rune.ID_TO_RUNE[item.id]
            if (rune != null) {
                val previousCount = runesNeeded.remove(rune, item.amount)
                if (previousCount > 0) {
                    removeItems += Item(rune.id, previousCount.coerceAtMost(item.amount))
                }
            }
        }

        // Runes were leftover, meaning we didn't satisfy the requirements.
        for (rune in runesNeeded.elementSet()) {
            return SpellCost.MissingRune(rune)
        }
        return SpellCost.Castable(removeItems)
    }

    /**
     * Checks whether [plr] meets the requirements needed to cast [spell].
     *
     * This is a convenience overload that uses the spell's configured level requirement and item requirement list.
     *
     * @param plr The player attempting to cast the spell.
     * @param spell The spell definition being checked.
     * @param autocast Whether the check is being performed for autocasting.
     * @return The items to remove if casting is allowed, or `null` if the player does not meet the requirements.
     */
    fun checkRequirements(plr: Player,
                          spell: CombatSpellDefinition,
                          autocast: Boolean = false) =
        checkRequirements(plr, spell.level, spell.required, autocast, spell.spellbook)

    /**
     * Processes a teleport using the regular spellbook style.
     *
     * The cast sound, animation and graphic play on the tick the teleport starts, and the player lands three ticks
     * later.
     *
     * @param action The teleport action being processed.
     * @return `true` if the action should continue processing on the next execution step, or `false` if the teleport
     * sequence has finished.
     */
    fun regularStyle(action: TeleportAction): Boolean {
        val plr = action.mob
        return when (action.executions) {
            0 -> {
                // Use a local sound so nearby players can hear.
                val sound = LocalSound.of(ctx,
                                          Sound.TELEPORT_ALL,
                                          plr.position,
                                          ChunkUpdatableView.globalView())
                sound.display()
                plr.animation(Animation(714))
                plr.graphic(Graphic(111, 92))
                true
            }

            1, 2 -> true
            3 -> {
                action.land()
                plr.animation(LANDING_ANIMATION)
                false
            }

            else -> false
        }
    }

    /**
     * Processes a teleport using the ancient spellbook style.
     *
     * This handles the staged teleport sequence for ancient teleports, including departure animation, sound playback,
     * departure graphic, and movement to the destination.
     *
     * @param action The teleport action being processed.
     * @return `true` if the action should continue processing on the next execution step, or `false` if the teleport
     * sequence has finished.
     */
    fun ancientStyle(action: TeleportAction): Boolean {
        val plr = action.mob
        return when (action.executions) {
            0 -> {
                plr.animation(Animation(1979))
                val sound = LocalSound.of(ctx,
                                          Sound.BLOCK_TELEPORT,
                                          plr.position,
                                          ChunkUpdatableView.globalView())
                sound.display()
                true
            }

            1 -> {
                plr.graphic(Graphic(392))
                true
            }

            2 -> true
            3 -> true
            4 -> {
                action.land()
                false
            }

            else -> false
        }
    }

    /**
     * Picks a random tile within [radius] of [centre] that can be stood on and has a straight walkable line to
     * [centre]. Falls back to [centre] when no tile qualifies.
     *
     * @param centre The tile to land around.
     * @param radius The furthest the landing tile may be from [centre].
     * @return The landing tile.
     */
    fun findLandingTile(centre: Position, radius: Int): Position {
        if (radius <= 0) {
            return centre
        }
        val view = world.collisionManager.view(false)
        val tiles = ArrayList<Position>()
        for (x in centre.x - radius..centre.x + radius) {
            for (y in centre.y - radius..centre.y + radius) {
                if (view.get(x, y, centre.z) and (CollisionFlag.LOC or CollisionFlag.FLOOR_BLOCKED) != 0) {
                    continue
                }
                if (LineOfSight.hasLineOfWalk(view, centre.z, x, y, centre.x, centre.y, 1, 1, 1, 1, 0)) {
                    tiles += Position(x, y, centre.z)
                }
            }
        }
        return if (tiles.isEmpty()) centre else tiles.random()
    }

    /**
     * Teleports this player to [destination] using the given [style].
     *
     * This submits a [TeleportAction] for the player. [onTeleport] is invoked once the teleport has passed every
     * check, and [onLand] when the player arrives.
     *
     * @param destination The target destination.
     * @param style The teleport sequence to use. Defaults to the style of the player's spellbook.
     * @param maxWildernessLevel The deepest Wilderness level this teleport works from.
     * @param onLand A callback invoked on the tick the player lands.
     * @param onTeleport A callback invoked once the teleport has passed every check.
     */
    fun Player.teleport(destination: Position,
                        style: TeleportSequence? = null,
                        maxWildernessLevel: Int = TeleportAction.MAX_WILDERNESS_LEVEL,
                        onLand: () -> Unit = {},
                        onTeleport: () -> Unit = {}) {
        submitAction(object : TeleportAction(this@teleport, destination = destination, style =
            style ?: (TeleportStyle.SPELLBOOK_TO_STYLE[spellbook] ?: TeleportStyle.REGULAR),
                                             maxWildernessLevel = maxWildernessLevel) {
            override fun onTeleport() {
                onTeleport()
            }

            override fun onLand() {
                onLand()
            }
        })
    }
}
