package io.luna.game.model.mob;

import io.luna.util.StringUtils;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Holds the authentication credentials for a single player account.
 * <p>
 * The username is normalized to lower-case and a pre-computed base-37 hash is stored for efficient lookups and
 * protocol usage. The password field is mutable so that password changes can be applied in memory and later persisted
 * by the account persistence layer.
 *
 * @author lare96
 */
public final class PlayerCredentials {

    private static final long PASSWORD_CHANGE_INTERVAL_MILLIS = java.time.Duration.ofHours(24).toMillis();

    /**
     * Computes the rolling cooldown from the last committed self-service password change.
     *
     * @param lastChange The saved epoch milliseconds, or zero for accounts without a previous change.
     * @param now The current epoch milliseconds.
     * @return How many milliseconds still have to elapse.
     */
    public static long passwordChangeWaitMillis(long lastChange, long now) {
        if (lastChange <= 0) {
            return 0;
        }
        return Math.max(0L, PASSWORD_CHANGE_INTERVAL_MILLIS - Math.max(0L, now - lastChange));
    }

    /**
     * The pattern a normalized username must match: 1-12 lower-case letters, digits, underscores, or spaces.
     */
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-z0-9_ ]{1,12}$");

    /**
     * Determines if a normalized (lower-case, trimmed) username is valid.
     *
     * @param username The username to check.
     * @return {@code true} if the username is valid.
     */
    public static boolean isValidUsername(String username) {
        return USERNAME_PATTERN.matcher(username).matches();
    }

    /**
     * Returns the account name for {@code username}'s base-37 hash, so every spelling with the same hash is one
     * account. Spaces become '_', and leading or trailing separators are dropped.
     *
     * @param username The lower-case, trimmed name.
     * @return The canonical name, or empty if the name is invalid or has no letters or digits.
     */
    public static Optional<String> canonicalUsername(String username) {
        if (!isValidUsername(username)) {
            return Optional.empty();
        }
        long hash = StringUtils.encodeToBase37(username);
        return hash == 0L ? Optional.empty() : Optional.of(StringUtils.decodeFromBase37(hash));
    }

    /**
     * Applies the login protocol's case-insensitive, trimmed password policy.
     *
     * @param password The submitted password.
     * @return Its locale-independent login representation.
     */
    public static String normalizePassword(String password) {
        return password.toLowerCase(Locale.ROOT).trim();
    }

    /**
     * The normalized, lower-case username for this account.
     */
    private final String username;

    /**
     * The credential string used to authenticate this account, as entered on the login screen.
     * <p>
     * <p>
     * Note: The password is stored as a plain {@link String}; avoid logging it and keep its lifetime as short as
     * possible.
     * </p>
     */
    private String password;

    /**
     * The pre-computed base-37 hash of {@link #username}, used for protocol encoding and fast lookups.
     */
    private final long usernameHash;

    /**
     * Creates a new {@link PlayerCredentials} instance.
     *
     * @param username The raw username supplied by the client. This will be normalized to lower-case internally.
     * @param password The credential string used to authenticate the account (plaintext).
     */
    public PlayerCredentials(String username, String password) {
        this.username = username.toLowerCase();
        this.password = password;
        usernameHash = StringUtils.encodeToBase37(username);
    }

    /**
     * Returns the normalized, lower-case username.
     *
     * @return The normalized username.
     */
    public String getUsername() {
        return username;
    }

    /**
     * Replaces the current credential string with a new plaintext value.
     *
     * @param password The new credential string (for example, a hashed password).
     */
    public void setPassword(String password) {
        this.password = password;
    }

    /**
     * Returns the plaintext credential string used to authenticate this account.
     * <p>
     * Callers should treat this value as sensitive and avoid logging or exposing it.
     * </p>
     *
     * @return The current credential string.
     */
    public String getPassword() {
        return password;
    }

    /**
     * Returns the base-37 hash of the username.
     *
     * @return The pre-computed username hash.
     */
    public long getUsernameHash() {
        return usernameHash;
    }
}
