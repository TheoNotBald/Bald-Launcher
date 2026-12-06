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
 * Observes a packet handler without changing it. The handler's own code runs
 * afterwards, so the client keeps behaving exactly like vanilla; the probe only
 * records what the server already sent.
 *
 * <p>Unlike the outgoing packet hook this needs no branch: the original return
 * value is untouched, so no stack-map frame has to be written.</p>
 */
public final class ReceivePacketHook implements ClassHook {

    private final String[][] spec;

    public ReceivePacketHook(String[][] spec) {
        this.spec = spec;
    }

    @Override
    public void apply(ClassNode node) {
        for (MethodNode method : Hooks.findByDescriptor(node, spec)) {
            InsnList list = new InsnList();
            list.add(new VarInsnNode(Opcodes.ALOAD, 0));
            list.add(new VarInsnNode(Opcodes.ALOAD, 1));
            list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "onIncomingPacket",
                    "(Ljava/lang/Object;Ljava/lang/Object;)V", false));
            method.instructions.insert(list);
        }
    }
}
