package org.texboobcat.tessellate.mixin.compat;

import net.minecraft.world.entity.ai.behavior.StartAttacking;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.material.FlowingFluid;
import org.spongepowered.asm.mixin.Mixin;

// Classes of the game into which mods of the Homestead pack put notes of their own: Porting Lib
// (spawns, enchantments, projectiles), Puzzles Lib (targets) and Spelunkery (fluids).
// TessellateMixinPlugin gives each thread its own (PerThreadFields).
@Mixin({NaturalSpawner.class, EnchantmentHelper.class, ProjectileUtil.class, StartAttacking.class,
    FlowingFluid.class})
public abstract class PerThreadNotesMixin {
}
