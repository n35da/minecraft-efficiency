package org.texboobcat.tessellate.mixin.compat;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

// Brings Open Parties and Claims' notes to TessellateMixinPlugin, which gives each thread its own
// (PerThreadFields). It adds nothing itself.
@Pseudo
@Mixin(remap = false, targets = {
    "xaero.pac.common.server.core.ServerCore",
    "xaero.pac.common.server.core.ServerCoreFabric"
})
public abstract class PerThreadFieldsMixin {
}
