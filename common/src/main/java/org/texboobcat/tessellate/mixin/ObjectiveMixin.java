package org.texboobcat.tessellate.mixin;

import net.minecraft.world.scores.Objective;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.tessellate.region.ScoreBounds;

// Remembers which scores the objective has seen, for EntitySelectorMixin.
@Mixin(Objective.class)
public abstract class ObjectiveMixin implements ScoreBounds.Holder {

    @Unique
    private final ScoreBounds tessellate$bounds = new ScoreBounds();

    @Override
    public ScoreBounds tessellate$scoreBounds() {
        return this.tessellate$bounds;
    }
}
