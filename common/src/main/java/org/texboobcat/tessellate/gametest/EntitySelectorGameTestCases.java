package org.texboobcat.tessellate.gametest;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

// Selectors ask for tags first (EntitySelectorParserMixin). They must still find the same
// entities in the same order as asking every question of every entity, dead ones left out.
public final class EntitySelectorGameTestCases {

    private EntitySelectorGameTestCases() {
    }

    public static void tagSelectorsFindTheSameEntities(GameTestHelper helper)
            throws CommandSyntaxException {
        ServerLevel level = helper.getLevel();
        String red = "tq_red_" + helper.absolutePos(BlockPos.ZERO).asLong();
        String blue = red + "_blue";
        for (int i = 0; i < 12; i++) {
            BlockPos at = new BlockPos(1 + i % 5, 1, 1 + i / 5);
            Mob mob = i % 2 == 0 ? helper.spawn(EntityType.SHEEP, at)
                : helper.spawn(EntityType.COW, at);
            addTags(mob, i, red, blue);
            if (i == 8) {
                mob.setHealth(0.0F);
                helper.assertTrue(mob.getTags().contains(red) && mob.getTags().contains(blue)
                    && !mob.isAlive(), "the test needs a dead mob with both tags");
            }
        }

        check(helper, level, "@e[tag=" + red + "]", e -> e.getTags().contains(red), 7);
        check(helper, level, "@e[tag=" + red + ",tag=" + blue + "]",
            e -> e.getTags().contains(red) && e.getTags().contains(blue), 1);
        check(helper, level, "@e[tag=" + red + ",tag=!" + blue + "]",
            e -> e.getTags().contains(red) && !e.getTags().contains(blue), 6);
        check(helper, level, "@e[type=sheep,tag=" + red + "]",
            e -> e.getType() == EntityType.SHEEP && e.getTags().contains(red), 3);
        check(helper, level, "@e[tag=" + red + ",type=!cow,limit=100,sort=arbitrary]",
            e -> e.getType() != EntityType.COW && e.getTags().contains(red), 3);
        // The search by type must see what was added and removed since the last one.
        Mob late = helper.spawn(EntityType.SHEEP, new BlockPos(1, 1, 5));
        late.addTag(red);
        check(helper, level, "@e[type=sheep,tag=" + red + "]",
            e -> e.getType() == EntityType.SHEEP && e.getTags().contains(red), 4);
        late.discard();
        check(helper, level, "@e[type=sheep,tag=" + red + "]",
            e -> e.getType() == EntityType.SHEEP && e.getTags().contains(red), 3);
        List<? extends Entity> untagged = find(level, "@e[tag=]");
        helper.assertTrue(!untagged.isEmpty() && untagged.stream().allMatch(e -> e.getTags().isEmpty()),
            "tag= must find entities without a tag");
        helper.succeed();
    }

    // A search for a tag of types walks only the entities of those types (EntityLookupMixin).
    public static void typeTagSelectorsFindTheSameEntities(GameTestHelper helper)
            throws CommandSyntaxException {
        ServerLevel level = helper.getLevel();
        String red = "yq_" + Long.toHexString(helper.absolutePos(BlockPos.ZERO).asLong());
        List<EntityType<? extends Mob>> kinds = List.of(EntityType.SKELETON, EntityType.COW,
            EntityType.STRAY, EntityType.SHEEP);
        for (int i = 0; i < 12; i++) {
            Mob mob = helper.spawn(kinds.get(i % 4), new BlockPos(1 + i % 5, 1, 1 + i / 5));
            mob.setNoAi(true);
            mob.addTag(red);
        }
        Predicate<Entity> skeleton = e -> e.getTags().contains(red)
            && e.getType().is(EntityTypeTags.SKELETONS);
        check(helper, level, "@e[type=#skeletons,tag=" + red + "]", skeleton, 6);
        check(helper, level, "@e[tag=" + red + ",type = #minecraft:skeletons]", skeleton, 6);
        check(helper, level, "@e[type=#skeletons,tag=" + red + ",type=!stray]",
            e -> skeleton.test(e) && e.getType() != EntityType.STRAY, 3);
        check(helper, level, "@e[type=!#skeletons,tag=" + red + "]",
            e -> e.getTags().contains(red) && !skeleton.test(e), 6);
        check(helper, level, "@e[type=#skeletons,type=#raiders,tag=" + red + "]", e -> false, 0);
        check(helper, level, "@e[type=#tessellate:no_such_tag,tag=" + red + "]", e -> false, 0);
        Mob late = helper.spawn(EntityType.STRAY, new BlockPos(1, 1, 5));
        late.addTag(red);
        check(helper, level, "@e[type=#skeletons,tag=" + red + "]", skeleton, 7);
        late.discard();
        check(helper, level, "@e[type=#skeletons,tag=" + red + "]", skeleton, 6);
        helper.succeed();
    }

    // EntitySelectorMixin ends a search that cannot find anything. It must start to find as soon as
    // there is something, however the tag or the score got there.
    public static void needsAreSeenAsSoonAsTheyAreMet(GameTestHelper helper)
            throws CommandSyntaxException {
        ServerLevel level = helper.getLevel();
        String name = "nq_" + Long.toHexString(helper.absolutePos(BlockPos.ZERO).asLong());
        Mob mob = helper.spawn(EntityType.SHEEP, new BlockPos(1, 1, 1));
        mob.setNoAi(true);

        String byTag = "@e[tag=" + name + "]";
        check(helper, level, byTag, e -> e.getTags().contains(name), 0);
        // Not through addTag, as some mods do.
        mob.getTags().add(name);
        check(helper, level, byTag, e -> e.getTags().contains(name), 1);
        check(helper, level, "@e[tag=" + name + ",tag=" + name + "_other]", e -> false, 0);

        String loadedTag = name + "_loaded";
        CompoundTag saved = mob.saveWithoutId(new CompoundTag());
        ListTag tags = new ListTag();
        tags.add(StringTag.valueOf(loadedTag));
        saved.put("Tags", tags);
        mob.load(saved);
        check(helper, level, "@e[type=sheep,tag=" + loadedTag + "]", e -> e == mob, 1);

        Scoreboard scoreboard = level.getScoreboard();
        String byScore = "@e[scores={" + name + "=1..}]";
        check(helper, level, byScore, e -> false, 0);
        Objective objective = scoreboard.addObjective(name, ObjectiveCriteria.DUMMY,
            Component.literal(name), ObjectiveCriteria.RenderType.INTEGER);
        try {
            check(helper, level, byScore, e -> false, 0);
            // A score exists as zero before it is set.
            var score = scoreboard.getOrCreatePlayerScore(mob.getScoreboardName(), objective);
            check(helper, level, "@e[scores={" + name + "=0}]", e -> e == mob, 1);
            check(helper, level, byScore, e -> false, 0);
            score.add(3);
            check(helper, level, byScore, e -> e == mob, 1);
            check(helper, level, "@e[scores={" + name + "=..2}]", e -> false, 0);
            check(helper, level, "@e[scores={ " + name + " = 3 }]", e -> e == mob, 1);
            check(helper, level, "@e[scores={" + name + "=-5..4}]", e -> e == mob, 1);
            // A countdown that ends, and starts again.
            score.setScore(0);
            check(helper, level, byScore, e -> false, 0);
            score.increment();
            check(helper, level, byScore, e -> e == mob, 1);
            scoreboard.resetPlayerScore(mob.getScoreboardName(), objective);
            check(helper, level, byScore, e -> false, 0);
            scoreboard.getOrCreatePlayerScore(mob.getScoreboardName(), objective).setScore(2);
            check(helper, level, byScore, e -> e == mob, 1);
            scoreboard.resetPlayerScore(mob.getScoreboardName(), null);
            check(helper, level, byScore, e -> false, 0);
        } finally {
            scoreboard.removeObjective(objective);
        }
        helper.succeed();
    }

    private static void addTags(Mob mob, int i, String red, String blue) {
        mob.setNoAi(true);
        if (i % 3 != 0) {
            mob.addTag(red);
        }
        if (i % 4 == 0) {
            mob.addTag(blue);
        }
    }

    private static List<? extends Entity> find(ServerLevel level, String selector)
            throws CommandSyntaxException {
        CommandSourceStack source = level.getServer().createCommandSourceStack().withLevel(level);
        return new EntitySelectorParser(new StringReader(selector)).parse().findEntities(source);
    }

    private static void check(GameTestHelper helper, ServerLevel level, String selector,
                              Predicate<Entity> wanted, int count) throws CommandSyntaxException {
        List<Entity> expected = new ArrayList<>();
        for (ServerLevel each : level.getServer().getAllLevels()) {
            for (Entity entity : each.getAllEntities()) {
                if (entity.isAlive() && wanted.test(entity)) {
                    expected.add(entity);
                }
            }
        }
        List<? extends Entity> found = find(level, selector);
        helper.assertTrue(expected.size() == count,
            selector + ": the test made " + expected.size() + " matches, not " + count);
        helper.assertTrue(expected.equals(found),
            selector + " found " + found.size() + " entities, expected " + expected.size()
                + " in the game's own order");
    }
}
