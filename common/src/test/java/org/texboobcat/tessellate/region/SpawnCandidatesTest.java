package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

// Vanilla's spawn distance: chunk centre (block 8) to the player's x and z, strictly below 128.
class SpawnCandidatesTest {

    @Test
    void exactly128BlocksIsTooFarAndJustBelowIsClose() {
        // Chunk 0's centre is at 8, 8.
        assertFalse(SpawnCandidates.anyClose(new double[] {136.0}, new double[] {8.0}, 1, 0, 0));
        assertTrue(SpawnCandidates.anyClose(new double[] {135.999}, new double[] {8.0}, 1, 0, 0));
    }

    @Test
    void usesTheChunkCentreAndNegativeCoordinates() {
        // Chunk -1's centre is at -8.
        assertTrue(SpawnCandidates.anyClose(new double[] {-8.0 + 127.0}, new double[] {-8.0}, 1, -1, -1));
        assertFalse(SpawnCandidates.anyClose(new double[] {-8.0 + 128.0}, new double[] {-8.0}, 1, -1, -1));
    }

    @Test
    void anyOfSeveralPlayersCountsAndNoPlayersMeansNoCandidate() {
        double[] xs = {10_000.0, 8.0};
        double[] zs = {10_000.0, 8.0};
        assertTrue(SpawnCandidates.anyClose(xs, zs, 2, 0, 0));
        assertFalse(SpawnCandidates.anyClose(xs, zs, 1, 0, 0));
        assertFalse(SpawnCandidates.anyClose(xs, zs, 0, 0, 0));
    }

    @Test
    void diagonalDistanceIsEuclidean() {
        // 90.6 blocks on both axes is about 128.1 in a straight line.
        assertFalse(SpawnCandidates.anyClose(new double[] {8.0 + 90.6}, new double[] {8.0 + 90.6}, 1, 0, 0));
        assertTrue(SpawnCandidates.anyClose(new double[] {8.0 + 90.0}, new double[] {8.0 + 90.0}, 1, 0, 0));
    }
}
