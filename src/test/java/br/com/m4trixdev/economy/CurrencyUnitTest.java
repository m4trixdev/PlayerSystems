package br.com.m4trixdev.economy;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CurrencyUnitTest {

    private final CurrencyUnit currency = new CurrencyUnit("$", new BigDecimal("10.00"), new BigDecimal("1000.00"));

    @Test
    void convertsExactAmountsToMinorUnits() {
        assertEquals(OptionalLong.of(1), currency.toMinorUnits(new BigDecimal("0.01")));
        assertEquals(OptionalLong.of(1050), currency.toMinorUnits(new BigDecimal("10.5")));
        assertEquals(OptionalLong.of(100_000), currency.toMinorUnits(new BigDecimal("1000")));
        assertEquals(OptionalLong.of(200), currency.toMinorUnits(new BigDecimal("2.000")));
    }

    @Test
    void rejectsAmountsThatWouldNeedRounding() {
        assertEquals(OptionalLong.empty(), currency.toMinorUnits(new BigDecimal("0.001")));
        assertEquals(OptionalLong.empty(), currency.toMinorUnits(new BigDecimal("1.999")));
    }

    @Test
    void rejectsNonPositiveAndOversizedAmounts() {
        assertEquals(OptionalLong.empty(), currency.toMinorUnits(BigDecimal.ZERO));
        assertEquals(OptionalLong.empty(), currency.toMinorUnits(new BigDecimal("-5")));
        assertEquals(OptionalLong.empty(), currency.toMinorUnits(new BigDecimal("1000.01")));
        assertEquals(OptionalLong.empty(), currency.toMinorUnits(new BigDecimal("1E30")));
        assertEquals(OptionalLong.empty(), currency.toMinorUnits(null));
    }

    @Test
    void convertsBackWithTwoDecimalPlaces() {
        assertEquals(new BigDecimal("12.34"), currency.fromMinorUnits(1234));
        assertEquals(new BigDecimal("0.00"), currency.fromMinorUnits(0));
    }

    @Test
    void formatsWithSymbolAndGrouping() {
        CurrencyUnit large = new CurrencyUnit("R$ ", BigDecimal.ZERO, new BigDecimal("10000000"));

        assertEquals("R$ 1,234,567.80", large.format(new BigDecimal("1234567.8")));
        assertEquals("$0.05", currency.format(new BigDecimal("0.05")));
    }

    @Test
    void validatesLimits() {
        assertThrows(IllegalArgumentException.class, () -> new CurrencyUnit("$", BigDecimal.ZERO, BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> new CurrencyUnit("$", new BigDecimal("11"), new BigDecimal("10")));
        assertThrows(IllegalArgumentException.class,
                () -> new CurrencyUnit("$", BigDecimal.ZERO, new BigDecimal("1000000000000.01")));
        assertThrows(IllegalArgumentException.class,
                () -> new CurrencyUnit("$", new BigDecimal("0.001"), BigDecimal.TEN));
    }
}
