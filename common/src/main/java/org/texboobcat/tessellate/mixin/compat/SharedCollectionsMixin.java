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
    "eu.pb4.graves.GravesMod",
    "dev.emi.trinkets.api.SlotAttributes",
    "net.arcana.friendsforlife.TaskScheduler"
})
public abstract class SharedCollectionsMixin {
}
