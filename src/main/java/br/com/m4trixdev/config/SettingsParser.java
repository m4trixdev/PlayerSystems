package br.com.m4trixdev.config;

import br.com.m4trixdev.economy.CurrencyUnit;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Turns the leaf values of {@code config.yml} into {@link Settings}.
 *
 * <p>A missing key falls back to its default with a warning, since the defaults are safe. A key that is present
 * but invalid fails the whole load: guessing what the administrator meant could, for example, hand out the wrong
 * starting balance to every new player.
 */
public final class SettingsParser {

    static final String STORAGE_FILE = "storage.file";
    static final String CURRENCY_SYMBOL = "economy.currency-symbol";
    static final String STARTING_BALANCE = "economy.starting-balance";
    static final String MAX_BALANCE = "economy.max-balance";
    static final String DEFAULT_RANK = "ranks.default-rank";

    private static final Map<String, Object> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put(STORAGE_FILE, "playersystems.db");
        DEFAULTS.put(CURRENCY_SYMBOL, "$");
        DEFAULTS.put(STARTING_BALANCE, "0.00");
        DEFAULTS.put(MAX_BALANCE, "1000000000.00");
        DEFAULTS.put(DEFAULT_RANK, "default");
    }

    private static final Pattern RANK_NAME = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final int MAX_SYMBOL_LENGTH = 8;

    private final String file;
    private final Consumer<String> warnings;

    public SettingsParser(String file, Consumer<String> warnings) {
        this.file = file;
        this.warnings = warnings;
    }

    /**
     * @param values leaf values keyed by their dotted path, e.g. {@code economy.max-balance}
     */
    public Settings parse(Map<String, Object> values) throws InvalidSettingsException {
        for (String key : values.keySet()) {
            if (!DEFAULTS.containsKey(key)) {
                warnings.accept(file + ": unknown key '" + key + "' is ignored; check it for typos");
            }
        }

        String storageFile = text(values, STORAGE_FILE);
        if (storageFile.isBlank()) {
            throw new InvalidSettingsException(file, STORAGE_FILE, "must not be empty");
        }

        String symbol = text(values, CURRENCY_SYMBOL);
        if (symbol.length() > MAX_SYMBOL_LENGTH) {
            throw new InvalidSettingsException(file, CURRENCY_SYMBOL,
                    "must be at most " + MAX_SYMBOL_LENGTH + " characters");
        }

        BigDecimal startingBalance = amount(values, STARTING_BALANCE);
        BigDecimal maxBalance = amount(values, MAX_BALANCE);
        CurrencyUnit currency;
        try {
            currency = new CurrencyUnit(symbol, startingBalance, maxBalance);
        } catch (IllegalArgumentException e) {
            // CurrencyUnit names the rule but not the key; it checks the maximum before the starting balance.
            String key = maxBalance.signum() <= 0 || maxBalance.compareTo(CurrencyUnit.MAX_SUPPORTED_BALANCE) > 0
                    ? MAX_BALANCE : STARTING_BALANCE;
            throw new InvalidSettingsException(file, key, e.getMessage());
        }

        String defaultRank = text(values, DEFAULT_RANK).strip().toLowerCase(Locale.ROOT);
        if (!RANK_NAME.matcher(defaultRank).matches()) {
            throw new InvalidSettingsException(file, DEFAULT_RANK,
                    "must be 1 to 32 characters of a-z, 0-9, '_' or '-'");
        }

        return new Settings(storageFile.strip(), currency, defaultRank);
    }

    private Object value(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            Object fallback = DEFAULTS.get(key);
            warnings.accept(file + ": '" + key + "' is missing; using the default value '" + fallback + "'");
            return fallback;
        }
        return value;
    }

    private String text(Map<String, Object> values, String key) throws InvalidSettingsException {
        Object value = value(values, key);
        if (!(value instanceof String text)) {
            throw new InvalidSettingsException(file, key, "must be text (was '" + value + "')");
        }
        return text;
    }

    /**
     * Accepts quoted text or a plain YAML number. Floating-point numbers are read through their decimal string, so
     * {@code 0.1} stays exactly 0.1 instead of the nearest double.
     */
    private BigDecimal amount(Map<String, Object> values, String key) throws InvalidSettingsException {
        Object value = value(values, key);
        if (!(value instanceof String) && !(value instanceof Number)) {
            throw new InvalidSettingsException(file, key, "must be an amount such as \"10.50\" (was '" + value + "')");
        }
        BigDecimal amount;
        try {
            amount = new BigDecimal(value.toString().strip());
        } catch (NumberFormatException e) {
            throw new InvalidSettingsException(file, key, "must be an amount such as \"10.50\" (was '" + value + "')");
        }
        if (amount.stripTrailingZeros().scale() > CurrencyUnit.SCALE) {
            throw new InvalidSettingsException(file, key,
                    "must have at most " + CurrencyUnit.SCALE + " decimal places (was '" + value + "')");
        }
        return amount;
    }
}
