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
        WEAK_CALLERS.clear();
        QUEUED_UNSAVED_CHUNKS.reset();
        RACES.reset();
        lastRace = null;
    }

    // How sure a failure is to come from two threads writing one collection.
    //
    // strong: ConcurrentModificationException, an array index or negative size error thrown
    // inside a collection, or vanilla's own ThreadingDetector ("accessed from multiple threads").
    // These almost never come from an ordinary bug.
    //
    // weak: a plain index error, null, class-cast or no-such-element error thrown inside a
    // collection. Ordinary mod bugs (an exhausted iterator, a missing key) throw these too.
    //
    // caller is the first frame outside the collection, so two failures at one collection can be
    // matched.
    public record Race(String description, boolean strong, String caller) {
    }

    // Callers of a collection where a weak race-shaped failure happened, and the ticking type
    // that failed first there.
    private static final java.util.concurrent.ConcurrentHashMap<String, Object> WEAK_CALLERS =
        new java.util.concurrent.ConcurrentHashMap<>();

    // Describes the failure if it was thrown from inside a JDK or fastutil collection, which on
    // a region worker means a shared collection was probably changed by two threads at once.
    @Nullable
    public static String describeRace(@Nullable Throwable failure) {
        Race race = classifyRace(failure);
        return race == null ? null : race.description();
    }

    @Nullable
    public static Race classifyRace(@Nullable Throwable failure) {
        Race weak = null;
        for (Throwable current = failure; current != null; current = current.getCause()) {
            Race race = classifyOne(current);
            if (race != null && race.strong()) {
                return race;
            }
            if (race != null && weak == null) {
                weak = race;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return weak;
    }

    // A weak race-shaped failure that a second ticking type now also hit at the same collection
    // caller is treated as strong: two unrelated types failing there points at shared state.
    public static boolean weakRaceRepeats(String caller, @Nullable Object subject) {
        if (subject == null) {
            return false;
        }
        Object first = WEAK_CALLERS.putIfAbsent(caller, subject);
        return first != null && first != subject;
    }

    private static final String THREADING_DETECTOR = 
        net.minecraft.util.ThreadingDetector.class.getName();
    private static final java.util.Set<String> HELPERS =
        java.util.Set.of("java.util.Objects", "java.lang.System", "java.util.Arrays");

    @Nullable
    private static Race classifyOne(Throwable failure) {
        StackTraceElement[] trace = failure.getStackTrace();
        int index = skip(trace, 0, "jdk.internal.", true);
        if (index < trace.length && trace[index].getClassName().equals(THREADING_DETECTOR)) {
            return threadingDetectorRace(trace, index);
        }
        Boolean strong = strength(failure);
        if (strong == null) {
            return null;
        }
        // Collections throw through helpers: ArrayList.get through Objects.checkIndex, and a
        // damaged ArrayList's remove or add through System.arraycopy. Skip those frames so the
        // collection itself is found. The helper called directly by a mod (requireNonNull,
        // Arrays.fill on a short array) stays a mod bug, because the next frame is not a
        // collection.
        index = skipHelpers(trace, index);
        if (index >= trace.length || !collectionClass(trace[index].getClassName())) {
            return null;
        }
        StackTraceElement thrower = trace[index];
        // Helpers inside the collection (Arrays.sort under List.sort) are part of it too, so two
        // unrelated callers of a sort are not taken for one shared caller.
        while (index < trace.length && collectionOrHelper(trace[index].getClassName())) {
            index++;
        }
        String caller = index < trace.length ? frame(trace[index]) : "unknown";
        return new Race(failure.getClass().getSimpleName() + " in " + frame(thrower)
            + ", called from " + caller, strong, caller);
    }

    // TRUE for a strong sign of a race, FALSE for a weak one, null for neither.
    @Nullable
    private static Boolean strength(Throwable failure) {
        if (failure instanceof ConcurrentModificationException
                || failure instanceof ArrayIndexOutOfBoundsException
                || failure instanceof NegativeArraySizeException) {
            return Boolean.TRUE;
        }
        if (failure instanceof IndexOutOfBoundsException
                && !(failure instanceof StringIndexOutOfBoundsException)) {
            return Boolean.FALSE;
        }
        if (failure instanceof NoSuchElementException || failure instanceof ClassCastException
                || failure instanceof NullPointerException) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static Race threadingDetectorRace(StackTraceElement[] trace, int index) {
        int callerIndex = skip(trace, index, THREADING_DETECTOR, false);
        String caller = callerIndex < trace.length ? frame(trace[callerIndex]) : "unknown";
        return new Race("multiple threads accessed a vanilla container, detected in "
            + frame(trace[index]) + ", called from " + caller, true, caller);
    }

    private static boolean collectionOrHelper(String className) {
        return collectionClass(className) || HELPERS.contains(className);
    }

    private static int skipHelpers(StackTraceElement[] trace, int from) {
        int index = from;
        while (index < trace.length && HELPERS.contains(trace[index].getClassName())) {
            index++;
        }
        return index;
    }

    // First index at or after from whose class does not match name (a prefix when prefix is set).
    private static int skip(StackTraceElement[] trace, int from, String name, boolean prefix) {
        int index = from;
        while (index < trace.length && (prefix ? trace[index].getClassName().startsWith(name)
                : trace[index].getClassName().equals(name))) {
            index++;
        }
        return index;
    }

    static boolean collectionClass(String className) {
        if (className.startsWith("it.unimi.dsi.fastutil.")) {
            return true;
        }
        if (!className.startsWith("java.util.")) {
            return false;
        }
        return !className.equals("java.util.Objects")
            && !className.equals("java.util.Arrays")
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
