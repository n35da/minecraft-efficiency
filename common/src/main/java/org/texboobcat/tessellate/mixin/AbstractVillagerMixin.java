package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.item.trading.MerchantOffers;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.texboobcat.tessellate.region.RollGuard;

// Vanilla stores an empty offer list before it rolls a villager's trades. If a trade then needs
// the main thread (an explorer map searching for a structure), the tick reruns there, and would
// find that empty list and roll nothing. So when the roll itself stops for the main thread, the
// list goes back to unrolled. Trades still roll where the villager is in every other case:
// stopping every first roll broke zombie conversions and villagers starting work.
@Mixin(AbstractVillager.class)
public abstract class AbstractVillagerMixin {

    @Shadow
    protected @Nullable MerchantOffers offers;

    @WrapMethod(method = "getOffers")
    private MerchantOffers tessellate$keepUnrolledOnMiss(Operation<MerchantOffers> original) {
        return RollGuard.call(this.offers == null, original::call, () -> this.offers = null);
    }
}
