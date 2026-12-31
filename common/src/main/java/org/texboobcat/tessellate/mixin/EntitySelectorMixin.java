package org.texboobcat.tessellate.mixin;

import java.util.List;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.mixin.accessor.ScoreboardAccessor;
import org.texboobcat.tessellate.region.ScoreBounds;
import org.texboobcat.tessellate.region.SeenTags;
import org.texboobcat.tessellate.region.SelectorNeeds;
import org.texboobcat.tessellate.region.TypesInTag;

// Ends a search at once when nothing can match it: it asks for a tag that no entity has had since
// the start, or for a score that nobody has. Has a search for a tag of types walk only those.
@Mixin(EntitySelector.class)
public abstract class EntitySelectorMixin implements SelectorNeeds.Holder {

    // With more score holders than this, looking through them costs as much as the search.
    @Unique
    private static final int TESSELLATE$MOST_HOLDERS = 2000;

    @Unique
    @Nullable
    private SelectorNeeds tessellate$needs;

    @Shadow
    @Final
    @Mutable
    private EntityTypeTest<Entity, ?> type;

    @Override
    public void tessellate$setNeeds(SelectorNeeds needs) {
        this.tessellate$needs = needs.isEmpty() ? null : needs;
        // A selector for one type walks that type alone already.
        if (needs.typeTag() != null && !(this.type instanceof EntityType<?>)) {
            ResourceLocation tag = ResourceLocation.tryParse(needs.typeTag());
            if (tag != null) {
                this.type = new TypesInTag(TagKey.create(Registries.ENTITY_TYPE, tag));
            }
        }
    }

    @Inject(method = "addEntities", at = @At("HEAD"), cancellable = true)
    private void tessellate$nothingToFind(List<Entity> found, ServerLevel level, Vec3 at,
            Predicate<Entity> wanted, CallbackInfo ci) {
        if (this.tessellate$needs != null && this.tessellate$needs.cannotBeMet(
                SeenTags::neverSeen, score -> tessellate$nobodyHas(level, score))) {
            ci.cancel();
        }
    }

    @Unique
    private static boolean tessellate$nobodyHas(ServerLevel level, SelectorNeeds.ScoreNeed need) {
        Objective objective = level.getScoreboard().getObjective(need.objective());
        if (objective == null || ((ScoreBounds.Holder) objective).tessellate$scoreBounds()
                .neverIn(need.min(), need.max())) {
            return true;
        }
        var holders = ((ScoreboardAccessor) level.getScoreboard()).tessellate$playerScores();
        if (holders.size() > TESSELLATE$MOST_HOLDERS) {
            return false;
        }
        for (var scores : holders.values()) {
            Score score = scores.get(objective);
            if (score != null && need.isMetBy(score.getScore())) {
                return false;
            }
        }
        return true;
    }
}
