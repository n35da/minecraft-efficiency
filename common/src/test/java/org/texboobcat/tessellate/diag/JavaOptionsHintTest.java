package org.texboobcat.tessellate.diag;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class JavaOptionsHintTest {
    private static final long MB = 1L << 20;

    @Test
    void namesBothOptionsOnJava17Defaults() {
        String text = JavaOptionsHint.hint(17, 4 * MB, 2).orElseThrow();
        assertTrue(text.contains("-XX:G1HeapRegionSize=8M"));
        assertTrue(text.contains("-XX:GCLockerRetryAllocationCount=100"));
    }

    @Test
    void staysQuietWhenSetOrNotNeeded() {
        assertEquals(Optional.empty(), JavaOptionsHint.hint(17, 8 * MB, 100));
        assertEquals(Optional.empty(), JavaOptionsHint.hint(17, 16 * MB, 1000));
        assertEquals(Optional.empty(), JavaOptionsHint.hint(22, 4 * MB, 2));
    }

    @Test
    void oneOptionAloneIsNotEnough() {
        assertTrue(JavaOptionsHint.hint(21, 8 * MB, 2).isPresent());
        assertTrue(JavaOptionsHint.hint(17, 4 * MB, 100).isPresent());
    }

    @Test
    void readsThisJava() {
        assertDoesNotThrow(JavaOptionsHint::log);
    }
}
