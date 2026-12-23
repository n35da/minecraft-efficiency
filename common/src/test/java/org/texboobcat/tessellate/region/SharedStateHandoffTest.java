package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ConcurrentModificationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedStateHandoffTest {

    @AfterEach
    void reset() {
        SharedStateHandoff.reset();
    }

    private static <T extends Throwable> T thrownAt(T failure, String... frames) {
        StackTraceElement[] trace = new StackTraceElement[frames.length];
        for (int i = 0; i < frames.length; i++) {
            int dot = frames[i].lastIndexOf('.');
            trace[i] = new StackTraceElement(frames[i].substring(0, dot),
                frames[i].substring(dot + 1), null, -1);
        }
        failure.setStackTrace(trace);
        return failure;
    }

    @Test
    void vaultCrashIsRecognisedAsARace() {
        Throwable failure = thrownAt(
            new ArrayIndexOutOfBoundsException("Index -1 out of bounds for length 513"),
            "it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet.add",
            "net.minecraft.server.level.ChunkMap.setChunkUnsaved",
            "net.minecraft.world.level.chunk.LevelChunk.markUnsaved",
            "net.minecraft.world.level.block.entity.vault.VaultBlockEntity$Server.tick");
        assertEquals("ArrayIndexOutOfBoundsException in "
                + "it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet.add, called from "
                + "net.minecraft.server.level.ChunkMap.setChunkUnsaved",
            SharedStateHandoff.describeRace(failure));
    }

    @Test
    void raceIsFoundThroughWrappingExceptions() {
        Throwable cause = thrownAt(new ConcurrentModificationException(),
            "java.util.HashMap$HashIterator.nextNode",
            "java.util.HashMap$KeyIterator.next",
            "com.example.SomeMod.tick");
        Throwable wrapped = new RuntimeException("tick failed for minecraft:vault", cause);
        assertEquals("ConcurrentModificationException in java.util.HashMap$HashIterator.nextNode, "
            + "called from com.example.SomeMod.tick", SharedStateHandoff.describeRace(wrapped));
    }

    @Test
    void jdkPreconditionFramesAreSkipped() {
        Throwable failure = thrownAt(new ArrayIndexOutOfBoundsException(),
            "jdk.internal.util.Preconditions.outOfBounds",
            "java.util.ArrayList.get",
            "com.example.SomeMod.tick");
        assertTrue(SharedStateHandoff.describeRace(failure).startsWith(
            "ArrayIndexOutOfBoundsException in java.util.ArrayList.get"));
    }

    @Test
    void ordinaryModBugsAreNotRaces() {
        Throwable npe = thrownAt(new NullPointerException(), "com.example.SomeMod.tick");
        Throwable illegal = thrownAt(new IllegalStateException("bad state"),
            "it.unimi.dsi.fastutil.longs.LongArrayList.add");
        Throwable objects = thrownAt(new NullPointerException(),
            "java.util.Objects.requireNonNull", "com.example.SomeMod.tick");
        assertNull(SharedStateHandoff.describeRace(npe));
        assertNull(SharedStateHandoff.describeRace(illegal));
        assertNull(SharedStateHandoff.describeRace(objects));
        assertNull(SharedStateHandoff.describeRace(null));
    }

    @Test
    void concurrentCollectionsAreNotTreatedAsRaces() {
        assertFalse(SharedStateHandoff.collectionClass("java.util.concurrent.ConcurrentHashMap"));
        assertFalse(SharedStateHandoff.collectionClass("java.util.stream.ReferencePipeline"));
        assertTrue(SharedStateHandoff.collectionClass("java.util.ArrayList"));
        assertTrue(SharedStateHandoff.collectionClass("it.unimi.dsi.fastutil.objects.ObjectArrayList"));
    }

    @Test
    void countersRecordAndReset() {
        SharedStateHandoff.recordQueuedUnsavedChunk();
        SharedStateHandoff.recordQueuedUnsavedChunk();
        SharedStateHandoff.recordRace("x");
        assertEquals(2, SharedStateHandoff.queuedUnsavedChunks());
        assertEquals(1, SharedStateHandoff.races());
        assertEquals("x", SharedStateHandoff.lastRace());
        SharedStateHandoff.reset();
        assertEquals(0, SharedStateHandoff.queuedUnsavedChunks());
        assertNull(SharedStateHandoff.lastRace());
    }

    @Test
    void strongAndWeakRacesAreSeparated() {
        Throwable cme = thrownAt(new ConcurrentModificationException(),
            "java.util.HashMap$HashIterator.nextNode", "com.example.SomeMod.tick");
        assertTrue(SharedStateHandoff.classifyRace(cme).strong());

        Throwable index = thrownAt(new IndexOutOfBoundsException("Index 5 out of bounds"),
            "jdk.internal.util.Preconditions.outOfBounds",
            "jdk.internal.util.Preconditions.checkIndex",
            "java.util.Objects.checkIndex",
            "java.util.ArrayList.get",
            "com.example.SomeMod.tick");
        SharedStateHandoff.Race weak = SharedStateHandoff.classifyRace(index);
        assertFalse(weak.strong());
        assertEquals("com.example.SomeMod.tick", weak.caller());
        assertTrue(weak.description().startsWith(
            "IndexOutOfBoundsException in java.util.ArrayList.get"));

        Throwable missing = thrownAt(new java.util.NoSuchElementException(),
            "java.util.HashMap$HashIterator.nextNode", "com.example.SomeMod.tick");
        assertFalse(SharedStateHandoff.classifyRace(missing).strong());
    }

    @Test
    void vanillaThreadingDetectorIsAStrongRace() {
        Throwable failure = thrownAt(new IllegalStateException("Accessing PalettedContainer"),
            "net.minecraft.util.ThreadingDetector.makeThreadingException",
            "net.minecraft.util.ThreadingDetector.checkAndLock",
            "net.minecraft.world.level.chunk.PalettedContainer.acquire",
            "com.example.SomeMod.tick");
        SharedStateHandoff.Race race = SharedStateHandoff.classifyRace(failure);
        assertTrue(race.strong());
        assertEquals("net.minecraft.world.level.chunk.PalettedContainer.acquire", race.caller());
    }

    @Test
    void exhaustedIteratorInModCodeIsNotARace() {
        Throwable failure = thrownAt(new java.util.NoSuchElementException(),
            "com.example.SomeMod$Iter.next", "com.example.SomeMod.tick");
        assertNull(SharedStateHandoff.classifyRace(failure));
    }

    @Test
    void weakRaceBecomesStrongWhenASecondTypeFailsAtTheSamePlace() {
        Object first = new Object();
        Object second = new Object();
        assertFalse(SharedStateHandoff.weakRaceRepeats("com.example.Shared.add", first));
        assertFalse(SharedStateHandoff.weakRaceRepeats("com.example.Shared.add", first));
        assertTrue(SharedStateHandoff.weakRaceRepeats("com.example.Shared.add", second));
        assertFalse(SharedStateHandoff.weakRaceRepeats("com.example.Other.add", null));
    }

    @Test
    void damagedArrayListFailingInArraycopyIsAStrongRace() {
        Throwable failure = thrownAt(new ArrayIndexOutOfBoundsException("arraycopy: last source index 12 out of bounds"),
            "java.lang.System.arraycopy",
            "java.util.ArrayList.fastRemove",
            "java.util.ArrayList.remove",
            "com.example.SomeMod.tick");
        SharedStateHandoff.Race race = SharedStateHandoff.classifyRace(failure);
        assertTrue(race.strong());
        assertEquals("com.example.SomeMod.tick", race.caller());
    }

    @Test
    void arraysHelperCalledByAModIsNotARace() {
        Throwable failure = thrownAt(new ArrayIndexOutOfBoundsException("Array index out of range: 5"),
            "java.util.Arrays.rangeCheck",
            "java.util.Arrays.fill",
            "com.example.SomeMod.tick");
        assertNull(SharedStateHandoff.classifyRace(failure));
        assertFalse(SharedStateHandoff.collectionClass("java.util.Arrays"));
    }

    @Test
    void sortFailuresKeepTheirOwnCaller() {
        Throwable failure = thrownAt(new java.util.ConcurrentModificationException(),
            "java.util.ArrayList.sort",
            "java.util.Arrays.sort",
            "java.util.ArrayList.sort",
            "com.example.FirstMod.tick");
        assertEquals("com.example.FirstMod.tick",
            SharedStateHandoff.classifyRace(failure).caller());
    }
}
