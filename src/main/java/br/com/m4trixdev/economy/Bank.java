package br.com.m4trixdev.economy;

import br.com.m4trixdev.api.economy.EconomyService;
import br.com.m4trixdev.api.economy.Transaction;
import br.com.m4trixdev.api.economy.TransactionResult;
import br.com.m4trixdev.api.economy.TransactionStatus;
import br.com.m4trixdev.api.economy.TransactionType;
import br.com.m4trixdev.storage.AccountRepository;
import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.ProfileRepository;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Economy backed directly by the database.
 *
 * <p>Each operation reads and writes balances inside one transaction on the database thread. Because that thread
 * runs one transaction at a time, the checks made at the start of an operation still hold when it writes; the
 * conditional updates in {@link AccountRepository#adjust} and the schema's {@code CHECK} constraints are a second
 * line of defence that turns a broken assumption into a rollback rather than an invalid balance.
 */
public final class Bank implements EconomyService {

    private static final int MAX_REASON_LENGTH = 200;
    private static final int MAX_HISTORY = 100;

    private final Database database;
    private final AccountRepository accounts;
    private final ProfileRepository profiles;
    private final CurrencyUnit currency;
    private final Clock clock;

    public Bank(Database database, AccountRepository accounts, ProfileRepository profiles, CurrencyUnit currency,
                Clock clock) {
        this.database = database;
        this.accounts = accounts;
        this.profiles = profiles;
        this.currency = currency;
        this.clock = clock;
    }

    @Override
    public CompletableFuture<Optional<BigDecimal>> balance(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return database.submit(() -> {
            OptionalLong stored = accounts.balance(playerId);
            if (stored.isPresent()) {
                return Optional.of(currency.fromMinorUnits(stored.getAsLong()));
            }
            return profiles.exists(playerId)
                    ? Optional.of(currency.fromMinorUnits(currency.startingBalance()))
                    : Optional.empty();
        });
    }

    @Override
    public CompletableFuture<TransactionResult> deposit(UUID playerId, BigDecimal amount, String reason) {
        Objects.requireNonNull(playerId, "playerId");
        String checkedReason = checkReason(reason);
        OptionalLong minor = currency.toMinorUnits(amount);
        if (minor.isEmpty()) {
            return rejected(TransactionStatus.INVALID_AMOUNT);
        }
        long value = minor.getAsLong();
        return database.transaction(() -> {
            OptionalLong balance = openAccount(playerId);
            if (balance.isEmpty()) {
                return TransactionResult.rejected(TransactionStatus.ACCOUNT_NOT_FOUND);
            }
            if (balance.getAsLong() + value > currency.maxBalance()) {
                return TransactionResult.rejected(TransactionStatus.BALANCE_LIMIT_EXCEEDED);
            }
            adjust(playerId, value);
            accounts.log(TransactionType.DEPOSIT, null, playerId, value, checkedReason, clock.instant());
            return TransactionResult.success(currency.fromMinorUnits(balance.getAsLong() + value));
        });
    }

    @Override
    public CompletableFuture<TransactionResult> withdraw(UUID playerId, BigDecimal amount, String reason) {
        Objects.requireNonNull(playerId, "playerId");
        String checkedReason = checkReason(reason);
        OptionalLong minor = currency.toMinorUnits(amount);
        if (minor.isEmpty()) {
            return rejected(TransactionStatus.INVALID_AMOUNT);
        }
        long value = minor.getAsLong();
        return database.transaction(() -> {
            OptionalLong balance = openAccount(playerId);
            if (balance.isEmpty()) {
                return TransactionResult.rejected(TransactionStatus.ACCOUNT_NOT_FOUND);
            }
            if (balance.getAsLong() < value) {
                return TransactionResult.rejected(TransactionStatus.INSUFFICIENT_FUNDS);
            }
            adjust(playerId, -value);
            accounts.log(TransactionType.WITHDRAWAL, playerId, null, value, checkedReason, clock.instant());
            return TransactionResult.success(currency.fromMinorUnits(balance.getAsLong() - value));
        });
    }

    @Override
    public CompletableFuture<TransactionResult> transfer(UUID from, UUID to, BigDecimal amount, String reason) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        String checkedReason = checkReason(reason);
        if (from.equals(to)) {
            return rejected(TransactionStatus.SAME_ACCOUNT);
        }
        OptionalLong minor = currency.toMinorUnits(amount);
        if (minor.isEmpty()) {
            return rejected(TransactionStatus.INVALID_AMOUNT);
        }
        long value = minor.getAsLong();
        return database.transaction(() -> {
            OptionalLong sender = openAccount(from);
            OptionalLong receiver = openAccount(to);
            if (sender.isEmpty() || receiver.isEmpty()) {
                return TransactionResult.rejected(TransactionStatus.ACCOUNT_NOT_FOUND);
            }
            if (sender.getAsLong() < value) {
                return TransactionResult.rejected(TransactionStatus.INSUFFICIENT_FUNDS);
            }
            if (receiver.getAsLong() + value > currency.maxBalance()) {
                return TransactionResult.rejected(TransactionStatus.BALANCE_LIMIT_EXCEEDED);
            }
            adjust(from, -value);
            adjust(to, value);
            accounts.log(TransactionType.TRANSFER, from, to, value, checkedReason, clock.instant());
            return TransactionResult.success(currency.fromMinorUnits(sender.getAsLong() - value));
        });
    }

    @Override
    public CompletableFuture<List<Transaction>> history(UUID playerId, int limit) {
        Objects.requireNonNull(playerId, "playerId");
        if (limit < 1 || limit > MAX_HISTORY) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_HISTORY);
        }
        return database.submit(() -> accounts.history(playerId, limit).stream()
                .map(row -> new Transaction(row.id(), row.type(), row.source(), row.target(),
                        currency.fromMinorUnits(row.amount()), row.reason(), row.createdAt()))
                .toList());
    }

    @Override
    public String format(BigDecimal amount) {
        return currency.format(Objects.requireNonNull(amount, "amount"));
    }

    /**
     * Balance of the player's account, creating it with the starting balance on first use. Empty if the player has
     * no profile.
     */
    private OptionalLong openAccount(UUID playerId) throws SQLException {
        OptionalLong stored = accounts.balance(playerId);
        if (stored.isPresent()) {
            return stored;
        }
        if (!profiles.exists(playerId)) {
            return OptionalLong.empty();
        }
        accounts.create(playerId, currency.startingBalance());
        return OptionalLong.of(currency.startingBalance());
    }

    private void adjust(UUID playerId, long delta) throws SQLException {
        if (!accounts.adjust(playerId, delta, currency.maxBalance())) {
            throw new IllegalStateException("Balance of " + playerId + " changed during a transaction");
        }
    }

    private static String checkReason(String reason) {
        Objects.requireNonNull(reason, "reason");
        String stripped = reason.strip();
        if (stripped.isEmpty() || stripped.length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException("reason must be 1 to " + MAX_REASON_LENGTH + " characters");
        }
        return stripped;
    }

    private static CompletableFuture<TransactionResult> rejected(TransactionStatus status) {
        return CompletableFuture.completedFuture(TransactionResult.rejected(status));
    }
}
