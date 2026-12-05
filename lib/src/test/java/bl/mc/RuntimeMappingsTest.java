package bl.mc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Guards the names the ESP code passes to {@link Reflect}. A single missing
 * alias here makes a lookup return null at runtime, which silently turns a
 * module into a no-op instead of throwing.
 */
final class RuntimeMappingsTest {

    @BeforeAll
    static void useIntermediaryRuntime() {
        RuntimeMappings.configure(1, RuntimeMappingsTest.class.getClassLoader());
    }

    @Test
    void resolvesClassesTheEspDependsOn() {
        assertEquals("net/minecraft/class_310", RuntimeMappings.className("net/minecraft/client/Minecraft"));
        assertEquals("net/minecraft/class_638",
                RuntimeMappings.className("net/minecraft/client/multiplayer/ClientLevel"));
        assertEquals("net/minecraft/class_746",
                RuntimeMappings.className("net/minecraft/client/player/LocalPlayer"));
        assertEquals("net/minecraft/class_1657",
                RuntimeMappings.className("net/minecraft/world/entity/player/Player"));
        assertEquals("net/minecraft/class_1297",
                RuntimeMappings.className("net/minecraft/world/entity/Entity"));
        assertEquals("net/minecraft/class_238",
                RuntimeMappings.className("net/minecraft/world/phys/AABB"));
    }

    @Test
    void offersEveryRuntimeAliasForAClass() {
        List<String> names = RuntimeMappings.classNames("net/minecraft/client/Minecraft");
        assertTrue(names.contains("net/minecraft/class_310"), names.toString());
        assertTrue(names.contains("gfj"), names.toString());
    }

    @Test
    void resolvesTheMembersTheEspCalls() {
        assertTrue(methods("net/minecraft/class_310", "getWindow").contains("method_22683"),
                methods("net/minecraft/class_310", "getWindow").toString());
        assertTrue(methods("net/minecraft/class_638", "entitiesForRendering").contains("method_18112"),
                methods("net/minecraft/class_638", "entitiesForRendering").toString());
        assertTrue(methods("net/minecraft/class_1297", "getX").contains("method_23317"),
                methods("net/minecraft/class_1297", "getX").toString());
        assertTrue(methods("net/minecraft/class_1297", "getHeight").contains("method_17682"),
                methods("net/minecraft/class_1297", "getHeight").toString());
        assertTrue(fields("net/minecraft/class_310", "currentScreen").contains("field_1755"),
                fields("net/minecraft/class_310", "currentScreen").toString());
    }

    private static List<String> methods(String owner, String name) {
        return RuntimeMappings.memberNames(owner, name, false);
    }

    private static List<String> fields(String owner, String name) {
        return RuntimeMappings.memberNames(owner, name, true);
    }
}
