package bl.agent.hook;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import bl.agent.Descriptors;

class CommandHooksTest {

    @Test
    void chatHookInterceptsBothChatAndSlashCommands() {
        MethodNode chat = method(Descriptors.CHAT_MESSAGE);
        MethodNode command = method(Descriptors.CHAT_COMMAND);
        ClassNode node = new ClassNode();
        node.methods.add(chat);
        node.methods.add(command);

        new ChatCommandHook().apply(node);

        assertTrue(calls(chat, "handleChatCommand"));
        assertTrue(calls(command, "handleChatCommand"));
        // ChatScreen strips the leading slash before the command sender runs,
        // so only that path must be flagged as a command and get it restored.
        assertTrue(flaggedAsCommand(command), "slash commands must pass command=true");
        assertFalse(flaggedAsCommand(chat), "plain chat must pass command=false");
    }

    @Test
    void keepAliveHookCancelsTheVanillaReply() {
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC,
                Descriptors.KEEP_ALIVE[0][0], Descriptors.KEEP_ALIVE[0][2], null, null);
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        ClassNode node = new ClassNode();
        node.methods.add(method);

        new KeepAliveHook().apply(node);

        assertTrue(calls(method, "onKeepAlive"));
    }

    @Test
    void timerHookScalesEveryTickReturn() {
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC,
                Descriptors.DELTA_TIMER[0][0], Descriptors.DELTA_TIMER[0][2], null, null);
        method.instructions.add(new InsnNode(Opcodes.ICONST_1));
        method.instructions.add(new InsnNode(Opcodes.IRETURN));
        ClassNode node = new ClassNode();
        node.methods.add(method);

        new TimerHook().apply(node);

        assertTrue(calls(method, "scaleTimerTicks"));
    }

    @Test
    void screenHookSwapsTheScreenWithoutAddingJumpTargets() {
        MethodNode method = method(Descriptors.MINECRAFT_SET_SCREEN);
        ClassNode node = new ClassNode();
        node.methods.add(method);

        new SetScreenHook().apply(node);

        assertTrue(calls(method, "redirectScreen"));
        // The swapped screen has to be stored back into the parameter slot,
        // cast to the declared Screen type so later reads still verify.
        boolean cast = false;
        boolean stored = false;
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof TypeInsnNode checkcast
                    && checkcast.getOpcode() == Opcodes.CHECKCAST) {
                cast = true;
            }
            if (instruction instanceof VarInsnNode store
                    && store.getOpcode() == Opcodes.ASTORE && store.var == 1) {
                stored = true;
            }
        }
        assertTrue(cast, "swapped screen should be cast back to Screen");
        assertTrue(stored, "swapped screen should replace the parameter");
        // A jump here would need a stack map frame for its target; a frame the
        // writer places wrong crashes the game while Minecraft.setScreen is
        // verified, so the hook must stay branch-free.
        for (AbstractInsnNode instruction : method.instructions) {
            assertFalse(instruction instanceof JumpInsnNode,
                    "setScreen hook must not introduce a jump target");
            assertFalse(instruction instanceof FrameNode,
                    "setScreen hook must not hand-write a stack map frame");
        }
    }

    private static MethodNode method(String[][] descriptor) {
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC, descriptor[0][0],
                descriptor[0][2], null, null);
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        return method;
    }

    private static boolean flaggedAsCommand(MethodNode method) {
        for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null;
                instruction = instruction.getNext()) {
            if (instruction.getOpcode() != Opcodes.ICONST_1) {
                continue;
            }
            AbstractInsnNode next = instruction.getNext();
            if (next instanceof MethodInsnNode invocation
                    && invocation.name.equals("handleChatCommand")) {
                return true;
            }
        }
        return false;
    }

    private static boolean calls(MethodNode method, String name) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode invocation
                    && invocation.owner.equals("bl/Bl") && invocation.name.equals(name)) {
                return true;
            }
        }
        return false;
    }
}
