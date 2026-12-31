package org.texboobcat.tessellate.region;

import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;

// Implemented by Objective.
public interface ObjectiveScores {

    NonZeroScores<Score> tessellate$nonZeroScores();

    static NonZeroScores<Score> of(Objective objective) {
        return ((ObjectiveScores) objective).tessellate$nonZeroScores();
    }
}
