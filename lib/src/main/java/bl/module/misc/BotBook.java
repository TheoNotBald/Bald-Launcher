package bl.module.misc;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import bl.mc.Interactions;
import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Writes pages into the book and quill in the hotbar and optionally signs it.
 * Fill mode uses the configured words; Chunk ban mode generates maximum-length
 * pages. Nothing here can guarantee a server-side chunk ban; it only sends the
 * same pages the vanilla book editor would.
 */
public final class BotBook extends Module {

    private static final int VANILLA_PAGE_LENGTH = 1024;

    private final Setting mode = setting(Setting.enumeration("Mode", "Fill",
            List.of("Fill", "Chunk ban")));
    private final Setting pages = setting(Setting.integer("Pages", 50, 1, 100));
    private final Setting words = setting(Setting.text("Words", "bald launcher on top", 256));
    private final Setting sign = setting(Setting.bool("Sign book", true));
    private final Setting title = setting(Setting.text("Title", "Bald", 32));
    private final Setting characters = setting(Setting.integer("Characters per page",
            VANILLA_PAGE_LENGTH, 64, VANILLA_PAGE_LENGTH,
            () -> "Chunk ban".equals(mode.getEnum())));
    private final Setting repeat = setting(Setting.bool("Repeat", false));
    private final Setting delay = setting(Setting.integer("Delay", 20, 1, 200));

    private int cooldown;
    private boolean sent;

    public BotBook() {
        super("BotBook", Category.MISC);
    }

    @Override
    protected void onEnable() {
        cooldown = 0;
        sent = false;
    }

    @Override
    protected void onTick() {
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        if (sent && !repeat.getBool()) {
            return;
        }
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        int slot = Interactions.findHotbar(player, "minecraft:writable_book");
        if (slot < 0) {
            return;
        }
        // A book can only be edited while it is the selected hotbar stack.
        Interactions.selectSlot(player, slot);
        List<String> bookPages = buildPages();
        Optional<String> bookTitle = sign.getBool()
                ? Optional.of(titleOrDefault())
                : Optional.empty();
        if (send(slot, bookPages, bookTitle)) {
            sent = true;
            cooldown = delay.getInt();
        }
    }

    private List<String> buildPages() {
        String source = words.getText().trim();
        if (source.isEmpty()) {
            source = "bald";
        }
        int count = Math.max(1, Math.min(100, pages.getInt()));
        int length = Math.max(64, Math.min(VANILLA_PAGE_LENGTH, characters.getInt()));
        List<String> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            result.add("Chunk ban".equals(mode.getEnum())
                    ? generatedPage(length, index)
                    : filledPage(source, Math.min(256, length), index));
        }
        return result;
    }

    private static String filledPage(String source, int length, int index) {
        StringBuilder page = new StringBuilder(source.length() + length);
        page.append('#').append(index + 1).append(' ');
        int guard = 0;
        while (page.length() < length && guard++ < 4096) {
            page.append(source).append(' ');
        }
        return page.length() <= length ? page.toString() : page.substring(0, length);
    }

    private static String generatedPage(int length, int index) {
        Random random = new Random(0xB41D5EEDL + index * 7919L);
        StringBuilder page = new StringBuilder(length);
        while (page.length() < length) {
            int kind = random.nextInt(3);
            if (kind == 0) {
                page.append((char) ('a' + random.nextInt(26)));
            } else if (kind == 1) {
                page.append((char) ('0' + random.nextInt(10)));
            } else {
                page.append(' ');
            }
        }
        return page.toString();
    }

    private String titleOrDefault() {
        String value = title.getText().trim();
        if (value.isEmpty()) {
            value = "Bald";
        }
        return value.length() > 32 ? value.substring(0, 32) : value;
    }

    private boolean send(int slot, List<String> bookPages, Optional<String> bookTitle) {
        Class<?> type = Types.find("net/minecraft/network/packet/c2s/play/BookUpdateC2SPacket");
        if (type == null) {
            type = Types.find("net/minecraft/network/packet/c2s/play/ServerboundEditBookPacket");
        }
        if (type == null) {
            return false;
        }
        try {
            Constructor<?> constructor = type.getDeclaredConstructor(
                    int.class, List.class, Optional.class);
            constructor.setAccessible(true);
            return Packets.send(constructor.newInstance(slot, bookPages, bookTitle));
        } catch (ReflectiveOperationException error) {
            bl.Bl.reportFailure("BotBook packet", error);
            return false;
        }
    }
}
