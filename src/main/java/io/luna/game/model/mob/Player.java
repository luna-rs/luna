package io.luna.game.model.mob;

import com.google.common.base.MoreObjects;
import com.google.common.base.Stopwatch;
import engine.combat.prayer.QuickPrayers;
import engine.controllers.WildernessLocatableController;
import engine.player.sounds.PlayerHitSounds;
import game.content.bankPin.BankPinKt;
import game.player.Messages;
import game.player.Sound;
import io.luna.Luna;
import io.luna.LunaContext;
import io.luna.game.LogoutService;
import io.luna.game.TickTimer;
import io.luna.game.event.impl.DamageReceivedEvent;
import io.luna.game.event.impl.LoginEvent;
import io.luna.game.event.impl.LogoutEvent;
import io.luna.game.model.Entity;
import io.luna.game.model.EntityType;
import io.luna.game.model.Position;
import io.luna.game.model.chunk.ChunkUpdatableView;
import io.luna.game.model.item.Bank;
import io.luna.game.model.item.Equipment;
import io.luna.game.model.item.GroundItem;
import io.luna.game.model.item.Inventory;
import io.luna.game.model.item.Item;
import io.luna.game.model.mob.block.Chat;
import io.luna.game.model.mob.block.ExactMovement;
import io.luna.game.model.mob.block.Hit;
import io.luna.game.model.mob.block.LocalMobRepository;
import io.luna.game.model.mob.block.PlayerAppearance;
import io.luna.game.model.mob.block.PlayerModelAnimation;
import io.luna.game.model.mob.block.UpdateFlagSet.UpdateFlag;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.combat.state.CombatContext;
import io.luna.game.model.mob.combat.state.PlayerCombatContext;
import io.luna.game.model.mob.controller.ControllerManager;
import io.luna.game.model.mob.dialogue.DialogueQueue;
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder;
import io.luna.game.model.mob.overlay.AbstractOverlaySet;
import io.luna.game.model.mob.overlay.GameTabSet;
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex;
import io.luna.game.model.mob.overlay.OverlayType;
import io.luna.game.model.mob.overlay.WalkableInterface;
import io.luna.game.model.mob.varp.PersistentVarp;
import io.luna.game.model.mob.varp.PersistentVarpManager;
import io.luna.game.model.mob.varp.Varbit;
import io.luna.game.model.mob.varp.Varp;
import io.luna.game.model.path.GamePathfinder;
import io.luna.game.model.path.Pathfinders;
import io.luna.game.persistence.PersistenceService;
import io.luna.game.persistence.PlayerData;
import io.luna.net.LunaChannelFilter;
import io.luna.net.client.GameClient;
import io.luna.net.msg.GameMessageWriter;
import io.luna.net.msg.out.AssignmentMessageWriter;
import io.luna.net.msg.out.FriendsListStatusMessageWriter;
import io.luna.net.msg.out.GameChatboxMessageWriter;
import io.luna.net.msg.out.LogoutMessageWriter;
import io.luna.net.msg.out.RegionMessageWriter;
import io.luna.net.msg.out.SkillUpdateMessageWriter;
import io.luna.net.msg.out.DynamicMapMessageWriter;
import io.luna.game.model.map.DynamicMap;
import io.luna.net.msg.out.SoundMessageWriter;
import io.luna.net.msg.out.UpdateIgnoreListMessageWriter;
import io.luna.net.msg.out.UpdatePrivacyOptionMessageWriter;
import io.luna.net.msg.out.UpdateRunEnergyMessageWriter;
import io.luna.net.msg.out.UpdateWeightMessageWriter;
import io.luna.net.msg.out.VarpMessageWriter;
import io.luna.net.msg.out.WidgetTextMessageWriter;
import io.luna.util.RandomUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Represents a player-controlled mob (human client or {@link Bot}) within the game world.
 *
 * @author lare96
 */
public class Player extends Mob {

    /**
     * Asynchronous logger used for player-specific events and errors.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * The desktop client remembers recent private message IDs across logins.
     * Share the sequence across sessions and start at a random nonzero ID on server startup.
     */
    private static final AtomicInteger privateMessageIds =
            new AtomicInteger(ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE));

    /**
     * Repository of local mobs visible to this player for update processing.
     */
    private final LocalMobRepository localMobs = new LocalMobRepository(this);

    /**
     * The current overhead prayer icon.
     */
    private PrayerIcon prayerIcon = PrayerIcon.NONE;

    /**
     * The current skull icon.
     */
    private SkullIcon skullIcon = SkullIcon.NONE;

    /**
     * The current model animation set used by this player.
     */
    private PlayerModelAnimation model = PlayerModelAnimation.DEFAULT;

    /**
     * Whether this session renders an empty player model without changing equipment or transformations.
     */
    private transient boolean modelHidden;

    /**
     * Credentials backing this account (username, password, hash, username hash).
     */
    private final PlayerCredentials credentials;

    /**
     * Current appearance data for this player.
     */
    private final PlayerAppearance appearance = new PlayerAppearance();

    /**
     * The inventory container for this player.
     */
    private final Inventory inventory = new Inventory(this);

    /**
     * The equipment container for this player.
     */
    private final Equipment equipment = new Equipment(this);

    /**
     * The bank container for this player.
     */
    private final Bank bank = new Bank(this);

    /**
     * Active overlay (interface) set for this player.
     */
    private final AbstractOverlaySet overlays = new AbstractOverlaySet(this);

    /**
     * The game tab set (inventory, equipment, magic, etc.).
     */
    private final GameTabSet tabs = new GameTabSet(this);

    /**
     * Player privacy options (PM, trade, etc.).
     */
    private PlayerPrivacy privacyOptions = new PlayerPrivacy();

    /**
     * Current spellbook in use by this player.
     */
    private Spellbook spellbook = Spellbook.REGULAR;

    /**
     * The account rights for this player.
     */
    private PlayerRights rights = PlayerRights.PLAYER;

    /**
     * The active {@link GameClient} backing this player's session.
     */
    private volatile GameClient client;

    /**
     * The memory mode reported for this connection; it is not a saved character setting.
     */
    private boolean lowMemory;

    /**
     * Whether this session explicitly enabled developer collision bypass for the currently loaded region.
     */
    private transient boolean debugNoclipEnabled;

    /**
     * The last region position used for region-change detection.
     */
    private Position lastRegion;

    /**
     * The active private map, or null while the player is in the normal world.
     */
    private DynamicMap dynamicMap;

    /**
     * Whether the region changed this tick.
     */
    private boolean regionChanged;

    /**
     * The position chunk updates were last sent for, or {@code null} if none have been sent.
     */
    private Position lastViewPosition;

    /**
     * Whether the move in progress leaves this player's interfaces open.
     */
    private boolean keepWindowsOnMove;

    /**
     * The current dialogue queue, or {@code null} if none is active.
     */
    private DialogueQueue dialogues;

    /**
     * The friend list, stored as username hashes.
     */
    private final Set<Long> friends = new LinkedHashSet<>();

    /**
     * The ignore list, stored as username hashes.
     */
    private final Set<Long> ignores = new LinkedHashSet<>();

    /**
     * The context menu state (right-click options, custom actions).
     */
    private final PlayerContextMenu contextMenu = new PlayerContextMenu(this);

    /**
     * The stored password hash, prepared before a human account enters the world.
     */
    private String hashedPassword;

    /**
     * Epoch milliseconds of the last durable self-service password change, or zero.
     */
    private long lastPasswordChangeAt;

    /**
     * Invalidates password changes prepared for an older credential state. Game-thread only.
     */
    private long passwordRevision;

    /**
     * Timestamp when this player will be unbanned, or {@code null} if not banned.
     */
    private Instant unbanInstant;

    /**
     * Timestamp when this player will be unmuted, or {@code null} if not muted.
     */
    private Instant unmuteInstant;

    /**
     * SQL database primary key for this account, or {@code -1} if not yet assigned.
     */
    private int databaseId = -1;

    /**
     * Current run energy percentage (0–100).
     */
    private double runEnergy = 100.0;

    /**
     * Combined weight of {@link #inventory} and {@link #equipment}.
     */
    private double weight;

    /**
     * Timestamp when this account was first created.
     */
    private Instant createdAt = Instant.now();

    /**
     * Total time played (accumulated across logins). See {@link #getTimePlayed()} for details.
     */
    private Duration timePlayed = Duration.ZERO;

    /**
     * Controller manager for this player, handling region/area-specific behaviour.
     */
    private final ControllerManager controllers = new ControllerManager(this);

    /**
     * Manager for persistent varps attached to this player.
     */
    private final PersistentVarpManager varpManager = new PersistentVarpManager(this);

    /**
     * Area music, manual selections and persistent music unlocks.
     */
    private final PlayerMusic music = new PlayerMusic(this);

    /**
     * Cached client-side varp values, keyed by varp id. Used for efficient varbit packing.
     */
    private final Map<Integer, Integer> cachedVarps = new HashMap<>();

    /**
     * Stopwatch tracking how long this player has been online for the current session.
     */
    private final Stopwatch timeOnline = Stopwatch.createUnstarted();

    /**
     * Tracks the current period of client-reported inactivity. Accessed on the game thread.
     */
    private final TickTimer idleTimer = new TickTimer(world);

    /**
     * The combat context holding important combat data.
     */
    private final PlayerCombatContext combat = new PlayerCombatContext(this);

    /**
     * The aggression tolerance handler.
     */
    private final PlayerAggressionTolerance tolerance = new PlayerAggressionTolerance(this);

    /**
     * Creates a new {@link Player} for the given {@link PlayerCredentials}.
     *
     * @param context The global context instance.
     * @param credentials The credentials backing this account.
     */
    public Player(LunaContext context, PlayerCredentials credentials) {
        super(context, EntityType.PLAYER);
        this.credentials = credentials;
    }

    @Override
    public final boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj instanceof Player) {
            Player other = (Player) obj;
            return getUsernameHash() == other.getUsernameHash();
        }
        return false;
    }

    @Override
    public final int hashCode() {
        return 31 + Long.hashCode(getUsernameHash());
    }

    @Override
    public final int size() {
        return 1;
    }

    @Override
    public final int sizeX() {
        return 1;
    }

    @Override
    public final int sizeY() {
        return 1;
    }

    @Override
    public String toString() {
        return MoreObjects.toStringHelper(this).
                add("username", getUsername()).
                add("index", getIndex()).
                add("rights", rights).
                add("state", state).toString();
    }

    @Override
    protected void onActive() {
        controllers.checkPosition();
        pendingPlacement = true;
        flags.flag(UpdateFlag.APPEARANCE);
        queue(new AssignmentMessageWriter(true));
        timeOnline.start();
        plugins.post(new LoginEvent(this));
    }

    @Override
    protected void onInactive() {
        resetDebugNoclip();
        passwordRevision++;
        if (dynamicMap != null) dynamicMap.remove(this);
        pendingPlacement = true;
        localMobs.clearForLogout();
        actions.clear();
        navigator.cancel();
        combat.reset();
        overlays.closeWindows();
        plugins.post(new LogoutEvent(this));
    }

    @Override
    public void onMove(Position position) {
        if (!keepWindowsOnMove) {
            overlays.closeWindows();
        }
    }

    /**
     * Immediately moves this player to {@code position} like {@link #move(Position)}, but leaves their interfaces
     * open. Used when an open interface is showing the journey, so it keeps showing it while the new area loads.
     *
     * @param position The destination position.
     */
    public void moveKeepingWindows(Position position) {
        keepWindowsOnMove = true;
        try {
            move(position);
        } finally {
            keepWindowsOnMove = false;
        }
    }

    @Override
    public void reset() {
        regionChanged = false;
    }

    @Override
    public int getTotalHealth() {
        return skill(Skill.HITPOINTS).getStaticLevel();
    }

    @Override
    public void transform(int npcId) {
        transformId = npcId;
        flags.flag(UpdateFlag.APPEARANCE);
    }

    @Override
    public void resetTransform() {
        if (transformId > -1) {
            transformId = -1;
            flags.flag(UpdateFlag.APPEARANCE);
        }
    }

    @Override
    public int getCombatLevel() {
        return skills.getCombatLevel();
    }

    @Override
    public PlayerCombatContext getCombat() {
        return combat;
    }

    @Override
    public GamePathfinder<Position> getInteractionPf() {
        return Pathfinders.forPlayer(this);
    }

    @Override
    public void onHit(Hit hit) {
        PlayerHitSounds.INSTANCE.play(this, hit);
        engine.combat.prayer.CombatPrayerEffects.INSTANCE.receivedHit(this, hit);
        plugins.post(new DamageReceivedEvent(this, hit));
    }

    /**
     * Sends a save request for this player to the {@link PersistenceService}.
     *
     * @return A {@link CompletableFuture} that completes when the save has finished.
     */
    public CompletableFuture<Void> save() {
        return world.getPersistenceService().save(this);
    }

    /**
     * Prepares a {@link PlayerData} snapshot for this player, ready to be serialized by {@link LogoutService} or
     * other persistence workers.
     *
     * @return A new {@link PlayerData} instance describing the current state of this player.
     */
    public PlayerData createSaveData() {
        return new PlayerData(getUsername()).save(this);
    }

    /**
     * Loads the given {@link PlayerData} into this player.
     * <p>
     * If {@code data} is {@code null}, this is treated as a first-time login and the player is placed at the
     * configured starting position with default rights.
     * </p>
     *
     * @param data The data to load, or {@code null} for a new player.
     */
    public void loadData(PlayerData data) {
        if (data != null) {
            // Load saved data.
            data.load(this);
            if (getHealth() < 1) {
                // Death actions are not persisted. Recover interrupted deaths without replaying item loss,
                // since the save may already include the main death stage's inventory changes.
                skills.resetAll();
                setSkullIcon(SkullIcon.NONE);
                setPosition(Luna.settings().game().startingPosition());
            }
        } else {
            setPosition(Luna.settings().game().startingPosition().translate(RandomUtils.inclusive(1), RandomUtils.inclusive(1)));
            rights = PlayerRights.PLAYER;
        }
        if (!isBot()) {
            rights = PlayerRights.forLogin(getUsername(), data == null ? null : data.rights,
                    Luna.settings().game().betaMode(), LunaChannelFilter.WHITELIST.contains(client.getIpAddress()));
        }
    }

    /**
     * Gives the argued {@link Item} to this player.
     * <p>
     * The item is:
     * </p>
     * <ol>
     *     <li>First attempt to add to the inventory.</li>
     *     <li>Otherwise placed in the bank if there is space.</li>
     *     <li>Otherwise dropped on the ground beneath the player.</li>
     * </ol>
     *
     * @param item The item to give this player.
     */
    public void giveItem(Item item) {
        String name = item.getItemDef().getName();
        int freeSlots = inventory.computeRemainingSize();
        if (item.getItemDef().isStackable()) {
            if (inventory.hasSpaceFor(item) && inventory.add(item)) {
                sendMessage(name + "(x" + item.getAmount() + ") has been added into your inventory.");
                return;
            }
        } else {
            int leftover = item.getAmount() - freeSlots;
            if (leftover > 0) {
                if (freeSlots > 0 && inventory.add(item.withAmount(freeSlots))) {
                    sendMessage(name + "(x" + freeSlots + ") has been added into your inventory.");
                    item = item.withAmount(leftover);
                }
            } else if (inventory.add(item)) {
                return;
            }
        }

        if (bank.hasSpaceFor(item) && !controllers.contains(WildernessLocatableController.INSTANCE)) {
            bank.add(item);
            sendMessage(name + "(x" + item.getAmount() + ")" + " has been deposited into your bank.");
        } else if (!isEventBot()) {
            world.getItems().register(new GroundItem(context, item.getId(), item.getAmount(),
                    position, ChunkUpdatableView.localView(this)));
            sendMessage(name + "(x" + item.getAmount() + ")" + " has been dropped on the floor under you.");
        }
    }

    /**
     * Determines whether this player has an item with the given id:
     * <ul>
     *     <li>In their {@link Inventory},</li>
     *     <li>In their {@link Bank},</li>
     *     <li>In their {@link Equipment}, or</li>
     *     <li>On the ground nearby and visible to this player.</li>
     * </ul>
     *
     * @param id The item id to search for.
     * @return {@code true} if at least one such item is found.
     */
    public boolean hasItem(int id) {
        if (inventory.contains(id) ||
                bank.contains(id) ||
                equipment.contains(id)) {
            return true;
        }
        return world.getItems().stream().
                anyMatch(it -> it.getId() == id && it.getView().isViewableFor(this));
    }

    /**
     * Shortcut for queuing a {@link GameChatboxMessageWriter} packet.
     *
     * @param msg The message or {@link Messages} enum to send.
     */
    public void sendMessage(Object msg) {
        queue(new GameChatboxMessageWriter(msg));
    }

    /**
     * Sends an arbitrary {@link Varp} update to the client and records it in the cached varp map.
     * <p>
     * If the varp is also tracked as a {@link PersistentVarp}, the persistent value is updated as well.
     * </p>
     *
     * @param varp The varp to send to this player.
     */
    public void sendVarp(Varp varp) {
        PersistentVarp persistentVarp = PersistentVarp.ALL.get(varp.getId());
        if (persistentVarp != null) {
            varpManager.setValue(persistentVarp, varp.getValue());
        }
        queue(new VarpMessageWriter(varp));
        cachedVarps.put(varp.getId(), varp.getValue());
    }

    /**
     * Sends a {@link Varp} update for a {@link PersistentVarp} using an integer value.
     *
     * @param persistentVarp The persistent varp id.
     * @param value The new integer value.
     */
    public void sendVarp(PersistentVarp persistentVarp, int value) {
        sendVarp(new Varp(persistentVarp.getClientId(), value));
    }

    /**
     * Sends a {@link Varp} update for a {@link PersistentVarp} using a boolean value.
     *
     * @param persistentVarp The persistent varp id.
     * @param value The new boolean value.
     */
    public void sendVarp(PersistentVarp persistentVarp, boolean value) {
        sendVarp(persistentVarp, value ? 1 : 0);
    }

    /**
     * Sends a single {@link Varbit} update by packing its value into the parent varp.
     *
     * @param varbit The varbit instance.
     */
    public void sendVarbit(Varbit varbit) {
        int parentId = varbit.getDef().getParentVarpId();
        int parentValue = cachedVarps.getOrDefault(parentId, 0);
        Varp varp = new Varp(parentId, varbit.pack(parentValue));
        sendVarp(varp);
    }

    /**
     * Sends multiple {@link Varbit} updates that share the same parent varp.
     *
     * @param parentId The id of the parent varp.
     * @param varbits The varbits to update. All must share the same parent.
     */
    public void sendVarbits(int parentId, List<Varbit> varbits) {
        if (varbits.isEmpty()) {
            return;
        } else if (varbits.size() == 1) {
            sendVarbit(varbits.getFirst());
            return;
        }
        int parentValue = cachedVarps.getOrDefault(parentId, 0);
        int value = 0;
        for (Varbit vb : varbits) {
            if (vb.getDef().getParentVarpId() != parentId) {
                throw new IllegalArgumentException("All varbits must have the same parent.");
            }
            int packed = vb.pack(parentValue);
            if (value == 0) {
                value = packed;
            } else {
                value |= packed;
            }
        }
        sendVarp(new Varp(parentId, value));
    }

    /**
     * Sends a widget text update using {@link WidgetTextMessageWriter}, with a small cache to avoid sending
     * duplicate values.
     *
     * @param msg The text to send.
     * @param id The widget id to update.
     */
    public void sendText(Object msg, int id) {
        queue(new WidgetTextMessageWriter(msg, id));
    }

    /**
     * Returns whether this player is a {@link Bot}.
     *
     * @return {@code true} if this player is actually a bot instance.
     */
    public boolean isBot() {
        return this instanceof Bot;
    }

    /**
     * Returns whether this player is a temporary participant managed by a developer event.
     */
    public boolean isEventBot() {
        return false;
    }

    /**
     * Casts this player to {@link Bot}.
     *
     * @return This instance, cast to {@link Bot}.
     * @throws ClassCastException If this player is not a bot.
     */
    public Bot asBot() {
        return (Bot) this;
    }

    /**
     * Requests a graceful logout by sending the logout packet.
     * <p>
     * This is the normal way to log a player out and will be handled via {@link LogoutService}.
     * </p>
     *
     * @param force If the player should be forced to return to the login screen (whether the game thinks they're
     * online or not).
     */
    public void logout(boolean force) {
        if (!force) {
            if (!controllers.checkLogout()) {
                return;
            } else if (combat.isLogoutBlocked()) {
                sendMessage("You must wait until " + CombatContext.COMBAT_TIMER_DURATION + " seconds after combat before logging out.");
                return;
            }
        }
        if (force && !isBot()) {
            client.setForcedLogout(true);
        }
        disconnect();
    }

    /**
     * Forces a logout for this player.
     */
    public void forceLogout() {
        logout(true);
    }

    /**
     * Ends this player's session without forcing the logout, so {@link LogoutService} still applies its normal checks.
     */
    public void disconnect() {
        if (isBot()) {
            asBot().forceLogout();
        } else {
            client.disallowReconnect();
            if (client.getChannel().isActive()) {
                queue(new LogoutMessageWriter());
                // Close after the message, so a client that ignores it can't stay online.
                client.flush();
                client.disconnect();
            }
        }
    }

    /**
     * Queues a chat update block for this player.
     *
     * @param chat The chat payload to send.
     */
    public void chat(Chat chat) {
        pendingBlockData.chat(chat);
        flags.flag(UpdateFlag.CHAT);
    }

    /**
     * Queues a forced movement path using {@link ExactMovement}.
     *
     * @param move The forced movement descriptor.
     */
    public void exactMove(ExactMovement move) {
        pendingBlockData.move(move);
        flags.flag(UpdateFlag.EXACT_MOVEMENT);
    }

    /**
     * Shortcut for {@link GameClient#queue(GameMessageWriter)}.
     *
     * @param msg The message to enqueue.
     */
    public void queue(GameMessageWriter msg) {
        client.queue(msg);
    }

    /**
     * Sends a {@link RegionMessageWriter} if a region change has occurred. This must happen before player updating.
     */
    public void updateRegion() {
        if (!isBot()) {
            music.updatePosition();
        }
        if (lastRegion == null || needsRegionUpdate()) {
            resetDebugNoclip();
            regionChanged = true;
            lastRegion = position;
            if (!isBot()) {
                queue(dynamicMap == null ? new RegionMessageWriter(position) :
                        new DynamicMapMessageWriter(dynamicMap, position));
            }
        }
    }

    /**
     * Refreshes nearby {@link Entity} instances through
     * {@link io.luna.game.model.chunk.ChunkManager#sendUpdates(Player, Position, boolean)}. A region change or
     * pending placement refreshes every viewable chunk.
     * <p>
     * This must happen after player updating, because the #377 client applies chunk updates to the height level it
     * is on.
     */
    public void updateLocalView() {
        Position oldPosition = lastViewPosition != null ? lastViewPosition : position;
        lastViewPosition = position;
        world.getChunks().sendUpdates(this, oldPosition, regionChanged || isPendingPlacement());
    }

    /**
     * Determines whether this player requires a region update based on their offset from {@link #lastRegion}.
     *
     * @return {@code true} if a region update should be sent.
     */
    public boolean needsRegionUpdate() {
        int deltaX = position.getLocalX(lastRegion);
        int deltaY = position.getLocalY(lastRegion);
        return deltaX <= 15 || deltaX >= 88 || deltaY <= 15 || deltaY >= 88;
    }

    /**
     * Plays a random sound from the given set of {@link Sound}.
     *
     * @param sounds One or more possible sounds to choose from.
     */
    public void playRandomSound(Sound... sounds) {
        if (sounds.length == 1) {
            playSound(sounds[0]);
        } else if (sounds.length > 1) {
            playSound(RandomUtils.random(sounds), 0);
        }
    }

    /**
     * Plays a {@link Sound} enum value immediately.
     *
     * @param sound The sound to play.
     */
    public void playSound(Sound sound) {
        playSound(sound, 0);
    }

    /**
     * Plays a {@link Sound} enum value with a delay in game ticks.
     * One game tick is thirty client cycles. The sound packet carries a repeat count of one; the client applies
     * the player's effects-volume varp separately, so changing volume cannot alter the sound's loop count.
     *
     * @param sound The sound to play.
     * @param delayTicks The delay in game ticks before the sound is played.
     */
    public void playSound(Sound sound, int delayTicks) {
        if (sound == Sound.NO_SOUND) {
            return;
        }
        int delay = delayTicks * 30;
        queue(new SoundMessageWriter(sound.getId(), 1, delay));
    }

    /**
     * Creates a new {@link DialogueQueueBuilder} for this player with a default capacity.
     *
     * @return A new dialogue builder instance.
     */
    public DialogueQueueBuilder newDialogue() {
        return new DialogueQueueBuilder(this);
    }

    /**
     * Returns the current run energy percentage.
     *
     * @return The run energy (0–100).
     */
    public double getRunEnergy() {
        return runEnergy;
    }

    /**
     * Sets the current run energy percentage and updates the client.
     *
     * @param newRunEnergy The new run energy (will be clamped to [0, 100]).
     */
    public void setRunEnergy(double newRunEnergy) {
        setRunEnergy(newRunEnergy, true);
    }

    /**
     * Sets the current run energy percentage and optionally updates the client.
     * Direct assignments, saved values, and delta adjustments share the same bounds.
     *
     * @param newRunEnergy The new run energy (will be clamped to [0, 100]).
     * @param update Whether to send an {@link UpdateRunEnergyMessageWriter} to the client.
     */
    public void setRunEnergy(double newRunEnergy, boolean update) {
        if (newRunEnergy > 100.0) {
            newRunEnergy = 100.0;
        } else if (newRunEnergy < 0.0) {
            newRunEnergy = 0.0;
        }

        if (runEnergy != newRunEnergy) {
            runEnergy = newRunEnergy;
            if (update) {
                queue(new UpdateRunEnergyMessageWriter((int) runEnergy));
            }
        }
    }

    /**
     * Modifies run energy by a delta amount and updates the client.
     * The resulting value is clamped by {@link #setRunEnergy(double, boolean)}.
     *
     * @param amount The amount to add (or subtract) from the current run energy.
     */
    public void increaseRunEnergy(double amount) {
        setRunEnergy(runEnergy + amount, true);
    }

    /**
     * Returns the combined weight of this player's inventory and equipment.
     *
     * @return The combined weight.
     */
    public double getWeight() {
        return weight;
    }

    /**
     * Sets the combined weight of this player's inventory and equipment and optionally updates the client.
     *
     * @param newWeight The new weight value.
     * @param update Whether to send an {@link UpdateWeightMessageWriter} to the client.
     */
    public void setWeight(double newWeight, boolean update) {
        if (weight != newWeight) {
            weight = newWeight;
            if (update) {
                queue(new UpdateWeightMessageWriter((int) weight));
            }
        }
    }

    /**
     * Sets the instant when this player will be unmuted.
     *
     * @param unmuteInstant The new unmute instant, or {@code null} to clear.
     */
    public void setUnmuteInstant(Instant unmuteInstant) {
        this.unmuteInstant = unmuteInstant;
    }

    /**
     * Returns the instant when this player will be unmuted.
     *
     * @return The unmute instant, or {@code null} if not muted.
     */
    public Instant getUnmuteInstant() {
        return unmuteInstant;
    }

    /**
     * Sets the instant when this player will be unbanned.
     *
     * @param unbanInstant The new unban instant, or {@code null} to clear.
     */
    public void setUnbanInstant(Instant unbanInstant) {
        this.unbanInstant = unbanInstant;
    }

    /**
     * Returns the instant when this player will be unbanned.
     *
     * @return The unban instant, or {@code null} if not banned.
     */
    public Instant getUnbanInstant() {
        return unbanInstant;
    }

    /**
     * Returns whether this player is currently muted.
     *
     * @return {@code true} if {@link #unmuteInstant} is set and in the future.
     */
    public boolean isMuted() {
        return unmuteInstant != null && !Instant.now().isAfter(unmuteInstant);
    }

    /**
     * Returns this player's rights.
     *
     * @return The current {@link PlayerRights}.
     */
    public PlayerRights getRights() {
        return rights;
    }

    /**
     * Returns whether this session may bypass collision after explicitly enabling the native client's debug command.
     * Runtime mode and current rights are checked again so the stored session flag cannot authorize production play.
     *
     * @return Whether development collision bypass is enabled for an administrator or developer.
     */
    public boolean isDebugNoclipEnabled() {
        return debugNoclipEnabled && Luna.settings().game().betaMode() &&
                rights.compareTo(PlayerRights.ADMINISTRATOR) >= 0;
    }

    /**
     * Enables collision bypass for the current loaded region when this development session has administrator rights.
     * Repeated requests keep the mode enabled; the native client cannot restore its cleared collision without reloading.
     *
     * @return Whether the request is authorized and collision bypass is enabled.
     */
    public boolean enableDebugNoclip() {
        if (!Luna.settings().game().betaMode() || rights.compareTo(PlayerRights.ADMINISTRATOR) < 0) {
            return false;
        }
        if (!debugNoclipEnabled) {
            walking.clear();
            debugNoclipEnabled = true;
        }
        return true;
    }

    /**
     * Discards collision-bypassing steps when the client reloads collision or this session loses debug authorization.
     */
    private void resetDebugNoclip() {
        if (debugNoclipEnabled) {
            debugNoclipEnabled = false;
            walking.clear();
        }
    }

    /**
     * Sets this player's rights.
     *
     * @param rights The new rights.
     */
    public void setRights(PlayerRights rights) {
        this.rights = rights;
        if (rights.compareTo(PlayerRights.ADMINISTRATOR) < 0) {
            resetDebugNoclip();
        }
    }

    /**
     * Returns this player's username.
     *
     * @return The username string.
     */
    public String getUsername() {
        return credentials.getUsername();
    }

    /**
     * Returns the stored hashed password, if any.
     *
     * @return The hashed password, or {@code null}.
     */
    public String getHashedPassword() {
        return hashedPassword;
    }

    /**
     * Sets the hashed password for this player.
     *
     * @param hashedPassword The new hashed password.
     */
    public void setHashedPassword(String hashedPassword) {
        this.hashedPassword = hashedPassword;
        passwordRevision++;
    }

    /**
     * Sets the plaintext password and clears any previously stored hash.
     * Active accounts should use {@link io.luna.game.LoginService} so hashing stays
     * off the game thread.
     *
     * @param password The plaintext password.
     */
    public void setPassword(String password) {
        credentials.setPassword(password);
        hashedPassword = null;
        passwordRevision++;
    }

    /**
     * @return The epoch milliseconds of the last saved password change, or zero.
     */
    public long getLastPasswordChangeAt() {
        return lastPasswordChangeAt;
    }

    /**
     * Restores the saved password change timestamp when loading the account.
     *
     * @param changedAt The epoch milliseconds of the last saved change.
     */
    public void setLastPasswordChangeAt(long changedAt) {
        lastPasswordChangeAt = changedAt;
    }

    /**
     * Reserves the next asynchronous password change. Must be called on the game thread.
     *
     * @return The revision that may install the prepared password.
     */
    public long beginPasswordChange() {
        return ++passwordRevision;
    }

    /**
     * Checks whether a prepared change still belongs to the current credential state.
     *
     * @param revision The reserved revision.
     * @return Whether no later change or credential replacement has superseded it.
     */
    public boolean isPasswordChangeCurrent(long revision) {
        return revision == passwordRevision;
    }

    /**
     * @return The current credential revision for authentication snapshots. Game-thread only.
     */
    public long getPasswordRevision() {
        return passwordRevision;
    }

    /**
     * Installs matching plaintext and prepared hash together on the game thread.
     *
     * @param revision The reserved revision.
     * @param password The new plaintext password.
     * @param hash Its already prepared hash.
     */
    public void applyPasswordChange(long revision, String password, String hash) {
        if (!isPasswordChangeCurrent(revision)) {
            throw new IllegalStateException("This password change has been superseded.");
        }
        Objects.requireNonNull(hash);
        credentials.setPassword(password);
        hashedPassword = hash;
    }

    /**
     * Returns the plaintext password (if stored).
     *
     * @return The plaintext password.
     */
    public String getPassword() {
        return credentials.getPassword();
    }

    /**
     * Returns the hashed username used for efficient lookups.
     *
     * @return The username hash.
     */
    public long getUsernameHash() {
        return credentials.getUsernameHash();
    }

    /**
     * Returns the {@link GameClient} associated with this player.
     *
     * @return The active game client.
     */
    public GameClient getClient() {
        return client;
    }

    public boolean isLowMemory() {
        return lowMemory;
    }

    public void setLowMemory(boolean lowMemory) {
        this.lowMemory = lowMemory;
    }

    /**
     * Sets the {@link GameClient} for this player.
     *
     * <p>
     * This may only be called once; subsequent calls will log a warning and be ignored.
     * </p>
     *
     * @param newClient The new client instance to associate.
     */
    public void setClient(GameClient newClient) {
        if (client != null) {
            logger.warn("GameClient can only be set once.");
            return;
        }
        client = newClient;
    }

    /**
     * Rebuilds a freshly authenticated client's view of this existing world player.
     * The logout service owns the pending session claim and the client holds packets during setup.
     *
     * @param previous The exact disconnected transport.
     * @param replacement The authenticated replacement transport.
     */
    public void reattachClient(GameClient previous, GameClient replacement) {
        if (Thread.currentThread() != context.getGame().getThread() || client != previous ||
                !previous.isDetachedForReconnect()) {
            throw new IllegalStateException("Cannot replace the current player connection.");
        }
        client = replacement;
        try {
            resendClientState();
        } catch (RuntimeException | Error failure) {
            client = previous;
            throw failure;
        }
    }

    private void resendClientState() {
        // Dismiss transient input windows without interrupting the existing combat action.
        overlays.closeWindows(false);
        BankPinKt.setBankPinEntered(this, false);
        // The new client starts outside quick prayer setup, and the cached prayer varps below are the active ones.
        QuickPrayers.clearSetup(this);
        resetIdleTimer();

        localMobs.clearForLogout();
        pendingPlacement = true;
        lastRegion = null;
        lastViewPosition = null;
        flags.flag(UpdateFlag.APPEARANCE);
        queue(new AssignmentMessageWriter(true));
        updateRegion();

        tabs.resend();
        for (PlayerContextMenuOption option : contextMenu) {
            if (option != null) {
                queue(option.toMessage(false));
            }
        }
        WalkableInterface walkable = overlays.getOverlay(OverlayType.WIDGET_WALKABLE);
        if (walkable != null) {
            walkable.open(this);
        }
        inventory.updatePrimaryWidget(this);
        equipment.updatePrimaryWidget(this);
        equipment.loadBonuses();
        combat.getSpecialBar().update();
        queue(new UpdateRunEnergyMessageWriter());
        queue(new UpdateWeightMessageWriter((int) weight));
        queue(new UpdatePrivacyOptionMessageWriter());
        getSkills().forEach(skill -> queue(new SkillUpdateMessageWriter(skill.getId())));
        cachedVarps.forEach((id, value) -> queue(new VarpMessageWriter(new Varp(id, value))));
        music.resendTrack();
        queue(new FriendsListStatusMessageWriter(2));
        PlayerPrivacy.sendFriendsList(this);
        queue(new UpdateIgnoreListMessageWriter());
        context.getGame().sendSystemUpdate(this);
    }

    /**
     * Sets whether this player is currently running.
     *
     * <p>
     * This updates both the running varp and the walking queue's running mode.
     * </p>
     *
     * @param running {@code true} to enable running, {@code false} to disable.
     */
    public void setRunning(boolean running) {
        if (isRunning() != running) {
            sendVarp(PersistentVarp.RUNNING, running);
            walking.setRunning(running);
        }
    }

    /**
     * Returns whether this player is currently running.
     *
     * @return {@code true} if the running varp is set, {@code false} otherwise.
     */
    public boolean isRunning() {
        return varpManager.getValue(PersistentVarp.RUNNING) == 1;
    }

    /**
     * Returns the last known region position used for region-change detection.
     *
     * @return The last region position, or {@code null} if unknown.
     */
    public Position getLastRegion() {
        return lastRegion;
    }

    /**
     * Sets the last known region position for region-change detection.
     *
     * @param lastRegion The new last-region position.
     */
    public void setLastRegion(Position lastRegion) {
        this.lastRegion = lastRegion;
    }

    /**
     * Returns whether this player's region changed during the last update.
     *
     * @return {@code true} if the region changed.
     */
    public boolean isRegionChanged() {
        return regionChanged;
    }

    /**
     * Marks whether this player's region changed during the last update.
     *
     * @param regionChanged The new flag value.
     */
    public void setRegionChanged(boolean regionChanged) {
        this.regionChanged = regionChanged;
    }

    /**
     * Returns the current appearance object for this player.
     *
     * @return The {@link PlayerAppearance}.
     */
    public PlayerAppearance getAppearance() {
        return appearance;
    }

    /**
     * Returns the inventory container.
     *
     * @return The {@link Inventory}.
     */
    public Inventory getInventory() {
        return inventory;
    }

    /**
     * Returns the equipment container.
     *
     * @return The {@link Equipment}.
     */
    public Equipment getEquipment() {
        return equipment;
    }

    /**
     * Returns the bank container.
     *
     * @return The {@link Bank}.
     */
    public Bank getBank() {
        return bank;
    }

    /**
     * Returns the current player model animation set.
     *
     * @return The {@link PlayerModelAnimation}.
     */
    public PlayerModelAnimation getModel() {
        return model;
    }

    /**
     * Sets the player model animation set and flags an appearance update.
     *
     * @param newModel The new model animation set.
     */
    public void setModel(PlayerModelAnimation newModel) {
        if (!Objects.equals(model, newModel)) {
            model = newModel;
            flags.flag(UpdateFlag.APPEARANCE);
        }
    }

    /**
     * Returns whether the player's character model is hidden for this session.
     *
     * @return {@code true} when an empty model is sent to clients.
     */
    public boolean isModelHidden() {
        return modelHidden;
    }

    /**
     * Hides or restores the character model while retaining the player's ordinary world state.
     *
     * @param hidden Whether clients should render an empty character model.
     */
    public void setModelHidden(boolean hidden) {
        if (modelHidden != hidden) {
            modelHidden = hidden;
            flags.flag(UpdateFlag.APPEARANCE);
            if (hidden) {
                pendingBlockData.resetModelAnimation();
            }
        }
    }

    /**
     * Returns the active overlay set.
     *
     * @return The {@link AbstractOverlaySet}.
     */
    public AbstractOverlaySet getOverlays() {
        return overlays;
    }

    /**
     * Returns the game tab set for this player.
     *
     * @return The {@link GameTabSet}.
     */
    public GameTabSet getTabs() {
        return tabs;
    }

    /**
     * Clears the current dialogue queue, if any.
     */
    public void resetDialogues() {
        setDialogues(null);
    }

    /**
     * Sets the current dialogue queue.
     *
     * @param dialogues The new dialogue queue, or {@code null}.
     */
    public void setDialogues(DialogueQueue dialogues) {
        this.dialogues = dialogues;
    }

    /**
     * Returns the current dialogue queue.
     *
     * @return The active {@link DialogueQueue}, or {@code null}.
     */
    public DialogueQueue getDialogues() {
        return dialogues;
    }

    /**
     * Returns a new private message id and increments the internal counter.
     *
     * @return A new private message identifier.
     */
    public int newPrivateMessageId() {
        return privateMessageIds.getAndUpdate(id -> id == Integer.MAX_VALUE ? 1 : id + 1);
    }

    /**
     * Returns the friend list (username hashes).
     *
     * @return The friend set.
     */
    public Set<Long> getFriends() {
        return friends;
    }

    /**
     * Returns the ignore list (username hashes).
     *
     * @return The ignore set.
     */
    public Set<Long> getIgnores() {
        return ignores;
    }

    /**
     * Returns this player's context menu.
     *
     * @return The {@link PlayerContextMenu}.
     */
    public PlayerContextMenu getContextMenu() {
        return contextMenu;
    }

    /**
     * Returns the current IP address this player is logged in with.
     *
     * @return The current IP address.
     */
    public String getCurrentIp() {
        return client.getIpAddress();
    }

    /**
     * Returns this player's SQL database id, or {@code -1} if not yet assigned.
     *
     * @return The database id.
     */
    public int getDatabaseId() {
        return databaseId;
    }

    /**
     * Sets this player's SQL database id.
     *
     * @param databaseId The new database id.
     */
    public void setDatabaseId(int databaseId) {
        this.databaseId = databaseId;
    }

    /**
     * Returns this player's {@link ControllerManager}.
     *
     * @return The controller manager.
     */
    public ControllerManager getControllers() {
        return controllers;
    }

    /**
     * Returns this player's {@link PersistentVarpManager}.
     *
     * @return The varp manager.
     */
    public PersistentVarpManager getVarpManager() {
        return varpManager;
    }

    /**
     * @return This player's music controller. Use it on the game thread.
     */
    public PlayerMusic getMusic() {
        return music;
    }

    /**
     * Returns the session stopwatch tracking how long this player has been online.
     *
     * @return The {@link Stopwatch} instance.
     */
    public Stopwatch getTimeOnline() {
        return timeOnline;
    }

    /**
     * @return The timer used by the idle logout handler.
     */
    public TickTimer getIdleTimer() {
        return idleTimer;
    }

    /**
     * Clears the current period of inactivity after player input.
     */
    public void resetIdleTimer() {
        idleTimer.reset();
    }

    /**
     * Returns the cached varp values keyed by varp id.
     *
     * @return The cached varp map.
     */
    public Map<Integer, Integer> getCachedVarps() {
        return cachedVarps;
    }

    /**
     * Returns the currently active spellbook, defaulting to {@link Spellbook#REGULAR} if {@code null}.
     *
     * @return The active spellbook.
     */
    public Spellbook getSpellbook() {
        if (spellbook == null) {
            spellbook = Spellbook.REGULAR;
        }
        return spellbook;
    }

    /**
     * Updates the active spellbook and optionally refreshes the magic tab.
     *
     * @param newSpellbook The new spellbook, or {@code null} to reset to regular.
     * @param updateTab Whether the magic tab interface should be refreshed.
     */
    public void updateSpellbook(Spellbook newSpellbook, boolean updateTab) {
        if (newSpellbook == null) {
            newSpellbook = Spellbook.REGULAR;
        }
        spellbook = newSpellbook;
        if (updateTab) {
            tabs.reset(TabIndex.MAGIC);
        }
    }

    /**
     * Convenience method to set the active spellbook and refresh the magic tab.
     *
     * @param newSpellbook The new spellbook.
     */
    public void setSpellbook(Spellbook newSpellbook) {
        updateSpellbook(newSpellbook, true);
    }

    /**
     * Sets the instant this account was first created.
     *
     * @param createdAt The creation instant.
     */
    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    /**
     * Returns the instant this account was first created.
     *
     * @return The creation instant.
     */
    public Instant getCreatedAt() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        return createdAt;
    }

    /**
     * Returns the total amount of time this account has been played.
     *
     * <p>
     * This method updates {@link #timePlayed} by adding the elapsed {@link #timeOnline} duration since the last call,
     * then resets and restarts the stopwatch. Avoid calling this too frequently if you need a stable snapshot of playtime.
     * </p>
     * <p>
     * Before login the stopwatch has not started, and the saved time is returned as it is.
     * </p>
     *
     * @return The accumulated time played.
     */
    public Duration getTimePlayed() {
        if (timePlayed == null) {
            timePlayed = Duration.ZERO;
        }
        // Update on the fly. Starting the stopwatch here would make the login's own start fail.
        if (timeOnline.isRunning()) {
            timePlayed = timePlayed.plus(timeOnline.elapsed());
            timeOnline.reset().start();
        }
        return timePlayed;
    }

    /**
     * Returns this player's local mob repository used during updating.
     *
     * @return The {@link LocalMobRepository}.
     */
    public LocalMobRepository getLocalMobs() {
        return localMobs;
    }

    /**
     * Sets the total time played stored for this account.
     *
     * @param timePlayed The new total playtime value.
     */
    public void setTimePlayed(Duration timePlayed) {
        this.timePlayed = timePlayed;
    }

    /**
     * Sets this player's privacy options.
     *
     * @param privacyOptions The new privacy options.
     */
    public void setPrivacyOptions(PlayerPrivacy privacyOptions) {
        this.privacyOptions = privacyOptions;
    }

    /**
     * Returns this player's privacy options.
     *
     * @return The privacy options (never {@code null}).
     */
    public PlayerPrivacy getPrivacyOptions() {
        if (privacyOptions == null) {
            privacyOptions = new PlayerPrivacy();
        }
        return privacyOptions;
    }

    /**
     * Returns the current prayer icon for this player.
     *
     * @return The {@link PrayerIcon}.
     */
    public PrayerIcon getPrayerIcon() {
        return prayerIcon;
    }

    /**
     * Sets the prayer icon for this player and flags an appearance update.
     *
     * @param prayerIcon The new prayer icon.
     */
    public void setPrayerIcon(PrayerIcon prayerIcon) {
        if (this.prayerIcon != prayerIcon) {
            this.prayerIcon = prayerIcon;
            flags.flag(UpdateFlag.APPEARANCE);
        }
    }

    /**
     * Returns the current skull icon for this player.
     *
     * @return The {@link SkullIcon}.
     */
    public SkullIcon getSkullIcon() {
        return skullIcon;
    }

    /**
     * Sets the skull icon for this player and flags an appearance update.
     *
     * @param skullIcon The new skull icon.
     */
    public void setSkullIcon(SkullIcon skullIcon) {
        this.skullIcon = skullIcon;
        flags.flag(UpdateFlag.APPEARANCE);
    }

    /**
     * @return The aggression tolerance handler.
     */
    public PlayerAggressionTolerance getTolerance() {
        return tolerance;
    }


    /**
     * @return The player's current private map, or null in the real world.
     */
    public DynamicMap getDynamicMap() {
        return dynamicMap;
    }

    /**
     * Changes membership metadata. DynamicMap owns movement, controller registration and map updates.
     *
     * @param dynamicMap The joined map, or null after departure.
     */
    public void setDynamicMap(DynamicMap dynamicMap) {
        this.dynamicMap = dynamicMap;
    }

}
