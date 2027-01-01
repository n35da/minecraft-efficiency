package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import javax.annotation.Nullable;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// Mods note the explosion that is going on in the level, as if there could be only one: with
// Puzzles Lib the second of two creepers in two regions failed with "active explosion is null".
// So a level's explosions take turns. An explosion waits for nothing but its turn.
@Mixin(Level.class)
public abstract class ExplosionTurnsMixin {

    @Unique
    private final Object tessellate$explosionTurn = new Object();

    @WrapMethod(method = "explode(Lnet/minecraft/world/entity/Entity;"
        + "Lnet/minecraft/world/damagesource/DamageSource;"
        + "Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZ"
        + "Lnet/minecraft/world/level/Level$ExplosionInteraction;Z)"
        + "Lnet/minecraft/world/level/Explosion;")
    private Explosion tessellate$takeTurns(@Nullable Entity source, @Nullable DamageSource damage,
            @Nullable ExplosionDamageCalculator calculator, double x, double y, double z,
            float radius, boolean fire, Level.ExplosionInteraction interaction, boolean particles,
            Operation<Explosion> original) {
        synchronized (tessellate$explosionTurn) {
            return original.call(source, damage, calculator, x, y, z, radius, fire, interaction,
                particles);
        }
    }
}
