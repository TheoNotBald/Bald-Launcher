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
 * Takes the command-suggestion list out of Minecraft's framebuffer.
 *
 * <p>The list is drawn by {@code CommandSuggestions.SuggestionsList.render}
 * into the game window, so every screen capture records it. When the
 * click-through overlay can host it, this hook returns before the vanilla
 * drawing and {@link bl.render.ChatCompletions} paints a copy in the overlay.
 * Only lists for Bald client commands are moved; every other list is drawn by
 * the game as before.
 * Tab, arrow keys, mouse wheel and clicks keep working because the list's own
 * {@code keyPressed}, {@code mouseScrolled} and {@code mouseClicked} methods
 * are untouched; only the drawing is moved.</p>
 */
public final class SuggestionListHook implements ClassHook {

    @Override
    public void apply(ClassNode node) {
        for (MethodNode method : Hooks.findRequired(node, Descriptors.SUGGESTION_LIST_RENDER,
                "CommandSuggestions.SuggestionsList.render")) {
            InsnList list = new InsnList();
            list.add(new VarInsnNode(Opcodes.ALOAD, 0));
            list.add(new VarInsnNode(Opcodes.ALOAD, 1));
            list.add(new VarInsnNode(Opcodes.ILOAD, 2));
            list.add(new VarInsnNode(Opcodes.ILOAD, 3));
            list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "bl/Bl", "suggestionList",
                    "(Ljava/lang/Object;Ljava/lang/Object;II)Z", false));
            LabelNode keepVanilla = new LabelNode();
            list.add(new JumpInsnNode(Opcodes.IFEQ, keepVanilla));
            list.add(new InsnNode(Opcodes.RETURN));
            list.add(keepVanilla);
            list.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
            method.instructions.insert(list);
        }
    }
}
