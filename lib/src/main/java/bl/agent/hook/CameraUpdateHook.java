package bl.agent.hook;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import bl.AgentLog;
import bl.agent.ClassHook;
import bl.agent.Descriptors;

/**
 * Calls {@link bl.Bl#cameraUpdate} at the end of {@code Camera.update}.
 *
 * <p>The camera has finished computing its vanilla position and rotation at
 * that point, and the view matrices are built afterwards, so a freecam override
 * there moves the rendered camera without touching the player entity. No
 * packet is sent from the render path.</p>
 */
public final class CameraUpdateHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        int applied = 0;
        for (MethodNode method : Hooks.findRequired(node, Descriptors.CAMERA_UPDATE,
                "Camera.update")) {
            for (AbstractInsnNode instruction = method.instructions.getFirst();
                    instruction != null; instruction = instruction.getNext()) {
                if (instruction.getOpcode() != Opcodes.RETURN) {
                    continue;
                }
                InsnList call = new InsnList();
                call.add(new VarInsnNode(Opcodes.ALOAD, 0));
                call.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "cameraUpdate",
                        "(Ljava/lang/Object;)V", false));
                method.instructions.insertBefore(instruction, call);
                applied++;
            }
        }
        if (applied == 0) {
            throw new IllegalStateException("Camera.update has no normal return point");
        }
        AgentLog.info("[Bald Agent] Camera update hook applied to " + applied + " return(s)");
    }
}
