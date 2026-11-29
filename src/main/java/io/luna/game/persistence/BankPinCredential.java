package io.luna.game.persistence;

import org.mindrot.jbcrypt.BCrypt;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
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
    private static final String VERSION = "luna-pin-v1:";
    private static final int KEY_BYTES = 32;
    private static final int ROUNDS = 5;
    private static final Pattern PIN = Pattern.compile("[0-9]{4}");
    private static final Pattern HASH = Pattern.compile("\\$2a\\$05\\$[./a-zA-Z0-9]{53}");
    private static final String ACTIVE = "bank_pin@java.lang.String";
    private static final String PENDING = "bank_pin_pending@java.lang.String";
    private static volatile BankPinCredential configured;

    private final SecretKeySpec key;

    BankPinCredential(byte[] key) {
        if (key.length != KEY_BYTES) {
            throw new IllegalArgumentException("A bank PIN key must contain exactly 32 bytes.");
        }
        this.key = new SecretKeySpec(key, KEY_ALGORITHM);
    }

    /**
     * Loads the key before starting the world. Development can create a separate local key on first use.
     */
    public static synchronized void initialize(boolean production) throws IOException {
        String configuredPath = System.getenv(KEY_FILE_ENV);
        if (production && (configuredPath == null || configuredPath.isBlank())) {
            throw new IllegalStateException("Set LUNA_BANK_PIN_KEY_FILE to a protected 32-byte key file before startup.");
        }
        boolean defaultPath = configuredPath == null || configuredPath.isBlank();
        Path path = defaultPath ? Path.of(System.getProperty("user.home"), ".config", "luna-security",
                "development-bank-pin.key") : Path.of(configuredPath);
        if (defaultPath && Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            createDevelopmentKey(path);
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The bank PIN key must be a regular file.");
        }
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(KEY_BYTES + 1);
            try {
                configured = new BankPinCredential(bytes);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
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

    private static void createDevelopmentKey(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        byte[] bytes = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(bytes);
        try {
            if (Files.getFileStore(path.getParent()).supportsFileAttributeView("posix")) {
                try (var output = Files.newByteChannel(path,
                        java.util.Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))) {
                    ByteBuffer buffer = ByteBuffer.wrap(bytes);
                    while (buffer.hasRemaining()) {
                        output.write(buffer);
                    }
                }
            } else {
                Files.write(path, bytes, StandardOpenOption.CREATE_NEW);
            }
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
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
