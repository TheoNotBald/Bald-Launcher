package bl.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class SettingTest {

    @Test
    void clampsNumericValuesToConfiguredRange() {
        Setting setting = Setting.integer("Delay", 5, 0, 10);

        setting.setInt(20);

        assertEquals(10, setting.getInt());
    }

    @Test
    void rejectsNonFiniteDecimalValues() {
        Setting setting = Setting.decimal("Speed", 1.0, 0.0, 2.0);

        assertThrows(IllegalArgumentException.class, () -> setting.setDouble(Double.NaN));
    }

    @Test
    void selectionNormalizesIdsAndTogglesEntries() {
        Setting setting = Setting.blocks("Blocks", "diamond_ore", "minecraft:deepslate_diamond_ore");

        assertEquals(List.of("minecraft:diamond_ore", "minecraft:deepslate_diamond_ore"),
                setting.getSelection());
        assertTrue(setting.selectionContains("minecraft:diamond_ore"));
        assertFalse(setting.toggleSelection("minecraft:diamond_ore"));
        assertFalse(setting.selectionContains("minecraft:diamond_ore"));
        assertTrue(setting.toggleSelection("emerald_ore"));
        assertTrue(setting.selectionContains("minecraft:emerald_ore"));
    }

    @Test
    void selectionRejectsInvalidIdsAndClears() {
        Setting setting = Setting.entities("Entities");

        setting.setSelection(List.of("zombie", " ", "bad,id", "minecraft:"));
        assertEquals(List.of("minecraft:zombie"), setting.getSelection());

        setting.clearSelection();
        assertTrue(setting.getSelection().isEmpty());
    }
}
