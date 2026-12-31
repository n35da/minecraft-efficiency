package org.texboobcat.tessellate.mixin;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.SeenTags;

// Keeps the names of all tags ever given to an entity, for EntitySelectorMixin. Applied late, so a
// mod that puts a set of its own here is seen, and nothing is then ruled out.
@Mixin(value = Entity.class, priority = 2000)
public abstract class EntityTagsMixin {

    @Shadow
    @Final
    @Mutable
    private Set<String> tags;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$noteTags(CallbackInfo ci) {
        if (this.tags != null && this.tags.getClass() == HashSet.class) {
            this.tags = new SeenTags.Holder(this.tags);
        } else {
            SeenTags.giveUp();
        }
    }
}
