package io.luna.game.model;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import engine.player.punishment.PunishmentHandler;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode;
import io.luna.game.model.mob.bot.Bot;
import io.luna.util.StringUtils;
import io.luna.util.logging.LoggingSettings.FileOutputType;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Validates, rate-limits, and delivers world chat on the game thread.
 *
 * @author lare96
 */
public final class WorldYell {

    public static final int MAX_LENGTH = 80;

    /**
     * A message accepted by the world, with its online sender if one exists.
     *
     * @author lare96
     */
    public record Message(Player sender, String username, long usernameHash, String text, boolean fromDiscord) {

        public boolean visibleTo(Player recipient) {
            return recipient == sender || !recipient.getIgnores().contains(usernameHash);
        }
    }

    private final World world;
    private final Cache<Long, Boolean> recentYells = CacheBuilder.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(5))
            .maximumSize(4096)
            .build();
    private Consumer<Message> delivery = this::deliverSystemMessage;
    private volatile Consumer<Message> relay;

    /**
     * Matches players who have hidden the yell channel. They still see their own yells.
     */
    private volatile Predicate<Player> hidden = player -> false;

    WorldYell(World world) {
        this.world = world;
    }

    /**
     * Sets the test for players who have hidden the yell channel.
     */
    public void setHidden(Predicate<Player> hidden) {
        this.hidden = Objects.requireNonNull(hidden);
    }

    /**
     * Installs the world's client-specific delivery before it admits players.
     */
    public void setDelivery(Consumer<Message> delivery) {
        this.delivery = Objects.requireNonNull(delivery);
    }

    /**
     * Sends each accepted message to an optional external destination.
     */
    public void setRelay(Consumer<Message> relay) {
        this.relay = Objects.requireNonNull(relay);
    }

    public boolean hasRelay() {
        return relay != null;
    }

    /**
     * Submits a message from an in-game player.
     */
    public void send(Player player, String text) {
        if (player.isBot() || PunishmentHandler.INSTANCE.notifyIfMuted(player)) {
            return;
        }
        if (!isValid(text)) {
            player.sendMessage("Enter a yell of up to 80 supported characters.");
            return;
        }
        if (!publish(player, player.getUsername(), player.getUsernameHash(), text, false)) {
            player.sendMessage("Wait a few seconds before yelling again.");
        }
    }

    /**
     * Submits a message that a bot wants every player to see. Bots get no feedback in their chatbox.
     *
     * @return {@code false} if the text is not valid or the bot yelled a few seconds ago.
     */
    public boolean sendFromBot(Bot bot, String text) {
        return isValid(text) && publish(bot, bot.getUsername(), bot.getUsernameHash(), text, false);
    }

    /**
     * Submits a message from an account the Discord bridge has already authorized.
     */
    public boolean sendFromDiscord(Player player, String username, String text) {
        return isValid(text) && publish(player, username, StringUtils.encodeToBase37(username), text, true);
    }

    /**
     * Checks whether a relay request can skip further work until its shared cooldown expires.
     */
    public boolean isOnCooldown(String username) {
        return recentYells.getIfPresent(StringUtils.encodeToBase37(username)) != null;
    }

    /**
     * Checks the case-preserving text accepted by the Yell protocol.
     */
    public static boolean isValid(String text) {
        if (text.length() > MAX_LENGTH || text.isBlank()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character < 32 || character > 122) {
                return false;
            }
        }
        return true;
    }

    private boolean publish(Player sender, String name, long hash, String text, boolean fromDiscord) {
        if (recentYells.asMap().putIfAbsent(hash, Boolean.TRUE) != null) {
            return false;
        }
        var message = new Message(sender, name, hash, text.trim(), fromDiscord);
        delivery.accept(message);
        FileOutputType log = FileOutputType.CHAT;
        if (log.getLevel() != null) {
            log.getLogger().log(log.getLevel(), "[{}] {}: {}", fromDiscord ? "Yell/Discord" : "Yell", name, message.text());
        }
        Consumer<Message> destination = relay;
        if (destination != null) {
            destination.accept(message);
        }
        return true;
    }

    private void deliverSystemMessage(Message message) {
        String source = message.fromDiscord() ? "[Discord] " : "";
        String line = "[Yell] " + source + message.username() + ": " + message.text();
        for (Player recipient : world.getPlayers()) {
            if (recipient.isBot() || !message.visibleTo(recipient) ||
                    recipient != message.sender() && hidden.test(recipient)) {
                continue;
            }
            var privacy = recipient.getPrivacyOptions().getPublicChat();
            if (recipient == message.sender() || privacy == PrivacyMode.ON ||
                    privacy == PrivacyMode.FRIENDS && recipient.getFriends().contains(message.usernameHash())) {
                recipient.sendMessage(line);
            }
        }
    }
}
