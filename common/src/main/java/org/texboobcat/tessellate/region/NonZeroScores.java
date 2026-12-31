package org.texboobcat.tessellate.region;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;

// The scores of one objective that are not zero. Datapacks count things down for every player and
// mob, so an objective may have thousands of scores, nearly always all zero, and ask every tick
// who has one above it. A selector whose range holds none of these scores, nor zero, cannot match.
public final class NonZeroScores<S> {

    // With more than this, looking through them is not worth it.
    private static final int MOST = 256;

    private final Set<S> nonZero = ConcurrentHashMap.newKeySet();
    private final ToIntFunction<S> valueOf;
    private volatile boolean used;

    public NonZeroScores(ToIntFunction<S> valueOf) {
        this.valueOf = valueOf;
    }

    // A new score, which is zero.
    public void created() {
        this.used = true;
    }

    // Before a score changes, so that no search can miss it.
    public void willBe(S score, int value) {
        if (value != 0) {
            this.nonZero.add(score);
        }
    }

    // After a score has changed. When two threads change one score at once, the last call sees the
    // value that stays.
    public void changed(S score) {
        synchronized (score) {
            if (this.valueOf.applyAsInt(score) == 0) {
                this.nonZero.remove(score);
            } else {
                this.nonZero.add(score);
            }
        }
    }

    // A score that is no longer on the scoreboard.
    public void removed(S score) {
        this.nonZero.remove(score);
    }

    // True only if no score is from min to max, both included.
    public boolean noneIn(int min, int max) {
        if (!this.used) {
            return true;
        }
        if (min <= 0 && max >= 0 || this.nonZero.size() > MOST) {
            return false;
        }
        for (S score : this.nonZero) {
            int value = this.valueOf.applyAsInt(score);
            if (value >= min && value <= max) {
                return false;
            }
        }
        return true;
    }
}
