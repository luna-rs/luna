package io.luna.game.persistence;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.netty.util.NetUtil;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Produces stable HMAC-SHA-256 identifiers for persisted player addresses and IP bans.
 *
 * @author lare96
 */
final class IpAddressHash {

    private static final String KEY_FILE_ENV = "LUNA_IP_HASH_KEY_FILE";
    private static final String ALGORITHM = "HmacSHA256";
    private static final String VERSION = "luna-ip-v1:";
    private static final String IP_HASH = "last_ip_hash";
    private static final String CAMEL_IP_HASH = "lastIpHash";
    private static final String LEGACY_IP = "last_ip";
    private static final String CAMEL_LEGACY_IP = "lastIp";
    private static final HexFormat HEX = HexFormat.of();
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    private final ThreadLocal<Mac> signingMac;
    private final String keyPrefix;

    IpAddressHash(byte[] bytes) {
        var key = new SecretKeySpec(bytes, ALGORITHM);
        signingMac = ThreadLocal.withInitial(() -> newMac(key));
        // A key identifier allows startup to detect a replacement key before accepting logins.
        byte[] keyId = signingMac.get().doFinal("luna-ip-v1:key-id".getBytes(StandardCharsets.US_ASCII));
        keyPrefix = VERSION + HEX.formatHex(keyId, 0, 16) + ":";
    }

    static IpAddressHash load(boolean production, SecurityKeyFile.ProtectedData protectedData) throws IOException {
        String configuredPath = System.getenv(KEY_FILE_ENV);
        boolean managed = configuredPath == null || configuredPath.isBlank();
        Path path = managed ? Path.of(System.getProperty("user.home"), ".config", "luna-security",
                production ? "ip-hash.key" : "development-ip-hash.key") : Path.of(configuredPath);
        byte[] bytes = SecurityKeyFile.load(path, managed, "IP hashing", KEY_FILE_ENV, protectedData);
        try {
            return new IpAddressHash(bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * Hashes a numeric address without DNS, with IPv4-mapped IPv6 treated as IPv4.
     */
    String hash(String address) {
        byte[] bytes = address == null ? null : NetUtil.createByteArrayFromIpAddressString(address);
        if (bytes == null) {
            return null;
        }
        try {
            byte[] canonical = InetAddress.getByAddress(bytes).getAddress();
            return keyPrefix + HEX.formatHex(signingMac.get().doFinal(canonical));
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Invalid IP address length.", e);
        }
    }

    static boolean isVersioned(String value) {
        return value.startsWith(VERSION);
    }

    /**
     * Checks the stored format and rejects hashes created under a different key.
     */
    void verify(String value) throws IOException {
        if (!value.startsWith(keyPrefix) || !DIGEST.matcher(value.substring(keyPrefix.length())).matches()) {
            throw new IOException("An IP hash is invalid or uses a different key. Restore the original "
                    + "IP hashing key or set " + KEY_FILE_ENV + " to its location.");
        }
    }

    static boolean hasSavedHash(JsonObject data) {
        return data.has(IP_HASH) || data.has(CAMEL_IP_HASH);
    }

    static boolean hasLegacyFields(JsonObject data) {
        return data.has(LEGACY_IP) || data.has(CAMEL_LEGACY_IP) || data.has(CAMEL_IP_HASH);
    }

    void verifySavedHashes(JsonObject data) throws IOException {
        verifyIfPresent(data.get(IP_HASH));
        verifyIfPresent(data.get(CAMEL_IP_HASH));
    }

    /**
     * Rewrites only top-level IP fields, preserving nested JSON field order and number text.
     */
    void migrateSavedFields(JsonObject data) {
        String hash = addressString(data.get(IP_HASH));
        String alternateHash = addressString(data.remove(CAMEL_IP_HASH));
        String raw = addressString(data.remove(LEGACY_IP));
        String alternateRaw = addressString(data.remove(CAMEL_LEGACY_IP));
        if (hash == null) {
            hash = alternateHash != null ? alternateHash : hash(raw != null ? raw : alternateRaw);
        }
        if (hash != null) {
            data.addProperty(IP_HASH, hash);
        }
    }

    private void verifyIfPresent(JsonElement value) throws IOException {
        if (value != null && !value.isJsonNull()) {
            String hash = addressString(value);
            verify(hash == null ? "" : hash);
        }
    }

    private static String addressString(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static Mac newMac(SecretKeySpec key) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not initialize IP hashing.", e);
        }
    }
}
