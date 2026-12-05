package bl.agent.hook;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import bl.agent.ClassHook;
import bl.agent.Descriptors;

/**
 * Scales the number of client ticks a render frame is allowed to run. Unlike
 * writing {@code msPerTick} (a final field that the JIT may constant-fold), this
 * works for every speed because the value is applied to the game loop's actual
 * tick budget.
 */
public final class TimerHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        for (MethodNode method : Hooks.findRequired(node, Descriptors.DELTA_TIMER,
                "DeltaTracker$Timer.advanceTime")) {
            int patched = 0;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null;
                    insn = insn.getNext()) {
                if (insn.getOpcode() != Opcodes.IRETURN) {
                    continue;
                }
                InsnList callback = new InsnList();
                callback.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl",
                        "scaleTimerTicks", "(I)I", false));
                method.instructions.insertBefore(insn, callback);
                patched++;
            }
            if (patched == 0) {
                throw new IllegalStateException("DeltaTracker$Timer.advanceTime has no return point");
            }
        }
    }
}
