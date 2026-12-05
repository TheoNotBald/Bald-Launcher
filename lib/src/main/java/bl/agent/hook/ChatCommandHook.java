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
import org.objectweb.asm.tree.VarInsnNode;

import bl.agent.ClassHook;
import bl.agent.Descriptors;

/**
 * Intercepts outgoing chat before it is signed or sent. A leading
 * {@code /baldclient} (or a bare {@code .baldclient}) is executed on the client
 * and the packet is dropped, so a server without the command never sees it.
 *
 * <p>The command sender is reached after ChatScreen has already stripped the
 * leading slash, so the hook tells {@link bl.Bl} which entry point fired and
 * the slash is put back before the command table is consulted. Without that
 * flag {@code /baldclient} arrived as {@code baldclient} and was treated as
 * plain chat.</p>
 */
public final class ChatCommandHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        intercept(node, Descriptors.CHAT_COMMAND, true);
        intercept(node, Descriptors.CHAT_MESSAGE, false);
    }

    private static void intercept(ClassNode node, String[][] spec, boolean command) {
        for (MethodNode method : Hooks.find(node, spec)) {
            InsnList list = new InsnList();
            list.add(new VarInsnNode(Opcodes.ALOAD, 1));
            list.add(new InsnNode(command ? Opcodes.ICONST_1 : Opcodes.ICONST_0));
            list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "handleChatCommand",
                    "(Ljava/lang/String;Z)Z", false));
            LabelNode label = new LabelNode();
            list.add(new JumpInsnNode(Opcodes.IFEQ, label));
            list.add(new InsnNode(Opcodes.RETURN));
            list.add(label);
            list.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
            method.instructions.insert(list);
        }
    }
}
