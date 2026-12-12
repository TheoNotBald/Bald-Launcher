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
 * Takes mouse look out of the player while freecam or freelook is on.
 *
 * <p>{@code Entity#changeLookDirection(dx, dy)} is the method the vanilla mouse
 * uses. Returning before it runs keeps the player's yaw and pitch, and therefore
 * every outgoing movement/rotation packet, on the old values while the camera
 * turns with the same delta. The player entity is never modified, so there is
 * no client state that can disagree with the server.</p>
 */
public final class LookDirectionHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        for (MethodNode method : Hooks.findRequired(node, Descriptors.ENTITY_CHANGE_LOOK,
                "Entity.changeLookDirection")) {
            InsnList list = new InsnList();
            list.add(new VarInsnNode(Opcodes.ALOAD, 0));
            list.add(new VarInsnNode(Opcodes.DLOAD, 1));
            list.add(new VarInsnNode(Opcodes.DLOAD, 3));
            list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "cameraLook",
                    "(Ljava/lang/Object;DD)Z", false));
            LabelNode vanilla = new LabelNode();
            list.add(new JumpInsnNode(Opcodes.IFEQ, vanilla));
            list.add(new InsnNode(Opcodes.RETURN));
            list.add(vanilla);
            list.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
            method.instructions.insert(list);
        }
    }
}
