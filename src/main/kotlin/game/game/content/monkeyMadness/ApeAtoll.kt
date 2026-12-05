package game.content.monkeyMadness

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import com.google.common.collect.ImmutableSet
import engine.obj.LadderDestination
import game.content.monkeyMadness.MmTalk.gibberish
import game.content.monkeyMadness.MonkeyMadness as Mm
import game.item.greegree.Greegree
import game.obj.doors.DoorPassageAction
import game.obj.doors.DoorType
import game.player.Sound
import game.skill.Skills
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.EntityType
import io.luna.game.model.Locatable
import io.luna.game.model.Position
import io.luna.game.model.Region
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.ExactMovement
import io.luna.game.model.mob.block.Graphic
import engine.combat.status.hooks.PoisonStatusEffect
import io.luna.game.model.mob.controller.PlayerAreaListener
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.`object`.GameObject
import kotlin.random.Random

/**
 * How Ape Atoll treats a human on the quest: the monkeys who raise the alarm, the ninja guards they call, the
 * archers and gorillas who knock intruders out, and the jail they wake up in.
 *
 * A greegree disguise, or never having begun the quest, leaves a visitor alone.
 *
 * @author TheLining
 */
object ApeAtoll {
    const val JAIL_DOOR = 4799
    const val GNOME_CELL_DOOR = 4800
    private const val JAIL_DOOR_OPEN = 4801
    private const val SMOKE = 86
    private const val COLLAPSE = 836
    private const val PUNCH = 1402
    private const val FLY_BACK = 1379
    private const val GET_UP = 1389
    private const val LIE_DOWN = 1390
    private const val NINJA_DEATH = 1384
    private const val NINJA_BONES = 3180
    private const val STUFFED_MONKEY = 3169
    private const val POISONED_ARROW = 885
    private const val STEEL_SCIMITAR = 1325
    private val GORILLAS = setOf(Mm.TREFAJI, Mm.ABERAB, Mm.ELDER_GUARD_WEST, Mm.ELDER_GUARD_EAST)
    private val LONG_GRASS = 4812..4814

    private val patrolRoute = listOf(Position(2768, 2798), Position(2770, 2798), Position(2772, 2801),
        Position(2772, 2796), Position(2771, 2796), Position(2772, 2796), Position(2772, 2801), Position(2772, 2796),
        Position(2771, 2796), Position(2772, 2796), Position(2772, 2801), Position(2770, 2798), Position(2768, 2798))
    private val patrolRest = Position(2767, 2802)
    private val shortStops = setOf(Position(2768, 2798), Position(2770, 2798))

    /**
     * The world tick before which nobody calls the guards on this player again.
     */
    private var Player.guardsCalm by Attr.long()
    private var Player.guardsCalled by Attr.boolean()
    private var Player.captureEnds by Attr.long()

    /**
     * The guards called out so far, with whom they are after.
     */
    private val hunters = HashMap<Npc, Player>()
    private val punchReady = HashMap<Npc, Long>()
    private val karamReady = HashMap<Npc, Long>()
    private val actors = HashMap<Int, Npc>()
    private var sleeperUp = false

    /**
     * A jail guard's place on the round. [RESTING] waits in the corner for the other to finish.
     *
     * @author TheLining
     */
    private class Round(var index: Int, var since: Long = 0)

    private const val RESTING = 100
    private val rounds = hashMapOf(Mm.ABERAB to Round(0), Mm.TREFAJI to Round(RESTING))
    private var lastPatrol = -1L

    fun onSurface(position: Position) = position.x in 2688..2815 && position.y in 2688..2815

    fun underground(position: Position) = position.x in 2688..2815 && position.y in 9088..9215

    fun disguised(player: Player) = Greegree.disguises(player)

    /**
     * Whether the island's monkeys go for [player].
     */
    fun hunted(player: Player) = Mm.started(player) && player.isAlive && !disguised(player)

    private fun inJail(position: Position) = position.x in 2766..2776 && position.y in 2793..2802

    fun inOwnCell(position: Position) = position.x in 2770..2776 && position.y in 2793..2795

    private fun inLongGrass(player: Player) =
        player.world.objects.findAll(player.position).anyMatch { it.id in LONG_GRASS }

    /**
     * The one live [id] on the island, looked up once and kept while it stands.
     */
    private fun actor(id: Int): Npc? {
        actors[id]?.takeIf { it.state == EntityState.ACTIVE }?.let { return it }
        val found = world.npcs.firstOrNull { it != null && it.id == id && it.state == EntityState.ACTIVE } ?: return null
        actors[id] = found
        return found
    }

    /**
     * How a human ends up in the jail.
     *
     * @author TheLining
     */
    enum class Capture { ARROWS, BLOW, PUNCH }

    /**
     * Knocks [player] out and wakes them in the jail.
     */
    fun capture(player: Player, how: Capture) {
        if (!player.isAlive || Mm.unconscious.on(player) || player.isLocked) return
        Mm.unconscious.mark(player)
        player.captureEnds = world.currentTick + 30
        player.combat.reset()
        player.overlays.closeWindows()
        val cell = Position(2770 + Random.nextInt(7), 2793 + Random.nextInt(2))
        // A punch has already thrown them; an arrow or a blade drops them where they stand first.
        val fadeAt = if (how == Capture.PUNCH) 0 else 2
        val arriveAt = fadeAt + if (how == Capture.BLOW) 2 else 3
        val collapse = 0 to { it: Player -> it.animation(Animation(COLLAPSE)) }
        val steps = arrayListOf(
            fadeAt to { it: Player -> MmScenes.fade(it, MmScenes.FADE_OUT) },
            arriveAt to { it: Player ->
                it.move(cell)
                it.animation(Animation.CANCEL)
                it.combat.reset()
                if (Mm.jailCount[it] < 255) Mm.jailCount[it] = Mm.jailCount[it] + 1
                MmScenes.fade(it, MmScenes.FADE_IN)
                world.scheduleOnce(10) { _ -> jailed(it) }
            },
            arriveAt + 4 to { it: Player ->
                MmScenes.clearFade(it)
                when {
                    how == Capture.BLOW -> it.talk {
                        box(STEEL_SCIMITAR, "You are knocked unconscious by a blow to the head!")
                    }
                    how == Capture.ARROWS && Random.nextInt(10) == 0 -> {
                        if (!it.status.isAntiPoison()) it.status.add(PoisonStatusEffect(it, rand(10, 20)), true)
                        it.talk { box(POISONED_ARROW, "You have been hit by poisoned arrows and knocked out!") }
                    }
                }
            })
        if (fadeAt > 0) steps += collapse
        MmScenes.timeline(player, cell, *steps.toTypedArray())
    }

    /**
     * The imprisoned gnomes remark on the new arrival.
     */
    private fun jailed(player: Player) {
        Mm.unconscious.clear(player)
        if (!player.isAlive || !inJail(player.position) || player.overlays.has(DialogueInterface::class.java)) return
        val lumo = Mm.LUMO
        val bunkdo = Mm.BUNKDO
        val carado = Mm.CARADO
        val he = if (player.appearance.isMale) "he" else "she"
        val him = if (player.appearance.isMale) "him" else "her"
        when (Mm.jailCount[player]) {
            1 -> player.talk {
                npc(lumo, "Look, a newcomer. I'd be the first to welcome you to Ape Atoll, but I see the monkeys " +
                    "got there before me.")
            }
            5 -> player.talk { npc(lumo, "Wow. I swear that's five times we've seen $him now.") }
            10 -> player.talk {
                npc(lumo, "Oh my god, that's ten times $he's been through here.")
                npc(bunkdo, "And which god would that be, eh?")
                npc(lumo, "You know what I mean...")
            }
            15 -> player.talk {
                npc(bunkdo, "Fifteen times... wait, is it fifteen?")
                npc(carado, "Yup, it sure is.")
                npc(lumo, "I'm beginning to lose count.")
            }
            20 -> player.talk {
                npc(lumo, "Twenty times! A round of applause for this one!")
                npc(bunkdo, "Lumo, you're getting on my nerves. Think how they must feel.")
            }
            50 -> player.talk {
                npc(lumo, "Fifty times caught! I don't believe it!")
                npc(bunkdo, "Wahey, party hats all round!")
                npc(carado, "I was only joking...")
            }
            100 -> player.talk {
                npc(lumo, "A hundred times... it doesn't feel real any more.")
                npc(bunkdo, "I think $he deserves a prize.")
                npc(lumo, "You're right. I know just the thing.")
                npc(bunkdo, "No... not the...")
                npc(carado, "Monkey corpse stuffed with seaweed!?")
                mark { MmTalk.hand(it, STUFFED_MONKEY) }
                box(STUFFED_MONKEY, "Lumo throws you a seaweed stuffed monkey corpse.")
            }
            else -> banter(player, lumo, bunkdo, carado, he)
        }
    }

    private fun banter(player: Player, lumo: Int, bunkdo: Int, carado: Int, he: String) = player.talk {
        when (Random.nextInt(22)) {
            0 -> {
                npc(lumo, "Bunkdo?")
                npc(bunkdo, "Yeah?")
                npc(lumo, "Don't you ever tire of, you know, pacing about?")
                npc(bunkdo, "No. I happen to like standing bolt upright the whole time.")
                npc(lumo, "*sigh*")
            }
            1 -> {
                npc(lumo, "We are gnomes who never tire...")
                npc(carado, "And homes are what we most desire...")
                npc(bunkdo, "So if you choose with us to fight...")
                npc(bunkdo, "You very well just might...")
                npc(lumo, "End up with no bones at all!")
            }
            2 -> npc(lumo, "Hey lads, look who's here.")
            3 -> {
                npc(lumo, "Carado, are you thinking what I'm thinking?")
                npc(carado, "Only if it involves three tonnes of ice cream, a helium balloon and an inflatable " +
                    "pink gorilla.")
                npc(lumo, "... a 'no' would have done.")
            }
            4 -> npc(lumo, "... and that ends our tour of the Jail of the Future. Do make use of the facilities on " +
                "your way out.")
            5 -> {
                npc(lumo, "... and please stay lying down until the room has come to a complete stop.")
                npc(bunkdo, "Hey look, they've come round!")
            }
            6 -> npc(lumo, "And B - I - N - G - O. I win!")
            7 -> {
                npc(lumo, "You know, we could try breaking out ourselves.")
                npc(bunkdo, "No, don't be silly. We're here to be rescued, after all.")
            }
            8 -> {
                npc(lumo, "And another one... eats the dirt.")
                npc(carado, "The phrase is 'bites the dust', Lumo...")
            }
            9 -> npc(lumo, "Ouch. That must have hurt.")
            10 -> {
                npc(lumo, "... and the chicken turned to the farmer and said: 'It was an aspirin!'")
                npc(bunkdo, "That has to be the worst joke I have ever heard...")
            }
            11 -> {
                npc(lumo, "Darn you, Carado. You always get the big cells.")
                npc(carado, "That is so not true. What about that time in Draynor?")
                npc(lumo, "The Prince Ali business? We all shared a cell then.")
                npc(bunkdo, "And the time in Varrock?")
                npc(lumo, "Yeah yeah, all right.")
            }
            12 -> {
                npc(lumo, "You know, you really should try not to get caught.")
                npc(bunkdo, "I think $he knows that, Lumo...")
            }
            13 -> {
                npc(lumo, "... and that's how I saved Narnode from the fire-breathing gnome-eating " +
                    "lizard-dragon-king.")
                npc(bunkdo, "You know, that story gets harder to believe every time I hear it...")
            }
            14 -> {
                npc(lumo, "Bunkdo?")
                npc(bunkdo, "Yeah?")
                npc(lumo, "Do you ever look up at the stars at night and think how small all of this is?")
                npc(bunkdo, "Stars? You can look UP??")
                npc(carado, "And I thought 'night' was only a rumour...")
            }
            15 -> {
                npc(lumo, "Those cheerleaders down at the Gnomeball pitch...")
                npc(bunkdo, "Yeah, I know the ones you mean...")
                npc(lumo, "Mmmmm hmmmm.")
                npc(carado, "They're a bit short, ain't they?")
                npc(lumo, "Carado, they're gnomes!")
            }
            16 -> {
                npc(lumo, "Have we seen this one before?")
                npc(carado, "I'm not sure. I'm starting to lose track.")
            }
            17 -> {
                npc(lumo, "Bunkdo?")
                npc(bunkdo, "Yeah?")
                npc(lumo, "You know, I've noticed something.")
                npc(bunkdo, "What's that?")
                npc(lumo, "However many monkeys these people kill, there never seem to be any fewer of them...")
                npc(bunkdo, "That's just the Way of the World, Lumo.")
            }
            18 -> {
                npc(lumo, "Have you noticed how they all look the same?")
                npc(carado, "And they all seem to wear the same clothes...")
                npc(bunkdo, "Spooky.")
            }
            19 -> if (player.equipment.contains(1187)) {
                npc(lumo, "Wow. Somebody with a Dragon Square Shield. I win this game too!")
                npc(bunkdo, "Bah. I hate bingo.")
            } else npc(lumo, "Hey lads, look who's here.")
            20 -> if (player.appearance.isFemale) {
                npc(lumo, "${player.username}, ${player.username}, he's our man! If he can't do it, nobody can!")
                npc(bunkdo, "Er, Lumo, it's a she.")
            } else npc(lumo, "Ouch. That must have hurt.")
            else -> npc(lumo, "Look at that, Bunkdo. From here $he almost looks alive.")
        }
    }

    /**
     * Calls the ninja guards down on [player]. With [cooldown] the same alarm can't be raised again for a while.
     */
    fun summon(player: Player, cooldown: Boolean) {
        if (!hunted(player) || !onSurface(player.position)) return
        val now = world.currentTick
        if (cooldown) {
            if (player.guardsCalm > now) return
            player.guardsCalm = now + 50
        }
        val captain = guard(player, Mm.NINJA_CAPTAINS.random(), player.position, 0, 10) ?: return
        var escort = 0
        while (escort < 3 && Random.nextBoolean()) {
            guard(player, Mm.NINJA_GUARD, captain.position, 1, 1)
            escort++
        }
    }

    /**
     * Calls the guards after the witness has had time to raise the alarm.
     */
    fun alarm(player: Player, delay: Int = 6) {
        if (player.guardsCalled) return
        player.guardsCalled = true
        world.scheduleOnce(delay) {
            player.guardsCalled = false
            if (player.state == EntityState.ACTIVE) summon(player, false)
        }
    }

    /**
     * Whether an alarm on [player] is still fresh. When it isn't, this starts the quiet spell that follows one.
     */
    private fun alarmed(player: Player): Boolean {
        val now = world.currentTick
        if (player.guardsCalm > now) return true
        player.guardsCalm = now + 50
        return false
    }

    private fun guard(prey: Player, id: Int, around: Position, near: Int, far: Int): Npc? {
        val tile = (0 until 30).asSequence()
            .map { around.translate(Random.nextInt(-far, far + 1), Random.nextInt(-far, far + 1)) }
            .firstOrNull {
                it.computeLongestDistance(around) >= near && LadderDestination.canLand(it) &&
                    world.collisionManager.raycast(around, it)
            } ?: return null
        val npc = Npc(prey.context, id, tile)
        npc.respawnTicks = -1
        world.addNpc(npc)
        npc.graphic(Graphic(SMOKE, 50))
        prey.playSound(Sound.SMOKEPUFF)
        hunters[npc] = prey
        npc.combat.attack(prey)
        world.scheduleOnce(50) { vanish(npc, false) }
        return npc
    }

    private fun vanish(npc: Npc, smoke: Boolean) {
        val prey = hunters.remove(npc)
        karamReady.remove(npc)
        if (npc.state != EntityState.ACTIVE) return
        if (smoke) prey?.playSound(Sound.SMOKEPUFF)
        world.removeNpc(npc)
    }

    /**
     * A ninja guard's blow. A captain's always lays a human out; one of his guards manages it one time in ten.
     * Returns `true` when the blow should do no ordinary damage.
     */
    fun strike(npc: Npc, victim: Mob, captain: Boolean): Boolean {
        val player = victim as? Player ?: return false
        if (disguised(player) || Mm.unconscious.on(player)) {
            npc.graphic(Graphic(SMOKE, 50))
            world.scheduleOnce(1) { vanish(npc, true) }
            return true
        }
        if (!captain && Random.nextInt(10) != 0) return false
        capture(player, Capture.BLOW)
        return true
    }

    /**
     * A ravine archer's shot, which now and then is enough to drop a human.
     */
    fun ravineShot(victim: Mob) {
        val player = victim as? Player ?: return
        if (hunted(player) && !Mm.unconscious.on(player) && Random.nextInt(20) == 0) {
            world.scheduleOnce(2) { capture(player, Capture.ARROWS) }
        }
    }

    /**
     * One tick on the island for [player].
     */
    fun process(player: Player) {
        val now = world.currentTick
        if (lastPatrol != now) {
            lastPatrol = now
            patrol(now)
            karamHunts(now)
            MmBattle.tick(now)
        }
        MmSquad.owedScene(player)
        if (underground(player.position)) {
            MmSquad.tunnelling(player)
            // TODO Bots walk these tunnels blind, so the traps are left to real players until they can route round them.
            if (!player.isBot) ApeAtollCaves.process(player)
        }
        if (Mm.unconscious.on(player) && !player.isLocked && now > player.captureEnds) Mm.unconscious.clear(player)
        if (!onSurface(player.position)) return
        sleeper(player)
        if (disguised(player)) {
            if ((now + player.index) % 2 == 0L) standDown(player)
            return
        }
        if (!hunted(player) || Mm.unconscious.on(player) || player.isLocked) return
        gorillas(player, now)
        if ((now + player.index) % 2 == 0L) {
            aunt(player)
            dugopul(player)
        }
        if ((now + player.index) % 4 == 0L) archers(player)
    }

    /**
     * Archers who were shooting at a human lower their bows once it is a monkey they are looking at.
     */
    private fun standDown(player: Player) {
        for (archer in world.locator.findNpcs(player.position, 10) { it.id in Mm.ARCHERS && it.combat.target === player }) {
            archer.combat.reset()
        }
    }

    private fun archers(player: Player) {
        val hidden = inLongGrass(player)
        for (archer in world.locator.findNpcs(player.position, 8) { it.id in Mm.ARCHERS && it.isAlive }) {
            if (hidden) {
                if (archer.combat.target === player) archer.combat.reset()
            } else if (!archer.combat.inCombat() && world.collisionManager.raycast(archer.position, player.position)) {
                archer.combat.attack(player)
            }
        }
    }

    /**
     * Whether [guard] can land a punch: the player is on a tile touching the gorilla with nothing in between.
     */
    private fun punchable(player: Player, guard: Npc): Boolean {
        val reach = guard.size() - 1
        val nearest = Position(player.x.coerceIn(guard.position.x, guard.position.x + reach),
            player.y.coerceIn(guard.position.y, guard.position.y + reach), guard.position.z)
        return guard.position.z == player.position.z && nearest.computeLongestDistance(player.position) == 1 &&
            world.collisionManager.traversable(nearest, EntityType.PLAYER, Direction.between(nearest, player.position))
    }

    /**
     * The jail's guards and the elder guards swat away any human who comes within reach.
     */
    private fun gorillas(player: Player, now: Long) {
        val guard = world.locator.findNpcs(player.position, 3) { it.id in GORILLAS && punchable(player, it) }
            .firstOrNull() ?: return
        if ((punchReady[guard] ?: 0) > now) return
        punchReady[guard] = now + 4
        guard.face(player.position)
        guard.animation(Animation(PUNCH))
        player.playSound(Sound.GORILLA_BIGPUNCH)
        player.overlays.closeWindows()
        player.walking.clear()
        val east = guard.position.x + guard.size() - 1
        val north = guard.position.y + guard.size() - 1
        val stepX = if (player.x < guard.position.x) -1 else if (player.x > east) 1 else 0
        val stepY = if (player.y < guard.position.y) -1 else if (player.y > north) 1 else 0
        var landing = player.position
        for (distance in 1..7) {
            val next = landing.translate(stepX, stepY)
            if ((stepX == 0 && stepY == 0) || !LadderDestination.canLand(next) ||
                !world.collisionManager.raycast(landing, next)) break
            landing = next
        }
        val start = player.position
        player.animation(Animation(FLY_BACK))
        player.damage(player.health / 5)
        if (landing != start) {
            player.exactMove(ExactMovement(player.lastRegion, start, landing, 20, 40, Direction.between(landing, start)))
            player.move(landing)
        }
        world.scheduleOnce(1) { capture(player, Capture.PUNCH) }
    }

    private fun aunt(player: Player) {
        val aunt = actor(Mm.MONKEYS_AUNT) ?: return
        if (!player.position.isWithinDistance(aunt.position, 5)) return
        val house = { position: Position -> position.x in 2740..2746 && position.y in 2792..2798 }
        if (house(aunt.position) != house(player.position)) return
        val garden = aunt.position.x in 2733..2739 && aunt.position.y in 2792..2794
        if (garden && !(player.x in 2732..2739 && player.y in 2789..2796)) return
        if (alarmed(player)) return
        player.overlays.closeWindows()
        player.talk {
            if (Mm.wearsAmulet(player)) {
                npc(Mm.MONKEYS_AUNT, "How dare you come near my farmhouse! Guards! Guards! Remove this human!")
            } else gibberish(Mm.MONKEYS_AUNT)
        }
        alarm(player)
    }

    private fun dugopul(player: Player) {
        val dugopul = actor(Mm.DUGOPUL) ?: return
        if (dugopul.position.x in 2800..2804 && dugopul.position.y in 2758..2764) return
        if (!player.position.isWithinDistance(dugopul.position, 5) ||
            !world.collisionManager.raycast(dugopul.position, player.position)) return
        if (alarmed(player)) return
        player.overlays.closeWindows()
        player.talk {
            if (Mm.carries(player, Mm.AMULET)) npc(Mm.DUGOPUL, "Guards! I've found a human!")
            else gibberish(Mm.DUGOPUL)
        }
        alarm(player)
    }

    /**
     * The guard dozing in the eastern warehouse wakes for a human and settles again once they have gone.
     */
    private fun sleeper(player: Player) {
        val guard = actor(Mm.SLEEPING_MONKEY) ?: return
        val inside = player.x in 2762..2767 && player.y in 2767..2772 && player.position.z == 0
        if (inside && hunted(player)) {
            if (!sleeperUp) {
                sleeperUp = true
                guard.animation(Animation(GET_UP))
            }
            if (!alarmed(player)) {
                player.overlays.closeWindows()
                alarm(player, delay = 12)
            }
        } else if (sleeperUp && world.locator.findPlayers(Position(2764, 2769), 3) {
                hunted(it) && it.x in 2762..2767 && it.y in 2767..2772
            }.isEmpty()) {
            sleeperUp = false
            guard.animation(Animation(LIE_DOWN))
            player.playSound(Sound.SNORE)
        }
    }

    /**
     * Karam, unseen, cuts down the ninja guards near him. Their bones are left where they fall.
     */
    private fun karamHunts(now: Long) {
        if (hunters.isEmpty()) return
        for (guard in hunters.keys.toList()) {
            if (guard.state != EntityState.ACTIVE || !guard.isAlive) continue
            val karam = world.locator.findNpcs(guard.position, 10) { it.id == Mm.KARAM_HIDDEN }.firstOrNull() ?: continue
            if ((karamReady[karam] ?: 0) > now) continue
            karam.speak("!")
            if (karam.position.isWithinDistance(guard.position, 1)) {
                karamReady[karam] = now + 50
                val fell = guard.position
                guard.combat.reset()
                guard.animation(Animation(NINJA_DEATH))
                world.scheduleOnce(2) {
                    vanish(guard, false)
                    world.addItem(NINJA_BONES, 1, fell, null)
                }
            } else if (!karam.navigator.isActive) {
                karam.navigator.navigate(guard.position, false)
            }
        }
    }

    private fun pause(stop: Position, teleported: Boolean) = when {
        stop !in shortStops -> 6
        teleported -> 2
        else -> 0
    }

    /**
     * Trefaji and Aberab take turns walking the jail's round while the other waits in the corner.
     */
    private fun patrol(now: Long) {
        for ((id, round) in rounds) {
            val guard = actor(id) ?: continue
            if (round.index == RESTING) continue
            if (round.since == 0L) round.since = now
            if (round.index < patrolRoute.size) {
                val stop = patrolRoute[round.index]
                if (guard.position == stop) {
                    round.index++
                    round.since = now + pause(stop, false)
                } else if (now >= round.since + 6) {
                    guard.move(stop)
                    round.index++
                    round.since = now + pause(stop, true)
                }
            }
            if (now < round.since) continue
            if (round.index >= patrolRoute.size) {
                if (now >= round.since + 50) guard.move(patrolRest)
                else if (!guard.navigator.isActive && guard.position != patrolRest) {
                    guard.navigator.navigate(patrolRest, false)
                }
                val other = rounds.keys.first { it != id }
                val relief = actor(other)
                if (guard.position.x in 2764..2769 && guard.position.y in 2800..2804 && relief != null &&
                    relief.position.isWithinDistance(guard.position, 5)) {
                    rounds.getValue(other).apply {
                        index = 0
                        since = now
                    }
                    round.index = RESTING
                }
            } else if (!guard.navigator.isActive) {
                guard.navigator.navigate(patrolRoute[round.index], false)
            }
        }
    }

    /**
     * Picking the lock of the jail's cells. The gnomes' door never gives.
     */
    fun pickLock(player: Player, door: GameObject) {
        player.sendMessage("You attempt to pick the lock.")
        MmScenes.timeline(player, null, 2 to { it: Player ->
            if (door.id == GNOME_CELL_DOOR || !Skills.success(95, 295, it.skill(Skill.THIEVING).level)) {
                it.sendMessage("You fail to pick the lock.")
            } else {
                it.sendMessage("You manage to pick the lock.")
                it.skill(Skill.THIEVING).addExperience(1.5)
                it.playSound(Sound.LOCKED)
                world.scheduleOnce(1) { _ ->
                    val type = DoorType(JAIL_DOOR, JAIL_DOOR_OPEN, null, Sound.IRON_DOOR_OPEN, Sound.IRON_DOOR_CLOSE, 3)
                    it.submitAction(object : DoorPassageAction(it, door, type) {
                        override fun checkAccess(entering: Boolean) = true
                    })
                }
            }
        })
    }
}

/**
 * Runs the island's watch for every player on Ape Atoll or in the caves under it.
 *
 * @author TheLining
 */
object ApeAtollAreaListener : PlayerAreaListener() {
    override fun computeLocatables(): ImmutableSet<Locatable> = ImmutableSet.of(Region(42, 42), Region(43, 42),
        Region(42, 43), Region(43, 43), Region(42, 142), Region(43, 142), Region(42, 143), Region(43, 143))

    override fun enter(plr: Player) {}

    override fun exit(plr: Player) {}

    override fun process(plr: Player) = ApeAtoll.process(plr)
}
