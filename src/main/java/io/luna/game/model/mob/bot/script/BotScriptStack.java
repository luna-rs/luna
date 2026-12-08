package io.luna.game.model.mob.bot.script;

import api.bot.script.BotScript;
import api.bot.script.ProfitGatheringGoal;
import api.bot.script.BotScriptData;
import api.bot.script.VoidBotScript;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.luna.game.model.mob.bot.Bot;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/**
 * Manages the script buffer that controls a bot's queued behavior.
 * <p>
 * The buffer is backed by a {@link Deque}. The head of the buffer represents the active or next-to-run script, while
 * the tail contains lower-priority scripts that should run later.
 * <p>
 * This class is responsible for:
 * <ul>
 *     <li>Starting, pausing, and removing scripts as they progress through their lifecycle.</li>
 *     <li>Supporting priority insertion through {@link #pushHead(BotScript)} and {@link #softPushHead(BotScript)}.</li>
 *     <li>Supporting normal queued insertion through {@link #pushTail(BotScript)}.</li>
 *     <li>Saving and restoring queued scripts through {@link BotScriptSnapshot}s.</li>
 * </ul>
 *
 * <h3>Lifecycle</h3>
 * <ul>
 *     <li>Scripts are inserted into the buffer with {@link #pushHead(BotScript)}, {@link #softPushHead(BotScript)},
 *     {@link #pushTail(BotScript)}, or {@link #push(BotScript)}.</li>
 *     <li>Each game tick, {@link #process()} checks the script at the head of the buffer.</li>
 *     <li>If the current script is idle or paused, it is started.</li>
 *     <li>If the current script is finished, it is removed and the next script becomes eligible to run.</li>
 * </ul>
 *
 * <h3>Persistence</h3>
 * <ul>
 *     <li>{@link #save()} serializes the buffer into ordered {@link BotScriptSnapshot}s.</li>
 *     <li>{@link #load(List)} restores the buffer from previously saved snapshots.</li>
 *     <li>Scripts without snapshot data are temporarily restored as {@link VoidBotScript}s and then removed to preserve
 *     ordering while loading.</li>
 * </ul>
 * <p>
 * This design allows bots to maintain script state across logouts, server restarts, and behavior interruptions.
 *
 * @author lare96
 */
public final class BotScriptStack {

    /**
     * The logger.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * The number of queued scripts required before this stack starts warning about excessive buffer growth.
     */
    private static final int SCRIPT_WARNING_THRESHOLD = 10;

    /**
     * The manager used to restore persisted bot scripts from saved snapshot data.
     */
    private final BotScriptManager scriptManager;

    /**
     * The bot that owns this script stack.
     */
    private final Bot bot;

    /**
     * The backing script buffer.
     * <p>
     * The first element is the currently active or next-to-run script. Scripts after the first element are pending
     * scripts that will run later.
     */
    private final Deque<BotScript> buffer = new ArrayDeque<>();

    /**
     * Whether this script stack has been shut down.
     * <p>
     * Once shutdown, {@link #process()} will stop processing scripts and report completion.
     */
    private final AtomicBoolean shutdown = new AtomicBoolean();

    /**
     * Creates a new script stack for a bot.
     *
     * @param bot The bot that owns this script stack.
     * @param scriptManager The manager used to restore persisted scripts.
     */
    public BotScriptStack(Bot bot, BotScriptManager scriptManager) {
        this.bot = bot;
        this.scriptManager = scriptManager;
    }

    /**
     * Restores this script buffer from saved script snapshots.
     * <p>
     * Snapshots are restored by their saved index so the original buffer order is preserved. Snapshots with a script
     * class of {@code "null"} represent dynamic or non-persistent scripts. These are temporarily restored as
     * {@link VoidBotScript}s to preserve ordering during load, then removed after all snapshots are processed.
     *
     * @param loadedBuffer The saved script snapshots to restore.
     */
    public void load(List<BotScriptSnapshot> loadedBuffer) {
        buffer.clear();
        BotScript[] loadedScripts = new BotScript[loadedBuffer.size()];
        for (BotScriptSnapshot snapshot : loadedBuffer) {
            String scriptClass = snapshot.getScriptClass();
            JsonElement scriptData = snapshot.getData();
            if (scriptData == null || scriptData.isJsonNull()) {
                // Dynamic script was here, temporarily hold a void script in its place.
                loadedScripts[snapshot.getIndex()] = new VoidBotScript(bot);
                continue;
            }
            try {
                JsonObject data = scriptData.getAsJsonObject();
                // These saved children gathered materials for production sessions that now source through trading.
                if (isRetiredProductionGathering(scriptClass, data)) {
                    continue;
                }
                BotScriptData dataClass =
                        (BotScriptData) Class.forName(snapshot.getScriptDataClass()).getConstructor().newInstance();
                dataClass.load(data);
                BotScript restored = scriptManager.loadScript(scriptClass, bot, dataClass);
                if (restored != null) {
                    restored.setTrainingGoal(snapshot.getTrainingGoal());
                    JsonObject savedProfit = data.getAsJsonObject("profit_gathering");
                    if (savedProfit != null) {
                        restored.setProfitGathering(ProfitGatheringGoal.load(savedProfit));
                    }
                }
                loadedScripts[snapshot.getIndex()] = restored;
            } catch (Exception e) {
                logger.error("Error loading persisted script [{}]", scriptClass, e);
            }
        }
        for (BotScript script : loadedScripts) {
            if (script != null) {
                buffer.addLast(script);
            }
        }
        buffer.removeIf(script -> script instanceof VoidBotScript); // Remove all void scripts after to maintain order.
    }

    private boolean isRetiredProductionGathering(String scriptClass, JsonObject data) {
        return data.has("production_supply") ||
                data.has("firemakingTarget") && data.get("firemakingTarget").getAsInt() > 0 ||
                data.has("herbloreContinuation") && data.get("herbloreContinuation").getAsBoolean() ||
                scriptClass.equals("game.bot.scripts.HarvestBotScript") && data.has("supplyDeadline") &&
                        data.get("supplyDeadline").getAsLong() > 0;
    }

    /**
     * Saves resumable scripts currently in the buffer.
     * <p>
     * Finished and terminated scripts are omitted even if the next processing tick has not removed them yet.
     * Running, paused, and pending scripts retain their relative order with consecutive saved indices.
     * Each retained script is serialized into a {@link BotScriptSnapshot}. If a script does not
     * provide snapshot data, a placeholder snapshot is written so the relative order of persistent scripts can still be
     * maintained during load.
     *
     * @return An ordered list of snapshots representing this script buffer.
     */
    public List<BotScriptSnapshot> save() {
        int index = 0;
        List<BotScriptSnapshot> snapshots = new ArrayList<>(buffer.size());
        for (BotScript script : buffer) {
            if (script.isFinished() || script.isTerminated()) {
                continue;
            }
            BotScriptData snapshot = script.snapshot();
            if (snapshot == null) {
                snapshots.add(new BotScriptSnapshot(index++, "null", "null", JsonNull.INSTANCE,
                        script.getTrainingGoal()));
                continue;
            }
            JsonObject data = new JsonObject();
            snapshot.save(data);
            if (script.getProfitGathering() != null) {
                script.getProfitGathering().observe(bot);
                data.add("profit_gathering", script.getProfitGathering().save());
            }
            snapshots.add(new BotScriptSnapshot(index++, script.getClass().getName(),
                    snapshot.getClass().getName(), data, script.getTrainingGoal()));
        }
        return snapshots;
    }

    /**
     * Shuts this stack down.
     * <p>
     * The current script is paused once, and future calls to {@link #process()} will return {@code true} without
     * starting or advancing any scripts.
     */
    public void shutdown() {
        if (shutdown.compareAndSet(false, true)) {
            pause();
        }
    }

    /**
     * Pauses the current script at the head of the buffer, if one exists.
     * <p>
     * The script remains in the buffer and may be restarted later by {@link #process()}.
     */
    public void pause() {
        BotScript script = buffer.peek();
        if (script != null) {
            script.pause();
        }
    }

    /**
     * Processes the script at the head of the buffer.
     * <p>
     * If the stack has been shut down, this method immediately returns {@code true}. Otherwise, the current script is
     * started if it is idle or paused. Finished scripts are removed from the head of the buffer so the next queued script
     * can run on a later tick.
     * <p>
     * This should be called once per game tick.
     *
     * @return {@code true} if the stack is shut down or empty, otherwise {@code false}.
     */
    public boolean process() {
        if (shutdown.get()) {
            return true;
        }
        BotScript current = buffer.peek();
        if (current != null) {
            if (current.trainingComplete()) {
                // Remove ownership before cancellation invokes script cleanup or queues follow-up work.
                buffer.removeFirst();
                current.stop();
                bot.getActions().interruptWeak();
                bot.getCombat().setTarget(null);
                bot.getNavigator().cancel();
                bot.getWalking().clear();
                return false;
            }
            if (current.isIdle() || current.isPaused()) {
                // Script is idle or paused, start it.
                current.start();
            }
            if (current.isFinished()) {
                // Script is done, remove it from memory.
                buffer.removeFirst();
            }
            return false;
        }
        return true;
    }

    /**
     * Pushes a script to the tail of the buffer.
     * <p>
     * This is a convenience alias for {@link #pushTail(BotScript)}.
     *
     * @param script The script to enqueue.
     */
    public void push(BotScript script) {
        pushTail(script);
    }

    /**
     * Removes a completed owner's script without dropping scripts from other activities.
     *
     * @param script The specific script the owner is ending.
     */
    public void discard(BotScript script) {
        if (buffer.remove(script)) {
            script.stop();
        }
    }

    /**
     * Pushes a new script to the head of the buffer and pauses the current script.
     * <p>
     * Use this for urgent scripts that should override the bot's current activity, such as emergency banking, fleeing,
     * or anti-PK behavior.
     *
     * @param script The high-priority script to run immediately.
     */
    public void pushHead(BotScript script) {
        if (bot.isConnectedPlayer() && !bot.isAutomationActive()) {
            return;
        }
        BotScript current = buffer.peek();
        if (current != null) {
            // Pause current script, but don't remove it. The stack will start it again later.
            current.pause();
            bot.log("Paused {" + current.getClass().getName() + "}.");
        }
        buffer.addFirst(script);
        bot.log("Pushed {" + script.getClass().getName() + "} to head of buffer.");
    }

    /**
     * Pushes a script directly behind the current script.
     * <p>
     * Unlike {@link #pushHead(BotScript)}, this does not pause the current script. The inserted script becomes the
     * next script to run after the current script finishes, giving it priority over scripts already waiting in the tail.
     * <p>
     * If the buffer is empty, the script is started immediately and inserted as the first script.
     * <p>
     * Use this for follow-up work that should happen soon but should not break the currently running activity.
     *
     * @param script The script to run after the current script.
     */
    public void softPushHead(BotScript script) {
        if (bot.isConnectedPlayer() && !bot.isAutomationActive()) {
            return;
        }
        String scriptName = script.getClass().getName();
        BotScript current = buffer.peek();
        if (current != null) {
            buffer.removeFirst();
            buffer.addFirst(script);
            buffer.addFirst(current);
            bot.log("Pushed {" + scriptName + "} directly after {" + current.getClass().getName() + "}.");
        } else {
            script.start();
            buffer.addFirst(script);
            bot.log("Pushed {" + scriptName + "} to head of buffer.");
        }
    }

    /**
     * Pushes a script to the tail of the buffer.
     * <p>
     * Tail scripts run only after all scripts before them have completed. This is the normal insertion method for
     * low-priority or long-term bot behavior.
     * <p>
     * A warning is logged if the buffer grows beyond {@link #SCRIPT_WARNING_THRESHOLD}, which may indicate scripts are
     * being added faster than they complete.
     *
     * @param script The script to enqueue at the tail.
     */
    public void pushTail(BotScript script) {
        if (bot.isConnectedPlayer() && !bot.isAutomationActive()) {
            return;
        }
        String scriptName = script.getClass().getName();
        if (buffer.size() >= SCRIPT_WARNING_THRESHOLD) {
            logger.warn("Excessive amount of scripts in buffer bot={}, script={}.", bot, scriptName);
            bot.log("Excessive amount of scripts in buffer.");
        }
        buffer.add(script);
        bot.log("Pushed {" + scriptName + "} to tail of buffer.");
    }

    /**
     * Pushes a script to the tail of the buffer if the buffer has not reached the specified maximum size.
     * <p>
     * If the buffer already contains {@code maximumSize} scripts or more, the script is not added.
     *
     * @param script The script to enqueue at the tail.
     * @param maximumSize The maximum number of scripts allowed in the buffer before rejecting the script.
     */
    public void pushTail(BotScript script, int maximumSize) {
        if (buffer.size() < maximumSize) {
            pushTail(script);
        }
    }

    /**
     * Returns the current script at the head of the buffer.
     *
     * @return The current script, or {@code null} if the buffer is empty.
     */
    public BotScript current() {
        return buffer.peek();
    }

    /**
     * Copies the current and queued scripts in execution order without serializing their state.
     *
     * @return An immutable snapshot of the script buffer. Must be called on the game thread.
     */
    public List<BotScript> getScripts() {
        return List.copyOf(buffer);
    }

    /**
     * Finds an active or paused script of the supplied type anywhere in this stack.
     * A paused parent still owns its session while a child runs. Idle queued work and completed or terminated
     * scripts do not describe the bot's current activity. Call on the game thread, as with other stack operations.
     *
     * @param type The script type to inspect.
     * @return Whether a running or paused script matches the type.
     */
    public boolean containsActive(Class<? extends BotScript> type) {
        return findActive(type).isPresent();
    }

    /**
     * Returns the first running or paused owner of the supplied type, including parents beneath a child script.
     * Queued, completed and terminated scripts cannot claim ownership of a new reflex or interaction.
     *
     * @param type The script type to inspect on the game thread.
     * @return The nearest active matching script, if present.
     */
    public <T extends BotScript> Optional<T> findActive(Class<T> type) {
        return buffer.stream().filter(type::isInstance).filter(script -> !script.isTerminated() &&
                !script.isFinished() && (script.isRunning() || script.isPaused())).map(type::cast).findFirst();
    }

    /**
     * Finds the nearest running or paused owner matching a reusable predicate without copying the script buffer.
     * Idle queued work and finished or terminated scripts cannot claim activity ownership.
     *
     * @param predicate The activity rule to inspect on the game thread.
     * @return The nearest matching active owner, if present.
     */
    public Optional<BotScript> findActiveMatching(Predicate<BotScript> predicate) {
        for (BotScript script : buffer) {
            if (!script.isTerminated() && !script.isFinished() &&
                    (script.isRunning() || script.isPaused()) && predicate.test(script)) {
                return Optional.of(script);
            }
        }
        return Optional.empty();
    }

    /**
     * Cancels active and paused work and discards queued work without shutting the stack down.
     * Must run on the game thread.
     */
    public void stopAll() {
        List<BotScript> pending = List.copyOf(buffer);
        buffer.clear();
        pending.forEach(BotScript::stop);
    }

    /**
     * Removes and cancels the current script, including work that has not started yet.
     */
    public boolean stopCurrent() {
        BotScript current = buffer.pollFirst();
        if (current == null) {
            return false;
        }
        current.stop();
        return true;
    }

    /**
     * Clears queued scripts, preserving the currently running script.
     */
    public void clear() {
        BotScript current = buffer.peek();
        buffer.clear();
        if (current != null && current.isRunning()) {
            buffer.add(current);
        }
    }

    /**
     * Returns the number of scripts currently in the buffer.
     * <p>
     * This includes the active script at the head of the buffer and all pending scripts behind it.
     *
     * @return The number of scripts in the buffer.
     */
    public int size() {
        return buffer.size();
    }
}
