package org.texboobcat.tessellate.region;

import java.util.ConcurrentModificationException;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.LongAdder;
import javax.annotation.Nullable;

// Tracks level-wide vanilla state that region workers hand to the main thread instead of
// writing directly, and recognises failures that come from two threads writing the same
// unsynchronised collection.
public final class SharedStateHandoff {

    private static final LongAdder QUEUED_UNSAVED_CHUNKS = new LongAdder();
    private static final LongAdder RACES = new LongAdder();
    private static volatile String lastRace;

    private SharedStateHandoff() {
    }

    public static void recordQueuedUnsavedChunk() {
        QUEUED_UNSAVED_CHUNKS.increment();
    }

    public static long queuedUnsavedChunks() {
        return QUEUED_UNSAVED_CHUNKS.sum();
    }

    public static long races() {
        return RACES.sum();
    }

    @Nullable
    public static String lastRace() {
        return lastRace;
    }

    public static void recordRace(String description) {
        RACES.increment();
        lastRace = description;
    }

    public static void reset() {
        QUEUED_UNSAVED_CHUNKS.reset();
        RACES.reset();
        lastRace = null;
    }

    // Describes the failure if it was thrown from inside a JDK or fastutil collection, which on
    // a region worker means a shared collection was almost certainly changed by two threads at
    // once. Such a failure is not the ticking type's fault: moving the type to the main thread
    // would only replay its tick against a collection that is already corrupted.
    @Nullable
    public static String describeRace(@Nullable Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (!raceShaped(current)) {
                continue;
            }
            String description = describeCollectionFrame(current);
            if (description != null) {
                return description;
            }
        }
        return null;
    }

    private static boolean raceShaped(Throwable failure) {
        return failure instanceof ArrayIndexOutOfBoundsException
            || failure instanceof ConcurrentModificationException
            || failure instanceof NoSuchElementException
            || failure instanceof NegativeArraySizeException
            || failure instanceof ClassCastException
            || failure instanceof NullPointerException;
    }

    @Nullable
    private static String describeCollectionFrame(Throwable failure) {
        StackTraceElement[] trace = failure.getStackTrace();
        int index = 0;
        while (index < trace.length && trace[index].getClassName().startsWith("jdk.internal.")) {
            index++;
        }
        if (index >= trace.length || !collectionClass(trace[index].getClassName())) {
            return null;
        }
        StackTraceElement thrower = trace[index];
        while (index < trace.length && collectionClass(trace[index].getClassName())) {
            index++;
        }
        String caller = index < trace.length ? frame(trace[index]) : "unknown";
        return failure.getClass().getSimpleName() + " in " + frame(thrower)
            + ", called from " + caller;
    }

    static boolean collectionClass(String className) {
        if (className.startsWith("it.unimi.dsi.fastutil.")) {
            return true;
        }
        if (!className.startsWith("java.util.")) {
            return false;
        }
        return !className.equals("java.util.Objects")
            && !className.equals("java.util.Optional")
            && !className.startsWith("java.util.concurrent.")
            && !className.startsWith("java.util.function.")
            && !className.startsWith("java.util.stream.")
            && !className.startsWith("java.util.regex.");
    }

    private static String frame(StackTraceElement element) {
        return element.getClassName() + "." + element.getMethodName();
    }
}
