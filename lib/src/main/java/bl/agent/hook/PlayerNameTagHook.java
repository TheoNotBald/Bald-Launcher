package bl.agent.hook;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import bl.AgentLog;
import bl.agent.ClassHook;

/**
 * Stops the vanilla player name tag from rendering while the Nametags module
 * is on. The vanilla tag is a 3D billboard, so it shrinks with distance and
 * grows when the player zooms. The module draws its own fixed-size tag in the
 * overlay; leaving the vanilla one visible made the pair look like the fixed
 * tag was still changing size.
 */
public final class PlayerNameTagHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        MethodNode target = null;
        MethodNode fallback = null;
        for (MethodNode method : node.methods) {
            if ((method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT
                    | Opcodes.ACC_NATIVE)) != 0) {
                continue;
            }
            if (!method.desc.endsWith(")Z")) {
                continue;
            }
            Type[] arguments = Type.getArgumentTypes(method.desc);
            if (arguments.length != 1 || arguments[0].getSort() != Type.OBJECT) {
                continue;
            }
            // Yarn, official and intermediary names for the label gate.
            if (!method.name.equals("shouldShowName") && !method.name.equals("hasLabel")
                    && !method.name.equals("method_74935")) {
                continue;
            }
            if (arguments[0].getInternalName().contains("RenderState")) {
                target = method;
                break;
            }
            if (fallback == null) {
                fallback = method;
            }
        }
        if (target == null) {
            target = fallback;
        }
        if (target == null) {
            throw new IllegalStateException(
                    "Could not locate PlayerEntityRenderer name tag check");
        }
        AgentLog.info("[Bald Agent] Player name tag hook: "
                + target.name + target.desc);
        LabelNode keep = new LabelNode();
        InsnList hook = new InsnList();
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl",
                "hideVanillaNametags", "()Z", false));
        hook.add(new JumpInsnNode(Opcodes.IFEQ, keep));
        hook.add(new InsnNode(Opcodes.ICONST_0));
        hook.add(new InsnNode(Opcodes.IRETURN));
        hook.add(keep);
        hook.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        target.instructions.insert(hook);
    }
}
