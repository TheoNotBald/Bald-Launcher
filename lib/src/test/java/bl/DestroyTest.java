package bl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import bl.module.movement.Timer;

class DestroyTest {

    @Test
    void destroyCommandShutsDownEveryClientEntryPoint() {
        Bl.init();
        Timer timer = Timer.INSTANCE;
        timer.enabled = true;
        timer.settings.get(0).setDouble(2.0);
        assertEquals(2, Bl.scaleTimerTicks(1));

        assertTrue(ClientCommands.handle("/bald client destroy"));
        assertTrue(Bl.isDestroyed());
        assertFalse(Bl.isMenuKey(344));
        assertFalse(Bl.interceptScreen(new Object()));
        assertEquals(1, Bl.scaleTimerTicks(1));
        assertEquals(0, Bl.modules().stream().filter(module -> module.enabled).count());
        assertEquals(0, Bl.modules().stream().filter(module -> module.keybind != 0).count());

        // Repeated commands are swallowed and cannot re-enable anything.
        assertTrue(ClientCommands.handle("/baldclient toggle KillAura"));
        assertTrue(Bl.modules().stream()
                .noneMatch(module -> module.name.equals("KillAura") && module.enabled));
    }

    @Test
    void recognizesTheSpacedAndCompactSpellings() {
        assertEquals("destroy", ClientCommands.bodyOf("/bald client destroy"));
        assertEquals("destroy", ClientCommands.bodyOf("/baldclient destroy"));
        assertEquals("destroy", ClientCommands.bodyOf(".bald destroy"));
        assertEquals("vclip 5", ClientCommands.bodyOf("/vclip 5"));
        assertNull(ClientCommands.bodyOf("hello"));
    }
}
