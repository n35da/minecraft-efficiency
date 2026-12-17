package org.texboobcat.tessellate.guard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

// Records ownership violations, collapsing repeats from the same call site.
//
// A single bad mod handler can violate thousands of times per tick, so the log counts every
// occurrence but stores one entry per distinct site. Thread-safe: violations originate on region
// worker threads.
public final class ViolationLog {

    // One distinct violating call site.
    public static final class Entry {
        private final int regionId;
        private final String levelKey;
        private final int chunkX;
        private final int chunkZ;
        private final Ownership.Mode mode;
        private final String site;
        private final String subject;
        private final AtomicLong count = new AtomicLong();

        Entry(int regionId, String levelKey, int chunkX, int chunkZ, Ownership.Mode mode, String site,
              String subject) {
            this.regionId = regionId;
            this.levelKey = levelKey;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.mode = mode;
            this.site = site;
            this.subject = subject;
        }

        public int regionId() {
            return this.regionId;
        }

        public String levelKey() {
            return this.levelKey;
        }

        public int chunkX() {
            return this.chunkX;
        }

        public int chunkZ() {
            return this.chunkZ;
        }

        public Ownership.Mode mode() {
            return this.mode;
        }

        public String site() {
            return this.site;
        }

        // The entity or block-entity type being ticked when the violation happened, or "unknown".
        public String subject() {
            return this.subject;
        }

        public long count() {
            return this.count.get();
        }

        void increment() {
            this.count.incrementAndGet();
        }
    }

    private final Map<String, Entry> bySite = new ConcurrentHashMap<>();
    private final AtomicLong total = new AtomicLong();
    private final AtomicLong unsampled = new AtomicLong();

    public void record(int regionId, String levelKey, int chunkX, int chunkZ, Ownership.Mode mode, String site) {
        record(regionId, levelKey, chunkX, chunkZ, mode, site, "unknown");
    }

    // Records one violation. Returns true the first time this site, subject and mode are seen,
    // so the caller can log a new problem once instead of on every repeat.
    public boolean record(int regionId, String levelKey, int chunkX, int chunkZ, Ownership.Mode mode,
                          String site, String subject) {
        this.total.incrementAndGet();
        boolean[] created = new boolean[1];
        String key = "unknown".equals(subject) ? site : site + "|" + subject + "|" + mode;
        this.bySite
            .computeIfAbsent(key, ignored -> {
                created[0] = true;
                return new Entry(regionId, levelKey, chunkX, chunkZ, mode, site, subject);
            })
            .increment();
        return created[0];
    }

    // A violation that was counted but not attributed to a call site, because walking the stack
    // for every repeat of a hot violation would cost more than the tick itself.
    public void recordUnsampled() {
        this.total.incrementAndGet();
        this.unsampled.incrementAndGet();
    }

    public long unsampled() {
        return this.unsampled.get();
    }

    public long total() {
        return this.total.get();
    }

    public int distinctSites() {
        return this.bySite.size();
    }

    // Distinct sites, most frequent first.
    public List<Entry> entries() {
        List<Entry> list = new ArrayList<>(this.bySite.values());
        list.sort((a, b) -> Long.compare(b.count(), a.count()));
        return Collections.unmodifiableList(list);
    }

    public void clear() {
        this.bySite.clear();
        this.total.set(0);
        this.unsampled.set(0);
    }
}
