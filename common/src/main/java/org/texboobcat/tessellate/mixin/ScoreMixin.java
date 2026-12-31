package org.texboobcat.tessellate.mixin;

import javax.annotation.Nullable;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.ScoreBounds;

// Every score starts at zero and changes only through setScore, loading included.
@Mixin(Score.class)
public abstract class ScoreMixin {

    @Shadow
    @Final
    @Nullable
    private Objective objective;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$noteStart(CallbackInfo ci) {
        tessellate$note(0);
    }

    // Before the score changes, so that no search can miss it.
    @Inject(method = "setScore", at = @At("HEAD"))
    private void tessellate$noteChange(int score, CallbackInfo ci) {
        tessellate$note(score);
    }

    @Unique
    private void tessellate$note(int score) {
        if (this.objective != null) {
            ((ScoreBounds.Holder) this.objective).tessellate$scoreBounds().note(score);
        }
    }
}
