package org.texboobcat.tessellate.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.texboobcat.tessellate.region.KeptGroups;

// Hoppers that are placed, broken and placed again keep working while the block entities of a
// region are sorted only after a change, and the kept sorting equals a fresh one on every tick.
public final class BlockEntityGroupsGameTestCases {

    private static final BlockPos CHEST = new BlockPos(1, 1, 1);
    private static final BlockPos HOPPER = new BlockPos(1, 2, 1);

    private BlockEntityGroupsGameTestCases() {
    }

    public static void newAndReplacedHoppersKeepWorking(GameTestHelper helper) {
        long mismatches = KeptGroups.mismatches();
        long reused = KeptGroups.reused();
        long rebuilt = KeptGroups.rebuilt();
        KeptGroups.checkEveryTick = true;
        helper.setBlock(CHEST, Blocks.CHEST);
        placeHopper(helper);
        helper.startSequence()
            .thenWaitUntil(() -> waitForItems(helper, 1))
            .thenExecute(() -> helper.setBlock(HOPPER, Blocks.AIR))
            .thenIdle(3)
            .thenExecute(() -> placeHopper(helper))
            .thenWaitUntil(() -> waitForItems(helper, 2))
            // In one tick, so that the old and the new ticker are in the level's list together.
            .thenExecute(() -> {
                helper.setBlock(HOPPER, Blocks.AIR);
                placeHopper(helper);
            })
            .thenWaitUntil(() -> waitForItems(helper, 3))
            .thenExecute(() -> {
                KeptGroups.checkEveryTick = false;
                helper.assertTrue(KeptGroups.reused() > reused, "the sorting was never reused");
                helper.assertTrue(KeptGroups.rebuilt() > rebuilt,
                    "removing a hopper did not sort the block entities again");
                helper.assertTrue(KeptGroups.mismatches() == mismatches,
                    "a kept block-entity sorting differed from a fresh one");
            })
            .thenSucceed();
    }

    private static void placeHopper(GameTestHelper helper) {
        helper.setBlock(HOPPER, Blocks.HOPPER);
        HopperBlockEntity hopper = (HopperBlockEntity) helper.getBlockEntity(HOPPER);
        hopper.setItem(0, new ItemStack(Items.DIAMOND));
    }

    private static void waitForItems(GameTestHelper helper, int count) {
        ChestBlockEntity chest = (ChestBlockEntity) helper.getBlockEntity(CHEST);
        int found = chest.countItem(Items.DIAMOND);
        helper.assertTrue(found == count, "waiting for diamond " + count + ", found " + found);
    }
}
