package org.texboobcat.tessellate.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.WeakHashMap;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.SynchronizedWeakHashMap;

// Waystones keeps warp portal cooldowns in one static WeakHashMap, read and changed for any
// entity standing in a warp portal, so two portals in two regions change it at once (review-mt22
// part 4, S3). Every read of the field gets a locked map instead; the original stays unused.
// Added by TessellateMixinPlugin only when Waystones is installed.
@Pseudo
@Mixin(targets = "net.blay09.mods.waystones.core.WarpPortalManager")
public abstract class WaystonesPortalCooldownsMixin {

    @Unique
    private static final WeakHashMap<Object, Integer> TESSELLATE$COOLDOWNS =
        new SynchronizedWeakHashMap<>();

    @WrapOperation(method = "*", require = 0, at = @At(value = "FIELD",
        target = "Lnet/blay09/mods/waystones/core/WarpPortalManager;portalCooldowns:Ljava/util/WeakHashMap;",
        opcode = Opcodes.GETSTATIC))
    private static WeakHashMap<Object, Integer> tessellate$lockedCooldowns(
            Operation<WeakHashMap<Object, Integer>> original) {
        return TESSELLATE$COOLDOWNS;
    }
}
