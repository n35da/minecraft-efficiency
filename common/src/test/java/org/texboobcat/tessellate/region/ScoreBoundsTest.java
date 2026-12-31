package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ScoreBoundsTest {

    @Test
    void withoutScoresNothingMatches() {
        assertTrue(new ScoreBounds().neverIn(Integer.MIN_VALUE + 1, Integer.MAX_VALUE));
        assertTrue(new ScoreBounds().neverIn(0, 0));
    }

    @Test
    void onlyRangesOutsideWhatWasSeenAreRuledOut() {
        ScoreBounds bounds = new ScoreBounds();
        bounds.note(0);
        assertTrue(bounds.neverIn(1, Integer.MAX_VALUE));
        assertTrue(bounds.neverIn(Integer.MIN_VALUE, -1));
        assertFalse(bounds.neverIn(0, 0));
        assertFalse(bounds.neverIn(Integer.MIN_VALUE, Integer.MAX_VALUE));
        bounds.note(5);
        assertFalse(bounds.neverIn(1, Integer.MAX_VALUE));
        assertTrue(bounds.neverIn(6, 9));
        bounds.note(-2);
        bounds.note(0);
        assertFalse(bounds.neverIn(-9, -2));
        assertTrue(bounds.neverIn(-9, -3));
    }
}
