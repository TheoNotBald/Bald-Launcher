package bl.render;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Locale;

import bl.AgentLog;
import bl.mc.Reflect;
import bl.mc.RuntimeMappings;
import bl.mc.Types;

/**
 * Paints a typed Bald command red in the vanilla chat field.
 *
 * <p>The chat field is drawn by the game, so the colour is part of the world
 * frame and every screen capture shows it. Some chat mods install their own
 * text formatter that returns a style for slash commands, and the field uses
 * the first formatter that returns text. This formatter is therefore inserted
 * at the front of the field's list: it returns red for {@code /baldclient}
 * and null for everything else, so all other formatting stays as it was.</p>
 */
public final class ChatStyle {

    private static final int RED = 0xFFFF5555;
    private static final int DEFAULT = 0xFFE0E0E0;

    private static Object lastField;
    private static int original = DEFAULT;
    private static boolean installed;
    private static boolean sawCommand;
    private static boolean redBuilt;
    private static Object redFormatting;
    private static Class<?> textType;
    private static Class<?> orderedTextType;
    private static Class<?> formattingType;

    private ChatStyle() {
    }

    public static void tick() {
        try {
            Object minecraft = Reflect.instance();
            Object screen = minecraft == null ? null
                    : Reflect.getField(minecraft, "currentScreen");
            if (screen == null || !RuntimeMappings.matchesClass(screen.getClass(),
                    "net/minecraft/client/gui/screen/ChatScreen")) {
                restore();
                return;
            }
            Object field = Reflect.getField(screen, "chatField");
            if (field == null) {
                field = Reflect.fieldOfType(screen,
                        "net/minecraft/client/gui/widget/TextFieldWidget");
            }
            if (field == null) {
                restore();
                return;
            }
            if (field != lastField) {
                Object current = Reflect.getField(field, "editableColor");
                original = current instanceof Number number ? number.intValue() : DEFAULT;
                lastField = field;
                installed = install(field);
            }
            Object text = Reflect.call(field, "getText");
            boolean command = text instanceof String value
                    && value.toLowerCase(Locale.ROOT).startsWith("/baldclient");
            if (!installed) {
                // No formatter could be added; the field colour is the only
                // remaining place to change. It can be overridden by a mod
                // style, but it is better than no colour at all.
                set(field, command ? RED : original);
            }
        } catch (Throwable ignored) {
            // A colour change must never disturb the chat screen.
        }
    }

    private static boolean install(Object field) {
        Object list = Reflect.getField(field, "formatters");
        for (Class<?> type = field.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 1) {
                    continue;
                }
                Class<?> parameter = method.getParameterTypes()[0];
                if (!parameter.isInterface() || !isTextFormatter(parameter)) {
                    continue;
                }
                Object formatter = formatter(parameter);
                if (formatter == null) {
                    continue;
                }
                if (list instanceof List<?> entries) {
                    try {
                        @SuppressWarnings("unchecked")
                        List<Object> mutable = (List<Object>) entries;
                        mutable.add(0, formatter);
                        AgentLog.info("[Bald Agent] chat command colour formatter installed first");
                        return true;
                    } catch (Throwable ignored) {
                        // Fall back to the widget's own registration method.
                    }
                }
                try {
                    method.setAccessible(true);
                    method.invoke(field, formatter);
                    AgentLog.info("[Bald Agent] chat command colour formatter installed");
                    return true;
                } catch (Throwable ignored) {
                    // Try the next candidate method.
                }
            }
        }
        return false;
    }

    private static Object formatter(Class<?> formatterType) {
        try {
            return Proxy.newProxyInstance(formatterType.getClassLoader(),
                    new Class<?>[] { formatterType }, (proxy, method, args) -> {
                        try {
                            if (args != null && args.length == 2
                                    && args[0] instanceof String value
                                    && value.toLowerCase(Locale.ROOT)
                                            .startsWith("/baldclient")) {
                                if (!sawCommand) {
                                    sawCommand = true;
                                    AgentLog.info("[Bald Agent] chat formatter saw the command text");
                                }
                                Object styled = red(value);
                                if (styled != null && !redBuilt) {
                                    redBuilt = true;
                                    AgentLog.info("[Bald Agent] chat formatter built red text");
                                }
                                return styled;
                            }
                        } catch (Throwable error) {
                            if (!redBuilt) {
                                redBuilt = true;
                                AgentLog.error("[Bald Agent] chat command colour failed: " + error);
                            }
                        }
                        if (method.getName().equals("toString")) {
                            return "bald-client-command-colour";
                        }
                        if (method.getName().equals("hashCode")) {
                            return System.identityHashCode(proxy);
                        }
                        if (method.getName().equals("equals")) {
                            return proxy == args[0];
                        }
                        return null;
                    });
        } catch (Throwable error) {
            return null;
        }
    }

    private static boolean isTextFormatter(Class<?> type) {
        for (Method method : type.getDeclaredMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (parameters.length == 2 && parameters[0] == String.class
                    && parameters[1] == int.class
                    && method.getReturnType() != void.class) {
                return true;
            }
        }
        return false;
    }

    private static Object red(String value) {
        if (textType == null) {
            textType = Types.find("net/minecraft/text/Text");
        }
        if (orderedTextType == null) {
            orderedTextType = Types.find("net/minecraft/text/OrderedText");
        }
        Object literal = Reflect.call(textType, "of", value);
        if (literal == null) {
            literal = Reflect.call(textType, "literal", value);
        }
        Object style = Reflect.call(literal, "getStyle");
        Object redStyle = Reflect.call(style, "withColor", redFormatting());
        return Reflect.call(orderedTextType, "styledForwardsVisitedString", value, redStyle);
    }

    private static Object redFormatting() {
        if (redFormatting != null) {
            return redFormatting;
        }
        if (formattingType == null) {
            formattingType = Types.find("net/minecraft/util/Formatting");
        }
        Object[] constants = formattingType.getEnumConstants();
        if (constants != null) {
            for (Object constant : constants) {
                if (constant instanceof Enum<?> entry && entry.name().equals("RED")) {
                    redFormatting = constant;
                    break;
                }
            }
        }
        return redFormatting;
    }

    private static void set(Object field, int color) {
        if (!Reflect.invoke(field, "setEditableColor", color)) {
            Reflect.setField(field, "editableColor", color);
        }
    }

    private static void restore() {
        if (lastField != null && !installed) {
            set(lastField, original);
        }
        lastField = null;
        installed = false;
        original = DEFAULT;
    }
}
