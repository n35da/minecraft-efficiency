package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.Map;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.ObjectiveScores;
import org.texboobcat.tessellate.region.RegionWorkers;

// The scoreboard is one server-wide map. Kills, health, food, armour and statistics update the
// scores of every objective with that criterion from the tick of the entity or player, which runs
// on a region worker, so two regions could write the map at once. Those updates are replayed on
// the main thread at the end of the tick instead.
@Mixin(Scoreboard.class)
public abstract class ScoreboardMixin {

    @Shadow
    @Final
    private Map<String, Map<Objective, Score>> playerScores;

    @WrapMethod(method = "forAllObjectives")
    private void tessellate$deferWorkerScores(ObjectiveCriteria criteria, String name,
            Consumer<Score> action, Operation<Void> original) {
        if (Config.regionsEnabled && RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                () -> original.call(criteria, name, action));
            return;
        }
        original.call(criteria, name, action);
    }

    // objective: null for every score of that name.
    @Inject(method = "resetPlayerScore", at = @At("HEAD"))
    private void tessellate$forgetScores(String name, @Nullable Objective objective,
            CallbackInfo ci) {
        Map<Objective, Score> scores = this.playerScores.get(name);
        if (scores == null) {
            return;
        }
        if (objective == null) {
            scores.forEach((each, score) -> ObjectiveScores.of(each).removed(score));
        } else if (scores.get(objective) != null) {
            ObjectiveScores.of(objective).removed(scores.get(objective));
        }
    }
}
