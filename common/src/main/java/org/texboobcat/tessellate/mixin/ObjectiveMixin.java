package org.texboobcat.tessellate.mixin;

import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.tessellate.region.NonZeroScores;
import org.texboobcat.tessellate.region.ObjectiveScores;

// Remembers which scores of the objective are not zero, for EntitySelectorMixin.
@Mixin(Objective.class)
public abstract class ObjectiveMixin implements ObjectiveScores {

    @Unique
    private final NonZeroScores<Score> tessellate$nonZero = new NonZeroScores<>(Score::getScore);

    @Override
    public NonZeroScores<Score> tessellate$nonZeroScores() {
        return this.tessellate$nonZero;
    }
}
