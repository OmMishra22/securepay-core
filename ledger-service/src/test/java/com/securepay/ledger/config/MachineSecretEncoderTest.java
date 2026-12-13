package com.securepay.ledger.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MachineSecretEncoderTest {
    private final MachineSecretEncoder encoder = new MachineSecretEncoder();

    @Test
    void acceptsMatchingSecretAndRejectsOthers() {
        String hash = encoder.encode("s3cret-value");
        assertNotEquals("s3cret-value", hash);
        assertTrue(encoder.matches("s3cret-value", hash));
        assertFalse(encoder.matches("s3cret-valuf", hash));
        assertFalse(encoder.matches("", hash));
    }

    @Test
    void malformedStoredValueNeverMatches() {
        assertFalse(encoder.matches("x", "not-hex"));
        assertFalse(encoder.matches("x", null));
    }
}
