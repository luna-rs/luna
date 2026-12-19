/*
 * Random-event behavior adapted from LostCityRS/Content (377-wip) and LostCityRS/Engine-TS,
 * engine commit 1d25566cb53e7af1b1cb18ade8af996316c19614.
 */
package game.content.randomEvents

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.castleWars.CastleWarsGame
import game.content.duelArena.DuelArena
import game.content.fightPit.FightPit
import game.content.fishingTrawler.FishingTrawler
import game.content.gnomeBall.GnomeBall
import game.skill.fishing.catchFish.FishingSpot
import game.skill.fishing.catchFish.Tool
import game.skill.fishing.fishingSpot.FishingSpotHandler
import game.skill.woodcutting.cutTree.Axe
import game.skill.mining.Pickaxe
import game.skill.thieving.searchForTraps.ThievingChest
import io.luna.Luna
import io.luna.game.action.ActionType
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.EntityType
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.`object`.GameObject
import kotlin.random.Random

/**
 * Shared selection, ownership and login/logout lifecycle for Lost City random encounters.
 * Native gameplay is shared by players and bots. Bot response policy is a separate consumer.
 *
 * General selection keeps the original five-in-six chance of an enabled result. Native activity
 * hooks retain each skill's additional hazard slots.
 *
 * @author lare96
 */
object RandomEvents {
    /**
     * NPC identities and gift rules shared by the dispatcher and encounters. Enum names are save identifiers.
     *
     * @author lare96
     */
    enum class Kind(val npcId: Int, val followsLogout: Boolean = true) {
        SWARM(411, false),
        GENIE(409),
        MYSTERIOUS_OLD_MAN(410),
        DRUNKEN_DWARF(956, false),
        CANDLELIGHT(3206),
        STRANGE_PLANT(407, false),
        SANDWICH_LADY(3117, false),
        EVIL_CHICKEN(2463, false),
        CAPN_HAND(2539, false),
        RICK_TURPENTINE(2476, false),
        DR_JEKYLL(2540, false),
        CERTERS(2536, false);

        /**
         * Chooses the visitor's gifts. The old man's 150 equally likely
         * results are 16 kebabs, 14 spinach rolls, six 240-coin gifts and 114 caskets. The dwarf
         * always gives both a kebab and a beer, without a reward roll.
         */
        fun rewards(random: (Int) -> Int = { Random.nextInt(it) }): List<Item> = when (this) {
            SWARM, STRANGE_PLANT, CANDLELIGHT, SANDWICH_LADY, EVIL_CHICKEN, DR_JEKYLL -> emptyList()
            CERTERS -> listOf(when (random(8)) {
                in 0..3 -> Item(995, 80)
                in 4..6 -> Item(1971)
                else -> Item(1623)
            })
            CAPN_HAND, RICK_TURPENTINE -> listOf(when (random(32)) {
                in 0..15 -> Item(if (this == CAPN_HAND) 1971 else 1969)
                in 16..27 -> Item(995, if (this == CAPN_HAND) 120 else 80)
                in 28..30 -> Item(1623)
                else -> Item(if (this == CAPN_HAND) 985 else 987)
            })
            GENIE -> listOf(Item(2528))
            DRUNKEN_DWARF -> listOf(Item(1971), Item(1917))
            MYSTERIOUS_OLD_MAN -> listOf(when (random(150)) {
                in 0..15 -> Item(1971)
                in 16..29 -> Item(1969)
                in 30..35 -> Item(995, 240)
                else -> Item(405)
            })
        }
    }

    /**
     * Extra skill-specific slots preceding the six general members events in Lost City's dispatchers.
     * Rune essence and other rocks without a gas replacement exclude rock gas. Pickpockets and stalls share
     * one watchman slot; trapped chests add poison gas as well. Bone burial
     * adds zombie and shade slots. Unimplemented outcomes consume readiness without a replacement roll.
     *
     * @author lare96
     */
    enum class Activity(internal val specialSlots: Int) {
        MINING(3),
        MINING_WITHOUT_GAS(2),
        WOODCUTTING(3),
        FISHING(3),
        THIEVING(1),
        THIEVING_CHEST(2),
        PRAYER(2)
    }

    /**
     * Lost City's general timer interval, distinct from the world readiness polling boundary.
     */
    private const val GENERAL_TIMER = 500

    private val enabledGeneralKinds = Kind.entries.filter { it != Kind.CANDLELIGHT }

    internal val certerIds = 2536..2538

    /**
     * Persisted activity areas and restartable encounter identity; NPC references are never saved.
     */
    internal val Player.randomEventClock by Attr.obj { RandomEventClock() }.persist("random_event_clock")
    internal var Player.pendingRandomEvent by Attr.string().persist("random_event_pending")
    private var Player.generalEventTicks by Attr.int()

    /**
     * Live encounter ownership. Keeping exact instances prevents stale callbacks granting rewards.
     */
    private val encounters = mutableMapOf<Player, RandomEventEncounter>()

    /**
     * Encounters that released their personal-event slot but still own a live NPC, such as an angry dwarf.
     * They keep ticking and receiving identity-checked clicks until their own lifecycle ends.
     */
    private val lingering = mutableMapOf<Player, MutableList<RandomEventEncounter>>()

    /**
     * Lost City's shared area restrictions. Castle Wars separately prevents spawning, but does not
     * belong here because existing visitors can follow their owner into its arena in the source.
     */
    fun areaAllowed(position: Position): Boolean = !DuelArena.arena(position) && !GnomeBall.inside(position) &&
        !FishingTrawler.atSea(position) && !FishingTrawler.inWreck(position) &&
        !(position.x in 3053..3156 && position.y in 3056..3136) &&
        !(position.x in 3072..3118 && position.y in 9492..9535)

    /**
     * Checks native lifecycle, source exclusions and the personal event slot before reading readiness.
     * Banks and the Wilderness are eligible for players and persistent bots. Temporary bots are excluded.
     * Instanced maps and the Fight Pit also need to preserve their runs and return positions.
     */
    fun allowed(player: Player): Boolean = !player.isEventBot && (player !is Bot || !player.isTemporary && !player.isRuneRunning) &&
        player.state == EntityState.ACTIVE && player.isAlive &&
        areaAllowed(player.position) && !CastleWarsGame.inArena(player.position) &&
        !CastleWarsGame.inWaitingRoom(player.position) && player.dynamicMap == null &&
        !FightPit.inside(player.position) && encounters[player]?.blocksNewEvents != true

    /**
     * Soft content triggers wait for a player-owned delay or modal interaction to finish.
     */
    internal fun canAct(player: Player): Boolean = !player.isLocked &&
        player.actions.size(ActionType.STRONG) == 0 && !player.overlays.hasWindow()

    /**
     * Consumes a source readiness flag and selects the general event once. Failed selection or an
     * unavailable spawn tile does not grant another roll. Activity dispatchers supply their own pool.
     */
    fun offerGeneral(player: Player): Boolean {
        return offer(player) { generalKind { Random.nextInt(it) } }
    }

    /**
     * Offers the general source pool before a valid production attempt consumes its ingredients.
     * Callers check levels and tools first and invoke this only on initial submission, not each
     * Make-X cycle. Missing supplies preserve readiness for the next eligible interaction.
     */
    fun offerProduction(player: Player, ingredients: List<Item>): Boolean =
        player.inventory.containsAll(ingredients) && offerGeneral(player)

    /**
     * Offers an encounter at a native skill boundary, independently of success rolls and XP changes.
     * A successful start lets the caller stop its attempt before consuming tools, bait or supplies.
     * Bone burial instead calls after its normal item consumption and experience award.
     */
    fun offerActivity(player: Player, activity: Activity): Boolean =
        offerActivity(player, activity) { Random.nextInt(it) }

    /**
     * Resolves one activity-specific slot or the separate six-way general roll after readiness
     * is consumed. Woodcutting and Prayer share this dispatch with the remaining native skills;
     * missing hazards keep their original slots without granting a replacement selection.
     */
    internal fun offerActivity(player: Player, activity: Activity, random: (Int) -> Int): Boolean = offerOutcome(player) {
        val slot = random(6 + activity.specialSlots)
        if (slot >= activity.specialSlots) {
            generalKind(random)?.let { startEncounter(player, it) } ?: false
        } else when (activity) {
            Activity.MINING -> slot == 2 && startGuardian(player, SkillGuardianRandomEvent.Kind.ROCK_GOLEM)
            Activity.MINING_WITHOUT_GAS -> slot == 1 && startGuardian(player, SkillGuardianRandomEvent.Kind.ROCK_GOLEM)
            Activity.WOODCUTTING -> slot == 0 && startGuardian(player, SkillGuardianRandomEvent.Kind.TREE_SPIRIT)
            Activity.THIEVING -> startGuardian(player, SkillGuardianRandomEvent.Kind.WATCHMAN)
            Activity.THIEVING_CHEST -> slot == 1 && startGuardian(player, SkillGuardianRandomEvent.Kind.WATCHMAN)
            Activity.PRAYER -> startGuardian(player,
                if (slot == 0) SkillGuardianRandomEvent.Kind.ZOMBIE else SkillGuardianRandomEvent.Kind.SHADE)
            else -> false
        }
    }

    /**
     * Offers woodcutting's three source hazard slots with the live tree and current tool. Ents
     * and lost heads release readiness once selected, even if the tree has no mapped Ent form
     * or no safe landing tile exists; neither outcome is rerolled into a different encounter.
     */
    fun offerWoodcutting(player: Player, tree: GameObject, axe: Axe): Boolean =
        offerWoodcutting(player, tree, axe) { Random.nextInt(it) }

    /**
     * Retains Lost City's independent general roll after the nine-way woodcutting selection.
     */
    internal fun offerWoodcutting(player: Player, tree: GameObject, axe: Axe, random: (Int) -> Int): Boolean =
        offerOutcome(player) {
            when (random(9)) {
                0 -> startGuardian(player, SkillGuardianRandomEvent.Kind.TREE_SPIRIT)
                1 -> WoodcuttingRandomEvents.startEnt(player, tree)
                2 -> WoodcuttingRandomEvents.loseHead(player, axe)
                else -> generalKind(random)?.let { startEncounter(player, it) } ?: false
            }
        }

    /**
     * Resolves mining's contextual tool and rock hazards without losing their native selection slots.
     * The source gas parameter is available only on the original copper-through-gem rock definitions.
     */
    fun offerMining(player: Player, rock: GameObject, pickaxe: Pickaxe): Boolean =
        offerMining(player, rock, pickaxe) { Random.nextInt(it) }

    /**
     * Keeps the source's independent general roll after the contextual mining pool.
     */
    internal fun offerMining(player: Player, rock: GameObject, pickaxe: Pickaxe, random: (Int) -> Int): Boolean = offerOutcome(player) {
        val gas = rock.id in MiningRandomEvents.GAS_ROCKS
        val special = if (gas) 3 else 2
        val slot = random(6 + special)
        when {
            slot >= special -> generalKind(random)?.let { startEncounter(player, it) } ?: false
            slot == 0 -> MiningRandomEvents.loseHead(player, pickaxe)
            slot == special - 1 -> startGuardian(player, SkillGuardianRandomEvent.Kind.ROCK_GOLEM)
            else -> MiningRandomEvents.startGas(player, rock)
        }
    }

    /**
     * Trap-search selection retains its contextual chest for the source poison-gas outcome.
     * The steel-arrowtip locked chest has a separate native procedure and does not call this dispatcher.
     */
    fun offerChest(player: Player, chest: GameObject, type: ThievingChest): Boolean = offerOutcome(player) {
        when (Random.nextInt(8)) {
            0 -> ChestGasRandomEvent.start(player, chest, type)
            1 -> startGuardian(player, SkillGuardianRandomEvent.Kind.WATCHMAN)
            else -> generalKind { Random.nextInt(it) }?.let { startEncounter(player, it) } ?: false
        }
    }

    /**
     * Offers the source fishing pool with its live spot. A whirlpool transforms that shared NPC,
     * rather than owning a personal visitor slot. River trolls use their owner-bound combat lifecycle;
     * Big Fish transforms that spot and knocks the actual selected tool onto nearby ground.
     * Existing whirlpools do not consume another readiness flag when a player clicks them again.
     */
    fun offerFishing(player: Player, npc: Npc, spot: FishingSpot): Boolean =
        offerFishing(player, npc, spot) { Random.nextInt(it) }

    /**
     * Retains the chosen option's actual tool, including two different tools on the same fishing spot.
     */
    fun offerFishing(player: Player, npc: Npc, spot: FishingSpot, tool: Tool): Boolean =
        offerFishing(player, npc, spot, tool) { Random.nextInt(it) }

    /**
     * Resolves one fishing outcome after shared eligibility, preserving both source random rolls.
     * Unavailable and unimplemented outcomes consume readiness without a replacement roll.
     */
    internal fun offerFishing(player: Player, npc: Npc, spot: FishingSpot, random: (Int) -> Int): Boolean =
        offerFishing(player, npc, spot, spot.firstOption, random)

    /**
     * Resolves the contextual tool through the source's three fishing hazard slots.
     */
    internal fun offerFishing(player: Player, npc: Npc, spot: FishingSpot, tool: Tool?, random: (Int) -> Int): Boolean {
        if (npc.state != EntityState.ACTIVE || npc.id !in spot.npcs || spot.whirlpoolId == null) return false
        return offerOutcome(player) {
            when (random(9)) {
                0 -> tool != null && FishingSpotHandler.startBigFish(player, npc, spot, tool)
                1 -> startRiverTroll(player)
                2 -> FishingSpotHandler.startWhirlpool(player, npc, spot)
                else -> {
                    generalKind(random)?.let { startEncounter(player, it) } ?: false
                }
            }
        }
    }

    /**
     * Keeps the source's independent general roll consistent across timer and skill triggers.
     */
    internal fun generalKind(random: (Int) -> Int): Kind? =
        if (random(6) == 4) null else enabledGeneralKinds[random(enabledGeneralKinds.size)]

    /**
     * Applies shared eligibility and consumes one readiness flag before selecting an outcome.
     * Native locks, modal windows and current encounters defer consumption to a later eligible trigger.
     */
    internal fun offer(player: Player, select: () -> Kind?): Boolean {
        return offerOutcome(player) { select()?.let { startEncounter(player, it) } ?: false }
    }

    /**
     * Shares the readiness boundary between personal encounters and changes to world resources.
     */
    private fun offerOutcome(player: Player, select: () -> Boolean): Boolean {
        if (!allowed(player) || !canAct(player) || !player.randomEventClock.consume()) return false
        if (!Luna.settings().game().betaMode() && player.rights >= RIGHTS_ADMIN) return false
        return select()
    }

    /**
     * Starts the implemented encounter through the same eligibility and ownership path as natural rolls.
     * Administrators may use the command to inspect behavior without altering event probabilities.
     */
    fun startGenie(player: Player): Boolean = startEncounter(player, Kind.GENIE)

    /**
     * Creates an encounter with source NPC metadata and saves source-approved following types for login recovery.
     * Genie save identifiers remain unchanged as the catalogue grows.
     */
    fun startEncounter(player: Player, kind: Kind): Boolean {
        if (kind == Kind.EVIL_CHICKEN) return startGuardian(player, SkillGuardianRandomEvent.Kind.EVIL_CHICKEN)
        if (kind == Kind.CANDLELIGHT &&
            (!CandlelightRandomEvent.inRoom(player.position) || !CandlelightRandomEvent.available())) return false
        val npcId = if (kind == Kind.CERTERS) certerIds.random() else kind.npcId
        return spawnEncounter(player, npcId, kind.followsLogout) { npc ->
            when (kind) {
                Kind.SWARM -> SwarmRandomEvent(player, npc)
                Kind.STRANGE_PLANT -> StrangePlantRandomEvent(player, npc)
                Kind.CANDLELIGHT -> CandlelightRandomEvent(player, npc)
                Kind.SANDWICH_LADY, Kind.CAPN_HAND, Kind.RICK_TURPENTINE, Kind.DR_JEKYLL, Kind.CERTERS ->
                    LocalVisitorRandomEvent(player, npc, kind)
                else -> VisitorRandomEvent(player, npc, kind)
            }
        }
    }

    /**
     * Starts the source fishing attacker at the owner's current combat bracket. It is absent from
     * the general visitor pool and never creates a saved gift or following entitlement.
     */
    fun startRiverTroll(player: Player): Boolean =
        startGuardian(player, SkillGuardianRandomEvent.Kind.RIVER_TROLL)

    /**
     * Places a skill guardian from its current combat bracket. These attackers never save a
     * gift entitlement or follow a player across logout; shared ownership guards their combat.
     */
    fun startGuardian(player: Player, kind: SkillGuardianRandomEvent.Kind): Boolean =
        spawnEncounter(player, kind.npcId(player.combatLevel), false) { SkillGuardianRandomEvent(player, it, kind) }

    /**
     * Shares safe placement and exact encounter ownership between general visitors and skill attackers.
     */
    private fun spawnEncounter(player: Player, npcId: Int, followsLogout: Boolean,
                               create: (Npc) -> RandomEventEncounter): Boolean {
        if (!allowed(player) || !canAct(player)) return false
        val position = nearbySquare(player) ?: return false
        val npc = Npc(ctx, npcId, position).also { it.respawnTicks = -1 }
        if (!world.npcs.add(npc)) return false
        encounters.remove(player)?.let { previous ->
            if (previous.blocksNewEvents) previous.close()
            else lingering.getOrPut(player) { mutableListOf() }.add(previous)
        }
        val encounter = create(npc)
        encounters[player] = encounter
        player.pendingRandomEvent = if (followsLogout) encounter.resumeKey else ""
        logOutcome(encounter, "started")
        return true
    }

    /**
     * Finds an adjacent, unblocked tile with a traversable step to the owner, rather than spawning
     * through a wall. This is the one-tile line-of-walk search used by the general source dispatcher.
     */
    internal fun nearbySquare(player: Player): Position? = Direction.ALL_EXCEPT_NONE.shuffled().firstNotNullOfOrNull {
        val position = player.position.translate(1, it)
        if (!world.collisionManager.isBlocked(position, false) &&
            world.collisionManager.traversable(player.position, EntityType.NPC, it, false)) position else null
    }

    /**
     * Routes clicks by exact live NPC identity, so unrelated or finished visitors cannot pay out.
     */
    fun talk(player: Player, npc: Npc) {
        ownerOf(npc)?.talk(player)
    }

    /**
     * Resolves exact live NPC identity across current and lingering encounters, including combat hooks.
     */
    internal fun ownerOf(npc: Npc): RandomEventEncounter? =
        (encounters.values.asSequence() + lingering.values.asSequence().flatten()).firstOrNull { it.npc === npc }

    /**
     * Checks exact NPC ownership when a random event attack launches.
     */
    @JvmStatic
    fun isEncounterAttack(npc: Npc, player: Player): Boolean =
        encounters[player]?.npc === npc || lingering[player]?.any { it.npc === npc } == true

    /**
     * Confirms that an encounter still owns its NPC even after releasing its player's event slot.
     */
    internal fun owns(encounter: RandomEventEncounter): Boolean =
        encounters[encounter.player] === encounter || lingering[encounter.player]?.any { it === encounter } == true

    /**
     * Starts an owned hostile NPC using the source's NPC-combat takeover. Recent player-combat
     * ownership, cooldowns and queued impacts remain under the native combat rules.
     */
    internal fun beginHostile(encounter: RandomEventEncounter) {
        val combat = encounter.player.combat
        if (combat.lastCombatWith is Npc) combat.lastCombatWith = encounter.npc
        encounter.npc.combat.attack(encounter.player)
    }

    /**
     * Returns the current owned encounter for bot response and native identity checks.
     */
    fun encounter(player: Player): RandomEventEncounter? = encounters[player]

    /**
     * Clears a satisfied entitlement before inventory or dialogue callbacks can run again.
     */
    internal fun answered(encounter: RandomEventEncounter) {
        if (encounters[encounter.player] === encounter) encounter.player.pendingRandomEvent = ""
    }

    /**
     * Keeps starts and confirmed outcomes visible in the same bot activity log.
     */
    internal fun logOutcome(encounter: RandomEventEncounter, outcome: String) {
        (encounter.player as? Bot)?.log("Random event ${encounter.resumeKey}: $outcome.")
    }

    /**
     * Advances live encounters and the general soft timer. The engine poll is world-aligned; the
     * general timer starts at login and can leave readiness queued while an event or interface blocks it.
     */
    fun tick(player: Player) {
        val clock = player.randomEventClock
        if (world.currentTick % GENERAL_TIMER == 0L) clock.poll()
        val encounter = encounters[player]
        if (encounter != null && (!player.isAlive || !areaAllowed(player.position) || !encounter.tick())) {
            encounters.remove(player)
            player.pendingRandomEvent = ""
            encounter.close()
        }
        lingering[player]?.let { retired ->
            retired.removeAll { previous ->
                if (!player.isAlive || !areaAllowed(player.position) || !previous.tick()) {
                    previous.close()
                    true
                } else false
            }
            if (retired.isEmpty()) lingering.remove(player)
        }
        if (player.generalEventTicks < GENERAL_TIMER) player.generalEventTicks++
        if (player.generalEventTicks >= GENERAL_TIMER && canAct(player)) {
            player.generalEventTicks = 0
            offerGeneral(player)
        }
        clock.observe(player.position.x, player.position.y, player.isPendingPlacement)
    }

    /**
     * Resets runtime readiness and restores only source-approved following encounters after login.
     * A blocked restoration remains queued until the player can accept a soft trigger.
     */
    fun login(player: Player) {
        WoodcuttingRandomEvents.login(player)
        player.randomEventClock.consume()
        player.generalEventTicks = 0
        val pending = Kind.entries.firstOrNull { it.followsLogout && it.name == player.pendingRandomEvent }
        if (pending == null || pending == Kind.CANDLELIGHT && !CandlelightRandomEvent.inRoom(player.position)) {
            player.pendingRandomEvent = ""
        }
    }

    /**
     * Retries a saved encounter without another random roll. Death clears the saved entitlement.
     */
    fun restore(player: Player) {
        if (!player.isAlive) player.pendingRandomEvent = ""
        val kind = Kind.entries.firstOrNull { it.followsLogout && it.name == player.pendingRandomEvent }
        if (kind != null && player !in encounters) startEncounter(player, kind)
    }

    /**
     * Detaches world resources on logout; an unanswered following encounter remains saved.
     */
    fun logout(player: Player) {
        encounters.remove(player)?.close()
        lingering.remove(player)?.forEach { it.close() }
    }
}
