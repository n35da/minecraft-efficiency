package org.texboobcat.tessellate.region;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// The names of all entity tags given to any entity since the game started, loaded ones included.
// A selector that asks for a tag no entity ever had cannot find anything, so it need not look.
// A name is never forgotten: that only costs a search that vanilla makes too.
public final class SeenTags {

    // A pack that makes up a new tag for every player or item would fill the set for ever.
    static final int MOST_NAMES = 20_000;

    private static final Set<String> NAMES = ConcurrentHashMap.newKeySet();
    private static volatile boolean reliable = true;

    private SeenTags() {
    }

    public static void note(String tag) {
        if (NAMES.contains(tag) || !reliable) {
            return;
        }
        if (NAMES.size() >= MOST_NAMES) {
            giveUp();
            return;
        }
        NAMES.add(tag);
    }

    public static boolean neverSeen(String tag) {
        return reliable && !NAMES.contains(tag);
    }

    // Some entities keep their tags where this cannot see them, so nothing may be ruled out.
    public static void giveUp() {
        reliable = false;
        NAMES.clear();
    }

    static void resetForTest() {
        NAMES.clear();
        reliable = true;
    }

    // An entity's own set. Its tags are also written through Entity.getTags(), by commands, by
    // loading and by mods, so the set itself takes note.
    public static final class Holder extends HashSet<String> {
        private static final long serialVersionUID = 1L;

        public Holder(Collection<String> tags) {
            super(Math.max(16, tags.size() * 2));
            addAll(tags);
        }

        @Override
        public boolean add(String tag) {
            note(tag);
            return super.add(tag);
        }
    }
}
