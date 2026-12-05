package bl.agent.hook;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import bl.agent.ClassHook;

/**
 * Replaces {@code MultiPlayerGameMode.useItem(Player, InteractionHand)} with
 * {@link bl.Bl#useItemIntercept} so the offhand shield can take a click vanilla
 * would have handed to a main-hand trident.
 *
 * <p>The use packet is sent inside that method, so the main-hand call has to be
 * steered before it runs; suppressing it afterwards would let the server finish
 * the throw on its own.</p>
 */
public final class UseItemHook implements ClassHook {

    private static final String ORIGINAL_USE_ITEM = "bald$originalUseItem";

    /**
     * {@code useItem(Player, InteractionHand)InteractionResult}, in the
     * official, intermediary and Yarn namespaces. The two-argument shape is
     * unique in the class, and the obfuscated name drifts between 1.21 point
     * releases, so matching is done on the descriptor.
     */
    private static final Set<String> USE_ITEM = Set.of(
            "(Lddm;Lcdb;)Lcdc;",
            "(Lnet/minecraft/class_1657;Lnet/minecraft/class_1268;)Lnet/minecraft/class_1269;",
            "(Lnet/minecraft/entity/player/PlayerEntity;Lnet/minecraft/util/Hand;)"
                    + "Lnet/minecraft/util/ActionResult;");

    @Override
    public void apply(ClassNode node) {
        List<MethodNode> matches = new ArrayList<>();
        for (MethodNode method : node.methods) {
            if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE | Opcodes.ACC_SYNTHETIC)) == 0
                    && !method.name.equals(ORIGINAL_USE_ITEM)
                    && USE_ITEM.contains(method.desc)) {
                matches.add(method);
            }
        }
        // Collected first: the renamed copy is appended to this same list.
        for (MethodNode method : matches) {
            String result = method.desc.substring(method.desc.indexOf(')') + 1);
            if (result.length() < 3 || result.charAt(0) != 'L'
                    || result.charAt(result.length() - 1) != ';') {
                throw new IllegalStateException("Unexpected useItem return type: " + method.desc);
            }

            MethodNode original = new MethodNode(Opcodes.ASM9, method.access, method.name, method.desc,
                    method.signature, method.exceptions.toArray(String[]::new));
            method.accept(original);
            original.name = ORIGINAL_USE_ITEM;
            original.access = (original.access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED))
                    | Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC;
            node.methods.add(original);

            method.instructions.clear();
            method.tryCatchBlocks = new ArrayList<>();
            method.localVariables = null;
            method.visibleLocalVariableAnnotations = null;
            method.invisibleLocalVariableAnnotations = null;
            method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
            method.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "useItemIntercept",
                    "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false));
            method.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST,
                    result.substring(1, result.length() - 1)));
            method.instructions.add(new InsnNode(Opcodes.ARETURN));
            method.maxStack = 3;
            method.maxLocals = 3;
        }
    }
}
