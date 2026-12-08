package io.luna.game.persistence;

import io.luna.game.model.World;
import org.mindrot.jbcrypt.BCrypt;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Protects short bank PINs with a server-held key and a salted, account-bound bcrypt verifier.
 *
 * @author lare96
 */
public final class BankPinCredential {

    private static final String KEY_ALGORITHM = "HmacSHA256";
    private static final String KEY_FILE_ENV = "LUNA_BANK_PIN_KEY_FILE";
    static final String VERSION = "luna-pin-v1:";
    private static final int KEY_BYTES = 32;
    private static final int ROUNDS = 5;
    private static final Pattern PIN = Pattern.compile("[0-9]{4}");
    private static final Pattern HASH = Pattern.compile("\\$2a\\$05\\$[./a-zA-Z0-9]{53}");
    static final String ACTIVE = "bank_pin@java.lang.String";
    static final String PENDING = "bank_pin_pending@java.lang.String";
    private static volatile BankPinCredential configured;

    private final SecretKeySpec key;

    BankPinCredential(byte[] key) {
        if (key.length != KEY_BYTES) {
            throw new IllegalArgumentException("A bank PIN key must contain exactly 32 bytes.");
        }
        this.key = new SecretKeySpec(key, KEY_ALGORITHM);
    }

    /**
     * Loads an explicitly configured key or provisions a local key before starting the world.
     */
    public static synchronized void initialize(World world, boolean production) throws IOException {
        String configuredPath = System.getenv(KEY_FILE_ENV);
        boolean managed = configuredPath == null || configuredPath.isBlank();
        Path path = managed ? Path.of(System.getProperty("user.home"), ".config", "luna-security",
                production ? "bank-pin.key" : "development-bank-pin.key") : Path.of(configuredPath);
        configured = loadKey(path, managed, world);
    }

    /**
     * Creates a managed key only when the active save store has no PINs that require an existing key.
     */
    static BankPinCredential loadKey(Path path, boolean managed, World world) throws IOException {
        byte[] bytes = SecurityKeyFile.load(path, managed, "bank PIN", KEY_FILE_ENV,
                () -> world.getSerializerManager().getSerializer().hasProtectedBankPins(world));
        try {
            return new BankPinCredential(bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * Returns the verifier initialized by Luna startup.
     */
    public static BankPinCredential get() {
        BankPinCredential credential = configured;
        if (credential == null) {
            throw new IllegalStateException("Bank PIN credentials were not initialized.");
        }
        return credential;
    }

    /**
     * Returns a versioned salted verifier for a newly set PIN.
     */
    public String protect(long account, String pin) {
        if (!PIN.matcher(pin).matches()) {
            throw new IllegalArgumentException("A bank PIN must contain four ASCII digits.");
        }
        return VERSION + BCrypt.hashpw(hashInput(account, pin), BCrypt.gensalt(ROUNDS));
    }

    /**
     * Checks a candidate against a supported persisted verifier.
     */
    public boolean matches(long account, String pin, String stored) {
        if (!PIN.matcher(pin).matches() || !stored.startsWith(VERSION)) {
            return false;
        }
        String verifier = stored.substring(VERSION.length());
        return HASH.matcher(verifier).matches() && BCrypt.checkpw(hashInput(account, pin), verifier);
    }

    /**
     * Converts legacy active and pending PINs while loading a save, preserving all other attributes.
     */
    public static Map<String, Object> migrateLegacy(long account, Map<String, Object> attributes) {
        if (!isLegacy(attributes.get(ACTIVE)) && !isLegacy(attributes.get(PENDING))) {
            return attributes;
        }
        return get().upgrade(account, attributes);
    }

    Map<String, Object> upgrade(long account, Map<String, Object> attributes) {
        Map<String, Object> upgraded = new LinkedHashMap<>(attributes);
        upgraded.computeIfPresent(ACTIVE, (name, value) -> upgradeValue(account, value));
        upgraded.computeIfPresent(PENDING, (name, value) -> upgradeValue(account, value));
        return upgraded;
    }

    private Object upgradeValue(long account, Object value) {
        return isLegacy(value) ? protect(account, (String) value) : value;
    }

    private static boolean isLegacy(Object value) {
        return value instanceof String pin && PIN.matcher(pin).matches();
    }

    private String hashInput(long account, String pin) {
        try {
            Mac mac = Mac.getInstance(KEY_ALGORITHM);
            mac.init(key);
            mac.update(VERSION.getBytes(StandardCharsets.US_ASCII));
            mac.update(ByteBuffer.allocate(Long.BYTES).putLong(account).array());
            return Base64.getEncoder().encodeToString(mac.doFinal(pin.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Unable to prepare a bank PIN verifier.", failure);
        }
    }
}
