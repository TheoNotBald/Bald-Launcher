package bl.agent.hook;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import bl.agent.ClassHook;
import bl.agent.Descriptors;

public final class SetScreenHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        for (MethodNode method : Hooks.find(node, Descriptors.MINECRAFT_SET_SCREEN)) {
            Type[] arguments = Type.getArgumentTypes(method.desc);
            if (arguments.length != 1 || arguments[0].getSort() != Type.OBJECT) {
                continue;
            }
            InsnList list = new InsnList();
            // Meteor and OneClient both replace the current screen with their
            // own ClickGui. Bald's menu must win that race, so the screen is
            // swapped before Minecraft applies it.
            //
            // This is straight-line code on purpose: a branch here would need a
            // hand-written stack map frame for its target, and a frame that the
            // writer places wrong is a VerifyError at class load, before the
            // window is even shown. A swap needs no jump target at all.
            list.add(new VarInsnNode(Opcodes.ALOAD, 1));
            list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "redirectScreen",
                    "(Ljava/lang/Object;)Ljava/lang/Object;", false));
            // The cast restores the declared parameter type so the local slot
            // keeps reading as a Screen, not as an Object.
            list.add(new TypeInsnNode(Opcodes.CHECKCAST, arguments[0].getInternalName()));
            list.add(new VarInsnNode(Opcodes.ASTORE, 1));
            method.instructions.insert(list);
        }
    }
}
