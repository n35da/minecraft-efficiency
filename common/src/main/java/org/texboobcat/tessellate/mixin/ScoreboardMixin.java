package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.function.Consumer;
import net.minecraft.world.scores.ScoreAccess;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

// The scoreboard is one server-wide map. Kills, health, food, armour and statistics update the
// scores of every objective with that criterion from the tick of the entity or player, which runs
// on a region worker, so two regions could write the map at once. Those updates are replayed on
// the main thread at the end of the tick instead.
@Mixin(Scoreboard.class)
public abstract class ScoreboardMixin {

    @WrapMethod(method = "forAllPlayerScores")
    private void tessellate$deferWorkerScores(ObjectiveCriteria criteria, ScoreHolder holder,
            Consumer<ScoreAccess> action, Operation<Void> original) {
        if (Config.regionsEnabled && RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                () -> original.call(criteria, holder, action));
            return;
        }
        original.call(criteria, holder, action);
    }
}
