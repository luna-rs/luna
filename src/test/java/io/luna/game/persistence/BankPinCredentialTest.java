package io.luna.game.persistence;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers versioned bank PIN storage and upgrade of persisted attributes.
 *
 * @author lare96
 */
class BankPinCredentialTest {

    private final BankPinCredential credential = new BankPinCredential(new byte[32]);

    @Test
    void protectsAndVerifiesThePinForItsOwnAccount() {
        String verifier = credential.protect(42, "0037");
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;

        assertNotEquals(credential.protect(42, "0037"), verifier);
        assertTrue(credential.matches(42, "0037", verifier));
        assertFalse(credential.matches(42, "0038", verifier));
        assertFalse(credential.matches(43, "0037", verifier));
        assertFalse(new BankPinCredential(otherKey).matches(42, "0037", verifier));
        assertFalse(credential.matches(42, "0037", "luna-pin-v1:unsupported"));
        assertFalse(credential.matches(42, "0037", "0037"));
    }

    @Test
    void migratesPendingAndActivePinsWithoutChangingRecoveryOrRetryState() {
        String active = "bank_pin@java.lang.String";
        String pending = "bank_pin_pending@java.lang.String";
        String recovery = "bank_pin_pending_at@java.lang.Long";
        String retries = "bank_pin_wrong_tries@java.lang.Integer";
        Map<String, Object> legacy = Map.of(active, "5362", pending, "1245", recovery, 4321L, retries, 3);

        Map<String, Object> upgraded = credential.upgrade(42, legacy);

        assertTrue(credential.matches(42, "5362", (String) upgraded.get(active)));
        assertTrue(credential.matches(42, "1245", (String) upgraded.get(pending)));
        assertEquals(4321L, upgraded.get(recovery));
        assertEquals(3, upgraded.get(retries));
        assertEquals("5362", legacy.get(active));
        assertEquals(upgraded, credential.upgrade(42, upgraded));
    }
}
