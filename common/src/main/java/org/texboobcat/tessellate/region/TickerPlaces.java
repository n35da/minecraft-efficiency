package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.HashSet;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.slf4j.Logger;

// Where the block-entity tickers of one level are. Main thread only.
final class TickerPlaces {

    private static final Logger LOGGER = LogUtils.getLogger();

    private final String levelKey;
    private final Regionizer regionizer;
    // Identity-keyed; see positionOf. Bounded by the number of live tickers.
    private final Reference2ObjectMap<TickingBlockEntity, BlockPos> positions =
        new Reference2ObjectOpenHashMap<>();
    private final Set<String> unplaceableTypes = new HashSet<>();

    TickerPlaces(String levelKey, Regionizer regionizer) {
        this.levelKey = levelKey;
        this.regionizer = regionizer;
    }

    // A ticker's block position, remembered from the last tick it was willing to report one.
    //
    // Lithium's block_entity_ticking.sleeping feature rebinds a sleeping ticker to a
    // delegate whose getPos() returns null. Lithium's own shouldTickBlocksAt
    // redirect tolerates that, so it is deliberate rather than a bug. Block entities never move,
    // so the position seen while the ticker was awake stays valid for as long as it lives.
    @Nullable
    BlockPos positionOf(TickingBlockEntity ticker) {
        BlockPos pos = ticker.getPos();
        if (pos != null) {
            this.positions.putIfAbsent(ticker, pos);
            return pos;
        }
        return this.positions.get(ticker);
    }

    // The region's id, or KeptGroups' marks for a ticker without a region or without a position.
    int groupOf(TickingBlockEntity ticker) {
        BlockPos pos = positionOf(ticker);
        if (pos == null) {
            reportUnplaceable(ticker);
            return KeptGroups.UNPLACED;
        }
        Region region = this.regionizer.regionForChunk(
            SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
        return region == null ? KeptGroups.UNOWNED : region.id();
    }

    // Whether no region is so slow that it ticks its members in turns.
    boolean allRegionsTickWhole() {
        for (Region region : this.regionizer.regions()) {
            if (region.tickDivisor() > 1) {
                return false;
            }
        }
        return true;
    }

    // For List.removeIf: true for a removed ticker, whose position is then forgotten.
    boolean dropIfRemoved(TickingBlockEntity ticker) {
        if (!ticker.isRemoved()) {
            return false;
        }
        this.positions.remove(ticker);
        return true;
    }

    // Logged once per ticker implementation, since this would otherwise repeat every tick.
    void reportUnplaceable(TickingBlockEntity ticker) {
        String type = ticker.getClass().getName();
        if (this.unplaceableTypes.add(type)) {
            LOGGER.warn("[{}] block entity ticker {} reports a null position "
                    + "(type '{}', removed={}); it cannot be assigned to a region and will be "
                    + "ticked last. Regional attribution for it is unavailable.",
                this.levelKey, type, safeType(ticker), ticker.isRemoved());
        }
    }

    private static String safeType(TickingBlockEntity ticker) {
        try {
            return ticker.getType();
        } catch (RuntimeException e) {
            return "<threw " + e.getClass().getSimpleName() + ">";
        }
    }
}
