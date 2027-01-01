package org.texboobcat.tessellate.mixin.compat;

import net.minecraft.world.level.EntityGetter;
import org.spongepowered.asm.mixin.Mixin;

// The same as PerThreadFieldsGameMixin for an interface.
@Mixin(EntityGetter.class)
public interface PerThreadFieldsGetterMixin {
}
