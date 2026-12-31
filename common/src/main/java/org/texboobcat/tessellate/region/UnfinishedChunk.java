package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.LevelChunkTicks;

// Shows a chunk that is still being made to code that wants a finished one (LandInTheMaking). It
// shares the blocks of the chunk, is known to nothing else, and changes nothing.
public final class UnfinishedChunk extends LevelChunk {

    private final ProtoChunk chunk;

    UnfinishedChunk(ServerLevel level, ProtoChunk chunk) {
        super(level, chunk.getPos(), UpgradeData.EMPTY, new LevelChunkTicks<>(),
            new LevelChunkTicks<>(), 0L, chunk.getSections(), null, null);
        this.chunk = chunk;
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        return this.chunk.getBlockState(pos);
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return this.chunk.getFluidState(pos);
    }

    @Override
    public int getHeight(Heightmap.Types type, int x, int z) {
        return this.chunk.getHeight(type, x, z);
    }

    @Override
    @Nullable
    public BlockEntity getBlockEntity(BlockPos pos, EntityCreationType creation) {
        return this.chunk.getBlockEntity(pos);
    }

    @Override
    @Nullable
    public StructureStart getStartForStructure(Structure structure) {
        return this.chunk.getStartForStructure(structure);
    }

    @Override
    public Map<Structure, StructureStart> getAllStarts() {
        return this.chunk.getAllStarts();
    }

    @Override
    public LongSet getReferencesForStructure(Structure structure) {
        return this.chunk.getReferencesForStructure(structure);
    }

    @Override
    public Map<Structure, LongSet> getAllReferences() {
        return this.chunk.getAllReferences();
    }

    // The level would tell the neighbours and the players of the change, from this thread. Null
    // means that nothing changed.
    @Override
    @Nullable
    public BlockState setBlockState(BlockPos pos, BlockState state, boolean moved) {
        return null;
    }

    @Override
    public void setBlockEntity(BlockEntity blockEntity) {
    }

    @Override
    public void addAndRegisterBlockEntity(BlockEntity blockEntity) {
    }

    @Override
    public void removeBlockEntity(BlockPos pos) {
    }
}
