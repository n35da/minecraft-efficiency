package org.texboobcat.tessellate.region;

// The lowest and the highest score anyone has had in one objective since it was made or loaded. A
// selector whose range lies outside cannot match. Datapacks count things down for every player and
// mob, so an objective may have thousands of scores, nearly always all zero. The bounds never
// shrink: that only costs a search that vanilla makes too.
public final class ScoreBounds {

    private volatile int lowest = Integer.MAX_VALUE;
    private volatile int highest = Integer.MIN_VALUE;

    public void note(int score) {
        if (score >= this.lowest && score <= this.highest) {
            return;
        }
        synchronized (this) {
            this.lowest = Math.min(this.lowest, score);
            this.highest = Math.max(this.highest, score);
        }
    }

    public boolean neverIn(int min, int max) {
        return this.highest < min || this.lowest > max;
    }

    // Implemented by Objective.
    public interface Holder {
        ScoreBounds tessellate$scoreBounds();
    }
}
