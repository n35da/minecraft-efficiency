package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicLong;

// Every tick with time to spare, vanilla looks at every loaded chunk for changed ones to save, at
// most 20 of them. With players spread out on the PC (q61) that took 5.6 ms a tick, of which the
// saving itself took 0.6. This hands out the chunks in turns: each tick goes on where the last one
// stopped and looks at an eighth of them, so a changed chunk is found at most TURNS ticks with
// spare time later. Vanilla waits 10 seconds before it saves the same chunk again anyway. Autosave
// and the save at a stop go through all chunks by themselves and don't use this.
public final class TurnWalk<T> {

    static final int TURNS = 8;
    // With this many or fewer the walk costs next to nothing, so it stays whole.
    static final int WHOLE = 1024;

    private static final AtomicLong WALKS = new AtomicLong();
    private static final AtomicLong LEFT_OUT = new AtomicLong();

    private Object source;
    private Object[] members = new Object[0];
    private int next;

    // Vanilla makes a new map, and so a new collection, whenever a chunk is added or removed.
    public ObjectIterator<T> iterator(ObjectCollection<T> current) {
        if (this.source != current || this.members.length != current.size()) {
            this.source = current;
            this.members = current.toArray();
        }
        int size = this.members.length;
        if (this.next >= size) {
            this.next = 0;
        }
        int share = size <= WHOLE ? size : Math.max(WHOLE, (size + TURNS - 1) / TURNS);
        WALKS.incrementAndGet();
        LEFT_OUT.addAndGet(size - share);
        return new Turn(share);
    }

    private final class Turn implements ObjectIterator<T> {

        private int left;

        private Turn(int share) {
            this.left = share;
        }

        @Override
        public boolean hasNext() {
            return this.left > 0;
        }

        @Override
        @SuppressWarnings("unchecked")
        public T next() {
            if (this.left <= 0) {
                throw new NoSuchElementException();
            }
            this.left--;
            T member = (T) TurnWalk.this.members[TurnWalk.this.next];
            TurnWalk.this.next = (TurnWalk.this.next + 1) % TurnWalk.this.members.length;
            return member;
        }
    }

    public static long walks() {
        return WALKS.get();
    }

    public static long leftOut() {
        return LEFT_OUT.get();
    }
}
