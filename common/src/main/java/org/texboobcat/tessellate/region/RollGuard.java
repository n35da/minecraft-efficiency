package org.texboobcat.tessellate.region;

import java.util.function.Supplier;

/**
 * Runs a lazy first fill that stores an empty result before it fills it, such as a villager's
 * trades. If the fill stops because it needs the main thread, the empty result is undone, so the
 * rerun there fills it again instead of finding it empty.
 */
public final class RollGuard {

    private RollGuard() {
    }

    public static <T> T call(boolean unfilled, Supplier<T> fill, Runnable undo) {
        try {
            return fill.get();
        } catch (RuntimeException failure) {
            if (unfilled && EntityMainThreadRetry.find(failure) != null) {
                undo.run();
            }
            throw failure;
        }
    }
}
