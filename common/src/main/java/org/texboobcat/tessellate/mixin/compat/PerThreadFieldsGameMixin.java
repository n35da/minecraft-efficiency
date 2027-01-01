package org.texboobcat.tessellate.mixin.compat;

import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.ButtonBlock;
import org.spongepowered.asm.mixin.Mixin;

// The same as PerThreadFieldsMixin for the game's classes that use those notes: Open Parties and
// Claims puts code into them that does.
@Mixin({GameRules.class, ButtonBlock.class})
public abstract class PerThreadFieldsGameMixin {
}
