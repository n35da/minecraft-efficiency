package org.texboobcat.tessellate.mixin;

import javax.annotation.Nullable;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.ObjectiveScores;

// Every score starts at zero and changes only through setScore, loading included.
@Mixin(Score.class)
public abstract class ScoreMixin {

    @Shadow
    @Final
    @Nullable
    private Objective objective;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$noteStart(CallbackInfo ci) {
        if (this.objective != null) {
            ObjectiveScores.of(this.objective).created();
        }
    }

    @Inject(method = "setScore", at = @At("HEAD"))
    private void tessellate$beforeChange(int value, CallbackInfo ci) {
        if (this.objective != null) {
            ObjectiveScores.of(this.objective).willBe((Score) (Object) this, value);
        }
    }

    @Inject(method = "setScore", at = @At("RETURN"))
    private void tessellate$afterChange(int value, CallbackInfo ci) {
        if (this.objective != null) {
            ObjectiveScores.of(this.objective).changed((Score) (Object) this);
        }
    }
}
