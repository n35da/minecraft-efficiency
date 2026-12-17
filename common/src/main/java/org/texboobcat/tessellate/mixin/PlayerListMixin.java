package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.function.Function;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

// Server-wide system messages (advancements, pet deaths, mod announcements) walk the whole
// player list, which the main thread changes when players join, leave or change dimension.
// Sent from a region tick, they go out on the main thread once region work is done.
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {

    @WrapMethod(method = "broadcastSystemMessage(Lnet/minecraft/network/chat/Component;"
        + "Ljava/util/function/Function;Z)V")
    private void tessellate$broadcastOnMain(Component message,
            Function<ServerPlayer, Component> playerMessages, boolean overlay,
            Operation<Void> original) {
        if (Config.regionsEnabled && RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                () -> original.call(message, playerMessages, overlay));
            return;
        }
        original.call(message, playerMessages, overlay);
    }
}
