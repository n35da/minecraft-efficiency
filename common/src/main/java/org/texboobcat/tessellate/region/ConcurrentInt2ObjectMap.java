package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.objects.AbstractObjectCollection;
import it.unimi.dsi.fastutil.objects.AbstractObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import it.unimi.dsi.fastutil.ints.AbstractInt2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import javax.annotation.Nullable;

// An Int2ObjectMap that tolerates concurrent writes and iteration.
//
// fastutil ships no concurrent primitive map, and its synchronized wrapper is not enough here:
// it makes each call atomic but still requires the caller to hold the lock across an iteration,
// which vanilla does not do when it walks the level's entity list.
//
// Lookups by key are answered by a ConcurrentHashMap, so keys are boxed. This is installed only
// when the entity-storage split is enabled; disabling the split keeps vanilla's
// Int2ObjectLinkedOpenHashMap.
//
// values() yields the values in the order they were added, as vanilla's linked map does, so a
// command that takes the first match of an unsorted query picks the entity vanilla would. It
// walks an array that is copied only after a change: datapack selectors walk every entity of the
// server dozens of times a tick. An entity added after the walk began is not part of it, and one
// removed since is left out.
public final class ConcurrentInt2ObjectMap<V> extends AbstractInt2ObjectMap<V> {

    private final ConcurrentHashMap<Integer, V> backing = new ConcurrentHashMap<>();
    // Guarded by itself.
    private final Int2ObjectLinkedOpenHashMap<V> ordered = new Int2ObjectLinkedOpenHashMap<>();
    // Null after a change, until the next walk.
    @Nullable
    private volatile Snapshot<V> snapshot;

    private static final class Snapshot<V> {
        private static final int[] NO_KEYS = {};
        private static final Object[] NO_VALUES = {};

        private final int[] keys;
        private final Object[] values;
        // The snapshot of the whole map that this one is a part of, or itself.
        private final Snapshot<V> whole;
        // The parts of a whole snapshot, by group. Null until one is asked for.
        @Nullable
        private volatile Map<Object, Snapshot<V>> groups;

        private Snapshot(int[] keys, Object[] values, @Nullable Snapshot<V> whole) {
            this.keys = keys;
            this.values = values;
            this.whole = whole == null ? this : whole;
        }

        @SuppressWarnings("unchecked")
        private V value(int i) {
            return (V) this.values[i];
        }

        private Snapshot<V> group(Object group, Function<? super V, ?> groupOf) {
            Map<Object, Snapshot<V>> known = this.groups;
            if (known == null) {
                // Two threads may both do this; they get the same answer.
                known = split(groupOf);
                this.groups = known;
            }
            Snapshot<V> found = known.get(group);
            return found == null ? new Snapshot<>(NO_KEYS, NO_VALUES, this) : found;
        }

        private Map<Object, Snapshot<V>> split(Function<? super V, ?> groupOf) {
            Map<Object, IntArrayList> members = new IdentityHashMap<>();
            for (int i = 0; i < this.keys.length; i++) {
                members.computeIfAbsent(groupOf.apply(value(i)), g -> new IntArrayList()).add(i);
            }
            Map<Object, Snapshot<V>> parts = new IdentityHashMap<>();
            members.forEach((group, at) -> {
                int[] partKeys = new int[at.size()];
                Object[] partValues = new Object[at.size()];
                for (int i = 0; i < partKeys.length; i++) {
                    partKeys[i] = this.keys[at.getInt(i)];
                    partValues[i] = this.values[at.getInt(i)];
                }
                parts.put(group, new Snapshot<>(partKeys, partValues, this));
            });
            return parts;
        }
    }

    // The values of one group, in the order of values(). Groups are compared by identity. Every
    // call must pass the same groupOf, and a value must stay in its group. Asking for many groups
    // between two changes sorts the values once, however many are asked for.
    public ObjectCollection<V> valuesOf(Object group, Function<? super V, ?> groupOf) {
        Snapshot<V> part = currentSnapshot().group(group, groupOf);
        return new AbstractObjectCollection<>() {
            @Override
            public ObjectIterator<V> iterator() {
                return new ValueIterator(part);
            }

            @Override
            public int size() {
                return part.keys.length;
            }
        };
    }

    private Snapshot<V> currentSnapshot() {
        Snapshot<V> current = this.snapshot;
        if (current != null) {
            return current;
        }
        synchronized (this.ordered) {
            current = this.snapshot;
            if (current == null) {
                current = new Snapshot<>(this.ordered.keySet().toIntArray(),
                    this.ordered.values().toArray(), null);
                this.snapshot = current;
            }
            return current;
        }
    }

    @Override
    public V get(int key) {
        V value = this.backing.get(key);
        return value == null ? this.defRetValue : value;
    }

    @Override
    public V put(int key, V value) {
        V previous;
        synchronized (this.ordered) {
            previous = this.backing.put(key, value);
            this.ordered.put(key, value);
            this.snapshot = null;
        }
        return previous == null ? this.defRetValue : previous;
    }

    @Override
    public V remove(int key) {
        V previous;
        synchronized (this.ordered) {
            previous = this.backing.remove(key);
            if (previous != null) {
                this.ordered.remove(key);
                this.snapshot = null;
            }
        }
        return previous == null ? this.defRetValue : previous;
    }

    @Override
    public boolean containsKey(int key) {
        return this.backing.containsKey(key);
    }

    @Override
    public boolean containsValue(Object value) {
        return this.backing.containsValue(value);
    }

    @Override
    public int size() {
        return this.backing.size();
    }

    @Override
    public boolean isEmpty() {
        return this.backing.isEmpty();
    }

    @Override
    public void clear() {
        synchronized (this.ordered) {
            this.backing.clear();
            this.ordered.clear();
            this.snapshot = null;
        }
    }

    // Overridden rather than derived from the entry set, which would allocate one entry object per
    // element. This is the collection getAllEntities() returns, walked once per tick by
    // mob-cap counting, so deriving it would add garbage proportional to the entity count.
    @Override
    public ObjectCollection<V> values() {
        return new AbstractObjectCollection<>() {
            @Override
            public ObjectIterator<V> iterator() {
                return new ValueIterator(currentSnapshot());
            }

            @Override
            public int size() {
                return backing.size();
            }
        };
    }

    @Override
    public ObjectSet<Int2ObjectMap.Entry<V>> int2ObjectEntrySet() {
        return new AbstractObjectSet<>() {
            @Override
            public ObjectIterator<Int2ObjectMap.Entry<V>> iterator() {
                Iterator<Map.Entry<Integer, V>> entries = backing.entrySet().iterator();
                return new ObjectIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return entries.hasNext();
                    }

                    @Override
                    public Int2ObjectMap.Entry<V> next() {
                        Map.Entry<Integer, V> entry = entries.next();
                        return new BasicEntry<>(entry.getKey().intValue(), entry.getValue());
                    }
                };
            }

            @Override
            public int size() {
                return backing.size();
            }
        };
    }

    private final class ValueIterator implements ObjectIterator<V> {

        private final Snapshot<V> walked;
        private int next;
        private int last = -1;
        // hasNext() said yes to values[next]: next() must return it even if another thread has
        // removed it in between.
        private boolean promised;

        private ValueIterator(Snapshot<V> walked) {
            this.walked = walked;
        }

        @Override
        public boolean hasNext() {
            if (this.promised) {
                return true;
            }
            // Once the map has changed, each value is checked before it is handed out.
            while (this.next < this.walked.keys.length && snapshot != this.walked.whole
                && backing.get(this.walked.keys[this.next]) != this.walked.values[this.next]) {
                this.next++;
            }
            this.promised = this.next < this.walked.keys.length;
            return this.promised;
        }

        @Override
        public V next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            this.promised = false;
            this.last = this.next++;
            return this.walked.value(this.last);
        }

        @Override
        public void remove() {
            if (this.last < 0) {
                throw new IllegalStateException();
            }
            ConcurrentInt2ObjectMap.this.remove(this.walked.keys[this.last]);
            this.last = -1;
        }
    }
}
