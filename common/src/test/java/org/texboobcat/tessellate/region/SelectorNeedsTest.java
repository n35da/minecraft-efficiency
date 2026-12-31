package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SelectorNeedsTest {

    @BeforeEach
    @AfterEach
    void forget() {
        SeenTags.resetForTest();
    }

    private static SelectorNeeds needs(String... options) {
        SelectorNeeds needs = new SelectorNeeds();
        for (String option : options) {
            needs.read(option);
        }
        return needs;
    }

    private static boolean cannotBeMet(SelectorNeeds needs, Set<String> tags, Set<String> scores) {
        return needs.cannotBeMet(tag -> !tags.contains(tag), score -> !scores.contains(score));
    }

    @Test
    void aTagNobodyHasEndsTheSearch() {
        SelectorNeeds needs = needs("tag=in.boss", "tag = +a-b_C.1");
        assertTrue(cannotBeMet(needs, Set.of("in.boss"), Set.of()));
        assertFalse(cannotBeMet(needs, Set.of("in.boss", "+a-b_C.1"), Set.of()));
    }

    @Test
    void negatedAndEmptyTagsAreNoNeeds() {
        assertTrue(needs("tag=!x", "tag= !x", "tag=", "tag=!").isEmpty());
        assertTrue(needs("team=x", "name=tag", "type=#a:tag").isEmpty());
    }

    @Test
    void everyObjectiveIsNeeded() {
        SelectorNeeds needs = needs("scores = { in.frozen = 1.. ,b=..5, c=-3..4 }");
        assertFalse(cannotBeMet(needs, Set.of(), Set.of("in.frozen", "b", "c")));
        for (String missing : List.of("in.frozen", "b", "c")) {
            Set<String> others = new java.util.HashSet<>(Set.of("in.frozen", "b", "c"));
            others.remove(missing);
            assertTrue(cannotBeMet(needs, Set.of(), others), missing);
        }
        assertTrue(needs("scores={}").isEmpty());
    }

    @Test
    void anEntitysSetNotesEveryWayInAndForgetsNothing() {
        assertTrue(SeenTags.neverSeen("loaded"));
        SeenTags.Holder tags = new SeenTags.Holder(Set.of("loaded"));
        tags.addAll(List.of("a", "b"));
        tags.add("c");
        tags.clear();
        for (String tag : List.of("loaded", "a", "b", "c")) {
            assertFalse(SeenTags.neverSeen(tag), tag);
        }
        assertTrue(SeenTags.neverSeen("d"));
    }

    @Test
    void rulesNothingOutOnceItCannotKnow() {
        SeenTags.giveUp();
        assertFalse(SeenTags.neverSeen("d"));
        SeenTags.resetForTest();
        for (int i = 0; i <= SeenTags.MOST_NAMES; i++) {
            SeenTags.note("t" + i);
        }
        assertFalse(SeenTags.neverSeen("d"));
    }
}
