package org.texboobcat.tessellate.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.item.trading.MerchantOffers;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.EntityMainThreadRetry;

// Vanilla stores an empty offer list before it rolls a villager's trades. If a trade then needs
// the main thread (an explorer map searching for a structure), a rerun would find that empty
// list and roll nothing. Inside a tick on a worker, a villager with no offers yet rolls them on
// the main thread instead, before anything changes. Each villager does this once.
@Mixin(AbstractVillager.class)
public abstract class AbstractVillagerMixin {

    @Shadow
    protected @Nullable MerchantOffers offers;

    @Inject(method = "getOffers", at = @At("HEAD"))
    private void tessellate$rollOffersOnMainThread(CallbackInfoReturnable<MerchantOffers> cir) {
        if (this.offers == null && EntityMainThreadRetry.handles()) {
            Entity self = (Entity) (Object) this;
            throw EntityMainThreadRetry.mainThreadOnly(self.chunkPosition().x(),
                self.chunkPosition().z(), "villager trades,");
        }
    }
}
