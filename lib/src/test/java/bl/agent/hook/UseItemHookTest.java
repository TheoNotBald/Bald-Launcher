package bl.agent.hook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

class UseItemHookTest {

    private static final String USE_ITEM =
            "(Lnet/minecraft/class_1657;Lnet/minecraft/class_1268;)Lnet/minecraft/class_1269;";

    @Test
    void routesUseItemThroughTheShieldPriorityCallback() {
        ClassNode node = new ClassNode();
        node.name = "net/minecraft/class_636";
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC, "a", USE_ITEM, null, null);
        method.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        method.instructions.add(new InsnNode(Opcodes.ARETURN));
        node.methods.add(method);

        new UseItemHook().apply(node);

        MethodNode original = node.methods.stream()
                .filter(candidate -> candidate.name.equals("bald$originalUseItem"))
                .findFirst()
                .orElse(null);
        assertNotNull(original, "the vanilla body has to survive under a new name");
        assertEquals(USE_ITEM, original.desc);
        assertEquals(2, original.instructions.size());

        AbstractInsnNode last = method.instructions.getLast();
        assertEquals(Opcodes.ARETURN, last.getOpcode());
        AbstractInsnNode cast = last.getPrevious();
        assertInstanceOf(TypeInsnNode.class, cast);
        assertEquals(Opcodes.CHECKCAST, cast.getOpcode());
        assertEquals("net/minecraft/class_1269", ((TypeInsnNode) cast).desc);
        AbstractInsnNode call = cast.getPrevious();
        assertInstanceOf(MethodInsnNode.class, call);
        assertEquals("bl/Bl", ((MethodInsnNode) call).owner);
        assertEquals("useItemIntercept", ((MethodInsnNode) call).name);
        assertEquals("(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
                ((MethodInsnNode) call).desc);
    }

    @Test
    void leavesTheOtherInteractionMethodsAlone() {
        ClassNode node = new ClassNode();
        node.name = "net/minecraft/class_636";
        MethodNode interactEntity = new MethodNode(Opcodes.ACC_PUBLIC, "a",
                "(Lnet/minecraft/class_1657;Lnet/minecraft/class_1297;Lnet/minecraft/class_1268;)"
                        + "Lnet/minecraft/class_1269;", null, null);
        interactEntity.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        interactEntity.instructions.add(new InsnNode(Opcodes.ARETURN));
        node.methods.add(interactEntity);

        new UseItemHook().apply(node);

        assertEquals(2, interactEntity.instructions.size());
        assertEquals(1, node.methods.size());
    }
}
