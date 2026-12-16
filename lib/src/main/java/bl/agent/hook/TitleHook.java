package bl.agent.hook;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import bl.agent.ClassHook;
import bl.agent.Descriptors;

/**
 * Feeds title and subtitle text to AutoChatGame. Some chat-game plugins put the
 * question only in a title, so chat alone is not enough.
 */
public final class TitleHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        for (MethodNode method : Hooks.find(node, Descriptors.TITLE)) {
            hook(method);
        }
        for (MethodNode method : Hooks.find(node, Descriptors.SUBTITLE)) {
            hook(method);
        }
    }

    private static void hook(MethodNode method) {
        InsnList list = new InsnList();
        list.add(new VarInsnNode(Opcodes.ALOAD, 1));
        list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "titleMessage",
                "(Ljava/lang/Object;)V", false));
        method.instructions.insert(list);
    }
}
