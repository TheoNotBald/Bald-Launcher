package bl.agent.hook;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import bl.agent.ClassHook;
import bl.agent.Descriptors;

/**
 * Skips the vanilla block-breaking tick while AutoDrainWeb owns a break.
 *
 * <p>Vanilla aborts any break it did not start when the attack key is up, which
 * would cancel a module-driven break every tick. The module drives the break
 * itself through {@code MultiPlayerGameMode}, so while it reports a break, the
 * vanilla handler is the only thing that needs to stay out of the way.</p>
 */
public final class BlockBreakingHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        for (MethodNode method : Hooks.findRequired(node, Descriptors.BLOCK_BREAKING,
                "Minecraft.handleBlockBreaking")) {
            InsnList list = new InsnList();
            list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "skipBlockBreaking",
                    "()Z", false));
            LabelNode label = new LabelNode();
            list.add(new JumpInsnNode(Opcodes.IFEQ, label));
            list.add(new InsnNode(Opcodes.RETURN));
            list.add(label);
            list.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
            method.instructions.insert(list);
        }
    }
}
