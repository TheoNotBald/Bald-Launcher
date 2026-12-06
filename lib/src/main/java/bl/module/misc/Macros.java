package bl.module.misc;

import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Six configurable key-to-command macros, edited in the module settings.
 * A command starting with '/' is sent as a chat command, anything else as chat.
 */
public final class Macros extends Module {

    public static Macros INSTANCE;

    private static final int SLOTS = 6;

    private final Setting count = setting(Setting.integer("Macro count", 4, 1, SLOTS));
    private final Setting[] keys = new Setting[SLOTS];
    private final Setting[] commands = new Setting[SLOTS];

    public Macros() {
        super("Macros", Category.MISC);
        INSTANCE = this;
        for (int index = 0; index < SLOTS; index++) {
            final int number = index + 1;
            keys[index] = setting(Setting.key("Macro " + number + " key", 0,
                    () -> count.getInt() >= number));
            commands[index] = setting(Setting.text("Macro " + number + " command", "", 128,
                    () -> count.getInt() >= number));
        }
    }

    @Override
    protected void onTick() {
        // Keys arrive through Bl.onKey while no screen owns the keyboard.
    }

    /** Returns true when a macro was bound to this key and was sent. */
    public boolean onKeyPressed(int key) {
        if (!enabled || key == 0) {
            return false;
        }
        int available = Math.min(SLOTS, count.getInt());
        for (int index = 0; index < available; index++) {
            if (keys[index].getKey() != key) {
                continue;
            }
            String command = commands[index].getText().trim();
            if (!command.isEmpty()) {
                send(command);
            }
            return true;
        }
        return false;
    }

    private void send(String command) {
        Object minecraft = Reflect.instance();
        Object network = minecraft == null ? null : Reflect.call(minecraft, "getNetworkHandler");
        if (network == null) {
            return;
        }
        if (command.startsWith("/")) {
            Reflect.invoke(network, "sendChatCommand", command.substring(1));
        } else {
            Reflect.invoke(network, "sendChatMessage", command);
        }
    }
}
