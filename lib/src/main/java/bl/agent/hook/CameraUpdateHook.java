package bl.agent.hook;

import java.util.ArrayList;
import java.util.Collections;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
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
                FrameNode frame = frameBefore(instruction);
                InsnList call = new InsnList();
                call.add(new VarInsnNode(Opcodes.ALOAD, 0));
                call.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "cameraUpdate",
                        "(Ljava/lang/Object;)V", false));
                method.instructions.insertBefore(instruction, call);
                declareReceiver(node.name, frame);
                applied++;
            }
        }
        if (applied == 0) {
            throw new IllegalStateException("Camera.update has no normal return point");
        }
        AgentLog.info("[Bald Agent] Camera update hook applied to " + applied + " return(s)");
    }

    /** The frame that governs the code just before the return, or null when none is emitted there. */
    private static FrameNode frameBefore(AbstractInsnNode instruction) {
        for (AbstractInsnNode previous = instruction.getPrevious(); previous != null;
                previous = previous.getPrevious()) {
            if (previous instanceof FrameNode) {
                return (FrameNode) previous;
            }
            if (previous.getOpcode() >= 0) {
                return null;
            }
        }
        return null;
    }

    /**
     * Minecraft 1.21.11 closes {@code Camera.update} with a frame that drops
     * {@code this} ("chop"), which is valid for a bare RETURN. The injected
     * ALOAD 0 reads {@code this}, so the frame must declare it again. The
     * branch targets that reach this point all still have the receiver live.
     */
    private static void declareReceiver(String owner, FrameNode frame) {
        if (frame == null) {
            // Straight-line code keeps the receiver from the method's initial frame.
            return;
        }
        frame.type = Opcodes.F_FULL;
        frame.local = new ArrayList<>(Collections.singletonList(owner));
        frame.stack = new ArrayList<>();
    }
}
