package io.luna.game.model.mob.bot.brain;

import api.bot.script.BotScript;
import api.bot.script.ReflexBotScript;
import api.bot.action.BotCombatActionHandler;
import api.bot.action.BotRoadDanger;
import api.bot.boss.BossOutingDefence;
import api.bot.social.BotWildernessLures;
import engine.bot.speech.BotReactions;
import game.bot.scripts.LogoutBotScript;
import game.bot.scripts.WildernessScavengeBotScript;
import game.bot.scripts.combat.CombatBotScript;
import game.bot.scripts.combat.CombatBotScript.InitialState;
import game.bot.scripts.combat.PkBotScript;
import game.bot.scripts.combat.WildernessDefence;
import game.bot.scripts.skills.TeleOtherBotScript;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.block.PlayerAppearance;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.controller.PlayerController;
import io.luna.game.model.mob.dialogue.NpcDialogue;
import io.luna.game.model.mob.dialogue.PlayerDialogue;
import io.luna.game.model.mob.dialogue.TextDialogue;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Controls automatic low-level reactions for a {@link Bot}.
 * <p>
 * This is the bot's reflex layer. It handles immediate behaviour that should run before the normal {@link BotBrain}
 * decision cycle, such as continuing dialogue, completing character design, starting combat response scripts, or running
 * registered {@link ReflexBotScript} instances.
 * <p>
 * If a reflex triggers, {@link #process(Bot)} returns {@code false}. This tells the brain to skip its normal decision
 * cycle for the current tick so the reflex action can take priority.
 *
 * @author lare96
 */
public final class BotReflex {

    /**
     * The registered custom reflex scripts for this bot.
     * <p>
     * Reflex scripts are checked in insertion order. The first script whose {@link ReflexBotScript#shouldReact()} method
     * returns {@code true} becomes the active reflex.
     */
    private final List<ReflexBotScript> reflexes = new ArrayList<>();

    /**
     * The reflex script currently running, or {@code null} if no custom reflex is active.
     */
    private ReflexBotScript activeReflex;

    /**
     * Whether automatic combat responses are disabled.
     * <p>
     * When enabled, combat scripts or other high-level scripts are responsible for deciding how the bot responds to
     * combat instead of this reflex controller.
     */
    private boolean disableCombatReflex;

    /**
     * Whether the combat reflex is disabled for a walk between places. A monster that attacks the bot then is fought
     * off or run past without leaving the walk (see {@link BotRoadDanger#fightsOnRoad}).
     */
    private boolean travelling;

    /**
     * Overlapping web walks share the first walk's suppression until all have finished.
     */
    private int webWalks;
    private boolean combatReflexBeforeWebWalk;
    private boolean travellingBeforeWebWalk;

    /**
     * The attackers already weighed on the current walk, keyed by NPC instance and spawn count.
     */
    private final Map<Npc, Integer> roadAttackers = new IdentityHashMap<>();

    /**
     * Whether a running interaction owns dialogue continuation instead of the automatic reflex.
     */
    private boolean disableDialogueReflex;

    /**
     * Processes this bot's reflex layer for one tick.
     * <p>
     * Active custom reflex scripts take priority. If one is already running, all other reflex checks are skipped until it
     * finishes. If no custom reflex is active, registered reflex scripts are checked first, followed by built-in reflexes
     * for character design, dialogue continuation, and combat response.
     * A logout script at the head of the stack cancels the active reflex and bypasses other reactions so the native
     * logout checks can run.
     *
     * @param bot The bot being processed.
     *
     * @return {@code true} if no reflex triggered and normal brain logic may continue, or {@code false} if reflex logic
     * took over this tick.
     */
    public boolean process(Bot bot) {
        if (bot.getScriptStack().current() instanceof LogoutBotScript) {
            stop();
            return true;
        }
        BotCombatActionHandler.observePvpMovement(bot);
        bot.getScriptStack().findActive(WildernessScavengeBotScript.class)
                .ifPresent(script -> script.observe(System.currentTimeMillis()));
        if (activeReflex != null) {
            if (activeReflex.isRunning()) {
                // Reflex script is still running; skip all other processing.
                return false;
            }
            // No longer running; reset active script.
            activeReflex.stop();
            activeReflex = null;
        } else {
            for (ReflexBotScript script : reflexes) {
                if (script.shouldReact()) {
                    // Reflex script was triggered, start it.
                    if ((!travelling && !BotCombatActionHandler.isRuneRunner(bot)) || !script.getKeepsWalking()) {
                        bot.getScriptStack().pause();
                    }
                    activeReflex = script;
                    activeReflex.start();
                    return false;
                }
            }
        }

        if (!bot.isEventBot() && TeleOtherBotScript.respond(bot)) {
            return false;
        }

        // Handle automatic character design if the interface is open.
        if (bot.getOverlays().has(PlayerAppearance.DesignPlayerInterface.class)) {
            bot.getOutput().sendCharacterDesignSelection();
            bot.log("Reflex [select appearance] triggered.");
            return false;
        }

        // Automatically progress dialogue interfaces.
        if (!disableDialogueReflex && (bot.getOverlays().has(NpcDialogue.class) ||
                bot.getOverlays().has(PlayerDialogue.class) || bot.getOverlays().has(TextDialogue.class))) {
            bot.getOutput().sendContinueDialogue();
            bot.log("Reflex [continue dialogue] triggered.");
            return false;
        }

        if (!bot.isEventBot() && (BossOutingDefence.respond(bot) || BotWildernessLures.defendFoiledLure(bot))) {
            return false;
        }

        if (!bot.isEventBot() && BotCombatActionHandler.respondToWitnessedPvp(bot)) {
            return false;
        }

        if (bot.getCombat().inCombat() && BotCombatActionHandler.isRuneRunner(bot)) {
            bot.getCombat().setAutoRetaliateTarget(null);
            if (!bot.getWalking().isEmpty()) {
                BotRoadDanger.INSTANCE.runOn(bot);
            }
            return true;
        }

        // Automatically respond to combat if we aren't already. A player attacking the bot in the Wilderness is
        // answered even while a walk or a training script has the reflex off.
        Player pker = bot.isEventBot() ? null : WildernessDefence.attackingPlayer(bot);

        // A monster attacking a bot on a walk is fought off, or run past without stopping.
        if (pker == null && bot.getCombat().inCombat() && managesRoadTravel(bot)) {
            if (!BotScript.ActionSafety.COMBAT.allows(bot) || bot.getOverlays().hasWindow()) {
                return true;
            }
            Mob opponent = bot.getActionHandler().getCombat().opponent();
            if (opponent instanceof Npc npc) {
                int life = npc.getSpawnCount();
                Integer previous = roadAttackers.put(npc, life);
                if (previous == null || previous != life) {
                    BotReactions.INSTANCE.reactToThreat(bot, npc);
                    if (BotRoadDanger.INSTANCE.fightsOnRoad(bot, npc)) {
                        bot.getScriptStack().pushHead(new CombatBotScript(bot, npc, InitialState.ATTACK, null));
                        bot.log("Reflex [fighting off a monster on the road] triggered.");
                        return false;
                    }
                }
                BotRoadDanger.INSTANCE.runOn(bot);
            }
            return true;
        }
        if (!bot.isEventBot() && (!disableCombatReflex || pker != null) && bot.getCombat().inCombat() &&
                !(bot.getScriptStack().current() instanceof CombatBotScript)) {
            if (bot.getScriptStack().current() != null && !bot.getScriptStack().current().getAllowsCombatResponse()) {
                // Activities such as scavenging and Abyss trips own escape without creating an attacking child.
                return true;
            }
            PkBotScript pkSession = bot.getScriptStack().findActive(PkBotScript.class).orElse(null);
            if (pkSession != null && bot.getScriptStack().current() == pkSession && pkSession.isRestocking()) {
                return true;
            }
            Mob focus = bot.getCombat().getTarget();
            if (focus == null || !focus.isAlive()) {
                focus = bot.getActionHandler().getCombat().opponent();
            }
            // A player who attacks a bot in the Wilderness is answered first, even when it was fighting a monster.
            if (pker != null) {
                focus = pker;
            }
            if (focus != null) {
                if (focus instanceof Npc && pkSession != null && bot.getScriptStack().current() == pkSession) {
                    pkSession.avoidNpcCombat((Npc) focus);
                    return true;
                }
                InitialState response = pker != null ? WildernessDefence.respond(bot, pker) :
                        bot.getEmotions().getCombatResponse(focus);
                BotReactions.INSTANCE.reactToThreat(bot, focus);
                PkBotScript session = pker != null ? WildernessDefence.defenceSession(pkSession, pker) :
                        focus instanceof Player ? pkSession : null;
                bot.getScriptStack().pushHead(new CombatBotScript(bot, focus, response, session));
                bot.log("Reflex [responding to combat] triggered.");
                return false;
            }
        }

        // No reflexes triggered; continue brain logic.
        return true;
    }

    /**
     * Determines if a bot on a walk answers a monster's attack. Activities that own their escape, PK sessions, and
     * minigames and instances keep their own rules.
     *
     * @param bot The bot.
     * @return {@code true} if it answers.
     */
    public boolean managesRoadTravel(Bot bot) {
        BotScript current = bot.getScriptStack().current();
        return travelling && disableCombatReflex && !bot.isEventBot() && current != null &&
                current.getAllowsCombatResponse() && !(current instanceof CombatBotScript) &&
                !bot.getScriptStack().containsActive(PkBotScript.class) &&
                bot.getControllers().getPrimary().getClass() == PlayerController.class && bot.getDynamicMap() == null;
    }

    /**
     * Registers a custom reflex script.
     * <p>
     * Registered reflex scripts are processed in the order they were added. The first script that wants to react becomes
     * the active reflex and blocks normal brain logic until it finishes.
     *
     * @param script The reflex script to register.
     */
    public void add(ReflexBotScript script) {
        reflexes.add(script);
    }

    /**
     * Cancels the active custom reflex, including an action suspended inside its execution cycle.
     * Clears ownership before cancellation so queued continuations cannot act after logout.
     */
    public void stop() {
        ReflexBotScript current = activeReflex;
        activeReflex = null;
        if (current != null) {
            current.stop();
        }
    }

    /**
     * @return {@code true} if automatic combat reflexes are disabled.
     */
    public boolean isDisableCombatReflex() {
        return disableCombatReflex;
    }

    /**
     * Sets whether this bot should skip automatic combat reflexes.
     *
     * @param disableCombatReflex {@code true} to let scripts handle combat response themselves.
     */
    public void setDisableCombatReflex(boolean disableCombatReflex) {
        this.disableCombatReflex = disableCombatReflex;
    }

    /**
     * @return {@code true} if the combat reflex is disabled for a walk between places.
     */
    public boolean isTravelling() {
        return travelling;
    }

    /**
     * Sets whether the combat reflex is disabled for a walk between places, which answers monsters itself.
     *
     * @param travelling {@code true} while the walker holds the combat reflex.
     */
    public void setTravelling(boolean travelling) {
        this.travelling = travelling;
        if (!travelling) roadAttackers.clear();
    }

    /**
     * Holds the suppression for a web walk on the game thread.
     */
    public void beginWebWalk() {
        if (webWalks++ == 0) {
            combatReflexBeforeWebWalk = disableCombatReflex;
            travellingBeforeWebWalk = travelling;
            setDisableCombatReflex(true);
            setTravelling(!combatReflexBeforeWebWalk || travellingBeforeWebWalk);
        }
    }

    /**
     * Releases a web walk's suppression on the game thread.
     */
    public void endWebWalk() {
        if (--webWalks == 0) {
            setDisableCombatReflex(combatReflexBeforeWebWalk);
            setTravelling(travellingBeforeWebWalk);
        }
    }

    /**
     * @return Whether an interaction currently owns dialogue continuation.
     */
    public boolean isDisableDialogueReflex() {
        return disableDialogueReflex;
    }

    /**
     * Temporarily delegates dialogue continuation to an interaction that validates its own pages.
     * Callers must restore the previous setting when the interaction finishes or is cancelled.
     */
    public void setDisableDialogueReflex(boolean disableDialogueReflex) {
        this.disableDialogueReflex = disableDialogueReflex;
    }

    /**
     * @return The currently active reflex script, or {@code null} if none is active.
     */
    public ReflexBotScript getActiveReflex() {
        return activeReflex;
    }
}
