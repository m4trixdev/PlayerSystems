package br.com.m4trixdev.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * Converts between API amounts ({@link BigDecimal}) and stored minor units (cents), and formats amounts for players.
 *
 * <p>The scale is fixed rather than configurable: changing it would silently reinterpret every stored balance.
 */
public final class CurrencyUnit {

    public static final int SCALE = 2;

    /** Keeps {@code balance + amount} far below {@link Long#MAX_VALUE} in minor units. */
    public static final BigDecimal MAX_SUPPORTED_BALANCE = new BigDecimal("1000000000000.00");

    private final String symbol;
    private final long startingBalance;
    private final long maxBalance;

    public CurrencyUnit(String symbol, BigDecimal startingBalance, BigDecimal maxBalance) {
        this.symbol = Objects.requireNonNull(symbol, "symbol");
        if (maxBalance.signum() <= 0 || maxBalance.compareTo(MAX_SUPPORTED_BALANCE) > 0) {
            throw new IllegalArgumentException("must be greater than 0 and at most " + MAX_SUPPORTED_BALANCE.toPlainString());
        }
        if (startingBalance.signum() < 0 || startingBalance.compareTo(maxBalance) > 0) {
            throw new IllegalArgumentException("must be between 0 and the maximum balance");
        }
        this.maxBalance = exactMinorUnits(maxBalance);
        this.startingBalance = exactMinorUnits(startingBalance);
    }

    /**
     * Converts an amount a caller wants to move. Empty if it is not positive, has more than two decimal places or
     * exceeds the maximum balance; such amounts are rejected instead of rounded.
     */
    public OptionalLong toMinorUnits(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > SCALE) {
            return OptionalLong.empty();
        }
        if (amount.compareTo(fromMinorUnits(maxBalance)) > 0) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(amount.setScale(SCALE).unscaledValue().longValueExact());
    }

    public BigDecimal fromMinorUnits(long minorUnits) {
        return BigDecimal.valueOf(minorUnits, SCALE);
    }

    public long startingBalance() {
        return startingBalance;
    }

    public long maxBalance() {
        return maxBalance;
    }

    public String format(BigDecimal amount) {
        // DecimalFormat is not thread-safe, and formatting is cheap enough to build one per call.
        DecimalFormat format = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.ROOT));
        return symbol + format.format(amount.setScale(SCALE, RoundingMode.DOWN));
    }

    private static long exactMinorUnits(BigDecimal value) {
        if (value.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException("must have at most " + SCALE + " decimal places");
        }
        return value.setScale(SCALE).unscaledValue().longValueExact();
    }
}
