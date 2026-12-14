package bl.agent.hook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import bl.agent.Descriptors;

class CameraUpdateHookTest {

    @Test
    void keepsThisLiveInTheChoppedReturnFrame() {
        String owner = Descriptors.CLASS_CAMERA_UPDATE[1];
        String[] spec = Descriptors.CAMERA_UPDATE[0];
        ClassNode node = new ClassNode();
        node.version = Opcodes.V21;
        node.access = Opcodes.ACC_PUBLIC;
        node.name = owner;
        node.superName = "java/lang/Object";
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC, spec[1], spec[3], null, null);
        // Minecraft 1.21.11 emits a chop frame at the final return. Vanilla does
        // not read locals there, but the injected ALOAD 0 does.
        method.instructions.add(new FrameNode(Opcodes.F_CHOP, 1, null, 0, null));
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        node.methods.add(method);

        new CameraUpdateHook().apply(node);

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        ClassNode written = new ClassNode();
        new ClassReader(writer.toByteArray()).accept(written, 0);

        List<FrameNode> frames = new ArrayList<>();
        MethodInsnNode call = null;
        for (AbstractInsnNode insn = written.methods.get(0).instructions.getFirst();
                insn != null; insn = insn.getNext()) {
            if (insn instanceof FrameNode found) {
                frames.add(found);
            }
            if (insn instanceof MethodInsnNode found) {
                call = found;
            }
        }
        assertNotNull(call);
        assertEquals("bl/Bl", call.owner);
        assertEquals("cameraUpdate", call.name);
        assertEquals(Opcodes.RETURN, call.getNext().getOpcode());
        assertEquals(Opcodes.ALOAD, call.getPrevious().getOpcode());
        assertEquals(0, ((VarInsnNode) call.getPrevious()).var);
        assertEquals(1, frames.size());
        FrameNode frame = frames.get(0);
        assertEquals(Opcodes.F_FULL, frame.type);
        assertEquals(List.of(owner), frame.local);
        assertEquals(List.of(), frame.stack);
    }
}
