package org.texboobcat.tessellate;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

// A merged handler that nothing calls means the fix did not attach (review-mt24 U1).
class CompatHandlerCheckTest {

    private static MethodNode method(String name) {
        return new MethodNode(Opcodes.ACC_STATIC, name, "()V", null, null);
    }

    @Test
    void handlersWithCallsAreAttachedOthersAreReported() {
        ClassNode node = new ClassNode();
        node.name = "mod/Target";
        MethodNode target = method("canUsePortal");
        target.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "mod/Target",
            "wrapOperation$a00$tessellate$called", "()V", false));
        target.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "other/Owner",
            "tessellate$otherOwner", "()V", false));
        Handle viaLambda = new Handle(Opcodes.H_INVOKESTATIC, "mod/Target",
            "wrapMethod$b01$tessellate$byLambda", "()V", false);
        target.instructions.add(new InvokeDynamicInsnNode("run", "()Ljava/lang/Runnable;",
            new Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory", "metafactory",
                "()V", false), Type.getType("()V"), viaLambda, Type.getType("()V")));
        node.methods.add(target);
        node.methods.add(method("wrapOperation$a00$tessellate$called"));
        node.methods.add(method("wrapMethod$b01$tessellate$byLambda"));
        node.methods.add(method("wrapOperation$c02$tessellate$idle"));
        node.methods.add(method("tessellate$otherOwner"));

        assertEquals(List.of("tessellate$otherOwner", "wrapOperation$c02$tessellate$idle"),
            TessellateMixinPlugin.handlersWithoutCalls(node));
    }
}
