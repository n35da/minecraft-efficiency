package org.texboobcat.tessellate.mixin.timing;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerFunctionManager;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PhaseStats;

// Times vanilla's main-thread steps that the mod's own timers leave out (q35: those covered
// about 6 of 16 ms a tick while players travelled). Timing only; require = 0, so a loader that
// moves a call loses the timer and nothing else.
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerTimingMixin {

    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/network/ServerConnectionListener;tick()V"), require = 0)
    private void tessellate$timeNetwork(net.minecraft.server.network.ServerConnectionListener listener,
            Operation<Void> original) {
        PhaseStats.measure(PhaseStats.Phase.NETWORK, () -> original.call(listener));
    }

    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/players/PlayerList;tick()V"), require = 0)
    private void tessellate$timePlayerList(PlayerList players, Operation<Void> original) {
        PhaseStats.measure(PhaseStats.Phase.PLAYER_LIST, () -> original.call(players));
    }

    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/ServerFunctionManager;tick()V"), require = 0)
    private void tessellate$timeFunctions(ServerFunctionManager functions,
            Operation<Void> original) {
        PhaseStats.measure(PhaseStats.Phase.FUNCTIONS, () -> original.call(functions));
    }
}
