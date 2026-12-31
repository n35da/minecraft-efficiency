package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TurnWalkTest {

    private final TurnWalk<Integer> walk = new TurnWalk<>();

    private static ObjectArrayList<Integer> numbers(int size) {
        ObjectArrayList<Integer> list = new ObjectArrayList<>();
        for (int i = 0; i < size; i++) {
            list.add(i);
        }
        return list;
    }

    private List<Integer> tick(ObjectArrayList<Integer> source, int atMost) {
        List<Integer> seen = new ArrayList<>();
        ObjectIterator<Integer> turn = this.walk.iterator(source);
        while (seen.size() < atMost && turn.hasNext()) {
            seen.add(turn.next());
        }
        return seen;
    }

    @Test
    void aSmallServerIsWalkedWholeEveryTick() {
        ObjectArrayList<Integer> source = numbers(TurnWalk.WHOLE);
        assertEquals(source, tick(source, Integer.MAX_VALUE));
        assertEquals(source, tick(source, Integer.MAX_VALUE));
        assertFalse(this.walk.iterator(new ObjectArrayList<>()).hasNext());
    }

    @Test
    void everyMemberHasItsTurnWithinTheGivenTicks() {
        ObjectArrayList<Integer> source = numbers(20_003);
        Set<Integer> seen = new HashSet<>();
        int most = 0;
        for (int tick = 0; tick < TurnWalk.TURNS; tick++) {
            List<Integer> turn = tick(source, Integer.MAX_VALUE);
            most = Math.max(most, turn.size());
            seen.addAll(turn);
        }
        assertEquals(20_003, seen.size());
        assertEquals(2_501, most);
    }

    @Test
    void aTurnThatStoppedEarlyIsContinued() {
        ObjectArrayList<Integer> source = numbers(20_000);
        assertEquals(List.of(0, 1, 2), tick(source, 3));
        assertEquals(List.of(), tick(source, 0));
        assertEquals(List.of(3, 4), tick(source, 2));
    }

    @Test
    void followsANewListAndNeverHandsOutWhatIsGone() {
        ObjectArrayList<Integer> source = numbers(20_000);
        for (int tick = 0; tick < TurnWalk.TURNS - 1; tick++) {
            tick(source, Integer.MAX_VALUE);
        }
        ObjectArrayList<Integer> smaller = numbers(3_000);
        Set<Integer> seen = new HashSet<>();
        for (int tick = 0; tick < 3; tick++) {
            seen.addAll(tick(smaller, Integer.MAX_VALUE));
        }
        assertEquals(new HashSet<>(smaller), seen);
        smaller.add(3_000);
        seen.clear();
        for (int tick = 0; tick < 3; tick++) {
            seen.addAll(tick(smaller, Integer.MAX_VALUE));
        }
        assertTrue(seen.contains(3_000));
    }
}
