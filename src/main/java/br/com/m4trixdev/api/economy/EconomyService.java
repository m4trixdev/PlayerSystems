package br.com.m4trixdev.api.economy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Internal currency with two decimal places.
 *
 * <p>Every player with a profile has an account. It is created with the configured starting balance the first time it
 * is used. Amounts must be positive and have at most two decimal places; they are never rounded. Each operation runs
 * in a single database transaction: it either applies completely or not at all.
 *
 * <p>Balances are read from the database on every call instead of being cached, so they always reflect the latest
 * committed state.
 */
public interface EconomyService {

    /**
     * Completes with the player's balance, or an empty optional if the player has no profile.
     */
    CompletableFuture<Optional<BigDecimal>> balance(UUID playerId);

    CompletableFuture<TransactionResult> deposit(UUID playerId, BigDecimal amount, String reason);

    CompletableFuture<TransactionResult> withdraw(UUID playerId, BigDecimal amount, String reason);

    /**
     * Moves money between two accounts atomically. The balance in a successful result is the sender's.
     */
    CompletableFuture<TransactionResult> transfer(UUID from, UUID to, BigDecimal amount, String reason);

    /**
     * Most recent transactions involving the player, newest first.
     *
     * @param limit maximum number of entries, between 1 and 100
     */
    CompletableFuture<List<Transaction>> history(UUID playerId, int limit);

    /**
     * Formats an amount with the configured currency symbol, e.g. {@code $1,250.00}.
     */
    String format(BigDecimal amount);
}
