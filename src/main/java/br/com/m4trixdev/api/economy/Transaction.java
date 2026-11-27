package br.com.m4trixdev.api.economy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A committed economy operation.
 *
 * @param source the account money left; empty for deposits
 * @param target the account money entered; empty for withdrawals
 * @param reason free text supplied by the caller, e.g. the command or plugin that triggered it
 */
public record Transaction(
        long id,
        TransactionType type,
        Optional<UUID> source,
        Optional<UUID> target,
        BigDecimal amount,
        String reason,
        Instant createdAt
) {

    public Transaction {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
