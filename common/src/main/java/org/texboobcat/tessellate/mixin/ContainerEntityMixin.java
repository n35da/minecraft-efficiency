package org.texboobcat.tessellate.mixin;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.EntityMainThreadRetry;

// The chest minecart and chest boat half of RandomizableContainerMixin.
@Mixin(ContainerEntity.class)
public interface ContainerEntityMixin {

    @Inject(method = "unpackChestVehicleLootTable", at = @At("HEAD"))
    private void tessellate$unpackOnMainThread(Player player, CallbackInfo ci) {
        ContainerEntity self = (ContainerEntity) this;
        if (self.getContainerLootTable() != null && EntityMainThreadRetry.handles()) {
            Vec3 pos = self.position();
            throw EntityMainThreadRetry.mainThreadOnly((int) Math.floor(pos.x) >> 4,
                (int) Math.floor(pos.z) >> 4, "a loot fill,");
        }
    }
}
