package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class NonZeroScoresTest {

    private final NonZeroScores<AtomicInteger> scores = new NonZeroScores<>(AtomicInteger::get);

    private AtomicInteger score(int value) {
        AtomicInteger score = new AtomicInteger();
        this.scores.created();
        set(score, value);
        return score;
    }

    private void set(AtomicInteger score, int value) {
        this.scores.willBe(score, value);
        score.set(value);
        this.scores.changed(score);
    }

    @Test
    void withoutScoresNothingMatches() {
        assertTrue(this.scores.noneIn(Integer.MIN_VALUE, Integer.MAX_VALUE));
        assertTrue(this.scores.noneIn(0, 0));
    }

    @Test
    void zeroIsNeverRuledOut() {
        score(0);
        assertTrue(this.scores.noneIn(1, Integer.MAX_VALUE));
        assertTrue(this.scores.noneIn(Integer.MIN_VALUE, -1));
        assertFalse(this.scores.noneIn(0, 0));
        assertFalse(this.scores.noneIn(-1, 3));
    }

    @Test
    void aCountdownIsOverWhenItReachesZero() {
        AtomicInteger score = score(2);
        assertFalse(this.scores.noneIn(1, Integer.MAX_VALUE));
        assertTrue(this.scores.noneIn(3, 9));
        set(score, 1);
        assertFalse(this.scores.noneIn(1, Integer.MAX_VALUE));
        set(score, 0);
        assertTrue(this.scores.noneIn(1, Integer.MAX_VALUE));
        set(score, -4);
        assertFalse(this.scores.noneIn(-4, -4));
        assertTrue(this.scores.noneIn(1, Integer.MAX_VALUE));
        this.scores.removed(score);
        assertTrue(this.scores.noneIn(-4, -4));
    }

    @Test
    void aScoreIsSeenWhileItChanges() {
        AtomicInteger score = score(0);
        this.scores.willBe(score, 5);
        score.set(5);
        assertFalse(this.scores.noneIn(5, 5));
    }

    @Test
    void manyScoresAreNotLookedThrough() {
        for (int i = 0; i < 300; i++) {
            score(7);
        }
        assertFalse(this.scores.noneIn(9, 9));
    }
}
