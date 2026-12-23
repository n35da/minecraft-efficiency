package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DeferredMainThreadWorkTest {

    @AfterEach
    void reset() {
        DeferredMainThreadWork.reset();
        MainThreadBoundaries.reset();
    }

    @Test
    void itemsBehindAFailingItemAreKeptInOrder() {
        List<String> ran = new ArrayList<>();
        var boundary = MainThreadBoundaries.Boundary.CROSS_REGION_WRITES;
        DeferredMainThreadWork.defer(boundary, () -> ran.add("first"));
        DeferredMainThreadWork.defer(boundary, () -> {
            throw new IllegalStateException("second fails");
        });
        DeferredMainThreadWork.defer(boundary, () -> ran.add("third"));
        DeferredMainThreadWork.defer(boundary, () -> ran.add("fourth"));

        assertThrows(IllegalStateException.class, DeferredMainThreadWork::drain);
        assertEquals(List.of("first"), ran);
        assertEquals(2, DeferredMainThreadWork.pendingCount());

        DeferredMainThreadWork.drain();
        assertEquals(List.of("first", "third", "fourth"), ran);
        assertEquals(0, DeferredMainThreadWork.pendingCount());
    }
}
