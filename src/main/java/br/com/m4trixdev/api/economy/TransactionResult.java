package br.com.m4trixdev.api.economy;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

/**
 * Outcome of an economy operation that was evaluated against stored balances.
 *
 * @param status  why the operation succeeded or was rejected
 * @param balance the affected account's balance after the operation; present only when it succeeded
 */
public record TransactionResult(TransactionStatus status, Optional<BigDecimal> balance) {

    public TransactionResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(balance, "balance");
        if (status == TransactionStatus.SUCCESS && balance.isEmpty()) {
            throw new IllegalArgumentException("A successful result must carry the new balance");
        }
    }

    public static TransactionResult success(BigDecimal balance) {
        return new TransactionResult(TransactionStatus.SUCCESS, Optional.of(balance));
    }

    public static TransactionResult rejected(TransactionStatus status) {
        if (status == TransactionStatus.SUCCESS) {
            throw new IllegalArgumentException("SUCCESS is not a rejection");
        }
        return new TransactionResult(status, Optional.empty());
    }

    public boolean isSuccess() {
        return status == TransactionStatus.SUCCESS;
    }
}
