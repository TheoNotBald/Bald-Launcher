package bl.module.movement;

import java.util.ArrayList;
import java.util.List;

import bl.Bl;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Keeps the movement keys active while a container screen is open.
 *
 * <p>Opening a screen calls {@code KeyBinding.unpressAll()}, and the screen
 * consumes the keyboard events, so the vanilla binding stays down. This module
 * reads the physical GLFW key and mirrors it into the movement bindings every
 * tick. {@code ClientPlayerEntity#tickMovement} still ticks the input while a
 * screen is open, so the player walks and jumps normally.</p>
 */
public final class InventoryMove extends Module {

    private final Setting jump = setting(Setting.bool("Jump", true));
    private final Setting sprint = setting(Setting.bool("Sprint", true));
    private final Setting sneak = setting(Setting.bool("Sneak", false));

    private final List<Object> bindings = new ArrayList<>();
    private boolean active;
    private Object options;

    public InventoryMove() {
        super("InventoryMove", Category.MOVEMENT);
    }

    @Override
    protected void onTick() {
        Object minecraft = Reflect.instance();
        Object currentOptions = minecraft == null ? null : Reflect.getField(minecraft, "options");
        // The runtime has a Screen-typed field, but its name is not the Yarn
        // name, so a name lookup can miss it. Resolve it by type instead.
        Object screen = minecraft == null ? null
                : Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/screens/Screen");
        if (screen == null || !isContainerScreen(screen)) {
            if (active) {
                restore();
            }
            active = false;
            options = null;
            return;
        }
        Object player = Reflect.player();
        if (player == null || currentOptions == null) {
            return;
        }
        active = true;
        options = currentOptions;
        bindings.clear();
        apply("forwardKey", "keyUp", true);
        apply("backKey", "keyDown", true);
        apply("leftKey", "keyLeft", true);
        apply("rightKey", "keyRight", true);
        apply("jumpKey", "keyJump", jump.getBool());
        apply("sneakKey", "keyShift", sneak.getBool());
        apply("sprintKey", "keySprint", sprint.getBool());
        // 1.21.11 only ticks KeyboardInput while no screen owns the keyboard,
        // so pressing the bindings alone leaves the movement vector at zero.
        // Ticking the input here rebuilds the vector from the bindings that
        // this module just pressed.
        Object input = Reflect.getField(player, "input");
        if (input != null) {
            Reflect.invoke(input, "tick");
        }
        if (sprint.getBool() && forwardDown()) {
            Reflect.invoke(player, "setSprinting", true);
        }
    }

    private static boolean forwardDown() {
        return Bl.isPhysicalKeyDown(87);
    }

    @Override
    protected void onDisable() {
        restore();
        active = false;
        options = null;
    }

    private void apply(String yarnName, String officialName, boolean enabled) {
        Object binding = options == null ? null
                : Reflect.getFieldAny(options, yarnName, officialName);
        if (binding == null) {
            return;
        }
        bindings.add(binding);
        setPressed(binding, enabled && isPhysical(binding));
    }

    private void restore() {
        for (Object binding : bindings) {
            setPressed(binding, isPhysical(binding));
        }
        bindings.clear();
    }

    private static boolean isPhysical(Object binding) {
        Object bound = Reflect.getField(binding, "boundKey");
        if (bound == null) {
            bound = Reflect.getField(binding, "key");
        }
        Object code = Reflect.call(bound, "getCode");
        if (!(code instanceof Number)) {
            code = Reflect.call(bound, "getValue");
        }
        return code instanceof Number number && Bl.isPhysicalKeyDown(number.intValue());
    }

    private static void setPressed(Object binding, boolean pressed) {
        if (!Reflect.invoke(binding, "setPressed", pressed)
                && !Reflect.setField(binding, "isDown", pressed)
                && !Reflect.setField(binding, "pressed", pressed)) {
            throw new IllegalStateException("Could not update a movement key");
        }
    }

    private static boolean isContainerScreen(Object screen) {
        // The live class is obfuscated (class_465 on Fabric), so a simple-name
        // check never matched and the module stayed inactive. Ask the mapping
        // table what the class really is instead.
        for (Class<?> type = screen.getClass(); type != null; type = type.getSuperclass()) {
            if (Types.matches(type, "net/minecraft/client/gui/screen/ingame/HandledScreen")) {
                return true;
            }
        }
        return false;
    }
}
