package org.texboobcat.tessellate.region;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.BooleanSupplier;

// Atomic global/local mob-cap reservations. Kept free of Minecraft types so the race-prone
// check-and-increment rule has a small deterministic unit test.
//
// Every change happens under this object's lock, so a reservation is still checked and taken in
// one step. canReserve, the cheap pre-check that runs for every chunk and category, reads the
// counts without the lock (q29: waiting for the lock was 13% of the workers' busy time while
// spawning). It sees each count as it was at some moment during the call, as if the check had
// run a little earlier or later among the other regions' reservations; tryReserve checks again
// under the lock, so the caps hold exactly.
final class NaturalSpawnReservations {

    final class Reservation implements AutoCloseable {
        private final int category;
        private final int[] players;
        private final Runnable rollback;
        private boolean finished;

        private Reservation(int category, int[] players, Runnable rollback) {
            this.category = category;
            this.players = players;
            this.rollback = rollback;
        }

        void commit() {
            synchronized (NaturalSpawnReservations.this) {
                this.finished = true;
            }
        }

        @Override
        public void close() {
            synchronized (NaturalSpawnReservations.this) {
                if (this.finished) {
                    return;
                }
                this.finished = true;
                globalCounts.decrementAndGet(this.category);
                for (int player : this.players) {
                    localCounts[player].decrementAndGet(this.category);
                }
                this.rollback.run();
            }
        }
    }

    private final AtomicIntegerArray globalCounts;
    private final int[] globalLimits;
    private final AtomicIntegerArray[] localCounts;
    private final int[] localLimits;

    NaturalSpawnReservations(int[] globalCounts, int[] globalLimits, int[][] localCounts,
                             int[] localLimits) {
        this.globalCounts = new AtomicIntegerArray(globalCounts);
        this.globalLimits = Arrays.copyOf(globalLimits, globalLimits.length);
        this.localCounts = Arrays.stream(localCounts).map(AtomicIntegerArray::new)
            .toArray(AtomicIntegerArray[]::new);
        this.localLimits = Arrays.copyOf(localLimits, localLimits.length);
    }

    boolean canReserve(int category, int[] players) {
        if (this.globalCounts.get(category) >= this.globalLimits[category]) {
            return false;
        }
        for (int player : players) {
            if (this.localCounts[player].get(category) < this.localLimits[category]) {
                return true;
            }
        }
        return false;
    }

    synchronized Reservation tryReserve(int category, int[] players,
                                        BooleanSupplier extraAdmission,
                                        Runnable extraReservation, Runnable extraRollback) {
        if (!canReserve(category, players) || !extraAdmission.getAsBoolean()) {
            return null;
        }
        this.globalCounts.incrementAndGet(category);
        for (int player : players) {
            this.localCounts[player].incrementAndGet(category);
        }
        try {
            extraReservation.run();
        } catch (Throwable failure) {
            this.globalCounts.decrementAndGet(category);
            for (int player : players) {
                this.localCounts[player].decrementAndGet(category);
            }
            throw failure;
        }
        return new Reservation(category, Arrays.copyOf(players, players.length), extraRollback);
    }

    int globalCount(int category) {
        return this.globalCounts.get(category);
    }

    int localCount(int player, int category) {
        return this.localCounts[player].get(category);
    }
}
