package br.com.m4trixdev.config;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsParserTest {

    private final List<String> warnings = new ArrayList<>();
    private final SettingsParser parser = new SettingsParser("config.yml", warnings::add);

    @Test
    void parsesACompleteConfiguration() throws InvalidSettingsException {
        Settings settings = parser.parse(valid());

        assertEquals("data.db", settings.storageFile());
        assertEquals("vip", settings.defaultRank());
        assertEquals(2_500, settings.currency().startingBalance());
        assertEquals(OptionalLong.empty(), settings.currency().toMinorUnits(new BigDecimal("5000.01")));
        assertEquals(List.of(), warnings);
    }

    @Test
    void missingKeysFallBackToDefaultsWithAWarning() throws InvalidSettingsException {
        Settings settings = parser.parse(Map.of());

        assertEquals("playersystems.db", settings.storageFile());
        assertEquals("default", settings.defaultRank());
        assertEquals(0, settings.currency().startingBalance());
        assertEquals(5, warnings.size());
    }

    @Test
    void unknownKeysAreReported() throws InvalidSettingsException {
        Map<String, Object> values = valid();
        values.put("economy.startng-balance", "5");

        parser.parse(values);

        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().contains("economy.startng-balance"));
    }

    @Test
    void acceptsPlainYamlNumbersWithoutFloatingPointDrift() throws InvalidSettingsException {
        Map<String, Object> values = valid();
        values.put(SettingsParser.STARTING_BALANCE, 0.1);
        values.put(SettingsParser.MAX_BALANCE, 1000);

        assertEquals(10, parser.parse(values).currency().startingBalance());
    }

    @Test
    void invalidValuesNameTheKey() {
        assertInvalid(SettingsParser.STARTING_BALANCE, "ten");
        assertInvalid(SettingsParser.STARTING_BALANCE, "0.001");
        assertInvalid(SettingsParser.STARTING_BALANCE, "6000");
        assertInvalid(SettingsParser.MAX_BALANCE, "0");
        assertInvalid(SettingsParser.MAX_BALANCE, "-10");
        assertInvalid(SettingsParser.MAX_BALANCE, true);
        assertInvalid(SettingsParser.STORAGE_FILE, " ");
        assertInvalid(SettingsParser.STORAGE_FILE, 5);
        assertInvalid(SettingsParser.CURRENCY_SYMBOL, "TOOLONGSYMBOL");
        assertInvalid(SettingsParser.DEFAULT_RANK, "not valid");
    }

    private void assertInvalid(String key, Object value) {
        Map<String, Object> values = valid();
        values.put(key, value);

        InvalidSettingsException failure = assertThrows(InvalidSettingsException.class, () -> parser.parse(values),
                () -> key + " = " + value + " was accepted");
        assertTrue(failure.getMessage().startsWith("config.yml: '" + key + "'"), failure.getMessage());
    }

    private static Map<String, Object> valid() {
        Map<String, Object> values = new HashMap<>();
        values.put(SettingsParser.STORAGE_FILE, "data.db");
        values.put(SettingsParser.CURRENCY_SYMBOL, "$");
        values.put(SettingsParser.STARTING_BALANCE, "25.00");
        values.put(SettingsParser.MAX_BALANCE, "5000.00");
        values.put(SettingsParser.DEFAULT_RANK, "VIP");
        return values;
    }
}
