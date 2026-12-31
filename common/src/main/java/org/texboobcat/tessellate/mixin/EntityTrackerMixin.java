package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.DistanceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.ChunkMemo;

// Applied late: Very Many Players replaces ChunkMap.tick with its own, and a mixin of the usual
// priority may not touch a method that another mod has replaced.
@Mixin(value = ChunkMap.class, priority = 2000)
public abstract class EntityTrackerMixin {

    // The entity tracker asks for every entity whether its chunk ticks entities, and many share a
    // chunk. Tickets do not move while it runs, so each chunk is asked about once.
    @Unique
    private final ChunkMemo<Boolean> tessellate$entityTicking = new ChunkMemo<>();

    @WrapOperation(method = "tick()V", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ChunkMap$DistanceManager;inEntityTickingRange(J)Z"))
    private boolean tessellate$askOncePerChunk(@Coerce DistanceManager manager, long chunkPos,
                                               Operation<Boolean> original) {
        Boolean known = this.tessellate$entityTicking.get(chunkPos);
        if (known == null) {
            known = original.call(manager, chunkPos);
            this.tessellate$entityTicking.put(chunkPos, known);
        }
        return known;
    }

    @Inject(method = "tick()V", at = {@At("HEAD"), @At("RETURN")})
    private void tessellate$forgetTickingChunks(CallbackInfo ci) {
        this.tessellate$entityTicking.clear();
    }
}
