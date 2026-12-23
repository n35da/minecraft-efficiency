package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class RollGuardTest {

    @Test
    void aFillThatNeedsTheMainThreadIsUndone() {
        AtomicBoolean undone = new AtomicBoolean();
        assertThrows(EntityMainThreadRetry.Miss.class, () -> RollGuard.call(true, () -> {
            throw EntityMainThreadRetry.mainThreadOnly(0, 0, "a test");
        }, () -> undone.set(true)));
        assertTrue(undone.get());
    }

    @Test
    void aWrappedMissIsUndoneToo() {
        AtomicBoolean undone = new AtomicBoolean();
        assertThrows(IllegalStateException.class, () -> RollGuard.call(true, () -> {
            throw new IllegalStateException("wrapper",
                EntityMainThreadRetry.mainThreadOnly(0, 0, "a test"));
        }, () -> undone.set(true)));
        assertTrue(undone.get());
    }

    @Test
    void otherFailuresAndFilledResultsAreLeftAlone() {
        AtomicBoolean undone = new AtomicBoolean();
        assertThrows(IllegalStateException.class, () -> RollGuard.call(true, () -> {
            throw new IllegalStateException("not a miss");
        }, () -> undone.set(true)));
        assertThrows(EntityMainThreadRetry.Miss.class, () -> RollGuard.call(false, () -> {
            throw EntityMainThreadRetry.mainThreadOnly(0, 0, "a test");
        }, () -> undone.set(true)));
        assertFalse(undone.get());
        assertEquals("ok", RollGuard.call(true, () -> "ok", () -> undone.set(true)));
        assertFalse(undone.get());
    }
}
