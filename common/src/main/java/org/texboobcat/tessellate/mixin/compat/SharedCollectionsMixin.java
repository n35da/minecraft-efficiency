package org.texboobcat.tessellate.mixin.compat;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

// Brings the classes of SharedCollections.GUARDED to TessellateMixinPlugin, which makes their
// collections safe for several threads. It adds nothing itself.
@Pseudo
@Mixin(remap = false, targets = {
    "com.telepathicgrunt.repurposedstructures.misc.fabric.lootmanager."
        + "StructureModdedLootImporterApplier",
    "dev.onyxstudios.cca.internal.block.CardinalBlockInternals",
    "dev.onyxstudios.cca.internal.block.StaticBlockComponentPlugin",
    "dev.onyxstudios.cca.internal.entity.CardinalEntityInternals",
    "net.fabricmc.fabric.impl.content.registry.FlammableBlockRegistryImpl",
    "squeek.appleskin.network.SyncHandler",
    "com.railwayteam.railways.content.conductor.ConductorEntity",
    "com.natamus.collective.fabric.events.CollectiveFabricEvents",
    "com.natamus.collective_common_fabric.data.BlockEntityData",
    "com.natamus.collective_common_fabric.features.PlayerPlacedBlocksFeature",
    "com.natamus.collective_common_fabric.objects.PlayerPlacedRegion",
    "nl.enjarai.showmeyourskin.util.CombatLogger",
    "net.trique.mythicupgrades.MythicState",
    "com.simibubi.create.content.kinetics.belt.BeltHelper",
    "com.simibubi.create.content.kinetics.belt.BeltShapes",
    "com.simibubi.create.content.logistics.chute.ChuteShapes",
    "net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackStorage",
    "net.p3pp3rf1y.sophisticatedstorage.block.ItemContentsStorage",
    "net.p3pp3rf1y.sophisticatedcore.upgrades.jukebox.ServerStorageSoundHandler",
    "xaero.pac.common.server.claims.protection.ChunkProtection",
    "xaero.pac.common.server.claims.protection.cache.TickCachedPlayerGroupCheck",
    "xaero.pac.common.server.player.config.PlayerConfigManager",
    "xaero.pac.common.claims.player.PlayerClaimInfoManager",
    "net.jmb19905.niftycarts.util.NiftyWorld",
    "net.astralya.hexalia.block.entity.custom.WindsongBlockEntity",
    "net.astralya.hexalia.event.SagePendantEvents",
    "net.astralya.hexalia.gameplay.mutation.MutationProcess",
    "net.astralya.hexalia.gameplay.censer.CenserEffectHandler",
    "icy.betterhorses.net.item.HearthlightBlock",
    "net.trique.mythicupgrades.handler.NecoiumShareHandler",
    "net.mehvahdjukaar.moonlight.core.fake_player.FakeGenericPlayer",
    "net.mehvahdjukaar.supplementaries.common.misc.songs.SongsManager",
    "net.cozystudios.cozystudioscore.world.TranquilLanternSpawnBlocker",
    "com.natamus.collective_common_fabric.events.CollectiveEvents",
    "com.natamus.collective_common_fabric.functions.SpawnEntityFunctions",
    "net.emilsg.clutter.block.entity.SeatEntity",
    "net.emilsg.clutter.util.ModDamageSources",
    "net.satisfy.wildernature.util.contract.ContractInProgress",
    "net.satisfy.beachparty.core.util.SandCastleManager",
    "net.satisfy.beachparty.core.util.BeachpartyUtil",
    "net.satisfy.farm_and_charm.core.util.GeneralUtil",
    "net.satisfy.meadow.core.util.GeneralUtil",
    "net.satisfy.vinery.core.util.GeneralUtil",
    "de.cristelknight.doapi.common.util.ChairUtil",
    "com.imjustseiyin.sit.SitUtil",
    "bl4ckscor3.mod.sit.SitUtil",
    "com.illusivesoulworks.veinmining.common.veinmining.logic.BlockProcessor",
    "net.rasanovum.viaromana.speed.SpeedHandler",
    "eu.pb4.graves.GravesMod",
    "dev.emi.trinkets.api.SlotAttributes",
    "net.arcana.friendsforlife.TaskScheduler"
})
public abstract class SharedCollectionsMixin {
}
