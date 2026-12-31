package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.brigadier.StringReader;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.SelectorNeeds;

// A selector such as @e[tag=x] asks every entity of the server a list of questions, and entity
// tags are the cheapest and the most selective one. Vanilla asks first whether the entity is
// alive, which reads its synchronized data. Datapacks run dozens of these a tick, always on the
// main thread; in the Homestead pack that was an eighth to a quarter of the tick. Here the tag
// questions come first. All of them must be true in any order, so the result is the same.
//
// A question that could do more than answer (a loot-table predicate may roll the dice, and a
// mod's own option may do anything) must still be asked for the same entities as before, so a tag
// written after one of those stays where it is.
@Mixin(EntitySelectorParser.class)
public abstract class EntitySelectorParserMixin {

    @Unique
    private static final Set<String> TESSELLATE$ONLY_ANSWERS = Set.of("tag", "name", "distance",
        "level", "x", "y", "z", "dx", "dy", "dz", "x_rotation", "y_rotation", "limit", "sort",
        "gamemode", "team", "type", "nbt", "scores", "advancements");

    @Unique
    @Nullable
    private String tessellate$option;
    @Unique
    @Nullable
    private Predicate<Entity> tessellate$tags;
    @Unique
    private boolean tessellate$keepOrder;
    @Unique
    private int tessellate$optionStart;
    @Unique
    private final SelectorNeeds tessellate$needs = new SelectorNeeds();

    @Shadow
    @Final
    private StringReader reader;

    @ModifyArg(method = "parseOptions", index = 1, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;get("
            + "Lnet/minecraft/commands/arguments/selector/EntitySelectorParser;"
            + "Ljava/lang/String;I)Lnet/minecraft/commands/arguments/selector/options/"
            + "EntitySelectorOptions$Modifier;"))
    private String tessellate$startOption(String name) {
        this.tessellate$option = name;
        this.tessellate$optionStart = this.reader.getCursor();
        if (!TESSELLATE$ONLY_ANSWERS.contains(name)) {
            this.tessellate$keepOrder = true;
        }
        return name;
    }

    @Inject(method = "addPredicate", at = @At("HEAD"), cancellable = true)
    private void tessellate$askTagsFirst(Predicate<Entity> predicate, CallbackInfo ci) {
        if (this.tessellate$option != null && !this.tessellate$keepOrder) {
            this.tessellate$needs.read(this.tessellate$option + this.reader.getString()
                .substring(this.tessellate$optionStart, this.reader.getCursor()));
        }
        if (!"tag".equals(this.tessellate$option) || this.tessellate$keepOrder) {
            return;
        }
        this.tessellate$tags = this.tessellate$tags == null ? predicate
            : this.tessellate$tags.and(predicate);
        ci.cancel();
    }

    @Inject(method = "finalizePredicates", at = @At("HEAD"))
    private void tessellate$optionsDone(CallbackInfo ci) {
        this.tessellate$option = null;
    }

    @ModifyExpressionValue(method = "getSelector", at = @At(value = "FIELD",
        opcode = Opcodes.GETFIELD, target = "Lnet/minecraft/commands/arguments/selector/"
            + "EntitySelectorParser;predicate:Ljava/util/function/Predicate;"))
    private Predicate<Entity> tessellate$joinTags(Predicate<Entity> rest) {
        return this.tessellate$tags == null ? rest : this.tessellate$tags.and(rest);
    }

    @Inject(method = "getSelector", at = @At("RETURN"))
    private void tessellate$passNeedsOn(CallbackInfoReturnable<EntitySelector> cir) {
        if (!this.tessellate$needs.isEmpty() || this.tessellate$needs.typeTag() != null) {
            ((SelectorNeeds.Holder) cir.getReturnValue()).tessellate$setNeeds(this.tessellate$needs);
        }
    }
}
