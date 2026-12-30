package org.texboobcat.tessellate.gametest;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.TypeFallback;

// A trade made on the main thread (where player packets are handled) is followed by the
// villager's own level-up 40 ticks later, in its regular tick, which runs on a region worker
// (Villager.customServerAiStep: increaseMerchantCareer, then new trades are rolled). The trade's
// use, the experience and the new trades must all be there, and villagers must stay parallel.
public final class VillagerTradeGameTestCases {

    private VillagerTradeGameTestCases() {
    }

    public static void villagerTradeLevelsUpOnAWorker(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x < 5; x++) {
            for (int z = 0; z < 5; z++) {
                level.setBlockAndUpdate(helper.absolutePos(new BlockPos(x, 0, z)),
                    Blocks.STONE.defaultBlockState());
            }
        }
        BlockPos at = helper.absolutePos(new BlockPos(2, 1, 2));
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(
            server.createCommandSourceStack().withSuppressedOutput().withLevel(level)
                .withPosition(net.minecraft.world.phys.Vec3.atBottomCenterOf(at)),
            "summon minecraft:villager ~ ~ ~ {NoAI:0b,PersistenceRequired:1b,Xp:9,"
                + "Tags:[\"tessellate_trade\"],VillagerData:{type:\"minecraft:plains\","
                + "profession:\"minecraft:farmer\",level:1}}");
        List<Villager> found = level.getEntitiesOfClass(Villager.class, new AABB(at).inflate(2),
            v -> v.entityTags().contains("tessellate_trade"));
        helper.assertTrue(found.size() == 1, "could not summon the trading villager");
        Villager villager = found.get(0);
        helper.assertTrue(!villager.getOffers().isEmpty(), "the villager has no trades to make");
        MerchantOffer offer = villager.getOffers().get(0);
        int offersBefore = villager.getOffers().size();
        int usesBefore = offer.getUses();
        // What MerchantResultSlot does when a player takes the result, on the main thread.
        villager.notifyTrade(offer);
        int xpAfterTrade = villager.getVillagerXp();
        helper.assertTrue(offer.getUses() == usesBefore + 1, "the trade did not count a use");
        helper.assertTrue(xpAfterTrade >= 10, "the trade gave no experience: " + xpAfterTrade);
        helper.succeedWhen(() -> {
            helper.assertTrue(villager.getVillagerData().level() == 2,
                "the villager has not reached level 2 yet");
            helper.assertTrue(villager.getOffers().size() > offersBefore,
                "levelling up added no trades");
            helper.assertTrue(villager.getOffers().get(0).getUses() == usesBefore + 1,
                "the traded offer lost its use");
            helper.assertTrue(!TypeFallback.isDemoted(EntityTypes.VILLAGER),
                "villagers were moved to the main thread");
            helper.assertTrue(RegionTracker.parallelAllowed(),
                "trading switched off multithreading: " + RegionTracker.degradeReason());
            villager.discard();
        });
    }
}
