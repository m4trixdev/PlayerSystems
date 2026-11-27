package br.com.m4trixdev.config;

import br.com.m4trixdev.economy.CurrencyUnit;

/**
 * Validated contents of {@code config.yml}.
 */
public record Settings(String storageFile, CurrencyUnit currency, String defaultRank) {
}
