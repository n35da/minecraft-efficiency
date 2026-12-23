package org.texboobcat.tessellate.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

// WorldWeaver keeps running challenges in one static HashMap, changed when a challenge
// controller starts or ends one, so two challenges starting or ending together in two regions
// change it at once (review-mt22 part 4, S5). Every read of the field gets one locked map instead;
// each use is a single get, put or remove. Added by TessellateMixinPlugin only when WorldWeaver is
// installed.
@Pseudo
@Mixin(targets = "de.ambertation.wover.challenge.impl.ChallengeRuns")
public abstract class WorldWeaverChallengeRunsMixin {

    @Unique
    private static final Map<Object, Object> TESSELLATE$RUNNING =
        Collections.synchronizedMap(new HashMap<>());

    @WrapOperation(method = "*", require = 0, at = @At(value = "FIELD",
        target = "Lde/ambertation/wover/challenge/impl/ChallengeRuns;RUNNING:Ljava/util/Map;",
        opcode = Opcodes.GETSTATIC))
    private static Map<Object, Object> tessellate$lockedRunning(Operation<Map<Object, Object>> original) {
        return TESSELLATE$RUNNING;
    }
}
