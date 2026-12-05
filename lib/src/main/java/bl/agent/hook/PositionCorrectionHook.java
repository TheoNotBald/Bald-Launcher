package bl.agent.hook;

import bl.AgentLog;

import java.util.List;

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

public final class PositionCorrectionHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        List<MethodNode> handlers = Hooks.findByDescriptor(node, Descriptors.PLAYER_POSITION_LOOK);
        if (handlers.isEmpty()) {
            AgentLog.info("[Bald Agent] position correction hook skipped: no handler in " + node.name);
            return;
        }
        for (MethodNode method : handlers) {
            // NoClip needs the setback dropped before the handler moves the
            // player, otherwise the correction lands on the next tick and the
            // phase looks like it does nothing.
            InsnList guard = new InsnList();
            guard.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, "bl/Bl", "cancelPositionSetback", "()Z", false));
            LabelNode cancel = new LabelNode();
            guard.add(new JumpInsnNode(Opcodes.IFEQ, cancel));
            guard.add(new InsnNode(Opcodes.RETURN));
            guard.add(cancel);
            guard.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
            method.instructions.insert(guard);

            boolean injected = false;
            for (var instruction = method.instructions.getFirst(); instruction != null;
                    instruction = instruction.getNext()) {
                if (instruction.getOpcode() != Opcodes.RETURN) {
                    continue;
                }
                if (instruction.getPrevious() != null
                        && instruction.getPrevious() instanceof MethodInsnNode callback
                        && callback.name.equals("onPositionSetback")) {
                    continue;
                }
                InsnList callback = new InsnList();
                callback.add(new MethodInsnNode(
                        Opcodes.INVOKESTATIC, "bl/Bl", "onPositionSetback", "()V", false));
                method.instructions.insertBefore(instruction, callback);
                injected = true;
            }
            if (!injected) {
                AgentLog.info("[Bald Agent] position correction hook skipped: "
                        + method.name + " has no normal return");
            }
        }
    }
}
