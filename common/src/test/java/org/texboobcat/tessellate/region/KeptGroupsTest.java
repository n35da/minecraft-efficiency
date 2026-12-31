package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import org.junit.jupiter.api.Test;

class KeptGroupsTest {

    private final KeptGroups<String> kept = new KeptGroups<>();
    private final List<String> asked = new ArrayList<>();
    // "2:furnace" belongs to region 2, "-1:hopper" to none, "?:x" can't be placed.
    private final ToIntFunction<String> groupOf = name -> {
        this.asked.add(name);
        String group = name.substring(0, name.indexOf(':'));
        return "?".equals(group) ? KeptGroups.UNPLACED : Integer.parseInt(group);
    };

    @Test
    void asksOnlyForNewMembersWhileNothingElseChanges() {
        List<String> source = new ArrayList<>(List.of("1:a", "2:b", "-1:c", "1:d"));
        Map<Integer, List<String>> first = this.kept.groups(source, 7, this.groupOf);
        assertEquals(Map.of(1, List.of("1:a", "1:d"), 2, List.of("2:b"), -1, List.of("-1:c")),
            first);
        this.asked.clear();
        assertSame(first, this.kept.groups(source, 7, this.groupOf));
        assertEquals(List.of(), this.asked);
        source.add("2:e");
        assertEquals(List.of("2:b", "2:e"), this.kept.groups(source, 7, this.groupOf).get(2));
        assertEquals(List.of("2:e"), this.asked);
    }

    @Test
    void sortsAgainAfterARegionChangeOrARemoval() {
        List<String> source = new ArrayList<>(List.of("1:a", "2:b", "1:c"));
        this.kept.groups(source, 7, this.groupOf);
        assertTrue(this.kept.holds(source, 7));
        assertFalse(this.kept.holds(source, 8));
        source.remove("1:c");
        assertFalse(this.kept.holds(source, 7));
        source.add("2:d");
        assertFalse(this.kept.holds(source, 7), "the same size, but another last member");
        assertEquals(Map.of(1, List.of("1:a"), 2, List.of("2:b", "2:d")),
            this.kept.groups(source, 7, this.groupOf));
        source.remove("1:a");
        source.add("2:d");
        this.kept.forget();
        assertFalse(this.kept.holds(source, 7));
        assertEquals(Map.of(2, List.of("2:b", "2:d", "2:d")),
            this.kept.groups(source, 7, this.groupOf));
    }

    @Test
    void asksAgainForWhatCouldNotBePlaced() {
        List<String> source = new ArrayList<>(List.of("1:a", "?:b"));
        assertEquals(List.of("?:b"), this.kept.groups(source, 7, this.groupOf).get(-1));
        assertFalse(this.kept.holds(source, 7));
    }

    @Test
    void findsAChangeThatNobodyReported() {
        List<String> source = new ArrayList<>(List.of("1:a", "2:b", "1:c"));
        this.kept.groups(source, 7, this.groupOf);
        source.set(0, "2:x");
        long before = KeptGroups.mismatches();
        KeptGroups.checkEveryTick = true;
        try {
            assertEquals(Map.of(1, List.of("1:c"), 2, List.of("2:x", "2:b")),
                this.kept.groups(source, 7, this.groupOf));
            assertEquals(before + 1, KeptGroups.mismatches());
            this.kept.groups(source, 7, this.groupOf);
            assertEquals(before + 1, KeptGroups.mismatches());
        } finally {
            KeptGroups.checkEveryTick = false;
        }
    }

    @Test
    void anEmptyListCanGrow() {
        List<String> source = new ArrayList<>();
        assertTrue(this.kept.groups(source, 7, this.groupOf).isEmpty());
        source.add("1:a");
        assertTrue(this.kept.holds(source, 7));
        assertEquals(Map.of(1, List.of("1:a")), this.kept.groups(source, 7, this.groupOf));
    }
}
