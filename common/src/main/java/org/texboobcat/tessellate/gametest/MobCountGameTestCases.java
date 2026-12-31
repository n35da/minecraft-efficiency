package org.texboobcat.tessellate.gametest;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import org.texboobcat.tessellate.region.MobCountBiomes;

// The mob count may skip the biome only for types without a spawn cost in every biome.
public final class MobCountGameTestCases {

    private MobCountGameTestCases() {
    }

    public static void onlyMobsWithoutSpawnCostSkipTheirBiome(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Mob sheep = spawnStill(helper, EntityType.SHEEP, 1);
        Mob enderman = spawnStill(helper, EntityType.ENDERMAN, 2);
        Mob skeleton = spawnStill(helper, EntityType.SKELETON, 3);
        try (MobCountBiomes biomes = MobCountBiomes.forLevel(level)) {
            int seen = 0;
            for (Entity entity : biomes.watch(List.of(sheep, enderman, skeleton, sheep))) {
                boolean skipped = MobCountBiomes.standIn() != null;
                helper.assertTrue(skipped == (entity == sheep), entity.getType()
                    + (skipped ? " has a spawn cost but its biome is skipped"
                        : " has no spawn cost but its biome is looked up"));
                seen++;
            }
            helper.assertTrue(seen == 4, "the walk left entities out");
        }
        helper.assertTrue(MobCountBiomes.standIn() == null, "the stand-in outlived the count");
        helper.succeed();
    }

    private static Mob spawnStill(GameTestHelper helper, EntityType<? extends Mob> type, int x) {
        Mob mob = helper.spawn(type, new BlockPos(x, 1, 1));
        mob.setNoAi(true);
        return mob;
    }
}
