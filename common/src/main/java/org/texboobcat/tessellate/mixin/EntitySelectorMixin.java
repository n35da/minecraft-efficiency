package org.texboobcat.tessellate.mixin;

import java.util.List;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Objective;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.mixin.accessor.ScoreboardAccessor;
import org.texboobcat.tessellate.region.SeenTags;
import org.texboobcat.tessellate.region.SelectorNeeds;

// Ends a search at once when nothing can match it: it asks for a tag that no entity has had since
// the start, or for a score in an objective that nobody has a score in.
@Mixin(EntitySelector.class)
public abstract class EntitySelectorMixin implements SelectorNeeds.Holder {

    // With more score holders than this, looking through them costs as much as the search.
    @Unique
    private static final int TESSELLATE$MOST_HOLDERS = 2000;

    @Unique
    @Nullable
    private SelectorNeeds tessellate$needs;

    @Override
    public void tessellate$setNeeds(@Nullable SelectorNeeds needs) {
        this.tessellate$needs = needs;
    }

    @Inject(method = "addEntities", at = @At("HEAD"), cancellable = true)
    private void tessellate$nothingToFind(List<Entity> found, ServerLevel level, Vec3 at,
            Predicate<Entity> wanted, CallbackInfo ci) {
        if (this.tessellate$needs != null && this.tessellate$needs.cannotBeMet(
                SeenTags::neverSeen, objective -> tessellate$nobodyHas(level, objective))) {
            ci.cancel();
        }
    }

    @Unique
    private static boolean tessellate$nobodyHas(ServerLevel level, String name) {
        Objective objective = level.getScoreboard().getObjective(name);
        if (objective == null) {
            return true;
        }
        var holders = ((ScoreboardAccessor) level.getScoreboard()).tessellate$playerScores();
        if (holders.size() > TESSELLATE$MOST_HOLDERS) {
            return false;
        }
        for (var scores : holders.values()) {
            if (scores.containsKey(objective)) {
                return false;
            }
        }
        return true;
    }
}
